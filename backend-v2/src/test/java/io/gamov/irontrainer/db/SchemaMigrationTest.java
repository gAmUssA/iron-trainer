package io.gamov.irontrainer.db;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.io.PrintWriter;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.flywaydb.core.api.ResourceProvider;
import org.flywaydb.core.api.callback.Callback;
import org.flywaydb.core.api.callback.Context;
import org.flywaydb.core.api.callback.Event;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.flywaydb.core.api.resource.LoadableResource;
import org.flywaydb.core.internal.resource.StringResource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;

/**
 * The quick check may only ever save time: whenever Flyway would change, or refuse to start on,
 * a database, the application must do exactly the same (ADR 0075). Each case runs against real
 * Postgres databases, with the production Flyway settings.
 */
@QuarkusTest
class SchemaMigrationTest {

    private static final int BUNDLED = 14;

    @Inject
    Flyway appFlyway;

    private final List<String> databases = new ArrayList<>();

    @AfterEach
    void dropDatabases() throws SQLException {
        for (String db : databases) {
            Databases.drop(db);
        }
    }

    @Test
    void emptyDatabaseGetsEveryMigration() throws SQLException {
        DataSource db = database("empty");

        assertTrue(SchemaMigration.run(flyway(db)));

        assertEquals(BUNDLED, count(db, "SELECT count(*) FROM flyway_schema_history WHERE success"));
        assertEquals(1, count(db, "SELECT count(*) FROM information_schema.columns "
                + "WHERE table_name = 'activities' AND column_name = 'indoor'"));
    }

    @Test
    void currentDatabaseSkipsFlyway() throws SQLException {
        DataSource db = database("current");
        flyway(db).migrate();
        CountingDataSource counted = new CountingDataSource(db);

        assertFalse(SchemaMigration.run(flyway(counted)));

        assertEquals(1, counted.opened, "one connection for the check, none for Flyway");
    }

    @Test
    void databaseBaselinedLikeProductionSkipsFlyway() throws SQLException {
        DataSource db = database("baselined");
        baselineLikeProduction(db);
        assertEquals("2:BASELINE", Databases.text(db, "SELECT version || ':' || type FROM flyway_schema_history "
                + "ORDER BY installed_rank LIMIT 1"));

        assertFalse(SchemaMigration.run(flyway(db)));
    }

    @Test
    void baselinedDatabaseWithAPendingMigrationGetsIt() throws SQLException {
        DataSource db = database("baselined_pending");
        baselineLikeProduction(db);
        undoActivityIndoor(db);

        assertTrue(SchemaMigration.run(flyway(db)));

        assertEquals(1, count(db, "SELECT count(*) FROM flyway_schema_history WHERE version = '14'"));
    }

    @Test
    void newMigrationIsApplied() throws SQLException {
        DataSource db = database("pending");
        config(db).target("13").load().migrate();

        assertTrue(SchemaMigration.run(flyway(db)));

        assertEquals(1, count(db, "SELECT count(*) FROM flyway_schema_history "
                + "WHERE version = '14' AND success"));
    }

    @Test
    void migrationMergedOutOfOrderIsApplied() throws SQLException {
        DataSource db = database("out_of_order");
        flyway(db).migrate();
        Databases.sql(db, "DELETE FROM flyway_schema_history WHERE version = '13'");

        assertTrue(SchemaMigration.run(flyway(db)));

        assertEquals(BUNDLED, count(db, "SELECT count(*) FROM flyway_schema_history WHERE success"));
        assertEquals("13", Databases.text(db, "SELECT version FROM flyway_schema_history "
                + "ORDER BY installed_rank DESC LIMIT 1"));
    }

    @Test
    void changedMigrationFailsTheBootAsFlywayDoes() throws SQLException {
        assertSameRefusal("checksum",
                "UPDATE flyway_schema_history SET checksum = checksum + 1 WHERE version = '7'");
    }

    @Test
    void renamedMigrationFailsTheBootAsFlywayDoes() throws SQLException {
        assertSameRefusal("description",
                "UPDATE flyway_schema_history SET description = 'other' WHERE version = '7'");
    }

