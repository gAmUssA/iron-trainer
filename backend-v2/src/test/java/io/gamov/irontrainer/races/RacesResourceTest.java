package io.gamov.irontrainer.races;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;

import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import java.time.LocalDate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

@QuarkusTest
class RacesResourceTest {

    private static final String PAST = "test-past-race";
    private static final String TODAY = "test-today-race";
    private static final String FUTURE = "test-future-race";

    @BeforeEach
    void seed() {
        LocalDate today = LocalDate.now();
        QuarkusTransaction.requiringNew().run(() -> {
            race(PAST, today.minusDays(1));
            race(TODAY, today);
            race(FUTURE, today.plusDays(30));
        });
    }

    @AfterEach
    void cleanUp() {
        QuarkusTransaction.requiringNew().run(() -> Race.delete("slug like 'test-%'"));
    }

    @Test
    void migrationSeedsOhrid() {
        String race = "races.find { it.slug == 'im703-ohrid' }";
        given().queryParam("include_past", true).when().get("/api/races")
                .then().statusCode(200)
                .body(race + ".date", equalTo("2027-06-20"))
                .body(race + ".distance", equalTo("70.3"))
                .body(race + ".country", equalTo("North Macedonia"))
                .body(race + ".cutoff_finish_s", equalTo(30600));
    }

    @Test
    void defaultListOffersTodayAndLaterOnly() {
        given().when().get("/api/races")
                .then().statusCode(200)
                .body("races.slug", hasItem(TODAY))
                .body("races.slug", hasItem(FUTURE))
                .body("races.slug", not(hasItem(PAST)));
    }

    @Test
    void includePastReturnsEverything() {
        given().queryParam("include_past", true).queryParam("q", "test race")
                .when().get("/api/races")
                .then().statusCode(200)
                .body("races.slug", contains(PAST, TODAY, FUTURE));
    }

    @Test
    void explicitMonthReachesPastRaces() {
        String month = LocalDate.now().minusDays(1).toString().substring(0, 7);
        given().queryParam("month", month).when().get("/api/races")
                .then().statusCode(200)
                .body("races.slug", hasItem(PAST));
    }

    private static void race(String slug, LocalDate date) {
        Race r = new Race();
        r.slug = slug;
        r.name = "Test Race";
        r.date = date.toString();
        r.distance = "70.3";
        r.persist();
    }

    @Test
    void customRaceNeedsARealDate() {
        for (String bad : new String[] {"2027-02-30", "20/06/2027", "soon"}) {
            given().contentType("application/json").body("{\"name\":\"X\",\"date\":\"" + bad + "\"}")
                    .when().put("/api/athlete/race").then().statusCode(400);
        }
    }
}
