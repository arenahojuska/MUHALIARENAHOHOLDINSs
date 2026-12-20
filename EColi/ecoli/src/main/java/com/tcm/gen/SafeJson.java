package com.tcm.gen;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.Predicate;

/**
 * Asking Egoli for JSON without falling over when the answer isn't valid JSON (Groq's json_validate_failed, a cut-off
 * answer, or text around the JSON). Every AI feature goes through here:
 * 1. ask; 2. if the JSON failed, REPAIR what the model wrote (cut and close only) and use it if it passes our own
 * check; 3. otherwise RETRY, each time safer: temperature 0, a longer answer allowed, and a strict JSON reminder.
 * Rate limits (429) are not failures – GroqClient waits for them and carries on.
 */
public final class SafeJson {

    private static final Logger log = LoggerFactory.getLogger(SafeJson.class);

    /** Added to the request on a retry. */
    public static final String STRICT = "Return ONLY valid JSON for this schema. No comments, no markdown. "
            + "Escape quotes inside strings. If there is nothing, return an empty list.";
    /** How many times a failed answer is asked again. */
    public static final int RETRIES = 3;

    private SafeJson() {}

    /**
     * One request.
     *
     * @param saferMaxTokens the longest answer allowed on a retry
     * @param part           which piece of the work, for the server log (e.g. "requirements part 2 of 3")
     */
    public record Request(String model, String system, String user, List<String> images, int maxTokens, int saferMaxTokens, String part) {}

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /**
     * Asks once. A JSON answer that passes {@code valid} is returned; a broken one is repaired if it can be.
     *
     * @param safer true on a retry: temperature 0, the longer answer limit and the strict reminder
     * @throws AiClient.JsonFailedException when there's no usable JSON (callers retry or split the work)
     */
    public static JsonNode once(AiClient ai, Request r, boolean safer, Predicate<JsonNode> valid, Consumer<String> waiting) {
        String user = safer ? r.user() + "\n\n" + STRICT : r.user();
        int tokens = safer ? Math.max(r.maxTokens(), r.saferMaxTokens()) : r.maxTokens();
        AiClient.Options options = new AiClient.Options(safer ? 0 : 0.2, r.part());
        String failed;
        try {
            String answer = ai.json(r.model(), r.system(), user, r.images() == null ? List.of() : r.images(), tokens, waiting, options);
            JsonNode node = parseObject(answer);
            if (node != null && valid.test(node)) return node;
            failed = answer;
            log.warn("Egoli's answer for {} wasn't usable JSON ({} chars); trying to repair it", r.part() == null ? "-" : r.part(), answer == null ? 0 : answer.length());
        } catch (AiClient.JsonFailedException e) {
            failed = e.failedGeneration();
        }
        JsonNode repaired = JsonRepair.repair(failed);
        // A repair that dropped every item saved nothing: ask again instead of using an empty answer
        if (repaired != null && repaired.isObject() && valid.test(repaired) && keptSomething(repaired)) {
            log.info("Repaired Egoli's cut-off JSON for {} ({} chars kept)", r.part() == null ? "-" : r.part(), repaired.toString().length());
            return repaired;
        }
        throw new AiClient.JsonFailedException("Egoli returned an incomplete answer.", "");
    }

    /** True when at least one list in the answer still has an item. */
    static boolean keptSomething(JsonNode node) {
        for (JsonNode v : node) if (v.isArray() && !v.isEmpty()) return true;
        return false;
    }

    /**
     * Asks, repairing or retrying (up to {@link #RETRIES} times, each time safer) until a usable answer comes back.
     *
     * @param onRetry told the retry number (1, 2, 3) before each retry, to show "attempt 2 of 3"
     */
    public static JsonNode withRetries(AiClient ai, Request r, Predicate<JsonNode> valid, Consumer<String> waiting, IntConsumer onRetry) {
        for (int attempt = 0; ; attempt++) {
            try {
                return once(ai, r, attempt > 0, valid, waiting);
            } catch (AiClient.JsonFailedException e) {
                if (attempt >= RETRIES) throw e;
                if (onRetry != null) onRetry.accept(attempt + 1);
            }
        }
    }

    /** The JSON object in an answer (ignoring ``` fences and text around it), or null. */
    public static JsonNode parseObject(String answer) {
        if (answer == null) return null;
        String s = answer.replaceAll("```(?:json)?", "").trim();
        int a = s.indexOf('{'), b = s.lastIndexOf('}');
        if (a < 0 || b <= a) return null;
        try {
            JsonNode n = MAPPER.readTree(s.substring(a, b + 1));
            return n.isObject() ? n : null;
        } catch (Exception e) {
            return null;
        }
    }

    /** A check that the answer has a list under each of these names (an empty list is fine). */
    public static Predicate<JsonNode> hasLists(String... names) {
        return n -> {
            for (String name : names) if (!n.path(name).isArray()) return false;
            return true;
        };
    }

    /** Any JSON object will do. */
    public static final Predicate<JsonNode> ANY = n -> true;
}
