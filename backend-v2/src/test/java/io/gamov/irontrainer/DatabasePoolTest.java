package io.gamov.irontrainer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agroal.api.AgroalDataSource;
import io.agroal.api.AgroalDataSourceListener;
import io.agroal.api.cache.ConnectionCache;
import io.agroal.api.configuration.supplier.AgroalConnectionFactoryConfigurationSupplier;
import io.agroal.api.configuration.supplier.AgroalConnectionPoolConfigurationSupplier;
import io.agroal.api.configuration.supplier.AgroalDataSourceConfigurationSupplier;
import io.agroal.api.transaction.TransactionIntegration;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.junit.jupiter.api.Test;

/** The shipped pool settings keep connections open between visits, and a request never gets
 * a dead one. Each test runs a copy of the app's pool with the idle times cut to almost zero. */
@QuarkusTest
class DatabasePoolTest {

    private static final int KEPT = 10;
    private static final Duration ALMOST_ZERO = Duration.ofNanos(1);
    /** Four times the shipped one-second check, plus time to connect again. */
    private static final Duration SILENT_CONNECTION_LIMIT = Duration.ofSeconds(9);

    @Inject
    AgroalDataSource appPool;

    @ConfigProperty(name = "quarkus.datasource.jdbc.url")
    String url;

    @Test
    void idleRemovalKeepsTheMinimumOpen() throws Exception {
        int opened = KEPT + 3;
        CountDownLatch removed = new CountDownLatch(opened - KEPT);
        // Removal checks every connection in turn, so this many more covers a full round.
        CountDownLatch checkedAfterRemoval = new CountDownLatch(2 * KEPT);
        var listener = new AgroalDataSourceListener() {
            @Override
            public void beforeConnectionReap(Connection connection) {
                if (removed.getCount() == 0) {
                    checkedAfterRemoval.countDown();
                }
            }

            @Override
            public void onConnectionReap(Connection connection) {
                removed.countDown();
            }
        };
        try (var pool = AgroalDataSource.from(
                copyOfAppPool(url).connectionPoolConfiguration(p -> p.reapTimeout(Duration.ofMillis(1))), listener)) {
            List<Connection> held = new ArrayList<>();
            for (int i = 0; i < opened; i++) {
                held.add(pool.getConnection());
            }
            for (Connection connection : held) {
                connection.close();
            }

            assertTrue(removed.await(10, TimeUnit.SECONDS), "connections above the minimum are removed");
            assertTrue(checkedAfterRemoval.await(10, TimeUnit.SECONDS), "the minimum stays open");
            assertEquals(KEPT, pool.getMetrics().availableCount());
        }
    }

    @Test
    void aConnectionTheServerClosedWhileIdleIsReplaced() throws SQLException {
        try (var pool = AgroalDataSource.from(copyOfAppPool(url))) {
            int before = serverProcess(pool);
            try (var admin = appPool.getConnection();
                    var end = admin.prepareStatement("SELECT pg_terminate_backend(?, 10000)")) {
                end.setInt(1, before);
                try (var row = end.executeQuery()) {
                    assertTrue(row.next() && row.getBoolean(1), "the server closed the connection");
                }
            }

            assertNotEquals(before, serverProcess(pool));
        }
    }

    @Test
    void aLiveIdleConnectionIsUsedAgain() throws SQLException {
        try (var pool = AgroalDataSource.from(copyOfAppPool(url))) {
            assertEquals(serverProcess(pool), serverProcess(pool));
        }
    }

    @Test
    void aSilentlyDroppedConnectionDoesNotHoldUpTheRequest() throws Exception {
        URI database = URI.create(url.substring("jdbc:".length()));
        try (var relay = new Relay(database.getHost(), database.getPort());
                var pool = AgroalDataSource.from(copyOfAppPool(
                        url.replace(database.getAuthority(), "localhost:" + relay.port())))) {
            int before = serverProcess(pool);
            relay.silenceOpenConnections();

            int after = assertTimeoutPreemptively(SILENT_CONNECTION_LIMIT, () -> serverProcess(pool));

            assertNotEquals(before, after);
        }
    }

    private AgroalDataSourceConfigurationSupplier copyOfAppPool(String jdbcUrl) {
        var shipped = appPool.getConfiguration().connectionPoolConfiguration();
        var connections = new AgroalConnectionFactoryConfigurationSupplier(shipped.connectionFactoryConfiguration())
                .jdbcUrl(jdbcUrl);
        var copy = new AgroalConnectionPoolConfigurationSupplier(shipped)
                .connectionFactoryConfiguration(connections)
                .transactionIntegration(TransactionIntegration.none())
                .recoveryEnable(false)
                // The app's cache would hand its own connections to this pool.
                .connectionCache(ConnectionCache.none())
                .idleValidationTimeout(shipped.idleValidationTimeout().isZero() ? Duration.ZERO : ALMOST_ZERO);
        return new AgroalDataSourceConfigurationSupplier().metricsEnabled().connectionPoolConfiguration(copy);
    }

    private static int serverProcess(AgroalDataSource pool) throws SQLException {
        try (var connection = pool.getConnection();
                var statement = connection.createStatement();
                var row = statement.executeQuery("SELECT pg_backend_pid()")) {
            assertTrue(row.next());
            return row.getInt(1);
        }
    }

    /** Forwards to the database. A silenced connection stays open but carries nothing more. */
    private static final class Relay implements AutoCloseable {

        private final ServerSocket server = new ServerSocket(0, 50, InetAddress.getByName("localhost"));
        private final List<Link> links = new CopyOnWriteArrayList<>();

        private record Link(Socket client, Socket database, AtomicBoolean silent) {
        }

        Relay(String host, int port) throws IOException {
            Thread.ofVirtual().start(() -> {
                try {
                    while (true) {
                        Socket client = server.accept();
                        var link = new Link(client, new Socket(host, port),
                                new AtomicBoolean());
                        links.add(link);
                        Thread.ofVirtual().start(() -> forward(link, link.client(), link.database()));
                        Thread.ofVirtual().start(() -> forward(link, link.database(), link.client()));
                    }
                } catch (IOException closed) {
                    // close() ends the accept loop.
                }
            });
        }

        int port() {
            return server.getLocalPort();
        }

        void silenceOpenConnections() {
            links.forEach(link -> link.silent().set(true));
        }

        private static void forward(Link link, Socket from, Socket to) {
            byte[] buffer = new byte[8192];
            try {
                for (int n; (n = from.getInputStream().read(buffer)) >= 0;) {
                    if (!link.silent().get()) {
                        to.getOutputStream().write(buffer, 0, n);
                    }
                }
            } catch (IOException closed) {
                // Either side may close first.
            }
        }

        @Override
        public void close() throws IOException {
            server.close();
            for (Link link : links) {
                link.client().close();
                link.database().close();
            }
        }
    }
}
