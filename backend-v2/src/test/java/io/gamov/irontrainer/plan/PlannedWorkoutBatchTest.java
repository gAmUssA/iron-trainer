package io.gamov.irontrainer.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.gamov.irontrainer.athlete.Athlete;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.persistence.TransactionRequiredException;
import jakarta.persistence.metamodel.SingularAttribute;
import java.lang.reflect.Field;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The hand-written INSERT must store what Hibernate would store for the entity. */
@QuarkusTest
class PlannedWorkoutBatchTest {

    static final int AID = 7301;

    int planId;

    @BeforeEach
    void seed() {
        planId = PlanFixtures.athleteWithPlan(AID, "[]");
    }

    @AfterEach
    void clean() {
        PlanFixtures.remove(AID);
    }

    /** Fails when PlannedWorkout gets a column that the INSERT leaves out. */
    @Test
    void writesEveryEntityColumn() throws ReflectiveOperationException {
        PlannedWorkout row = new PlannedWorkout();
        Map<String, Object> expected = new LinkedHashMap<>();
        int n = 1;
        for (SingularAttribute<? super PlannedWorkout, ?> attribute : attributes()) {
            Object value = sample(attribute, n++);
            field(attribute.getName()).set(row, value);
            expected.put(attribute.getName(), value);
        }

        assertEquals(expected, storeAndRead(row));
    }

    @Test
    void writesMissingValuesAsNull() throws ReflectiveOperationException {
        PlannedWorkout row = new PlannedWorkout();
        row.athleteId = AID;
        row.planId = planId;
        row.date = "2026-01-05";
        row.sport = "Run";

        Map<String, Object> stored = storeAndRead(row);

        for (String required : List.of("athleteId", "planId", "date", "sport")) {
            stored.remove(required);
        }
        stored.forEach((name, value) -> assertNull(value, name));
    }

    @Test
    void refusesToRunOutsideATransaction() {
        assertThrows(TransactionRequiredException.class,
                () -> PlannedWorkoutBatch.replace(planId, List.of(), List.of()));
    }

    private Map<String, Object> storeAndRead(PlannedWorkout row) throws ReflectiveOperationException {
        QuarkusTransaction.requiringNew().run(() -> PlannedWorkoutBatch.replace(planId, List.of(), List.of(row)));
        List<PlannedWorkout> stored = QuarkusTransaction.requiringNew().call(
                () -> PlannedWorkout.<PlannedWorkout>list("planId", planId));
        assertEquals(1, stored.size());
        Map<String, Object> values = new LinkedHashMap<>();
        for (SingularAttribute<? super PlannedWorkout, ?> attribute : attributes()) {
            values.put(attribute.getName(), field(attribute.getName()).get(stored.get(0)));
        }
        return values;
    }

    private Object sample(SingularAttribute<? super PlannedWorkout, ?> attribute, int n) {
        String name = attribute.getName();
        Class<?> type = attribute.getJavaType();
        if (name.equals("athleteId")) {
            return AID;
        }
        if (name.equals("planId")) {
            return planId;
        }
        if (type == String.class) {
            return "\"é\" " + name;
        }
        if (type == Integer.class) {
            return n;
        }
        if (type == Long.class) {
            return Integer.MAX_VALUE + (long) n;
        }
        if (type == Double.class) {
            return n + 0.1;
        }
        throw new AssertionError("Add a sample value for " + name + " of type " + type);
    }

    private static List<SingularAttribute<? super PlannedWorkout, ?>> attributes() {
        return Athlete.getEntityManager().getMetamodel().entity(PlannedWorkout.class).getSingularAttributes()
                .stream().filter(a -> !a.isId()).toList();
    }

    private static Field field(String name) throws NoSuchFieldException {
        // Quarkus makes the public fields of an entity non-public at build time.
        Field field = PlannedWorkout.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }
}
