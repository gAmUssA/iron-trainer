package io.gamov.irontrainer.db;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import jakarta.inject.Inject;
import java.sql.SQLException;
import java.util.Map;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

/** quarkus.flyway.migrate-at-start=true: Full Flyway on every boot, run by Quarkus as before ADR 0075. */
@QuarkusTest
@TestProfile(MigrateAtStartOnTest.EmptyDatabase.class)
class MigrateAtStartOnTest {

    /** A database name of its own makes Dev Services start a new, empty Postgres. */
    public static class EmptyDatabase implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of(
                    "quarkus.flyway.migrate-at-start", "true",
                    "quarkus.datasource.devservices.db-name", "migrate_on",
                    // The local athlete bootstrap needs a schema; this turns it off.
                    "irontrainer.auth-required", "true");
        }
    }

    @Inject
    DataSource dataSource;

    @Inject
    Flyway flyway;

    @Inject
    SchemaMigration migration;

    @Test
    void theBootObeysTheSetting() throws SQLException {
        assertEquals("14", Databases.text(dataSource,
                "SELECT count(*) FROM flyway_schema_history WHERE success"), "Quarkus migrates");
    }

    @Test
    void theQuickCheckStepsAside() throws SQLException {
        DataSource empty = Databases.create("steps_aside_on");

        migration.customize(Flyway.configure().configuration(flyway.getConfiguration())
                .dataSource(empty));

        assertNull(Databases.text(empty, "SELECT to_regclass('flyway_schema_history')::text"));
    }
}
