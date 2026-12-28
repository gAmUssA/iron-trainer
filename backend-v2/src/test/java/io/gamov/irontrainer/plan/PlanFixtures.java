package io.gamov.irontrainer.plan;

import io.gamov.irontrainer.athlete.Athlete;
import io.quarkus.narayana.jta.QuarkusTransaction;

/** An athlete with one active plan, for tests that write planned workouts. */
final class PlanFixtures {

    private PlanFixtures() {}

    /** @return the id of the new plan. */
    static int athleteWithPlan(int athleteId, String weeksJson) {
        remove(athleteId);
        return QuarkusTransaction.requiringNew().call(() -> {
            Athlete.getEntityManager().createNativeQuery("INSERT INTO athlete (id, ftp) VALUES (?1, 200)")
                    .setParameter(1, athleteId).executeUpdate();
            Plan plan = new Plan();
            plan.athleteId = athleteId;
            plan.status = "active";
            plan.raceName = "T";
            plan.raceDate = "2027-06-06";
            plan.weeksJson = weeksJson;
            plan.persist();
            return plan.id;
        });
    }

    static void remove(int athleteId) {
        QuarkusTransaction.requiringNew().run(() -> {
            PlannedWorkout.delete("athleteId", athleteId);
            Plan.delete("athleteId", athleteId);
            Athlete.deleteById(athleteId);
        });
    }
}
