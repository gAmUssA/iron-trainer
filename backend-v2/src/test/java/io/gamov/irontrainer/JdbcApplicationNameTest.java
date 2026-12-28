package io.gamov.irontrainer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;

/** Pooled connections name the app while connecting, not with an extra SET afterwards. */
@QuarkusTest
class JdbcApplicationNameTest {

    @Inject
    DataSource dataSource;

    @Test
    void applicationNameArrivesWithTheConnection() throws SQLException {
        try (var connection = dataSource.getConnection();
                var statement = connection.createStatement();
                var row = statement.executeQuery(
                        "SELECT setting, source FROM pg_settings WHERE name = 'application_name'")) {
            assertTrue(row.next());
            assertEquals("PostgreSQL JDBC Driver", row.getString("setting"));
            // Postgres reports "client" for connection parameters and "session" after a SET.
            assertEquals("client", row.getString("source"));
        }
    }
}
