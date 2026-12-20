package com.tcm.gen;

import java.util.List;
import java.util.function.Consumer;

/** Asks an AI model for a JSON answer. GroqClient is the real one; tests use a stand-in. */
public interface AiClient {

    /**
     * @param model     model id, e.g. "openai/gpt-oss-120b"
     * @param system    instructions for the model
     * @param user      the request text
     * @param images    base64 JPEGs to send with the request (only for vision models), or empty
     * @param maxTokens longest answer allowed
     * @param waiting   told (in words) when the call has to wait for a rate limit
     * @return the model's answer, which should be a JSON object
     */
    String json(String model, String system, String user, List<String> images, int maxTokens, Consumer<String> waiting);

    /**
     * The same, with extra settings for a retry. Stand-ins that don't care about them only implement the call above.
     */
    default String json(String model, String system, String user, List<String> images, int maxTokens, Consumer<String> waiting, Options options) {
        return json(model, system, user, images, maxTokens, waiting);
    }

    /**
     * @param temperature 0 to 0.2; lower is steadier
     * @param part        which piece of the work this is, e.g. "requirements part 2 of 3" – only for the server log
     */
    record Options(double temperature, String part) {
        public static final Options NORMAL = new Options(0.2, null);
    }

    /** An error from the AI service, with a message that can be shown to the user. */
    class AiException extends RuntimeException {
        public AiException(String message) {
            super(message);
        }
    }

    /**
     * The model's answer wasn't valid JSON (Groq's json_validate_failed, or an answer we couldn't read). Carries what the
     * model wrote so far (may be empty), so it can be repaired. Never shown to the user.
     */
    class JsonFailedException extends AiException {
        private final String failedGeneration;

        public JsonFailedException(String message, String failedGeneration) {
            super(message);
            this.failedGeneration = failedGeneration == null ? "" : failedGeneration;
        }

        public String failedGeneration() {
            return failedGeneration;
        }
    }
}
