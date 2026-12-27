package io.gamov.irontrainer.strava;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.gamov.irontrainer.activity.Activity;
import io.gamov.irontrainer.athlete.Athlete;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManagerFactory;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** StravaSync.upsert on its own: the later sync steps rewrite the duplicate
 * flags and prune by date, which would hide what the upsert itself keeps. */
@QuarkusTest
class StravaUpsertTest {

    private static final long FIRST_ID = 910_000_000L;
    private static final String FIRST_SEEN = "2020-01-01T00:00:00+00:00";
    /** Three lookup batches, the last one partly filled. */
    private static final int MANY = 1_200;
    /** Room for batched lookups and writes; one statement per activity needs over MANY. */
    private static final long MAX_STATEMENTS = 40;

    @Inject
    StravaSync sync;

    @Inject
    EntityManagerFactory emf;

    private int aid;
    private int otherAid;

    @BeforeEach
    void createAthletes() {
        aid = newAthlete();
        otherAid = newAthlete();
    }

    @AfterEach
    void removeRows() {
        QuarkusTransaction.requiringNew().run(() -> {
            for (int id : new int[] {aid, otherAid}) {
                Activity.delete("athleteId", id);
                Athlete.deleteById(id);
            }
        });
    }

    @Test
    void statementCountStaysFlatForNewAndForStoredActivities() {
        List<Map<String, Object>> raw = new ArrayList<>();
        for (int i = 0; i < MANY; i++) raw.add(run(FIRST_ID + i, "First " + i));
        long inserting = statementsFor(raw);

        for (int i = 0; i < MANY; i++) raw.set(i, run(FIRST_ID + i, "Second " + i));
        long updating = statementsFor(raw);

        assertEquals(MANY, count());
        for (int i : new int[] {0, 499, 500, 999, 1_000, MANY - 1}) {
            assertEquals("Second " + i, find(FIRST_ID + i).name, "activity " + i);
        }
        assertTrue(inserting <= MAX_STATEMENTS, "inserting took " + inserting + " statements");
        assertTrue(updating <= MAX_STATEMENTS, "updating took " + updating + " statements");
    }

    @Test
    void updatesStoredRowsInsertsNewOnesAndLetsTheLastRepeatWin() {
        store(FIRST_ID, aid);

        int upserted = upsert(List.of(
                run(FIRST_ID, "stored, first copy"),
                run(FIRST_ID + 1, "new, first copy"),
                run(FIRST_ID + 2, "new"),
                run(FIRST_ID, "stored, last copy"),
                run(FIRST_ID + 1, "new, last copy")));

        assertEquals(3, upserted);
        assertEquals(3, count());

        Activity stored = find(FIRST_ID);
        assertEquals("stored, last copy", stored.name);
        assertEquals("Run", stored.sport);
        assertEquals("Garmin Edge 840", stored.deviceName);
        assertEquals(1, stored.isDuplicate);
        assertEquals(77L, stored.primaryId);
        assertEquals(FIRST_SEEN, stored.createdAt);

        Activity added = find(FIRST_ID + 1);
        assertEquals("new, last copy", added.name);
        assertEquals(aid, added.athleteId);
        assertNull(added.deviceName);
        assertNotNull(added.createdAt);
        assertEquals("new", find(FIRST_ID + 2).name);
    }

    @Test
    void updatesOnlyTheAthletesOwnRowsAndStoresTheRest() {
        store(FIRST_ID, otherAid);
        String before = rowText(FIRST_ID);

        int upserted = upsert(List.of(run(FIRST_ID, "shared id"), run(FIRST_ID + 1, "mine")));

        assertEquals(2, upserted);
        assertEquals(before, rowText(FIRST_ID));
        assertEquals(1, count());
        assertEquals(aid, find(FIRST_ID + 1).athleteId);
        assertEquals("mine", find(FIRST_ID + 1).name);
    }

