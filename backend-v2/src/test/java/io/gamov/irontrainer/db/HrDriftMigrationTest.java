package io.gamov.irontrainer.db;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.quarkus.test.junit.QuarkusTest;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import org.eclipse.microprofile.config.ConfigProvider;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;

/** V17 on a database of its own, with activities already stored by the version before. */
@QuarkusTest
class HrDriftMigrationTest {

    private static final String DATABASE = "hr_drift_migration";
    private static final String CONTENT = "SELECT count(*) || ' ' || md5(string_agg(a::text, '|' ORDER BY athlete_id, id))"
            + " FROM activities a";

    private PGSimpleDataSource db;

    @BeforeEach
    void upgradeWithRowsInPlace() throws SQLException {
        sql(open(null), "DROP DATABASE IF EXISTS " + DATABASE + " WITH (FORCE)");
        sql(open(null), "CREATE DATABASE " + DATABASE);
        db = open(DATABASE);
        flyway().target("16").load().migrate();
        sql(db, "INSERT INTO athlete (id) VALUES (1), (2) ON CONFLICT DO NOTHING");
        sql(db, "INSERT INTO activities (id, athlete_id, sport, start_date, moving_time)"
                + " SELECT g, a, 'Run', '2024-01-01T08:00:00', 6000 FROM generate_series(1, 100) g, (VALUES (1), (2)) v(a)");
        String before = text(CONTENT);

        assertEquals(1, flyway().target("17").load().migrate().migrationsExecuted);

        assertEquals(before, text(CONTENT));
    }

    @AfterEach
    void dropDatabase() throws SQLException {
        sql(open(null), "DROP DATABASE IF EXISTS " + DATABASE + " WITH (FORCE)");
    }

    @Test
    void olderActivitiesGetNoMeasurement() throws SQLException {
        assertEquals("0", text("SELECT count(*) FROM activity_hr_drift"));
    }

    @Test
    void aMeasurementBelongsToOneAthletesActivityAndGoesWithIt() throws SQLException {
        sql(db, row(1, 7, "NULL, 140, 147, 3, 3"));
        sql(db, row(2, 7, "'long_pauses', NULL, NULL, NULL, NULL"));
        assertEquals("23505", refused(row(1, 7, "NULL, 140, 147, 3, 3")));
        assertEquals("23503", refused(row(1, 101, "NULL, 140, 147, 3, 3")));

        sql(db, "DELETE FROM activities WHERE athlete_id = 1 AND id = 7");
        assertEquals("2", text("SELECT string_agg(athlete_id::text, ',') FROM activity_hr_drift"));
    }

    @Test
    void aRowHasAllNumbersOrAReason() {
        assertEquals("23514", refused(row(1, 8, "NULL, 140, NULL, 3, 3")));
        assertEquals("23514", refused(row(1, 8, "NULL, NULL, NULL, NULL, NULL")));
        assertEquals("23514", refused(row(1, 8, "NULL, 140, 147, 3, 0")));
        assertEquals("23514", refused(row(1, 8, "'long_pauses', 140, 147, 3, 3")));
    }

    private String refused(String statement) {
        return assertThrows(SQLException.class, () -> sql(db, statement)).getSQLState();
    }

    private static String row(int athleteId, long activityId, String values) {
        return "INSERT INTO activity_hr_drift (athlete_id, activity_id, schema_version, sport, moving_s, reason,"
                + " hr_first, hr_second, output_first, output_second) VALUES (" + athleteId + ", " + activityId
                + ", 1, 'Run', 6000, " + values + ")";
    }

    private FluentConfiguration flyway() {
        return Flyway.configure().dataSource(db).locations("db/migration").outOfOrder(true);
    }

    private static PGSimpleDataSource open(String database) {
        PGSimpleDataSource ds = new PGSimpleDataSource();
        ds.setURL(config("quarkus.datasource.jdbc.url"));
        ds.setUser(config("quarkus.datasource.username"));
        ds.setPassword(config("quarkus.datasource.password"));
        if (database != null) ds.setDatabaseName(database);
        return ds;
    }

    private static String config(String key) {
        return ConfigProvider.getConfig().getValue(key, String.class);
    }

    private static void sql(PGSimpleDataSource db, String statements) throws SQLException {
        try (Connection c = db.getConnection(); Statement s = c.createStatement()) {
            s.execute(statements);
        }
    }

    private String text(String query) throws SQLException {
        try (Connection c = db.getConnection(); Statement s = c.createStatement(); ResultSet rs = s.executeQuery(query)) {
            rs.next();
            return rs.getString(1);
        }
    }
}
