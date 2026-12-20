package com.tcm.gen;

import com.tcm.service.KeyFile;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * The Groq API key and model names for the test case generator, read from keys.properties on the server
 * (or the GROQ_API_KEY environment variable / tcm.groq.api-key setting when the file has no key).
 * Nothing here is sent to the browser.
 */
@Service
public class AiSettings {

    private static final Logger log = LoggerFactory.getLogger(AiSettings.class);

    public static final String DEFAULT_TEXT_MODEL = "openai/gpt-oss-120b";
    public static final String DEFAULT_VISION_MODEL = "qwen/qwen3.8-27b";

    private final KeyFile keys;
    private final String serverKey;
    private String textModel = DEFAULT_TEXT_MODEL;
    private String visionModel = DEFAULT_VISION_MODEL;
    private int retryMaxTokens = 16_000;

    public AiSettings(KeyFile keys, @Value("${tcm.groq.api-key:${GROQ_API_KEY:}}") String serverKey) {
        this.keys = keys;
        this.serverKey = serverKey == null ? "" : serverKey.trim();
        if (apiKey().isEmpty()) log.warn("No Groq API key yet: test case generation won't work until groq.api-key is set in keys.properties.");
    }

    public String apiKey() {
        return or(keys.get("groq.api-key"), serverKey);
    }

    /** The model for text: groq.text-model in keys.properties if set, otherwise tcm.ai.text-model in application.properties. */
    public String textModel() {
        return or(keys.get("groq.text-model"), textModel);
    }

    public String visionModel() {
        return or(keys.get("groq.vision-model"), visionModel);
    }

    /** How long an answer may be on a retry after Egoli's JSON was cut off (the model's safe maximum). */
    public int retryMaxTokens() {
        return retryMaxTokens;
    }

    @Value("${tcm.ai.text-model:" + DEFAULT_TEXT_MODEL + "}")
    public void setTextModel(String model) {
        if (model != null && !model.isBlank()) this.textModel = model.trim();
    }

    @Value("${tcm.ai.vision-model:" + DEFAULT_VISION_MODEL + "}")
    public void setVisionModel(String model) {
        if (model != null && !model.isBlank()) this.visionModel = model.trim();
    }

    @Value("${tcm.ai.retry-max-tokens:16000}")
    public void setRetryMaxTokens(int tokens) {
        this.retryMaxTokens = Math.max(1000, tokens);
    }

    private static String or(String a, String b) {
        return a.isEmpty() ? b : a;
    }
}
