package io.gamov.irontrainer.plan;

import jakarta.persistence.EntityManager;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Types;
import java.util.List;
import org.hibernate.Session;

/** Writes planned workouts as JDBC batches. Hibernate cannot batch inserts of an
 * entity with a database-generated id: it sends one round trip per row. */
final class PlannedWorkoutBatch {

    private static final String LOCK_PLAN = "SELECT 1 FROM plan WHERE id = ? FOR UPDATE";

    private static final String DELETE =
            "DELETE FROM planned_workouts WHERE plan_id = ? AND date >= ? AND date <= ?"
            // The athlete chose the day of a fitness test, so a new week keeps it.
            + " AND intensity IS DISTINCT FROM '" + PlannedWorkout.TEST_INTENSITY + "'";

    // Every PlannedWorkout column except id; PlannedWorkoutBatchTest fails when one is missing.
    private static final String INSERT = "INSERT INTO planned_workouts"
            + " (athlete_id, plan_id, date, sport, title, description, intensity, structure_json,"
            + " duration_s, distance_m, fit_path, zwo_path, status, matched_activity_id, planned_tss, created_at)"
            + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

    /** Inclusive ISO dates. */
    record DateRange(String from, String to) {

        boolean contains(String date) {
            return date != null && date.compareTo(from) >= 0 && date.compareTo(to) <= 0;
        }
    }

    private PlannedWorkoutBatch() {}

    /** Delete the plan's workouts in the ranges, except fitness tests, then insert the rows in list order, so
     * ids follow that order. Runs in the caller's transaction and fails without one.
     * The rows stay unmanaged and their ids stay null. */
    static void replace(int planId, List<DateRange> ranges, List<PlannedWorkout> rows) {
        EntityManager em = PlannedWorkout.getEntityManager();
        // Hibernate does not see this SQL: send its pending changes first.
        em.flush();
        em.unwrap(Session.class).doWork(connection -> {
            delete(connection, planId, ranges);
            insert(connection, rows);
        });
    }

    private static void delete(Connection connection, int planId, List<DateRange> ranges) throws SQLException {
        if (ranges.isEmpty()) {
            return;
        }
        // A delete cannot see rows another writer adds after it starts, so both would keep theirs.
        try (PreparedStatement st = connection.prepareStatement(LOCK_PLAN)) {
            st.setInt(1, planId);
            st.execute();
        }
        try (PreparedStatement st = connection.prepareStatement(DELETE)) {
            for (DateRange r : ranges) {
                st.setInt(1, planId);
                st.setString(2, r.from());
                st.setString(3, r.to());
                st.addBatch();
            }
            st.executeBatch();
        }
    }

    private static void insert(Connection connection, List<PlannedWorkout> rows) throws SQLException {
        if (rows.isEmpty()) {
            return;
        }
        try (PreparedStatement st = connection.prepareStatement(INSERT)) {
            for (PlannedWorkout w : rows) {
                st.setObject(1, w.athleteId, Types.INTEGER);
                st.setObject(2, w.planId, Types.INTEGER);
                st.setString(3, w.date);
                st.setString(4, w.sport);
                st.setString(5, w.title);
                st.setString(6, w.description);
                st.setString(7, w.intensity);
                st.setString(8, w.structureJson);
                st.setObject(9, w.durationS, Types.INTEGER);
                st.setObject(10, w.distanceM, Types.DOUBLE);
                st.setString(11, w.fitPath);
                st.setString(12, w.zwoPath);
                st.setString(13, w.status);
                st.setObject(14, w.matchedActivityId, Types.BIGINT);
                st.setObject(15, w.plannedTss, Types.DOUBLE);
                st.setString(16, w.createdAt);
                st.addBatch();
            }
            st.executeBatch();
        }
    }
}
