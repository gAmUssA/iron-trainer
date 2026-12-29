package io.gamov.irontrainer.intensity;

import io.gamov.irontrainer.activity.Activity;
import io.gamov.irontrainer.intensity.IntensityDistribution.Session;
import java.time.LocalDate;
import java.util.List;

/** Reads the stored fields the intensity split needs, without duplicates. */
public final class IntensitySessions {

    private IntensitySessions() {}

    static List<Session> load(int athleteId, LocalDate today, int weeks) {
        return Activity.getEntityManager()
                .createQuery("select a.startDate, a.sport, a.intensityFactor, a.tssMethod from Activity a"
                        + " where a.athleteId = ?1 and (a.isDuplicate = 0 or a.isDuplicate is null)"
                        + " and a.startDate >= ?2", Object[].class)
                .setParameter(1, athleteId)
                .setParameter(2, IntensityDistribution.firstWeek(today, weeks).toString())
                .getResultList().stream()
                .map(r -> new Session((String) r[0], (String) r[1], (Double) r[2], (String) r[3]))
                .toList();
    }

    /** The readiness reason for this athlete, or null. */
    public static String middleHeavyReason(int athleteId, LocalDate today) {
        return IntensityDistribution.middleHeavyReason(
                load(athleteId, today, IntensityDistribution.SUSTAINED_WEEKS + 1), today);
    }
}
