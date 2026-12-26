package io.gamov.irontrainer.db;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.quarkus.runtime.StartupEvent;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Map;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;

/** On an empty database, even the first startup observer must find the finished schema. */
@QuarkusTest
@TestProfile(SchemaMigrationOrderTest.EmptyDatabase.class)
class SchemaMigrationOrderTest {

    /** A database name of its own makes Dev Services start a new, empty Postgres. */
    public static class EmptyDatabase implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of("quarkus.datasource.devservices.db-name", "schema_order");
        }
    }

    @ApplicationScoped
    public static class FirstObserver {

        @Inject
        DataSource dataSource;

        int migrationsSeen;

        void onStart(@Observes @Priority(Integer.MIN_VALUE) StartupEvent ev) throws SQLException {
            try (Connection c = dataSource.getConnection(); Statement s = c.createStatement();
                    ResultSet rs = s.executeQuery(
                            "SELECT count(*) FROM flyway_schema_history WHERE success")) {
                rs.next();
                migrationsSeen = rs.getInt(1);
            }
        }

        int migrationsSeen() {
            return migrationsSeen;
        }
    }

    @Inject
    FirstObserver first;

    @Test
    void migrationsFinishBeforeTheFirstStartupObserver() {
        assertEquals(14, first.migrationsSeen());
    }
}
