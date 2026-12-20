package com.tcm.gen;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Calls Groq's chat completions API (the OpenAI-style /openai/v1/chat/completions) in JSON mode.
 * When Groq says "too many requests" (the free plan allows about 8,000 tokens a minute), it waits
 * as long as Groq asks and tries again, so long documents still get through, just more slowly.
 */
public class GroqClient implements AiClient {

    private static final Logger log = LoggerFactory.getLogger(GroqClient.class);
    private static final URI GROQ = URI.create("https://api.groq.com/openai/v1/chat/completions");
    /** Groq's error code when the model's answer wasn't valid JSON, and the messages that come with it. */
    private static final String JSON_FAILED = "json_validate_failed";
    private static final Pattern JSON_FAILED_MESSAGE = Pattern.compile("^(Failed to generate JSON|Failed to validate JSON|Generated JSON does not match)", Pattern.CASE_INSENSITIVE);
    private static final Pattern TRY_AGAIN = Pattern.compile("try again in (?:(\\d+)h)?(?:(\\d+)m)?(?:([\\d.]+)s)?");
    /** Longest wait for a rate limit before giving up (a daily limit can mean hours). */
    private static final long MAX_WAIT_SECONDS = 180;
    private static final int MAX_TRIES = 12;

    private final Supplier<String> apiKey;
    private final ObjectMapper mapper;
    private final URI endpoint;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).build();

    public GroqClient(Supplier<String> apiKey, ObjectMapper mapper) {
        this(apiKey, mapper, GROQ);
    }

    /** With another address – for tests, which use a small stand-in server. */
    GroqClient(Supplier<String> apiKey, ObjectMapper mapper, URI endpoint) {
        this.apiKey = apiKey;
        this.mapper = mapper;
        this.endpoint = endpoint;
    }

    @Override
    public String json(String model, String system, String user, List<String> images, int maxTokens, Consumer<String> waiting) {
        return json(model, system, user, images, maxTokens, waiting, Options.NORMAL);
    }

    @Override
    public String json(String model, String system, String user, List<String> images, int maxTokens, Consumer<String> waiting, Options options) {
        String key = apiKey.get();
        if (key == null || key.isBlank()) {
            throw new AiException("Egoli isn't set up yet: No Groq API key is set on the server (groq.api-key in keys.properties).");
        }
        Options o = options == null ? Options.NORMAL : options;
        String body = body(model, system, user, images, maxTokens, o.temperature());
        for (int attempt = 1; ; attempt++) {
            HttpResponse<String> res;
            try {
                HttpRequest req = HttpRequest.newBuilder(endpoint)
                        .timeout(Duration.ofMinutes(4))
                        .header("Authorization", "Bearer " + key)
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(body))
                        .build();
                res = http.send(req, HttpResponse.BodyHandlers.ofString());
            } catch (IOException e) {
                if (attempt >= 3) throw new AiException("Couldn't reach Egoli: " + e.getMessage());
                pause(5, waiting, "Couldn't reach Egoli, trying again in %ds");
                continue;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AiException("Stopped.");
            }

            int code = res.statusCode();
            if (code == 200) return content(res.body());
            String message = errorMessage(res.body());
            if (code == 400 && isJsonFailure(res.body(), message)) {
                String failed = failedGeneration(res.body());
                log.warn("Egoli JSON failed: request {}, model {}, part {}, code {}, failed_generation ({} chars): {}",
                        requestId(res), model, o.part() == null ? "-" : o.part(), JSON_FAILED, failed.length(),
                        failed.length() > 2000 ? failed.substring(0, 2000) : failed);
                throw new JsonFailedException("Egoli returned an answer that wasn't complete.", failed);
            }
            if (code == 401 || code == 403) throw new AiException("Egoli isn't set up: Groq refused the API key (" + code + "). Check groq.api-key in keys.properties on the server.");
            if (code == 404 || (code == 400 && message.toLowerCase().contains("model"))) {
                throw new AiException("Egoli isn't set up: Groq doesn't know the model \"" + model + "\". Change tcm.ai.text-model in application.properties (or groq.text-model in keys.properties). (" + message + ")");
            }
            if (code == 413) throw new AiException("This request is too big for Egoli's free-plan limit. Try fewer or smaller documents.");
            if ((code == 429 || code >= 500) && attempt < MAX_TRIES) {
                long wait = waitSeconds(res, message, code);
                if (wait > MAX_WAIT_SECONDS) {
                    log.warn("Groq usage limit reached: {}", message);
                    throw new AiException("Egoli's usage limit for today has been reached. Try again later – your work so far is kept.");
                }
                // a rate limit is not a failure: wait as long as asked, then carry on
                pause(wait, waiting, code == 429 ? "Pausing %ds for Egoli's free-plan limit – it carries on by itself" : "Egoli is busy, trying again in %ds");
                continue;
            }
            log.warn("Groq error {} for model {}: {}", code, model, message);
            throw new AiException("Egoli couldn't answer (error " + code + "). Try again in a moment.");
        }
    }

    private String body(String model, String system, String user, List<String> images, int maxTokens, double temperature) {
        ObjectNode root = mapper.createObjectNode();
        root.put("model", model);
        root.put("temperature", Math.max(0, Math.min(0.2, temperature)));
        root.put("max_completion_tokens", maxTokens);
        root.putObject("response_format").put("type", "json_object");
        if (model.startsWith("openai/gpt-oss")) root.put("reasoning_effort", "low"); // fewer tokens spent thinking
        ArrayNode messages = root.putArray("messages");
        messages.addObject().put("role", "system").put("content", system);
        ObjectNode u = messages.addObject().put("role", "user");
        if (images == null || images.isEmpty()) {
            u.put("content", user);
        } else {
            ArrayNode parts = u.putArray("content");
            parts.addObject().put("type", "text").put("text", user);
            for (String img : images) {
                parts.addObject().put("type", "image_url").putObject("image_url").put("url", "data:image/jpeg;base64," + img);
            }
        }
        try {
            return mapper.writeValueAsString(root);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private String content(String body) {
        try {
            JsonNode root = mapper.readTree(body);
            JsonNode choice = root.path("choices").path(0);
            String text = choice.path("message").path("content").asText("");
            if ("length".equals(choice.path("finish_reason").asText())) {
                throw new AiException("TOO_LONG");
            }
            if (text.isBlank()) throw new JsonFailedException("Egoli sent an empty answer.", "");
            return text;
        } catch (IOException e) {
            throw new JsonFailedException("Egoli sent an answer that couldn't be read.", body);
        }
    }

    /** Groq's json_validate_failed, by its code or its message. */
    private boolean isJsonFailure(String body, String message) {
        try {
            if (JSON_FAILED.equals(mapper.readTree(body).path("error").path("code").asText())) return true;
        } catch (IOException ignored) { }
        return message != null && JSON_FAILED_MESSAGE.matcher(message.trim()).find();
    }

    /** What the model wrote before Groq refused it (may be empty). */
    private String failedGeneration(String body) {
        try {
            return mapper.readTree(body).path("error").path("failed_generation").asText("");
        } catch (IOException e) {
            return "";
        }
    }

    private static String requestId(HttpResponse<?> res) {
        return res.headers().firstValue("x-request-id").orElse("-");
    }

    private String errorMessage(String body) {
        try {
            JsonNode e = mapper.readTree(body).path("error");
            String m = e.path("message").asText("");
            return m.isEmpty() ? body : m;
        } catch (IOException ex) {
            return body == null ? "" : body.length() > 300 ? body.substring(0, 300) : body;
        }
    }

    /** How long Groq asks us to wait: the retry-after header, or "try again in 1m2.5s" in the message. */
    static long waitSeconds(HttpResponse<?> res, String message, int code) {
        String header = res.headers().firstValue("retry-after").orElse(null);
        if (header != null) {
            try {
                return Math.max(1, (long) Math.ceil(Double.parseDouble(header.trim())));
            } catch (NumberFormatException ignored) { }
        }
        Matcher m = TRY_AGAIN.matcher(message == null ? "" : message);
        if (m.find() && (m.group(1) != null || m.group(2) != null || m.group(3) != null)) {
            double s = (m.group(1) == null ? 0 : Integer.parseInt(m.group(1)) * 3600)
                    + (m.group(2) == null ? 0 : Integer.parseInt(m.group(2)) * 60)
                    + (m.group(3) == null ? 0 : Double.parseDouble(m.group(3)));
            return Math.max(1, (long) Math.ceil(s) + 1);
        }
        return code == 429 ? 20 : 8;
    }

    private static void pause(long seconds, Consumer<String> waiting, String why) {
        String said = String.format(why, seconds);
        if (waiting != null) waiting.accept(said);
        log.info("{}", said);
        try {
            Thread.sleep(seconds * 1000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AiException("Stopped.");
        }
    }
}