    @Test
    void failedMigrationFailsTheBootAsFlywayDoes() throws SQLException {
        assertSameRefusal("failed",
                "UPDATE flyway_schema_history SET success = false WHERE version = '14'");
    }

    @Test
    void databaseNewerThanThisBuildFailsTheBootAsFlywayDoes() throws SQLException {
        assertSameRefusal("newer",
                "INSERT INTO flyway_schema_history SELECT 99, '99', 'later', type, script, checksum, "
                        + "installed_by, installed_on, execution_time, success "
                        + "FROM flyway_schema_history WHERE version = '14'");
    }

    @Test
    void historyInAnotherSchemaDoesNotCount() throws SQLException {
        DataSource db = database("other_schema");
        flyway(db).migrate();
        Databases.sql(db, "CREATE SCHEMA app");
        PGSimpleDataSource appFirst = Databases.open(databases.getLast());
        appFirst.setCurrentSchema("app,public");

        // V1 names "public" outright, so Flyway itself cannot set up a second copy there.
        String actual = failure(() -> SchemaMigration.run(flyway(appFirst)));

        assertFalse(actual.isEmpty(), "an empty current schema must not pass as up to date");
        assertEquals(failure(() -> flyway(appFirst).migrate()), actual);
    }

    @Test
    void connectionLostDuringTheCheckFallsBackToFlyway() throws SQLException {
        DataSource db = database("dropped");
        flyway(db).migrate();
        CountingDataSource dropsFirst = new CountingDataSource(db) {
            @Override
            void onOpen(Connection c) throws SQLException {
                if (opened == 1) {
                    int pid = c.unwrap(org.postgresql.PGConnection.class).getBackendPID();
                    Databases.sql(Databases.open(null), "SELECT pg_terminate_backend(" + pid + ")");
                }
            }
        };

        assertTrue(assertDoesNotThrow(() -> SchemaMigration.run(flyway(dropsFirst))));
    }

    @Test
    void unreachableDatabaseFailsTheBoot() {
        assertThrows(IllegalStateException.class, () -> SchemaMigration.run(flyway(unreachable())));
    }

    @Test
    void configuredConnectRetriesStillApply() {
        Flyway retrying = config(unreachable()).connectRetries(1).connectRetriesInterval(1).load();

        assertThrows(FlywayException.class, () -> SchemaMigration.run(retrying));
    }

    @Test
    void repeatableMigrationsAreLeftToFlyway() throws SQLException {
        DataSource db = database("repeatable");
        flyway(db).migrate();
        LoadableResource view = new StringResource("CREATE VIEW summary AS SELECT 1") {
            @Override
            public String getFilename() {
                return "R__summary.sql";
            }

            @Override
            public String getRelativePath() {
                return getFilename();
            }
        };
        ResourceProvider bundled = appFlyway.getConfiguration().getResourceProvider();
        Flyway withView = config(db).resourceProvider(new ResourceProvider() {
            @Override
            public LoadableResource getResource(String name) {
                return bundled.getResource(name);
            }

            @Override
            public Collection<LoadableResource> getResources(String prefix, String... suffixes) {
                List<LoadableResource> all = new ArrayList<>(bundled.getResources(prefix, suffixes));
                if (view.getFilename().startsWith(prefix)) {
                    all.add(view);
                }
                return all;
            }
        }).load();

        List<LogRecord> warnings = warningsDuring(() -> assertTrue(SchemaMigration.run(withView)));

        assertEquals(1, count(db, "SELECT count(*) FROM pg_views WHERE viewname = 'summary'"));
        assertEquals(1, warnings.size(), "losing the fast boot must be visible, once per boot");
    }

    @Test
    void callbacksAreLeftToFlyway() throws SQLException {
        DataSource db = database("callback");
        flyway(db).migrate();
        List<Event> seen = new ArrayList<>();
        Flyway withCallback = config(db).callbacks(new Callback() {
            @Override
            public boolean supports(Event event, Context context) {
                return event == Event.BEFORE_MIGRATE;
            }

            @Override
            public boolean canHandleInTransaction(Event event, Context context) {
                return true;
            }

            @Override
            public void handle(Event event, Context context) {
                seen.add(event);
            }

            @Override
            public String getCallbackName() {
                return "recorder";
            }
        }).load();

        List<LogRecord> warnings = warningsDuring(() -> assertTrue(SchemaMigration.run(withCallback)));

        assertEquals(List.of(Event.BEFORE_MIGRATE), seen);
        assertEquals(1, warnings.size(), "losing the fast boot must be visible, once per boot");
    }

