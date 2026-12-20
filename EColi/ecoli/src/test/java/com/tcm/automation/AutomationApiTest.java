package com.tcm.automation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** The Automation API over real HTTP: sign-in, owner checks, validation messages, and the project delete hook. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AutomationApiTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @LocalServerPort
    int port;

    @DynamicPropertySource
    static void data(DynamicPropertyRegistry r) throws IOException {
        String dir = Files.createTempDirectory("sc-api").toString();
        r.add("tcm.data-dir", () -> dir);
    }

    /** A browser-like client with its own cookies. */
    class Client {
        final HttpClient http = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
        int status;

        JsonNode call(String method, String path, String body) throws Exception {
            HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Content-Type", "application/json");
            b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
            HttpResponse<String> res = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
            status = res.statusCode();
            return res.body().isBlank() ? JSON.nullNode() : JSON.readTree(res.body());
        }

        Client signIn(String email) throws Exception {
            call("POST", "/api/auth/login", "{\"email\":\"" + email + "\",\"password\":\"Welcome@TestFlow1\"}");
            assertEquals(200, status, "signed in");
            return this;
        }
    }

    private Client u1;
    private Client u2;

    @BeforeAll
    void signIn() throws Exception {
        u1 = new Client().signIn("arenaho.muhali@testflow.local");
        u2 = new Client().signIn("john.smith@testflow.local");
    }

    private String newProject(Client c, String name) throws Exception {
        return c.call("POST", "/api/projects", "{\"name\":\"" + name + "\"}").path("id").asText();
    }

    @Test
    void everyAddressNeedsASignedInUser() throws Exception {
        Client nobody = new Client();
        for (String path : List.of("/api/automation/health", "/api/automation/catalog", "/api/automation/scripts/x", "/api/automation/projects/p/scripts")) {
            nobody.call("GET", path, null);
            assertEquals(401, nobody.status, path);
        }
    }

    @Test
    void healthAndCatalogAnswer() throws Exception {
        JsonNode h = u1.call("GET", "/api/automation/health", null);
        assertEquals(200, u1.status);
        assertEquals("OK", h.path("status").asText());
        assertTrue(h.has("browserInstalled"));

        JsonNode c = u1.call("GET", "/api/automation/catalog", null);
        assertEquals(com.tcm.automation.model.ActionCatalog.TYPES.size(), c.path("types").size());
        assertEquals(com.tcm.automation.model.ActionCatalog.CATEGORIES.size(), c.path("categories").size());
        assertTrue(c.path("types").size() >= 56, "Phase 1, 2B and 2C types");
        assertTrue(c.path("practiceFiles").toString().contains("sample-note.txt"));
    }

    @Test
    void thePracticeSiteOpensWithoutSigningIn() throws Exception {
        HttpClient plain = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build();
        for (String path : List.of("/practice", "/practice/", "/practice/login.html", "/practice/forms.html", "/practice/files/sample-note.txt")) {
            HttpResponse<String> r = plain.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(200, r.statusCode(), path);
        }
        Client nobody = new Client();
        nobody.call("POST", "/practice/api/leave", "{\"days\":21}");
        assertEquals(422, nobody.status);
        nobody.call("POST", "/practice/api/leave", "{\"days\":5}");
        assertEquals(200, nobody.status);
    }

    @Test
    void aScriptIsPrivateToItsOwner() throws Exception {
        String project = newProject(u1, "Private");
        String id = u1.call("POST", "/api/automation/projects/" + project + "/scripts", "{\"name\":\"Mine\"}").path("id").asText();
        assertEquals(200, u1.status);
        String step = u1.call("POST", "/api/automation/scripts/" + id + "/steps", null).path("steps").path(0).path("id").asText();
        assertEquals(200, u1.status);

        String base = "/api/automation/scripts/" + id;
        String[][] calls = {
                {"GET", base, null}, {"PUT", base, "{\"name\":\"Theirs\"}"}, {"DELETE", base, null}, {"POST", base + "/duplicate", null},
                {"POST", base + "/steps", null}, {"PUT", base + "/steps/" + step, "{\"name\":\"x\"}"}, {"DELETE", base + "/steps/" + step, null},
                {"POST", base + "/steps/" + step + "/duplicate", null}, {"POST", base + "/steps/order", "{\"ids\":[]}"},
                {"POST", base + "/steps/" + step + "/actions", "{\"type\":\"reload\"}"},
                {"POST", "/api/automation/projects/" + project + "/scripts", "{\"name\":\"Sneaky\"}"},
        };
        for (String[] c : calls) {
            u2.call(c[0], c[1], c[2]);
            assertEquals(404, u2.status, c[0] + " " + c[1]);
        }
        assertEquals(0, u2.call("GET", "/api/automation/projects/" + project + "/scripts", null).size());
        assertEquals("Mine", u1.call("GET", base, null).path("name").asText(), "nothing changed");
    }

    @Test
    void everythingFromPhase2IsPrivateToo() throws Exception {
        String project = newProject(u1, "Private 2");
        String id = u1.call("POST", "/api/automation/projects/" + project + "/scripts", "{\"name\":\"Mine 2\"}").path("id").asText();
        String step = u1.call("POST", "/api/automation/scripts/" + id + "/steps", "{\"name\":\"S\",\"actions\":[{\"type\":\"reload\"}]}")
                .path("steps").path(0).path("id").asText();
        String base = "/api/automation/scripts/" + id;
        u1.call("PUT", base + "/data", "{\"request\":{\"columns\":[\"a\"],\"rows\":[[\"1\"]]},\"expected\":{\"columns\":[],\"rows\":[]}}");
        assertEquals(200, u1.status);
        String bank = "/api/automation/projects/" + project + "/object-bank";
        String item = u1.call("POST", bank, "{\"name\":\"Save\",\"locator\":{\"type\":\"testid\",\"value\":\"save\"}}").path("id").asText();
        assertEquals(200, u1.status);
        String dry = u1.call("POST", base + "/runs", "{\"dryRun\":true,\"stepId\":\"" + step + "\"}").path("id").asText();
        assertEquals(200, u1.status);
        assertEquals("Only step 1 (S)", u1.call("GET", "/api/automation/runs/" + dry, null).path("scopeLabel").asText(), "a dry run of one step says so");

        String[][] calls = {
                {"PUT", base + "/data", "{\"request\":{\"columns\":[],\"rows\":[]},\"expected\":{\"columns\":[],\"rows\":[]}}"},
                {"GET", bank, null}, {"POST", bank, "{\"name\":\"Mine\",\"locator\":{\"type\":\"testid\",\"value\":\"x\"}}"},
                {"PUT", bank + "/" + item, "{\"name\":\"Theirs\",\"locator\":{\"type\":\"testid\",\"value\":\"x\"}}"}, {"DELETE", bank + "/" + item, null},
                {"POST", bank + "/test", "{\"url\":\"/practice/login.html\",\"locator\":{\"type\":\"testid\",\"value\":\"x\"}}"},
                {"GET", base + "/files", null}, {"GET", base + "/files/notes.txt", null}, {"DELETE", base + "/files/notes.txt", null},
                {"POST", base + "/test-locator", "{\"step\":{\"name\":\"S\",\"actions\":[]},\"actionIndex\":0}"},
                {"POST", base + "/runs", "{\"stepId\":\"" + step + "\"}"}, {"POST", base + "/runs", "{\"dryRun\":true}"}, {"GET", base + "/runs", null},
                {"GET", "/api/automation/runs/" + dry, null}, {"POST", "/api/automation/runs/" + dry + "/rerun-failed", null},
                {"GET", "/api/automation/runs/" + dry + "/files/file-001-report.csv", null},
        };
        for (String[] c : calls) {
            u2.call(c[0], c[1], c[2]);
            assertEquals(404, u2.status, c[0] + " " + c[1]);
        }
        assertEquals("Save", u1.call("GET", bank, null).path(0).path("name").asText(), "nothing changed");
        assertEquals(1, u1.call("GET", base, null).path("data").path("request").path("rows").size());
    }

    @Test
    void validationProblemsNameTheField() throws Exception {
        String project = newProject(u1, "Rules");
        String id = u1.call("POST", "/api/automation/projects/" + project + "/scripts", "{\"name\":\"Checks\"}").path("id").asText();
        String step = u1.call("POST", "/api/automation/scripts/" + id + "/steps", null).path("steps").path(0).path("id").asText();

        JsonNode bad = u1.call("POST", "/api/automation/scripts/" + id + "/steps/" + step + "/actions",
                "{\"type\":\"click\",\"locator\":{\"type\":\"xpath\",\"value\":\"//a[@id='x]\"}}");
        assertEquals(400, u1.status);
        assertEquals("This XPath isn't valid: a quote is missing. Check the ' and \" marks.", bad.path("error").asText());
        assertEquals("locator.value", bad.path("problems").path(0).path("field").asText());
        assertEquals(1, bad.path("problems").path(0).path("actionNumber").asInt());

        u1.call("POST", "/api/automation/projects/" + project + "/scripts", "{\"name\":\"\"}");
        assertEquals(400, u1.status);
    }

    @Test
    void deletingAProjectDeletesItsScripts() throws Exception {
        String project = newProject(u1, "Going");
        String id = u1.call("POST", "/api/automation/projects/" + project + "/scripts", "{\"name\":\"Goes too\"}").path("id").asText();
        u2.call("DELETE", "/api/projects/" + project, null);
        assertEquals(404, u2.status, "someone else can't delete it");
        u1.call("GET", "/api/automation/scripts/" + id, null);
        assertEquals(200, u1.status);
        u1.call("DELETE", "/api/projects/" + project, null);
        assertEquals(200, u1.status);
        u1.call("GET", "/api/automation/scripts/" + id, null);
        assertEquals(404, u1.status);
    }
}
