package io.gamov.irontrainer.activity;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import io.gamov.irontrainer.athlete.Athlete;
import io.gamov.irontrainer.auth.BearerAuthFilter;
import io.gamov.irontrainer.auth.DeviceToken;
import io.gamov.irontrainer.plan.Plan;
import io.gamov.irontrainer.plan.PlannedWorkout;
import io.gamov.irontrainer.plan.Reconcile;
import io.gamov.irontrainer.strava.DedupService;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Two athletes hold activities with the same two ids. Everything that reads or
 * writes activities by id must stay with the athlete it runs for. */
@QuarkusTest
class SharedActivityIdTest {

    private static final long LOW = 930_000_001L;
    private static final long HIGH = 930_000_002L;
    private static final String DAY = "2024-01-02";

    private record Person(int id, String token, int planId, int workoutId) {}

    @Inject
    DedupService dedupService;

    private Person ann;
    private Person ben;

    /** One ride recorded twice. Ann's longer recording is LOW, Ben's is HIGH. */
    @BeforeEach
    void seed() {
        ann = person("ann", 3600, 3000, 50.0);
        ben = person("ben", 3000, 3600, 80.0);
    }

    @AfterEach
    void removeRows() {
        QuarkusTransaction.requiringNew().run(() -> {
            for (Person p : new Person[] {ann, ben}) Athlete.deleteById(p.id);
        });
    }

    @Test
    void feedShowsEachAthleteTheirOwnRawJson() {
        for (Map.Entry<String, Person> e : Map.of("ann", ann, "ben", ben).entrySet()) {
            given().header("Authorization", "Bearer " + e.getValue().token)
                    .when().get("/api/activities")
                    .then().statusCode(200)
                    .body("count", is(2))
                    .body("activities.id", contains((int) HIGH, (int) LOW))
                    .body("activities.raw_json", contains(raw(e.getKey(), HIGH), raw(e.getKey(), LOW)));
        }
    }

    @Test
    void dedupKeepsEachAthletesOwnPrimary() {
        String benBefore = rows(ben);
        dedup(ann);
        assertEquals(benBefore, rows(ben));
        String annAfter = rows(ann);
        dedup(ben);
        assertEquals(annAfter, rows(ann));

        assertEquals(LOW, find(ann, HIGH).primaryId);
        assertEquals(1, find(ann, HIGH).isDuplicate);
        assertEquals(HIGH, find(ben, LOW).primaryId);
        assertEquals(1, find(ben, LOW).isDuplicate);
    }

    @Test
    void deviceNamesAreStoredForOneAthlete() {
        dedupService.persistDeviceNames(ann.id, Map.of(LOW, "Garmin Edge 840"));

        assertEquals("Garmin Edge 840", find(ann, LOW).deviceName);
        assertNull(find(ann, HIGH).deviceName);
        assertNull(find(ben, LOW).deviceName);
    }

    @Test
    void matchingAndComplianceUseEachAthletesOwnActivity() {
        dedup(ann);
        dedup(ben);
        for (Person p : new Person[] {ann, ben}) {
            Map<String, Object> matched = QuarkusTransaction.requiringNew()
                    .call(() -> Reconcile.matchWorkouts(p.id, p.planId, LocalDate.parse("2024-01-10")));
            assertEquals(1, matched.get("completed"));
        }
        assertEquals(LOW, matchedId(ann));
        assertEquals(HIGH, matchedId(ben));

        // Both workouts now name the same id; the load must still come from the own row.
        QuarkusTransaction.requiringNew().run(() -> {
            Activity.update("isDuplicate = 0 where athleteId = ?1", ben.id);
            PlannedWorkout.update("matchedActivityId = ?1 where athleteId = ?2", LOW, ben.id);
        });
        compliance(ann, 50.0f, 1.0f);
        compliance(ben, 80.0f, 0.8f);
    }

    private static void compliance(Person p, float tss, float hours) {
        given().header("Authorization", "Bearer " + p.token)
                .when().get("/api/plan/compliance")
                .then().statusCode(200)
                .body("weeks[0].completed", is(1))
                .body("weeks[0].actual_tss", is(tss))
                .body("weeks[0].actual_hours", is(hours));
    }

    private static void dedup(Person p) {
        given().header("Authorization", "Bearer " + p.token)
                .when().post("/api/strava/dedup?fetch=false")
                .then().statusCode(200)
                .body("clusters", is(1))
                .body("duplicates", is(1));
    }

    private static Long matchedId(Person p) {
        return QuarkusTransaction.requiringNew()
                .call(() -> PlannedWorkout.<PlannedWorkout>findById(p.workoutId).matchedActivityId);
    }

    private static Activity find(Person p, long id) {
        return QuarkusTransaction.requiringNew().call(() -> Activity.findById(new Activity.PK(p.id, id)));
    }

    private static String rows(Person p) {
        return QuarkusTransaction.requiringNew().call(() -> (String) Activity.getEntityManager()
                .createNativeQuery("SELECT string_agg(CAST(a AS text), '|' ORDER BY a.id)"
                        + " FROM activities a WHERE a.athlete_id = ?1")
                .setParameter(1, p.id).getSingleResult());
    }

    private static String raw(String name, long id) {
        return "{\"of\":\"" + name + "\",\"id\":" + id + "}";
    }

    private static Person person(String name, int lowSeconds, int highSeconds, double tss) {
        String token = "tok-" + UUID.randomUUID();
        return QuarkusTransaction.requiringNew().call(() -> {
            Athlete a = new Athlete();
            a.persist();
            DeviceToken t = new DeviceToken();
            t.athleteId = a.id;
            t.name = "d";
            t.tokenHash = BearerAuthFilter.sha256(token);
            t.persist();
            ride(a.id, LOW, name, "T08:00:00", lowSeconds, tss);
            ride(a.id, HIGH, name, "T08:01:00", highSeconds, tss);
            Plan p = new Plan();
            p.athleteId = a.id;
            p.status = "active";
            p.createdAt = "2024-01-01T10:00:00+00:00";
            p.persist();
            PlannedWorkout w = new PlannedWorkout();
            w.athleteId = a.id;
            w.planId = p.id;
            w.date = DAY;
            w.sport = "Bike";
            w.status = "planned";
            w.plannedTss = 60.0;
            w.durationS = 3600;
            w.createdAt = "2024-01-01T10:00:00+00:00";
            w.persist();
            return new Person(a.id, token, p.id, w.id);
        });
    }

    private static void ride(int athleteId, long id, String name, String time, int seconds, double tss) {
        Activity a = new Activity();
        a.id = id;
        a.athleteId = athleteId;
        a.sport = "Bike";
        a.name = name;
        a.startDate = DAY + time;
        a.movingTime = seconds;
        a.tss = tss;
        a.persist();
        Activity.flush();
        Activity.getEntityManager()
                .createNativeQuery("UPDATE activities SET raw_json = ?1 WHERE athlete_id = ?2 AND id = ?3")
                .setParameter(1, raw(name, id)).setParameter(2, athleteId).setParameter(3, id).executeUpdate();
    }
}
