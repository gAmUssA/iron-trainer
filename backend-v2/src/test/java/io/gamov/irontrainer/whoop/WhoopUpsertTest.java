package io.gamov.irontrainer.whoop;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.gamov.irontrainer.DbWork;
import io.gamov.irontrainer.athlete.Athlete;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** WhoopSync.upsert against rows already stored by the API and by the export ZIP. */
@QuarkusTest
class WhoopUpsertTest {

    private static final LocalDate FIRST_DAY = LocalDate.parse("2021-01-01");
    /** Five years of days, the length of a full sync. */
    private static final int FIVE_YEARS = 1_826;
    /** One lookup and one batched write, with room to spare; a lookup per day needs
     * over FIVE_YEARS. */
    private static final long MAX_STATEMENTS = 10;

    private static final String OLD = "2026-01-01T09:00:00.000Z";
    private static final String NEW = "2026-01-02T09:00:00.000Z";
    private static final String MORNING = " 06:00:00";
    private static final String EVENING = " 21:00:00";

    @Inject
    WhoopSync sync;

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
                WhoopCycle.delete("athleteId", id);
                Athlete.deleteById(id);
            }
        });
    }

    @Test
    void statementCountStaysFlatForNewAndForStoredDays() {
        List<WhoopCycle> firstSync = new ArrayList<>();
        List<WhoopCycle> resync = new ArrayList<>();
        for (int i = 0; i < FIVE_YEARS; i++) {
            firstSync.add(api(day(i), MORNING, 1_000L + i, 50.0, OLD));
            resync.add(api(day(i), MORNING, 1_000L + i, 70.0, NEW));
        }

        DbWork inserting = DbWork.of(() ->
                assertArrayEquals(new int[] {FIVE_YEARS, 0}, upsert(aid, firstSync)));
        DbWork updating = DbWork.of(() ->
                assertArrayEquals(new int[] {FIVE_YEARS, 0}, upsert(aid, resync)));

        Map<String, WhoopCycle> stored = stored(aid);
        assertEquals(FIVE_YEARS, stored.size());
        assertTrue(stored.values().stream().allMatch(c -> c.recoveryScore == 70.0));
        assertTrue(inserting.statements() > 0, "statistics must be recording");
        assertTrue(inserting.statements() <= MAX_STATEMENTS, "inserting took " + inserting);
        assertTrue(updating.statements() <= MAX_STATEMENTS, "updating took " + updating);
    }

    /** Every stored state against every pair of incoming rows for its date. */
    @Test
    void storesTheSameRowsAsALookupPerIncomingRow() {
        int storedKinds = storedVariants(day(0)).size();
        int incomingKinds = incomingVariants(day(0)).size();
        List<WhoopCycle> seedA = new ArrayList<>();
        List<WhoopCycle> seedB = new ArrayList<>();
        List<WhoopCycle> firstA = new ArrayList<>();
        List<WhoopCycle> firstB = new ArrayList<>();
        List<WhoopCycle> secondA = new ArrayList<>();
        List<WhoopCycle> secondB = new ArrayList<>();
        int d = 0;
        for (int s = 0; s < storedKinds; s++) {
            for (int i = 0; i < incomingKinds; i++) {
                for (int j = 0; j < incomingKinds; j++, d++) {
                    addIfPresent(seedA, storedVariants(day(d)).get(s));
                    addIfPresent(seedB, storedVariants(day(d)).get(s));
                    firstA.add(incomingVariants(day(d)).get(i));
                    firstB.add(incomingVariants(day(d)).get(i));
                    secondA.add(incomingVariants(day(d)).get(j));
                    secondB.add(incomingVariants(day(d)).get(j));
                }
            }
        }
        store(aid, seedA);
        store(otherAid, seedB);
        firstA.addAll(secondA);
        firstB.addAll(secondB);

        int[] expectedCounts = QuarkusTransaction.requiringNew().call(() ->
                upsertWithALookupPerRow(otherAid, firstB));
        int[] counts = upsert(aid, firstA);

        assertArrayEquals(expectedCounts, counts);
        assertTrue(counts[0] > 0 && counts[1] > 0, "the cases must both write and skip");
        assertEquals(describe(stored(otherAid)), describe(stored(aid)));
        assertEquals(d, stored(aid).size());
    }

    @Test
    void eachPrecedenceRuleHoldsWhenOneSyncTouchesThemAll() {
        store(aid, List.of(
                zip(day(0), MORNING, 40.0),
                zip(day(1), MORNING, 41.0),
                api(day(2), MORNING, 12L, 42.0, NEW),
                api(day(3), EVENING, 13L, 43.0, NEW)));
        WhoopCycle unscored = api(day(0), MORNING, 10L, null, NEW);
        unscored.dayStrain = 9.5;

        int[] counts = upsert(aid, List.of(
                unscored,
                api(day(1), EVENING, 11L, 91.0, NEW),
                api(day(2), MORNING, 12L, 92.0, OLD),
                api(day(3), MORNING, 99L, 93.0, OLD),
                api(day(4), MORNING, 14L, 94.0, OLD)));

        assertArrayEquals(new int[] {3, 2}, counts);
        Map<String, WhoopCycle> rows = stored(aid);
        assertEquals(40.0, rows.get(day(0)).recoveryScore, "an unscored cycle blanks nothing");
        assertEquals(9.5, rows.get(day(0)).dayStrain);
        assertEquals("api", rows.get(day(0)).source);
        assertEquals(41.0, rows.get(day(1)).recoveryScore, "a later cycle loses to the ZIP's");
        assertEquals("zip", rows.get(day(1)).source);
        assertEquals(42.0, rows.get(day(2)).recoveryScore, "older API data is stale");
        assertEquals(93.0, rows.get(day(3)).recoveryScore, "the morning cycle repairs the day");
        assertEquals(94.0, rows.get(day(4)).recoveryScore);
    }

    @Test
    void aSecondRowForANewDateIsJudgedAgainstTheFirst() {
        int[] counts = upsert(aid, List.of(
                api(day(0), EVENING, 2L, 20.0, NEW),
                api(day(0), MORNING, 1L, 80.0, OLD),
                api(day(1), MORNING, 3L, 81.0, OLD),
                api(day(1), EVENING, 4L, 21.0, NEW)));

        assertArrayEquals(new int[] {3, 1}, counts);
        assertEquals(80.0, stored(aid).get(day(0)).recoveryScore);
        assertEquals(81.0, stored(aid).get(day(1)).recoveryScore);
    }

    @Test
    void unorderedDatesAndAnotherAthletesRowsAreHandled() {
        store(aid, List.of(zip(day(0), MORNING, 40.0), zip(day(9), MORNING, 49.0)));
        store(otherAid, List.of(zip(day(5), MORNING, 45.0)));

        assertArrayEquals(new int[] {3, 0}, upsert(aid, List.of(
                api(day(5), MORNING, 5L, 95.0, NEW),
                api(day(9), MORNING, 9L, 99.0, NEW),
                api(day(0), MORNING, 1L, 90.0, NEW))));
        assertArrayEquals(new int[] {0, 0}, upsert(aid, List.of()));

        assertEquals(3, stored(aid).size());
        assertEquals(90.0, stored(aid).get(day(0)).recoveryScore);
        assertEquals(99.0, stored(aid).get(day(9)).recoveryScore);
        assertEquals(45.0, stored(otherAid).get(day(5)).recoveryScore);
    }

    @Test
    void aRowTheDatabaseRejectsLeavesEveryDayAsItWasAndARetrySucceeds() {
        store(aid, List.of(zip(day(0), MORNING, 40.0)));
        List<WhoopCycle> withBadRow = new ArrayList<>();
        List<WhoopCycle> retry = new ArrayList<>();
        for (int i = 0; i < 300; i++) {
            withBadRow.add(api(day(i), MORNING, 1_000L + i, 90.0, NEW));
            retry.add(api(day(i), MORNING, 1_000L + i, 90.0, NEW));
        }
        withBadRow.get(299).cycleEnd = "\u0000";   // PostgreSQL text cannot hold NUL

        assertThrows(RuntimeException.class, () -> upsert(aid, withBadRow));

        assertEquals(1, stored(aid).size());
        assertEquals(40.0, stored(aid).get(day(0)).recoveryScore);
        assertEquals("zip", stored(aid).get(day(0)).source);
        assertNull(stored(aid).get(day(0)).whoopCycleId);

        assertArrayEquals(new int[] {300, 0}, upsert(aid, retry));
        assertEquals(300, stored(aid).size());
        assertEquals(90.0, stored(aid).get(day(0)).recoveryScore);
    }

    /** The reference: the precedence rules with one lookup per incoming row. */
    private int[] upsertWithALookupPerRow(int athlete, List<WhoopCycle> rows) {
        int written = 0;
        int skipped = 0;
        for (WhoopCycle in : rows) {
            WhoopCycle held = WhoopCycle.findById(new WhoopCycle.PK(athlete, in.date));
            if (held == null) {
                in.athleteId = athlete;
                in.persist();
            } else if (!WhoopCycle.sameCycleAs(held, in)) {
                if (!WhoopCycle.preferredOver(in, held)) {
                    skipped++;
                    continue;
                }
                sync.upsertReplaceForTest(held, in);
            } else if ("api".equals(held.source) && held.apiUpdatedAt != null
                    && in.apiUpdatedAt != null && in.apiUpdatedAt.compareTo(held.apiUpdatedAt) < 0) {
                skipped++;
                continue;
            } else {
                sync.upsertMergeForTest(held, in);
            }
            written++;
        }
        return new int[] {written, skipped};
    }

    private static List<WhoopCycle> storedVariants(String date) {
        List<WhoopCycle> out = new ArrayList<>();
        out.add(null);
        out.add(zip(date, MORNING, 40.0));
        out.add(zip(date, EVENING, 41.0));
        out.add(zip(date, MORNING, null));
        out.add(zip(date, null, 42.0));
        out.add(api(date, MORNING, 1L, 43.0, OLD));
        out.add(api(date, MORNING, 1L, 44.0, NEW));
        out.add(api(date, MORNING, 1L, null, NEW));
        out.add(api(date, EVENING, 2L, 45.0, NEW));
        out.add(api(date, MORNING, 1L, 46.0, null));
        return out;
    }

    private static List<WhoopCycle> incomingVariants(String date) {
        List<WhoopCycle> out = new ArrayList<>();
        out.add(api(date, MORNING, 1L, 60.0, OLD));
        out.add(api(date, MORNING, 1L, 61.0, NEW));
        out.add(api(date, MORNING, 1L, null, NEW));
        out.add(api(date, EVENING, 2L, 62.0, NEW));
        out.add(api(date, EVENING, 2L, null, OLD));
        out.add(api(date, MORNING, null, 63.0, null));
        out.add(api(date, null, 3L, 64.0, NEW));
        return out;
    }

    private static WhoopCycle api(String date, String start, Long id, Double recovery, String seen) {
        WhoopCycle c = new WhoopCycle();
        c.date = date;
        c.cycleStart = start == null ? null : date + start;
        c.whoopCycleId = id;
        c.recoveryScore = recovery;
        c.apiUpdatedAt = seen;
        c.source = "api";
        return c;
    }

    /** The SpO2 is a value the API rows lack, so a merge and a replace differ. */
    private static WhoopCycle zip(String date, String start, Double recovery) {
        WhoopCycle c = api(date, start, null, recovery, null);
        c.spo2Pct = 96.0;
        c.source = "zip";
        return c;
    }

    private static String day(int offset) {
        return FIRST_DAY.plusDays(offset).toString();
    }

    private static void addIfPresent(List<WhoopCycle> to, WhoopCycle row) {
        if (row != null) {
            to.add(row);
        }
    }

    private static List<String> describe(Map<String, WhoopCycle> rows) {
        return rows.values().stream().map(c -> c.toRow() + " start=" + c.cycleStart
                + " end=" + c.cycleEnd + " source=" + c.source + " id=" + c.whoopCycleId
                + " seen=" + c.apiUpdatedAt).toList();
    }

    private int[] upsert(int athlete, List<WhoopCycle> rows) {
        return QuarkusTransaction.requiringNew().call(() -> sync.upsert(athlete, rows));
    }

    private static Map<String, WhoopCycle> stored(int athlete) {
        Map<String, WhoopCycle> byDate = new TreeMap<>();
        QuarkusTransaction.requiringNew().run(() -> WhoopCycle
                .<WhoopCycle>list("athleteId", athlete).forEach(c -> byDate.put(c.date, c)));
        return byDate;
    }

    private static void store(int athlete, List<WhoopCycle> rows) {
        QuarkusTransaction.requiringNew().run(() -> {
            for (WhoopCycle c : rows) {
                c.athleteId = athlete;
                c.persist();
            }
        });
    }

    private static int newAthlete() {
        return QuarkusTransaction.requiringNew().call(() -> {
            Athlete a = new Athlete();
            a.persist();
            return a.id;
        });
    }
}