    @Test
    void mixedBatchesKeepTheScopeOnBothSidesOfALookupBoundary() {
        int[] others = {0, 499, 500, 999, 1_000, MANY - 1};
        int[] stored = {1, 498, 501, 1_001};
        for (int i : others) store(FIRST_ID + i, otherAid);
        for (int i : stored) store(FIRST_ID + i, aid);
        Map<Integer, String> before = new HashMap<>();
        for (int i : others) before.put(i, rowText(FIRST_ID + i));
        List<Map<String, Object>> raw = new ArrayList<>();
        for (int i = 0; i < MANY; i++) raw.add(run(FIRST_ID + i, "Mixed " + i));

        long statements = statementsFor(raw);

        for (int i : others) assertEquals(before.get(i), rowText(FIRST_ID + i), "activity " + i);
        for (int i : stored) assertEquals("Mixed " + i, find(FIRST_ID + i).name, "activity " + i);
        for (int i : new int[] {2, 497, 502, 998, 1_002, MANY - 2}) {
            assertEquals("Mixed " + i, find(FIRST_ID + i).name, "activity " + i);
        }
        assertEquals(MANY - others.length, count());
        assertTrue(statements <= MAX_STATEMENTS, "took " + statements + " statements");
    }

    @Test
    void skippedRowsAreLoggedOnceAsACount() {
        store(FIRST_ID, otherAid);
        store(FIRST_ID + 1, otherAid);
        List<String> warnings = new ArrayList<>();
        Handler handler = new Handler() {
            @Override
            public void publish(LogRecord record) {
                if (record.getLevel().intValue() >= Level.WARNING.intValue()) {
                    warnings.add(new SimpleFormatter().formatMessage(record));
                }
            }

            @Override
            public void flush() {}

            @Override
            public void close() {}
        };
        Logger logger = Logger.getLogger(StravaSync.class.getName());
        logger.addHandler(handler);
        try {
            upsert(List.of(run(FIRST_ID + 2, "mine")));
            assertEquals(List.of(), warnings);
            upsert(List.of(run(FIRST_ID, "a"), run(FIRST_ID + 1, "b"), run(FIRST_ID + 2, "mine")));
        } finally {
            logger.removeHandler(handler);
        }
        assertEquals(List.of("Activity upsert: 2 skipped, not in this athlete's scope."), warnings);
    }

    @Test
    void emptyInputAndRowsWithoutAUsableIdStoreNothing() {
        Map<String, Object> noId = run(FIRST_ID, "no id");
        noId.remove("id");

        assertEquals(0, upsert(List.of()));
        assertEquals(0, upsert(List.of(noId, run(0L, "zero id"))));
        assertEquals(0, count());
    }

    private long statementsFor(List<Map<String, Object>> raw) {
        Statistics stats = emf.unwrap(SessionFactory.class).getStatistics();
        boolean before = stats.isStatisticsEnabled();
        stats.setStatisticsEnabled(true);
        try {
            stats.clear();
            assertEquals(raw.size(), upsert(raw));
            long statements = stats.getPrepareStatementCount();
            assertTrue(statements > 0, "statistics must be recording");
            return statements;
        } finally {
            stats.setStatisticsEnabled(before);
        }
    }

    private int upsert(List<Map<String, Object>> raw) {
        return QuarkusTransaction.requiringNew().call(() -> sync.upsert(aid, raw));
    }

    private long count() {
        return QuarkusTransaction.requiringNew().call(() -> Activity.count("athleteId", aid));
    }

    private static Activity find(long id) {
        return QuarkusTransaction.requiringNew().call(() -> Activity.findById(id));
    }

    /** Every column of the stored row, including those the entity does not map. */
    private static String rowText(long id) {
        return QuarkusTransaction.requiringNew().call(() -> (String) Activity.getEntityManager()
                .createNativeQuery("SELECT CAST(a AS text) FROM activities a WHERE a.id = ?1")
                .setParameter(1, id).getSingleResult());
    }

    private static int newAthlete() {
        return QuarkusTransaction.requiringNew().call(() -> {
            Athlete a = new Athlete();
            a.thresholdPaceRun = 300.0;
            a.persist();
            return a.id;
        });
    }

    private static void store(long id, int owner) {
        QuarkusTransaction.requiringNew().run(() -> {
            Activity a = new Activity();
            a.id = id;
            a.athleteId = owner;
            a.sport = "Bike";
            a.name = "before";
            a.startDate = "2020-01-01T08:00:00";
            a.deviceName = "Garmin Edge 840";
            a.isDuplicate = 1;
            a.primaryId = 77L;
            a.createdAt = FIRST_SEEN;
            a.persist();
        });
    }

    private static Map<String, Object> run(long id, String name) {
        Map<String, Object> raw = new HashMap<>();
        raw.put("id", id);
        raw.put("type", "Run");
        raw.put("name", name);
        raw.put("start_date_local", "2020-02-01T08:00:00");
        raw.put("moving_time", 1800);
        raw.put("distance", 6000);
        return raw;
    }
}
