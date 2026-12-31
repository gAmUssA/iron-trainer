package io.gamov.irontrainer.nutrition;

import io.gamov.irontrainer.jobs.Job;
import io.gamov.irontrainer.util.PyJson;
import jakarta.enterprise.context.ApplicationScoped;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

/** The AI race-day plan kept in the athlete's job rows (ADR 0079). A result carries the hash
 * of the inputs it was made from; it is served only while the current inputs hash the same. */
@ApplicationScoped
public class SavedRaceDay {

    private static final Logger LOG = Logger.getLogger(SavedRaceDay.class);

    static final String JOB_KIND = "nutrition_regen";

    /** Raise when the {@link NutritionAi} prompt or the safety clamps change: older plans stop showing. */
    static final int RULES_VERSION = 2;

    static final String HASH = "inputs_hash";
    static final String GENERATED_AT = "generated_at";

    @ConfigProperty(name = "quarkus.langchain4j.anthropic.chat-model.model-name")
    String model;

    String inputsHash(Map<String, Object> profile, Map<String, Object> race,
                      Map<String, Object> readiness, Map<String, Object> base) {
        return inputsHash(RULES_VERSION, model, profile, race, readiness, base);
    }

    static String inputsHash(int rulesVersion, String model, Map<String, Object> profile,
                             Map<String, Object> race, Map<String, Object> readiness,
                             Map<String, Object> base) {
        // Fitness (CTL) moves every day but sets no fueling amount; the projected splits do.
        Map<String, Object> splits = new LinkedHashMap<>(readiness);
        splits.remove("current_ctl");
        Map<String, Object> inputs = new LinkedHashMap<>();
        inputs.put("rules", rulesVersion);
        inputs.put("model", model);
        inputs.put("profile", profile);
        inputs.put("race", race);
        inputs.put("readiness", splits);
        inputs.put("base", base);
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(PyJson.dumps(inputs).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required of every Java platform", e);
        }
    }

    /** The athlete's newest AI plan made from these inputs. Rows without the hash (older results,
     * deterministic fallbacks) never match. */
    Optional<Map<String, Object>> find(int athleteId, String inputsHash) {
        List<String> rows = Job.getEntityManager()
                .createQuery("select j.resultJson from Job j where j.athleteId = ?1 and j.kind = ?2"
                        + " and j.status = 'succeeded' and j.resultJson like ?3 order by j.id desc", String.class)
                .setParameter(1, athleteId)
                .setParameter(2, JOB_KIND)
                .setParameter(3, "%\"" + HASH + "\":\"" + inputsHash + "\"%")
                .setMaxResults(1)
                .getResultList();
        return rows.isEmpty() ? Optional.empty() : parse(rows.get(0), inputsHash);
    }

    static Optional<Map<String, Object>> parse(String resultJson, String inputsHash) {
        Object stored;
        try {
            stored = PyJson.loads(resultJson);
        } catch (RuntimeException e) {
            LOG.warnf("Saved race-day plan is not valid JSON; serving the deterministic plan.");
            return Optional.empty();
        }
        if (!(stored instanceof Map<?, ?> m)
                || !inputsHash.equals(m.get(HASH))
                || !Boolean.TRUE.equals(m.get("llm_used"))
                || !(m.get(GENERATED_AT) instanceof String)
                || !(m.get("race") instanceof Map<?, ?>)
                || !(m.get("adjustments") instanceof List<?>)
                || !(m.get("items") instanceof List<?> items) || items.isEmpty()
                || !items.stream().allMatch(i -> i instanceof Map<?, ?>)) {
            LOG.warnf("Saved race-day plan has an unexpected shape; serving the deterministic plan.");
            return Optional.empty();
        }
        Map<String, Object> plan = new LinkedHashMap<>();
        m.forEach((k, v) -> plan.put(String.valueOf(k), v));
        return Optional.of(plan);
    }
}
