package io.gamov.irontrainer.jobs;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.gamov.irontrainer.athlete.Athlete;
import io.gamov.irontrainer.auth.SessionCookie;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** GET /api/jobs/summary: newest terminal and newest active job per kind, athlete-scoped,
 * in one statement. Each test owns fresh athletes (signed session cookie), so jobs that
 * other test classes leave on the default athlete cannot leak in. */
@QuarkusTest
class JobSummaryTest {

    private static final String SECRET = "test-secret-key";
    private static final List<String> KINDS =
            List.of("sync", "dedup", "nutrition_regen", "generate_plan", "checkin");
    private static final TypeReference<LinkedHashMap<String, LinkedHashMap<String, Map<String, Object>>>> SUMMARY =
            new TypeReference<>() { };

    @Inject
    ObjectMapper mapper;

    @Inject
    JobRunner jobs;

    @Inject
    SessionFactory sessionFactory;

    private final List<Integer> athletes = new ArrayList<>();

    @AfterEach
    void deleteAthletes() {
        // job.athlete_id cascades on delete, so this removes the seeded jobs too.
        QuarkusTransaction.requiringNew().run(() -> Athlete.delete("id in ?1", athletes));
        athletes.clear();
    }

    @Test
    void responseIsByteIdenticalToTheLegacyTwoQuerySummary() throws Exception {
        int aid = newAthlete();
        seedProductionSizedHistory(aid);
        String expected = mapper.writeValueAsString(legacySummary(aid));

        String body = get(aid);

        assertEquals(expected, body);
    }

    @Test
    void summaryRunsOneStatementAndLoadsOnlyTheRowsItReturns() throws Exception {
        int aid = newAthlete();
        seedProductionSizedHistory(aid);

        Statistics stats = sessionFactory.getStatistics();
        boolean wasEnabled = stats.isStatisticsEnabled();
        stats.setStatisticsEnabled(true);
        stats.clear();
        String body;
        long statements;
        long rowsLoaded;
        try {
            body = get(aid);
            statements = stats.getPrepareStatementCount();
            rowsLoaded = stats.getEntityLoadCount();
        } finally {
            stats.setStatisticsEnabled(wasEnabled);
        }

        var summary = mapper.readValue(body, SUMMARY);
        assertEquals(1, statements);
        assertEquals(10, rowsLoaded);
        assertEquals(10, summary.get("latest").size() + summary.get("active").size());
    }

    @Test
    void returnsTheNewestTerminalAndNewestActiveJobOfEachKind() throws Exception {
        int aid = newAthlete();
        seed(aid, "sync", "succeeded");
        seed(aid, "sync", "failed");
        int newestSyncTerminal = seed(aid, "sync", "succeeded");
        seed(aid, "sync", "queued");
        int newestSyncActive = seed(aid, "sync", "running");
        seed(aid, "dedup", "succeeded");
        int newestDedupTerminal = seed(aid, "dedup", "failed");
        seed(aid, "checkin", "running");
        int newestCheckinActive = seed(aid, "checkin", "queued");

        var summary = mapper.readValue(get(aid), SUMMARY);

        assertEquals(Map.of("sync", newestSyncTerminal, "dedup", newestDedupTerminal), idsByKind(summary.get("latest")));
        assertEquals(Map.of("sync", newestSyncActive, "checkin", newestCheckinActive), idsByKind(summary.get("active")));
        assertEquals("failed", summary.get("latest").get("dedup").get("status"));
        assertEquals("running", summary.get("active").get("sync").get("status"));
    }

    @Test
    void neverReturnsAnotherAthletesJob() throws Exception {
        int mine = newAthlete();
        int theirs = newAthlete();
        int mySync = seed(mine, "sync", "succeeded");
        seed(theirs, "sync", "succeeded");
        seed(theirs, "sync", "running");
        seed(theirs, "import", "succeeded");
        seed(theirs, "dedup", "queued");

        var summary = mapper.readValue(get(mine), SUMMARY);

        assertEquals(Map.of("sync", mySync), idsByKind(summary.get("latest")));
        assertEquals(Map.of(), summary.get("active"));
        assertEquals(mine, summary.get("latest").get("sync").get("athlete_id"));
    }

    @Test
    void anAthleteWithoutJobsGetsEmptyMaps() throws Exception {
        int aid = newAthlete();

        assertEquals("{\"latest\":{},\"active\":{}}", get(aid));
    }

