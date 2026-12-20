package com.tcm.gen;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;

import static org.junit.jupiter.api.Assertions.*;

/** The real GroqClient against a small stand-in for Groq: the JSON error, and rate limits. */
class GroqClientJsonTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private HttpServer server;
    /** The answers the stand-in gives, in order: status, extra header (or null), body. */
    private final ConcurrentLinkedQueue<String[]> answers = new ConcurrentLinkedQueue<>();
    private final List<String> requests = Collections.synchronizedList(new ArrayList<>());

    private GroqClient start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/chat", ex -> {
            requests.add(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            String[] a = answers.poll();
            if (a[1] != null) ex.getResponseHeaders().add(a[1].split(":")[0], a[1].split(":")[1].trim());
            ex.getResponseHeaders().add("x-request-id", "req_test_1");
            byte[] body = a[2].getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(Integer.parseInt(a[0]), body.length);
            ex.getResponseBody().write(body);
            ex.close();
        });
        server.start();
        return new GroqClient(() -> "gsk_test", mapper, URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/chat"));
    }

    @AfterEach
    void stop() {
        if (server != null) server.stop(0);
    }

    private static String ok(String content) {
        return "{\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"content\":" + new ObjectMapper().valueToTree(content) + "}}]}";
    }

    @Test
    void jsonValidateFailed_isRecognised_andCarriesWhatTheModelWrote() throws Exception {
        GroqClient groq = start();
        answers.add(new String[]{"400", null, """
                {"error":{"message":"Failed to generate JSON. Please adjust your prompt. See 'failed_generation' for more details.",
                 "type":"invalid_request_error","code":"json_validate_failed","failed_generation":"{\\"testCases\\": [{\\"title\\": \\"A\\"}, {\\"ti"}}"""});
        AiClient.JsonFailedException e = assertThrows(AiClient.JsonFailedException.class,
                () -> groq.json("openai/gpt-oss-120b", "sys", "user", List.of(), 1000, null, new AiClient.Options(0.2, "cases part 1 of 1")));
        assertEquals("{\"testCases\": [{\"title\": \"A\"}, {\"ti", e.failedGeneration());
        assertFalse(e.getMessage().contains("Groq"), "the tester sees Egoli, not the provider: " + e.getMessage());
        assertFalse(e.getMessage().contains("{"), "never raw JSON for the user");

        // Recognised by its message too, and an empty failed_generation is fine
        answers.add(new String[]{"400", null, "{\"error\":{\"message\":\"Failed to validate JSON\",\"failed_generation\":\"\"}}"});
        assertEquals("", assertThrows(AiClient.JsonFailedException.class,
                () -> groq.json("m", "s", "u", List.of(), 1000, null)).failedGeneration());
    }

    @Test
    void retrySettingsAreSent() throws Exception {
        GroqClient groq = start();
        answers.add(new String[]{"200", null, ok("{\"a\":1}")});
        groq.json("openai/gpt-oss-20b", "sys", "user", List.of(), 16000, null, new AiClient.Options(0, "x"));
        var body = mapper.readTree(requests.get(0));
        assertEquals(0.0, body.path("temperature").asDouble());
        assertEquals(16000, body.path("max_completion_tokens").asInt());
        assertEquals("low", body.path("reasoning_effort").asText(), "gpt-oss models think briefly so the answer isn't cut off");
        assertEquals("json_object", body.path("response_format").path("type").asText(), "json_object mode, checked by our own code");
    }

    @Test
    void rateLimit_waitsForRetryAfter_thenCarriesOn() throws Exception {
        GroqClient groq = start();
        answers.add(new String[]{"429", "retry-after: 1", "{\"error\":{\"message\":\"Rate limit reached. Please try again in 1s.\"}}"});
        answers.add(new String[]{"200", null, ok("{\"done\":true}")});
        List<String> said = new ArrayList<>();
        long t0 = System.currentTimeMillis();
        String answer = groq.json("m", "s", "u", List.of(), 1000, said::add);
        assertEquals("{\"done\":true}", answer);
        assertTrue(System.currentTimeMillis() - t0 >= 900, "it waited the time Groq asked for");
        assertEquals(1, said.size());
        assertTrue(said.get(0).equals("Pausing 1s for Egoli's free-plan limit – it carries on by itself"), said.get(0));
        assertEquals(2, requests.size());
    }
}
