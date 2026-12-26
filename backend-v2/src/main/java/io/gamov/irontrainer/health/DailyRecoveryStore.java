package io.gamov.irontrainer.health;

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
import javax.sql.DataSource;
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
    DataSource dataSource;

    /** Stores the days and returns how many were stored. When the bulk statement fails,
     * each day is retried alone, so one bad day costs only itself. */
    public int upsert(int athleteId, Map<String, Map<String, Object>> days) {
        if (days.isEmpty()) {
            return 0;
        }
        try {
            return write(athleteId, days);
        } catch (SQLException e) {
            LOG.warnf("Bulk recovery upsert of %d days failed, retrying one by one: %s", days.size(), e.toString());
        }
        int stored = 0;
        for (Map.Entry<String, Map<String, Object>> day : days.entrySet()) {
            try {
                stored += write(athleteId, Map.of(day.getKey(), day.getValue()));
            } catch (SQLException e) {
                LOG.warnf("Recovery upsert failed for %s: %s", day.getKey(), e.toString());
            }
        }
        return stored;
    }

    /** One auto-committed statement: a single round trip, all days or none. */
    private int write(int athleteId, Map<String, Map<String, Object>> days) throws SQLException {
        List<Map<String, Object>> rows = List.copyOf(days.values());
        try (Connection c = dataSource.getConnection(); PreparedStatement st = c.prepareStatement(UPSERT)) {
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
     * ORDER BY gives concurrent posts one lock order, so they cannot deadlock. */
    private static String upsertSql() {
        List<String> fields = Stream.concat(TEXT.stream(), NUMERIC.stream()).toList();
        String cols = String.join(", ", fields);
        String arrays = Stream.concat(TEXT.stream().map(c -> "?::text[]"), NUMERIC.stream().map(c -> "?::float8[]"))
                .collect(Collectors.joining(", "));
        String merge = fields.stream()
                .map(c -> c + " = COALESCE(EXCLUDED." + c + ", daily_recovery." + c + ")")
                .collect(Collectors.joining(", "));
        return "INSERT INTO daily_recovery (athlete_id, updated_at, date, " + cols + ")"
                + " SELECT ?, ?, d.* FROM unnest(?::text[], " + arrays + ") AS d(date, " + cols + ") ORDER BY d.date"
                + " ON CONFLICT (athlete_id, date) DO UPDATE SET updated_at = EXCLUDED.updated_at, " + merge;
    }
}
