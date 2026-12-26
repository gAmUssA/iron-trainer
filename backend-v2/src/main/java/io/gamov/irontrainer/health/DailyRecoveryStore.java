package io.gamov.irontrainer.health;

import io.agroal.api.AgroalDataSource;
import io.gamov.irontrainer.util.PyJson;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jboss.logging.Logger;

/** Writes parsed recovery days. Last write wins per field and a missing field never
 * erases a stored one. */
@ApplicationScoped
public class DailyRecoveryStore {

    private static final Logger LOG = Logger.getLogger(DailyRecoveryStore.class);

    private static final List<String> TEXT = List.of("sleep_start", "sleep_end", "source");
    private static final List<String> NUMERIC = List.of("sleep_h", "deep_h", "rem_h", "awake_h", "hrv_ms",
            "rhr_bpm", "weight_kg", "body_fat_pct", "bmi", "vo2max", "respiratory_rate", "wrist_temp_c",
            "hr_recovery_bpm", "spo2_pct", "active_energy_kcal", "exercise_min", "step_count", "cycling_ftp_w");
    private static final String UPSERT = upsertSql();

    @Inject
    AgroalDataSource dataSource;

    /** Stores the days and returns how many were stored. When the database rejects the bulk
     * statement, each day is written alone, so one bad day costs only itself. When the
     * database cannot be reached, the remaining days are given up at once. */
    public int upsert(int athleteId, Map<String, Map<String, Object>> days) {
        if (days.isEmpty()) {
            return 0;
        }
        try {
            return writeReconnecting(athleteId, days);
        } catch (SQLException e) {
            if (isConnectionFailure(e)) {
                LOG.warnf("Recovery upsert of %d days failed, database unreachable: %s", days.size(), e.toString());
                return 0;
            }
            LOG.warnf("Bulk recovery upsert of %d days failed, retrying one by one: %s", days.size(), e.toString());
        }
        int stored = 0;
        for (Map.Entry<String, Map<String, Object>> day : days.entrySet()) {
            try {
                stored += writeReconnecting(athleteId, Map.of(day.getKey(), day.getValue()));
            } catch (SQLException e) {
                LOG.warnf("Recovery upsert failed for %s: %s", day.getKey(), e.toString());
                if (isConnectionFailure(e)) {
                    LOG.warnf("Database unreachable, stopping after %d of %d days", stored, days.size());
                    break;
                }
            }
        }
        return stored;
    }

    /** Repeats the write when its connection was lost. A restarted database or pooler leaves
     * dead connections in the pool, and each failure removes one, so the pool size bounds the
     * attempts. Failing to get a connection at all ends them. The upsert is safe to repeat. */
    private int writeReconnecting(int athleteId, Map<String, Map<String, Object>> days) throws SQLException {
        int retries = dataSource.getConfiguration().connectionPoolConfiguration().maxSize();
        while (true) {
            try (Connection c = dataSource.getConnection()) {
                try {
                    return write(c, athleteId, days);
                } catch (SQLException e) {
                    if (!isConnectionFailure(e) || retries-- == 0) {
                        throw e;
                    }
                    LOG.warnf("Lost the database connection, retrying: %s", e.toString());
                }
            }
        }
    }

    /** No SQLState means the pool gave no connection in time. 08 is a connection error, 53300
     * too many connections, 57P01 to 57P03 a server that is stopping or starting. */
    static boolean isConnectionFailure(SQLException e) {
        String state = e.getSQLState();
        return state == null || state.startsWith("08") || state.equals("53300") || state.startsWith("57P0");
    }

    /** One auto-committed statement: a single round trip, all days or none. */
    private static int write(Connection c, int athleteId, Map<String, Map<String, Object>> days)
            throws SQLException {
        List<Map<String, Object>> rows = List.copyOf(days.values());
        try (PreparedStatement st = c.prepareStatement(UPSERT)) {
            st.setInt(1, athleteId);
            st.setString(2, PyJson.utcNowIso());
            int p = 3;
            // Map.values() and Map.keySet() iterate in the same order, which keeps the arrays aligned.
            st.setArray(p++, c.createArrayOf("text", days.keySet().toArray(new String[0])));
            for (String col : TEXT) {
                st.setArray(p++, c.createArrayOf("text",
                        rows.stream().map(r -> (String) r.get(col)).toArray(String[]::new)));
            }
            for (String col : NUMERIC) {
                st.setArray(p++, c.createArrayOf("float8",
                        rows.stream().map(r -> (Double) r.get(col)).toArray(Double[]::new)));
            }
            return st.executeUpdate();
        }
    }

    /** One array parameter per column keeps the SQL text the same for any number of days.
     * ORDER BY gives concurrent posts one lock order, so they cannot deadlock. The join
     * reuses a stored day's id: without it every repeated day would use up a sequence value. */
    private static String upsertSql() {
        List<String> fields = Stream.concat(TEXT.stream(), NUMERIC.stream()).toList();
        String cols = String.join(", ", fields);
        String values = fields.stream().map(c -> "d." + c).collect(Collectors.joining(", "));
        String arrays = Stream.concat(TEXT.stream().map(c -> "?::text[]"), NUMERIC.stream().map(c -> "?::float8[]"))
                .collect(Collectors.joining(", "));
        String merge = fields.stream()
                .map(c -> c + " = COALESCE(EXCLUDED." + c + ", daily_recovery." + c + ")")
                .collect(Collectors.joining(", "));
        return "WITH p AS (SELECT ?::int AS athlete_id, ?::text AS updated_at)"
                + " INSERT INTO daily_recovery (id, athlete_id, updated_at, date, " + cols + ")"
                + " SELECT COALESCE(r.id, nextval('daily_recovery_id_seq')), p.athlete_id, p.updated_at, d.date, "
                + values
                + " FROM p CROSS JOIN unnest(?::text[], " + arrays + ") AS d(date, " + cols + ")"
                + " LEFT JOIN daily_recovery r ON r.athlete_id = p.athlete_id AND r.date = d.date"
                + " ORDER BY d.date"
                + " ON CONFLICT (athlete_id, date) DO UPDATE SET updated_at = EXCLUDED.updated_at, " + merge;
    }
}
