package io.gamov.irontrainer.activity;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** The stored {@link SessionHalves} of one activity (ADR 0089). Only the archive import
 * writes it. The database deletes it together with its activity. */
@Entity
@Table(name = "activity_hr_drift")
@IdClass(ActivityHrDrift.PK.class)
public class ActivityHrDrift extends PanacheEntityBase {

    @Id
    @Column(name = "athlete_id")
    public Integer athleteId;

    @Id
    @Column(name = "activity_id")
    public Long activityId;

    @Column(name = "schema_version")
    public Integer schemaVersion;

    public String sport;

    @Column(name = "moving_s")
    public Integer movingS;

    public String reason;

    @Column(name = "hr_first")
    public Double hrFirst;

    @Column(name = "hr_second")
    public Double hrSecond;

    @Column(name = "output_first")
    public Double outputFirst;

    @Column(name = "output_second")
    public Double outputSecond;

    /** The athlete's usable measurements by activity id. A row of another version is left
     * out, as if the file had not been imported; the next import replaces it. */
    public static Map<Long, SessionHalves> forAthlete(int athleteId) {
        Map<Long, SessionHalves> out = new HashMap<>();
        for (ActivityHrDrift d : ActivityHrDrift.<ActivityHrDrift>list(
                "athleteId = ?1 and schemaVersion = ?2", athleteId, SessionHalves.VERSION)) {
            out.put(d.activityId, new SessionHalves(d.sport, d.movingS, d.reason,
                    d.hrFirst, d.hrSecond, d.outputFirst, d.outputSecond));
        }
        return out;
    }

    /** Inserts or replaces the measurements. The activities must be stored first. */
    public static void save(int athleteId, Map<Long, SessionHalves> measured) {
        if (measured.isEmpty()) {
            return;
        }
        Map<Long, ActivityHrDrift> stored = new HashMap<>();
        List<ActivityHrDrift> rows = list("athleteId", athleteId);
        rows.forEach(d -> stored.put(d.activityId, d));
        measured.forEach((id, m) -> {
            ActivityHrDrift d = stored.get(id);
            boolean isNew = d == null;
            if (isNew) {
                d = new ActivityHrDrift();
                d.athleteId = athleteId;
                d.activityId = id;
            }
            d.schemaVersion = SessionHalves.VERSION;
            d.sport = m.sport();
            d.movingS = m.movingS();
            d.reason = m.reason();
            d.hrFirst = m.hrFirst();
            d.hrSecond = m.hrSecond();
            d.outputFirst = m.outputFirst();
            d.outputSecond = m.outputSecond();
            if (isNew) {
                d.persist();
            }
        });
    }

    /** Composite key. */
    public static class PK implements Serializable {
        public Integer athleteId;
        public Long activityId;

        public PK() {}

        public PK(int athleteId, long activityId) {
            this.athleteId = athleteId;
            this.activityId = activityId;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof PK pk && Objects.equals(athleteId, pk.athleteId)
                    && Objects.equals(activityId, pk.activityId);
        }

        @Override
        public int hashCode() {
            return Objects.hash(athleteId, activityId);
        }
    }
}