    @Test
    void currentDatabaseLogsNoWarning() throws SQLException {
        DataSource db = database("quiet");
        flyway(db).migrate();

        assertEquals(List.of(), warningsDuring(() -> SchemaMigration.run(flyway(db))));
    }

    private static List<LogRecord> warningsDuring(Runnable action) {
        List<LogRecord> warnings = new ArrayList<>();
        Handler recorder = new Handler() {
            @Override
            public void publish(LogRecord record) {
                if (record.getLevel().intValue() >= Level.WARNING.intValue()) {
                    warnings.add(record);
                }
            }

            @Override
            public void flush() {}

            @Override
            public void close() {}
        };
        Logger logger = Logger.getLogger(SchemaMigration.class.getName());
        logger.addHandler(recorder);
        try {
            action.run();
        } finally {
            logger.removeHandler(recorder);
        }
        return warnings;
    }

    private static PGSimpleDataSource unreachable() {
        PGSimpleDataSource nowhere = Databases.open(null);
        nowhere.setServerNames(new String[] {"127.0.0.1"});
        nowhere.setPortNumbers(new int[] {1});
        return nowhere;
    }

    private void assertSameRefusal(String name, String damage) throws SQLException {
        DataSource db = database(name);
        flyway(db).migrate();
        Databases.sql(db, damage);
        String expected = failure(() -> flyway(db).migrate());
        assertFalse(expected.isEmpty(), "Flyway itself must refuse this database");

        assertEquals(expected, failure(() -> SchemaMigration.run(flyway(db))));
    }

    /** V1 and V2 went in by hand, then Flyway took over with a baseline at 2. */
    private void baselineLikeProduction(DataSource db) throws SQLException {
        config(db).target("2").load().migrate();
        Databases.sql(db, "DROP TABLE flyway_schema_history");
        flyway(db).migrate();
    }

    private static void undoActivityIndoor(DataSource db) throws SQLException {
        Databases.sql(db, "ALTER TABLE activities DROP COLUMN indoor",
                "DELETE FROM flyway_schema_history WHERE version = '14'");
    }

    private Flyway flyway(DataSource db) {
        return config(db).load();
    }

    private FluentConfiguration config(DataSource db) {
        return Flyway.configure().configuration(appFlyway.getConfiguration()).dataSource(db)
                .baselineOnMigrate(true).baselineVersion("2");
    }

    private static String failure(Runnable action) {
        try {
            action.run();
            return "";
        } catch (FlywayException e) {
            return e.getClass().getName() + ": " + e.getMessage();
        }
    }

    private DataSource database(String name) throws SQLException {
        String db = "schema_migration_" + name;
        databases.add(db);
        return Databases.create(db);
    }

    private static int count(DataSource db, String query) throws SQLException {
        return Integer.parseInt(Databases.text(db, query));
    }

    private static class CountingDataSource implements DataSource {
        private final DataSource target;
        int opened;

        CountingDataSource(DataSource target) {
            this.target = target;
        }

        void onOpen(Connection c) throws SQLException {}

        @Override
        public Connection getConnection() throws SQLException {
            Connection c = target.getConnection();
            opened++;
            onOpen(c);
            return c;
        }

        @Override
        public Connection getConnection(String user, String password) throws SQLException {
            return getConnection();
        }

        @Override
        public PrintWriter getLogWriter() {
            return null;
        }

        @Override
        public void setLogWriter(PrintWriter out) {}

        @Override
        public void setLoginTimeout(int seconds) {}

        @Override
        public int getLoginTimeout() {
            return 0;
        }

        @Override
        public Logger getParentLogger() {
            return Logger.getGlobal();
        }

        @Override
        public <T> T unwrap(Class<T> type) throws SQLException {
            return target.unwrap(type);
        }

        @Override
        public boolean isWrapperFor(Class<?> type) throws SQLException {
            return target.isWrapperFor(type);
        }
    }
}
