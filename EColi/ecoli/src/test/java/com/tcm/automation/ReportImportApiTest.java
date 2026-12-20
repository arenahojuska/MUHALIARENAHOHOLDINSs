package com.tcm.automation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tcm.automation.importer.ReportImportService;
import com.tcm.automation.importer.ReportParser;
import com.tcm.gen.AiClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** Part 2E over real HTTP: upload, progress, review, Create script, Cancel, errors and owner checks. The AI is a stand-in. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ReportImportApiTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Path SAMPLES = Path.of("docs", "samples");

    @LocalServerPort
    int port;

    @Autowired
    ReportImportService imports;

    @DynamicPropertySource
    static void data(DynamicPropertyRegistry r) throws IOException {
        String dir = Files.createTempDirectory("sc-import").toString();
        r.add("tcm.data-dir", () -> dir);
    }

    /** Names the AI would give the sample's steps. */
    static final String GOOD_ANSWER = """
            {"scriptName":"Leave request","steps":[{"group":1,"name":"Sign in"},{"group":3,"name":"Fill in the leave request"}],
             "objects":[{"reportStep":2,"name":"Email field"},{"reportStep":5,"name":"Password field"},{"reportStep":7,"name":"Sign in button"},
                        {"reportStep":12,"name":"Leave type dropdown"}],
             "columns":[{"reportStep":3,"name":"email"},{"reportStep":5,"name":"password"},{"reportStep":12,"name":"leave type"}],
             "customDropdowns":[{"open":16,"option":17}],
             "checks":[{"afterReportStep":8,"type":"url_equals","xpath":null,"expected":"https://leave.example.com/dashboard","reason":"The sign-in worked"},
                       {"afterReportStep":10,"type":"is_visible","xpath":"//button[@id='made-up']","expected":null,"reason":"An invented locator is dropped"},
                       {"afterReportStep":37,"type":"url_equals","xpath":null,"expected":"https://made.up/","reason":"An invented URL is dropped"}]}""";

    static AiClient answers(String answer, AtomicInteger calls) {
        return (model, system, user, images, maxTokens, waiting) -> {
            calls.incrementAndGet();
            assertFalse(user.contains("Welcome@TestFlow1"), "typed values (like passwords) are never sent to the AI");
            assertTrue(system.contains("Return ONLY one JSON object"), "the instructions come from prompts/report-import.txt");
            return answer;
        };
    }

    class Client {
        final HttpClient http = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
        int status;

        JsonNode call(String method, String path, String body) throws Exception {
            HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Content-Type", "application/json");
            b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
            return send(b.build());
        }

        JsonNode upload(String projectId, String fileName, byte[] bytes, Map<String, String> params) throws Exception {
            String boundary = "----tf" + UUID.randomUUID();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            for (Map.Entry<String, String> p : params.entrySet()) {
                out.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + p.getKey() + "\"\r\n\r\n" + p.getValue() + "\r\n").getBytes(StandardCharsets.UTF_8));
            }
            out.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"" + fileName
                    + "\"\r\nContent-Type: application/octet-stream\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            out.write(bytes);
            out.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
            HttpRequest r = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/automation/projects/" + projectId + "/imports"))
                    .header("Content-Type", "multipart/form-data; boundary=" + boundary).POST(HttpRequest.BodyPublishers.ofByteArray(out.toByteArray())).build();
            return send(r);
        }

        private JsonNode send(HttpRequest r) throws Exception {
            HttpResponse<String> res = http.send(r, HttpResponse.BodyHandlers.ofString());
            status = res.statusCode();
            return res.body().isBlank() ? JSON.nullNode() : JSON.readTree(res.body());
        }

        Client signIn(String email) throws Exception {
            call("POST", "/api/auth/login", "{\"email\":\"" + email + "\",\"password\":\"Welcome@TestFlow1\"}");
            assertEquals(200, status, "signed in");
            return this;
        }

        /** Waits for the import to be READY or FAILED. */
        JsonNode finished(JsonNode job) throws Exception {
            assertEquals(200, status, job.toString());
            String id = job.path("id").asText();
            for (int i = 0; i < 200; i++) {
                JsonNode j = call("GET", "/api/automation/imports/" + id, null);
                if (!"RUNNING".equals(j.path("status").asText())) return j;
                Thread.sleep(100);
            }
            fail("the import never finished");
            return null;
        }
    }

    private Client u1;
    private Client u2;

    @BeforeAll
    void signIn() throws Exception {
        u1 = new Client().signIn("arenaho.muhali@testflow.local");
        u2 = new Client().signIn("john.smith@testflow.local");
    }

    @BeforeEach
    void aiDown() {
        imports.useAi((m, s, u, i, t, w) -> { throw new AiClient.AiException("not in this test"); });
    }

    private String project(Client c, String name) throws Exception {
        return c.call("POST", "/api/projects", "{\"name\":\"" + name + "\"}").path("id").asText();
    }

    private static byte[] sample(String file) throws IOException {
        return Files.readAllBytes(SAMPLES.resolve(file));
    }

    private static List<JsonNode> items(JsonNode job) {
        List<JsonNode> out = new ArrayList<>();
        job.path("draft").path("steps").forEach(s -> s.path("items").forEach(out::add));
        return out;
    }

    private static JsonNode item(JsonNode job, int reportStep) {
        return items(job).stream().filter(i -> i.path("reportStep").asInt() == reportStep).findFirst().orElseThrow();
    }

    @Test
    void thePdfShowsAReviewScreenWhereEveryStepIsAccountedFor() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        imports.useAi(answers(GOOD_ANSWER, calls));
        String p = project(u1, "Import PDF");
        JsonNode job = u1.finished(u1.upload(p, "TestFlow_Report_Steps_Sample.pdf", sample("TestFlow_Report_Steps_Sample.pdf"), Map.of("suggestChecks", "true")));
        assertEquals("READY", job.path("status").asText(), job.path("error").asText());
        assertFalse(job.path("aiUnavailable").asBoolean());
        assertTrue(job.path("banner").isNull());
        assertEquals(1, calls.get(), "43 steps fit in one request");
        assertTrue(job.path("done").toString().contains("Reading PDF…"));
        assertTrue(job.path("done").toString().contains("Asking Egoli…"));
        assertTrue(job.path("done").toString().contains("Checking locators…"));
        assertTrue(job.path("summary").asText().startsWith("43 report steps → "), job.path("summary").asText());
        assertTrue(job.path("summary").asText().contains("1 suggested check"), "the invented locator and URL were dropped: " + job.path("summary").asText());
        assertEquals("Leave request", job.path("draft").path("scriptName").asText());
        assertEquals("Sign in", job.path("draft").path("steps").get(0).path("name").asText());
        assertEquals("Fill in the leave request", job.path("draft").path("steps").get(2).path("name").asText());
        assertEquals("Email field", item(job, 3).path("objectName").asText(), "the same XPath shares the name");
        assertEquals("leave_type", item(job, 12).path("column").asText(), "column names keep only letters, numbers and _");
        assertTrue(item(job, 16).path("warning").asText().contains("Custom dropdown"));
        JsonNode check = items(job).stream().filter(i -> "suggested".equals(i.path("kind").asText())).findFirst().orElseThrow();
        assertFalse(check.path("include").asBoolean(), "suggested checks start unticked");
        assertEquals("url_equals", check.path("action").path("type").asText());
        assertEquals("The sign-in worked", check.path("reason").asText());
        java.util.Set<Integer> steps = new java.util.HashSet<>();
        items(job).forEach(i -> { if (!i.path("reportStep").isNull()) steps.add(i.path("reportStep").asInt()); });
        assertEquals(43, steps.size());
    }

    @Test
    void theJsonAndHtmlGiveTheSameAsThePdf() throws Exception {
        String p = project(u1, "Same result");
        JsonNode pdf = u1.finished(u1.upload(p, "TestFlow_Report_Steps_Sample.pdf", sample("TestFlow_Report_Steps_Sample.pdf"), Map.of()));
        JsonNode json = u1.finished(u1.upload(p, "TestFlow_Report_Steps_Sample.json", sample("TestFlow_Report_Steps_Sample.json"), Map.of()));
        JsonNode html = u1.finished(u1.upload(p, "TestFlow_Report_Steps_Sample.html", sample("TestFlow_Report_Steps_Sample.html"), Map.of()));
        assertTrue(json.path("done").toString().contains("Reading JSON…"));
        assertEquals(pdf.path("summary"), json.path("summary"));
        assertEquals(pdf.path("summary"), html.path("summary"));
        List<JsonNode> a = items(pdf), b = items(json), c = items(html);
        for (int i = 0; i < a.size(); i++) {
            for (String f : List.of("reportStep", "kind", "include")) {
                assertEquals(a.get(i).path(f), b.get(i).path(f), f);
                assertEquals(a.get(i).path(f), c.get(i).path(f), f);
            }
            for (String f : List.of("type", "locator", "fields", "description")) {
                assertEquals(a.get(i).path("action").path(f), b.get(i).path("action").path(f), "report step " + a.get(i).path("reportStep") + " " + f);
            }
        }
    }

    @Test
    void whenTheAiIsDownTheImportGoesOnWithPlainNames() throws Exception {
        imports.useAi((m, s, u, i, t, w) -> { throw new AiClient.AiException("Groq error 503: busy"); });
        String p = project(u1, "AI down");
        JsonNode job = u1.finished(u1.upload(p, "TestFlow_Report_Steps_Sample.json", sample("TestFlow_Report_Steps_Sample.json"), Map.of("suggestChecks", "true")));
        assertEquals("READY", job.path("status").asText());
        assertTrue(job.path("aiUnavailable").asBoolean());
        assertEquals(ReportImportService.AI_UNAVAILABLE, job.path("banner").asText());
        assertEquals("Sign in", job.path("draft").path("steps").get(0).path("name").asText(), "step name = page title");
        assertEquals("Element 1", item(job, 2).path("objectName").asText());
        assertEquals("field_1", item(job, 3).path("column").asText());
        assertFalse(job.path("summary").asText().contains("suggested"));

        // broken JSON every time counts as unavailable too (asked once, then the 3 safer retries)
        AtomicInteger calls = new AtomicInteger();
        imports.useAi(answers("I can't do that", calls));
        JsonNode broken = u1.finished(u1.upload(p, "TestFlow_Report_Steps_Sample.json", sample("TestFlow_Report_Steps_Sample.json"), Map.of()));
        assertTrue(broken.path("aiUnavailable").asBoolean());
        assertEquals(4, calls.get(), "asked 3 more times after a broken answer");
    }

    @Test
    void createScriptSavesItWithRequestDataObjectBankAndTheReport() throws Exception {
        imports.useAi(answers(GOOD_ANSWER, new AtomicInteger()));
        String p = project(u1, "Create");
        JsonNode job = u1.finished(u1.upload(p, "TestFlow_Report_Steps_Sample.json", sample("TestFlow_Report_Steps_Sample.json"),
                Map.of("requestData", "true", "objectBank", "true")));
        assertEquals(0, u1.call("GET", "/api/automation/projects/" + p + "/scripts", null).size(), "nothing is saved before Create script");
        JsonNode created = u1.call("POST", "/api/automation/imports/" + job.path("id").asText() + "/create", job.path("draft").toString());
        assertEquals(200, u1.status, created.toString());
        JsonNode s = u1.call("GET", "/api/automation/scripts/" + created.path("scriptId").asText(), null);
        assertEquals("Leave request", s.path("name").asText());
        assertEquals("TestFlow_Report_Steps_Sample.json", s.path("importedFrom").asText());
        assertFalse(s.path("importedAt").isNull());
        assertEquals(6, s.path("steps").size());
        int actions = 0;
        for (JsonNode st : s.path("steps")) {
            assertFalse(st.path("stopOnFailure").asBoolean());
            assertEquals(1536, st.path("browser").path("width").asInt(), "the report's window size");
            for (JsonNode a : st.path("actions")) {
                actions++;
                assertTrue(a.path("description").asText().matches(".*\\(report step \\d+\\)$"), a.path("description").asText());
            }
        }
        assertEquals(items(job).stream().filter(i -> i.path("include").asBoolean() && !i.path("action").isNull()).count(), actions);
        // Request Data: one column per typed/chosen value, row 1 = the recorded values
        JsonNode req = s.path("data").path("request");
        assertEquals("email", req.path("columns").get(0).asText());
        assertEquals("arenaho@example.com", req.path("rows").get(0).get(0).asText());
        JsonNode fill = s.path("steps").get(0).path("actions").get(2);
        assertEquals("{{request_data.email}}", fill.path("fields").path("text").asText());
        // Object Bank: named items, and the actions use them
        assertEquals("object_bank", fill.path("locator").path("type").asText());
        JsonNode bank = u1.call("GET", "/api/automation/projects/" + p + "/object-bank", null);
        assertTrue(bank.toString().contains("\"name\":\"Email field\""));
        int bankSize = bank.size();
        // the report is kept in Test Files
        JsonNode files = u1.call("GET", "/api/automation/scripts/" + s.path("id").asText() + "/files", null);
        assertTrue(files.path("files").toString().contains("TestFlow_Report_Steps_Sample.json"));
        assertTrue(created.path("messages").toString().contains("Object Bank:"));

        // importing again into the same script: existing columns and Object Bank items are reused, steps go at the end
        JsonNode again = u1.finished(u1.upload(p, "TestFlow_Report_Steps_Sample.json", sample("TestFlow_Report_Steps_Sample.json"),
                Map.of("requestData", "true", "objectBank", "true", "scriptId", s.path("id").asText())));
        JsonNode added = u1.call("POST", "/api/automation/imports/" + again.path("id").asText() + "/create", again.path("draft").toString());
        assertEquals(200, u1.status, added.toString());
        assertTrue(added.path("messages").toString().contains("email already exists – kept your values"), added.toString());
        JsonNode s2 = u1.call("GET", "/api/automation/scripts/" + s.path("id").asText(), null);
        assertEquals(12, s2.path("steps").size(), "added to the end");
        assertEquals(req.path("columns"), s2.path("data").path("request").path("columns"), "no new columns");
        assertEquals(bankSize, u1.call("GET", "/api/automation/projects/" + p + "/object-bank", null).size(), "Object Bank items reused");
        assertTrue(u1.call("GET", "/api/automation/scripts/" + s.path("id").asText() + "/files", null).path("files").toString()
                .contains("TestFlow_Report_Steps_Sample-2.json"));
    }

    @Test
    void anUntickedActionIsLeftOutAndAProblemSavesNothing() throws Exception {
        String p = project(u1, "Edits");
        JsonNode job = u1.finished(u1.upload(p, "TestFlow_Report_Steps_Sample.json", sample("TestFlow_Report_Steps_Sample.json"), Map.of()));
        String id = job.path("id").asText();
        // a broken edit: Fill with no text
        JsonNode draft = job.path("draft").deepCopy();
        ((com.fasterxml.jackson.databind.node.ObjectNode) draft.path("steps").get(0).path("items").get(2).path("action").path("fields")).put("text", "");
        u1.call("POST", "/api/automation/imports/" + id + "/create", draft.toString());
        assertEquals(400, u1.status);
        assertEquals(0, u1.call("GET", "/api/automation/projects/" + p + "/scripts", null).size(), "nothing saved");
        // untick report step 2
        JsonNode d2 = job.path("draft").deepCopy();
        ((com.fasterxml.jackson.databind.node.ObjectNode) d2.path("steps").get(0).path("items").get(1)).put("include", false);
        JsonNode created = u1.call("POST", "/api/automation/imports/" + id + "/create", d2.toString());
        assertEquals(200, u1.status, created.toString());
        JsonNode first = u1.call("GET", "/api/automation/scripts/" + created.path("scriptId").asText(), null).path("steps").get(0).path("actions");
        assertTrue(first.get(1).path("description").asText().endsWith("(report step 3)"), "step 2 was left out");
        // the import is finished: it can't be created twice
        u1.call("GET", "/api/automation/imports/" + id, null);
        assertEquals(404, u1.status);
    }

    @Test
    void cancelSavesNothing() throws Exception {
        String p = project(u1, "Cancel");
        JsonNode job = u1.finished(u1.upload(p, "TestFlow_Report_Steps_Sample.json", sample("TestFlow_Report_Steps_Sample.json"), Map.of()));
        u1.call("DELETE", "/api/automation/imports/" + job.path("id").asText(), null);
        assertEquals(204, u1.status);
        u1.call("GET", "/api/automation/imports/" + job.path("id").asText(), null);
        assertEquals(404, u1.status);
        assertEquals(0, u1.call("GET", "/api/automation/projects/" + p + "/scripts", null).size());
    }

    @Test
    void badFilesGiveClearMessagesAndSaveNothing() throws Exception {
        String p = project(u1, "Bad files");
        JsonNode r = u1.upload(p, "notes.txt", "hello".getBytes(), Map.of());
        assertEquals(400, u1.status);
        assertTrue(r.path("error").asText().contains("isn't a report file"));
        r = u1.upload(p, "big.pdf", new byte[(int) ReportParser.MAX_BYTES + 10], Map.of());
        assertEquals(400, u1.status);
        assertTrue(r.path("error").asText().contains("Reports can be 20 MB at most"), r.toString());

        byte[] scan;
        try (var d = new org.apache.pdfbox.pdmodel.PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            d.addPage(new org.apache.pdfbox.pdmodel.PDPage());
            d.save(out);
            scan = out.toByteArray();
        }
        JsonNode job = u1.finished(u1.upload(p, "scan.pdf", scan, Map.of()));
        assertEquals("FAILED", job.path("status").asText());
        assertEquals(ReportParser.NO_TEXT, job.path("error").asText());
        JsonNode wrong = u1.finished(u1.upload(p, "other.json", "{\"format\":\"something-else\"}".getBytes(), Map.of()));
        assertEquals("FAILED", wrong.path("status").asText());
        assertTrue(wrong.path("error").asText().contains("isn't a TestFlow Report Steps export"));
        assertEquals(0, u1.call("GET", "/api/automation/projects/" + p + "/scripts", null).size());
    }

    @Test
    void anotherUserCantSeeOrUseMyImports() throws Exception {
        String p = project(u1, "Private import");
        JsonNode job = u1.finished(u1.upload(p, "TestFlow_Report_Steps_Sample.json", sample("TestFlow_Report_Steps_Sample.json"), Map.of()));
        String id = job.path("id").asText();
        u2.call("GET", "/api/automation/imports/" + id, null);
        assertEquals(404, u2.status);
        u2.call("POST", "/api/automation/imports/" + id + "/create", job.path("draft").toString());
        assertEquals(404, u2.status);
        u2.call("DELETE", "/api/automation/imports/" + id, null);
        assertEquals(404, u2.status);
        u2.call("POST", "/api/automation/imports/" + id + "/test-locator", "{\"step\":{\"actions\":[]},\"actionIndex\":0}");
        assertEquals(404, u2.status);
        u2.upload(p, "TestFlow_Report_Steps_Sample.json", sample("TestFlow_Report_Steps_Sample.json"), Map.of());
        assertEquals(404, u2.status, "can't import into someone else's project");
        u1.call("GET", "/api/automation/imports/" + id, null);
        assertEquals(200, u1.status, "still there for its owner");
        new Client().call("GET", "/api/automation/imports/" + id, null);
    }
}