    @Test
    void kindsAreOrderedNewestJobFirst() throws Exception {
        int aid = newAthlete();
        seed(aid, "dedup", "succeeded");
        seed(aid, "checkin", "queued");
        seed(aid, "sync", "failed");
        seed(aid, "import", "succeeded");
        seed(aid, "dedup", "running");
        seed(aid, "sync", "succeeded");

        var summary = mapper.readValue(get(aid), SUMMARY);

        assertEquals(List.of("sync", "import", "dedup"), List.copyOf(summary.get("latest").keySet()));
        assertEquals(List.of("dedup", "checkin"), List.copyOf(summary.get("active").keySet()));
    }

    /** ADR 0029 puts no cap on "newest terminal job per kind"; the two-query version
     * dropped a kind once 200 newer terminal jobs of other kinds existed. */
    @Test
    void aKindLastRunMoreThan200TerminalJobsAgoIsStillListed() throws Exception {
        int aid = newAthlete();
        int oldImport = seed(aid, "import", "succeeded");
        int newestSync = 0;
        for (int i = 0; i < 201; i++) {
            newestSync = seed(aid, "sync", "succeeded");
        }

        var summary = mapper.readValue(get(aid), SUMMARY);

        assertFalse(legacySummary(aid).get("latest").containsKey("import"));
        assertEquals(List.of("sync", "import"), List.copyOf(summary.get("latest").keySet()));
        assertEquals(Map.of("sync", newestSync, "import", oldImport), idsByKind(summary.get("latest")));
    }

    /** 110 jobs (production holds 111): 104 terminal across five kinds with result
     * blobs of 200 to 2000 bytes, and 6 active spread over five kinds. */
    private void seedProductionSizedHistory(int aid) {
        QuarkusTransaction.requiringNew().run(() -> {
            for (int i = 0; i < 110; i++) {
                String kind = KINDS.get(i % KINDS.size());
                if (i == 61 || i == 62 || i == 63 || i >= 107) {
                    persist(aid, i == 108 ? "sync" : kind, i % 2 == 0 ? "queued" : "running", null, i);
                } else if (i % 7 == 0) {
                    persist(aid, kind, "failed", null, i);
                } else {
                    String blob = "{\"n\":" + i + ",\"pad\":\"" + "x".repeat(200 + (i * 37) % 1800) + "\"}";
                    persist(aid, kind, "succeeded", blob, i);
                }
            }
        });
    }

    /** The pre-change algorithm, kept as the oracle for the response contract. */
    private Map<String, Map<String, Object>> legacySummary(int aid) {
        return QuarkusTransaction.requiringNew().call(() -> {
            Map<String, Map<String, Object>> out = new LinkedHashMap<>();
            out.put("latest", legacyNewestByKind(Job.<Job>find(
                    "athleteId = ?1 and status in ?2 order by id desc", aid, List.of("succeeded", "failed"))
                    .page(0, 200).list()));
            out.put("active", legacyNewestByKind(Job.<Job>find(
                    "athleteId = ?1 and status in ?2 order by id desc", aid, List.of("queued", "running"))
                    .list()));
            return out;
        });
    }

    private Map<String, Object> legacyNewestByKind(List<Job> rows) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Job j : rows) {
            out.putIfAbsent(j.kind, jobs.jobDict(j));
        }
        return out;
    }

    private static Map<String, Object> idsByKind(Map<String, Map<String, Object>> section) {
        Map<String, Object> ids = new LinkedHashMap<>();
        section.forEach((kind, job) -> ids.put(kind, job.get("id")));
        return ids;
    }

    private String get(int aid) {
        String cookie = SessionCookie.sign(Map.of("athlete_id", aid), SECRET);
        return given().header("Cookie", "session=" + cookie)
                .when().get("/api/jobs/summary")
                .then().statusCode(200)
                .extract().asString();
    }

    private int newAthlete() {
        int id = QuarkusTransaction.requiringNew().call(() -> {
            Athlete a = new Athlete();
            a.name = "jobs-summary";
            a.persist();
            return a.id;
        });
        athletes.add(id);
        return id;
    }

    private int seed(int aid, String kind, String status) {
        return QuarkusTransaction.requiringNew().call(() -> persist(aid, kind, status, null, 0));
    }

    private static int persist(int aid, String kind, String status, String resultJson, int minute) {
        Job j = new Job();
        j.athleteId = aid;
        j.kind = kind;
        j.status = status;
        j.createdAt = String.format("2026-07-18T08:%02d:00+00:00", minute % 60);
        j.resultJson = resultJson;
        j.error = "failed".equals(status) ? "boom" : null;
        j.persist();
        return j.id;
    }
}
