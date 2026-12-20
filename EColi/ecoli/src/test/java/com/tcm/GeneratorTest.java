package com.tcm;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.tcm.excel.ExcelParser;
import com.tcm.gen.*;
import com.tcm.model.Suite;
import java.util.Map;
import com.tcm.model.TestCase;
import com.tcm.service.KeyFile;
import com.tcm.service.SuiteService;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.*;

/** The test case generator, with a stand-in AI (no Groq key or internet needed). Run with: mvn test */
class GeneratorTest {

    private final ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    /** Answers like Groq would, based on what's being asked. Records every call. */
    static class FakeAi implements AiClient {
        final List<String> calls = Collections.synchronizedList(new ArrayList<>());
        final List<String> models = Collections.synchronizedList(new ArrayList<>());
        boolean garbleFirstFlow = true;
        /** The answer to a rule check, given the prompt; by default every test case passes as it is. */
        Function<String, String> ruleCheck = FakeAi::passRuleCheck;
        /** The waiting callback of the latest call, for rule checks that wait on a rate limit. */
        Consumer<String> waiting;

        /** Sends back the test cases it was given. */
        static String passRuleCheck(String prompt) {
            return "{\"testCases\": " + casesIn(prompt) + "}";
        }

        /** The JSON test cases in a rule check prompt. */
        static String casesIn(String prompt) {
            String after = prompt.substring(prompt.indexOf("Test cases to check (JSON):\n") + "Test cases to check (JSON):\n".length());
            return after.substring(0, after.indexOf('\n'));
        }

        @Override
        public String json(String model, String system, String user, List<String> images, int maxTokens, Consumer<String> waiting) {
            calls.add(user);
            models.add(model + (images.isEmpty() ? "" : " +" + images.size() + " image"));
            this.waiting = waiting;
            if (user.contains("Review these test cases against all 9 rules")) return ruleCheck.apply(user);
            if (user.startsWith("This picture is")) {
                return """
                        {"title": "Login screen", "description": "Sign-in form", "elements": ["Email (text box, required)", "Sign in button"],
                         "rules": ["Shows 'Wrong email or password' after a failed sign-in"]}""";
            }
            if (user.contains("Extract every testable requirement")) {
                boolean hasPicture = user.contains("Login screen");
                return """
                        {"processName": "Policy upload", "requirements": [
                          {"title": "Upload onboarding file", "description": "The user can upload an onboarding sheet of up to 5 MB.", "type": "Functional", "source": "BRS.pdf"},
                          {"title": "Reject large files", "description": "Files over 5 MB are rejected with 'File too large'.", "type": "Validation", "source": "BRS.pdf"},
                          {"title": "Upload onboarding file", "description": "duplicate", "type": "Functional"}%s
                        ], "questions": [
                          {"question": "Section 3.1 says the limit is 5 MB but section 7 says 10 MB. Which is right?", "kind": "contradiction", "source": "BRS 3.1 and BRS 7", "requirements": ["Reject large files"]},
                          "What message is shown when the file is empty?"
                        ]}""".formatted(hasPicture ? """
                        ,{"title": "Sign in before uploading", "description": "Only signed-in users reach the upload page.", "type": "UI", "source": "login.png"}""" : "");
            }
            if (user.contains("Draw the end-to-end business process flow")) {
                if (garbleFirstFlow) { garbleFirstFlow = false; return "Sorry, here is the flow: S1 -> S2"; }
                return """
                        ```json
                        {"processName": "Policy onboarding upload", "summary": "A user signs in and uploads an onboarding sheet.",
                         "actors": ["User", "System"],
                         "steps": [
                          {"id": "A", "type": "start", "actor": "User", "label": "Sign in", "next": [{"to": "B"}], "requirementIds": ["REQ-003"]},
                          {"id": "B", "type": "task", "actor": "User", "label": "Choose onboarding file", "next": [{"to": "C"}], "requirementIds": ["REQ-001"]},
                          {"id": "C", "type": "decision", "actor": "System", "label": "File under 5 MB?", "next": [{"to": "D", "label": "Yes"}, {"to": "E", "label": "No"}, {"to": "ZZ"}], "requirementIds": ["REQ-002", "REQ-999"]},
                          {"id": "D", "type": "end", "actor": "System", "label": "File uploaded", "next": [], "requirementIds": ["REQ-001"]},
                          {"id": "E", "type": "end", "actor": "System", "label": "Show File too large", "next": [], "requirementIds": ["REQ-002"]}
                         ]}
                        ```""";
            }
            if (user.contains("Group the testing into test scenarios")) {
                return """
                        {"scenarios": [
                          {"name": "Upload a valid file", "description": "Happy path", "priority": "critical", "requirementIds": ["REQ-001"], "stepIds": ["S1", "S2", "S3", "S4"]},
                          {"name": "Reject a large file", "description": "Size validation", "priority": "High", "requirementIds": ["REQ-002"], "stepIds": ["S3", "S5"]}
                        ]}""";
            }
            if (user.contains("Compare the updated material")) {
                if (user.contains("nothing new here")) return "{\"changed\": [], \"notApplicable\": [], \"new\": []}";
                return """
                        {"changed": [{"id": "REQ-002", "title": "Reject large files", "description": "Files over 10 MB are rejected with 'File too large'.", "reason": "BRS v2 section 3.2 raises the limit to 10 MB"}],
                         "notApplicable": [{"id": "REQ-003", "reason": "BRS v2 removes the sign-in check"}, {"id": "REQ-999"}],
                         "new": [{"title": "Upload history", "description": "Each upload is listed in Upload history with its date.", "type": "Functional", "scenarioId": ""}],
                         "questions": [{"question": "Does the 10 MB limit apply to existing files?", "kind": "Unclear"}]}""";
            }
            if (user.contains("The requirements changed. Update the test cases")) {
                return """
                        {"reply": "Moved the size checks to 10 MB and added an upload history test.",
                         "testCases": [
                          {"number": 2, "scenarioId": "TS_02", "title": "An 11 MB file is rejected", "category": "Negative", "priority": "High", "requirementIds": ["REQ-002"],
                           "steps": [{"action": "Choose big.xlsx (11 MB)", "expected": "File is selected"}, {"action": "Click Upload", "expected": "'File too large' is shown"}],
                           "notes": "Is the file kept in the upload list after it is rejected?"},
                          {"number": 3, "scenarioId": "TS_02", "title": "A file of exactly 10 MB is accepted", "category": "Boundary", "steps": [{"action": "Upload a 10 MB file", "expected": "Uploaded"}]},
                          {"scenarioId": "TS_04", "title": "The upload appears in Upload history", "category": "Positive", "requirementIds": ["REQ-004"],
                           "steps": [{"action": "Upload onboarding.xlsx and open Upload history", "expected": "onboarding.xlsx is listed with today's date"}]}
                         ]}""";
            }
            if (user.contains("The test analyst's prompt:")) {
                if (user.contains("break it")) return "{\"reply\": \"Sorry\"}";
                return """
                        {"reply": "Renamed TC 2, removed the 5 MB boundary case and added an empty-file test.",
                         "testCases": [
                          {"number": 1, "scenarioId": "TS_01", "title": "A valid onboarding sheet uploads", "category": "Positive", "priority": "Critical",
                           "preconditions": "Signed in as an administrator", "testData": "onboarding.xlsx (1 MB)", "requirementIds": ["REQ-001"],
                           "execution": "Automation", "executionReason": "Repeated every release",
                           "steps": [{"action": "Open Policy Manager", "expected": "Landing page shows"}, {"action": "Upload onboarding.xlsx", "expected": "Uploaded successfully"}]},
                          {"number": 2, "scenarioId": "TS_02", "title": "A 6 MB onboarding file is rejected", "category": "Negative", "priority": "Critical",
                           "requirementIds": ["REQ-002"], "steps": [{"action": "Choose big.xlsx", "expected": "File is selected"}, {"action": "Click Upload", "expected": "'File too large' is shown"}],
                           "notes": "Is the file kept in the upload list after it is rejected?"},
                          {"scenarioId": "TS_02", "title": "An empty file is rejected", "category": "Negative", "priority": "High",
                           "steps": [{"action": "Upload empty.xlsx (0 KB)", "expected": "The upload is refused"}], "notes": "The BRS gives no message for an empty file."},
                          {"scenarioId": "TS_99", "title": "Goes to the first scenario of the batch", "steps": [{"action": "Do it", "expected": "Done"}]}
                         ],
                         "questions": [{"question": "What message shows for an empty file?", "kind": "Gap", "requirementIds": ["REQ-002"]}]}""";
            }
            if (user.contains("Write the manual test cases")) {
                boolean large = user.contains("Reject a large file");
                return large ? """
                        {"testCases": [
                          {"title": "A 6 MB file is rejected", "category": "Negative", "priority": "High", "preconditions": "Signed in", "testData": "big.xlsx (6 MB)",
                           "requirementIds": ["REQ-002"], "steps": [{"action": "Choose big.xlsx", "expected": "File is selected"}, {"action": "Click Upload", "expected": "'File too large' is shown"}]},
                          {"title": "A file of exactly 5 MB is accepted", "category": "Boundary", "steps": [{"action": "Upload a 5 MB file", "expected": "Uploaded"}]},
                          {"title": "Integration: oversized file is blocked", "category": "Integration", "priority": "Critical", "requirementIds": ["REQ-002"],
                           "steps": [{"action": "Choose big.xlsx", "expected": "File is selected."}, {"action": "Click upload", "expected": "'File too large' is shown"}],
                           "notes": ["Is the file kept in the upload list after it is rejected?"]}
                        ], "questions": [{"question": "What message is shown when the file is empty?", "kind": "Gap"},
                          {"question": "Is there a limit on the number of files?", "kind": "Gap", "requirementIds": ["REQ-002"]}]}""" : """
                        {"testCases": [
                          {"title": "A valid onboarding sheet uploads", "category": "Positive", "priority": "Critical", "preconditions": "Signed in as an administrator", "testData": "onboarding.xlsx (1 MB)", "execution": "Automation candidate", "executionReason": "Repeated every release",
                           "requirementIds": ["REQ-001"], "steps": [{"action": "Open Policy Manager", "expected": "Landing page shows"}, {"action": "Upload onboarding.xlsx", "expected": "Uploaded successfully"}]}
                        ]}""";
            }
            return "{}";
        }
    }

    private static byte[] pdf(String... lines) throws Exception {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(PDType1Font.HELVETICA, 11);
                cs.setLeading(14);
                cs.newLineAtOffset(50, 720);
                for (String l : lines) { cs.showText(l); cs.newLine(); }
                cs.endText();
            }
            doc.save(out);
            return out.toByteArray();
        }
    }

    private static byte[] docx(String text) throws Exception {
        try (XWPFDocument d = new XWPFDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            d.createParagraph().createRun().setText(text);
            var t = d.createTable(2, 2);
            t.getRow(0).getCell(0).setText("Field");
            t.getRow(0).getCell(1).setText("Rule");
            t.getRow(1).getCell(0).setText("File size");
            t.getRow(1).getCell(1).setText("Max 5 MB");
            d.write(out);
            return out.toByteArray();
        }
    }

    private static byte[] xlsx() throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            XSSFSheet s = wb.createSheet("API");
            s.createRow(0).createCell(0).setCellValue("Endpoint");
            s.getRow(0).createCell(1).setCellValue("Method");
            s.createRow(1).createCell(0).setCellValue("/policies/upload");
            s.getRow(1).createCell(1).setCellValue("POST");
            wb.write(out);
            return out.toByteArray();
        }
    }

    private static byte[] png(int w, int h) throws Exception {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.BLUE);
        g.fillRect(10, 10, 100, 40);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    private static Generation waitFor(GenerationService svc, String id, String owner) throws Exception {
        for (int i = 0; i < 200; i++) {
            Generation g = svc.owned(id, owner);
            if (g.status == Generation.Status.DONE || g.status == Generation.Status.FAILED || g.status == Generation.Status.PAUSED) return g;
            Thread.sleep(50);
        }
        throw new AssertionError("generation didn't finish");
    }

    @Test
    void documentReader_readsPdfWordExcelTextAndPictures() throws Exception {
        DocumentReader r = new DocumentReader();
        DocumentReader.Read p = r.read("BRS.pdf", pdf("1. The user can upload an onboarding sheet of up to 5 MB.",
                "2. Files over 5 MB are rejected with the message File too large.", "3. Only signed-in users can upload.",
                "4. The upload page lists the last ten uploads with their status.", "5. An administrator can delete an upload."));
        assertEquals("pdf", p.kind());
        assertTrue(p.text().contains("onboarding sheet of up to 5 MB"), p.text());
        assertTrue(p.images().isEmpty());

        DocumentReader.Read w = r.read("Spec.docx", docx("Upload rules"));
        assertEquals("word", w.kind());
        assertTrue(w.text().contains("Upload rules") && w.text().contains("| File size | Max 5 MB |"), w.text());

        DocumentReader.Read x = r.read("API.xlsx", xlsx());
        assertTrue(x.text().contains("| /policies/upload | POST |"), x.text());

        DocumentReader.Read img = r.read("screen.png", png(3200, 1600));
        assertEquals("image", img.kind());
        BufferedImage scaled = ImageIO.read(new ByteArrayInputStream(java.util.Base64.getDecoder().decode(img.images().get(0))));
        assertEquals(1600, scaled.getWidth(), "big screenshots are scaled down");

        assertEquals("api", r.read("openapi.yaml", "paths:\n  /x:\n    get: {}".getBytes()).kind());
        assertThrows(IllegalArgumentException.class, () -> r.read("virus.exe", new byte[]{1}));
        assertThrows(IllegalArgumentException.class, () -> r.read("broken.png", new byte[]{1, 2, 3}));

        // A PDF with almost no text (a scan) is read as pictures instead
        DocumentReader.Read scan = r.read("scan.pdf", pdf("x"));
        assertEquals(1, scan.images().size());
        assertNotNull(scan.note());
    }

    @Test
    void generation_buildsFlowTraceabilityAndTestCases_andExportsThem() throws Exception {
        Path dir = Files.createTempDirectory("ajm");
        AiSettings settings = settings(dir, "gsk_test_key_that_is_long_enough_123456");
        FakeAi ai = new FakeAi();
        GenerationService svc = new GenerationService(mapper, dir.toString(), settings, ai);

        Generation g = svc.start("u1", "Arenaho Muhali", "p1", "Policy upload", "Focus on file size rules",
                List.of(new GenerationService.Upload("BRS.pdf", pdf("The user can upload an onboarding sheet of up to 5 MB.",
                                "Files over 5 MB are rejected with File too large.", "Only signed-in users can upload the file.",
                                "This line makes the document long enough to count as text.", "And so does this one, for the reader.")),
                        new GenerationService.Upload("login.png", png(800, 500))));
        g = waitFor(svc, g.id, "u1");
        assertEquals(Generation.Status.DONE, g.status, g.error);
        assertEquals(100, g.progress);

        // Pictures go to the vision model, everything else to the text model
        assertTrue(ai.models.contains(AiSettings.DEFAULT_VISION_MODEL + " +1 image"));
        assertTrue(ai.calls.stream().anyMatch(c -> c.contains("Focus on file size rules")), "user's notes are passed on");

        assertEquals(3, g.requirements.size(), "duplicates are merged");
        assertEquals("REQ-001", g.requirements.get(0).id);
        assertEquals("Policy onboarding upload", g.processName);

        // Flow: ids renumbered S1..S5, links fixed, bad links and unknown requirement ids dropped
        assertEquals(5, g.flow.size());
        assertEquals(List.of("S1", "S2", "S3", "S4", "S5"), g.flow.stream().map(f -> f.id).toList());
        Generation.FlowStep decision = g.flow.get(2);
        assertEquals("decision", decision.type);
        assertEquals(2, decision.next.size(), "the link to a step that doesn't exist is dropped");
        assertEquals("S4", decision.next.get(0).to);
        assertEquals("Yes", decision.next.get(0).label);
        assertEquals(List.of("REQ-002"), decision.requirementIds);

        // Scenarios: REQ-003 wasn't in any, so it got its own
        assertEquals(3, g.scenarios.size());
        assertEquals("TS_01", g.scenarios.get(0).id);
        assertEquals("Critical", g.scenarios.get(0).priority);
        assertEquals(List.of("REQ-003"), g.scenarios.get(2).requirementIds);

        assertTrue(g.testCases.size() >= 3);
        assertEquals(1, g.testCases.get(0).number);
        assertEquals("A 6 MB file is rejected", g.testCases.get(1).title);
        assertEquals(List.of("REQ-002"), g.testCases.get(2).requirementIds, "a test case without ids gets its scenario's");

        // The rules: duplicates kept once (with the higher priority and the notes), questions instead of guesses
        assertEquals(1L, g.testCases.stream().filter(tc -> tc.title.contains("6 MB") || tc.title.contains("oversized")).count(), "the duplicate is dropped");
        Generation.GenCase big = g.testCases.get(1);
        assertEquals("Critical", big.priority);
        assertEquals("Is the file kept in the upload list after it is rejected?", big.notes);
        assertEquals(List.of(1, 2, 3), g.testCases.stream().map(tc -> tc.number).toList(), "numbers have no gaps");
        assertEquals(3, g.questions.size(), "the repeated question is asked once");
        assertEquals("Contradiction", g.questions.get(0).kind);
        assertEquals("BRS 3.1 and BRS 7", g.questions.get(0).source);
        assertEquals("Q-003", g.questions.get(2).id);
        assertEquals(List.of("REQ-002"), g.questions.get(2).requirementIds);
        assertTrue(g.warnings.stream().anyMatch(w -> w.contains("TC 1") && w.contains("successfully")), "vague words are pointed out");
        assertTrue(g.warnings.stream().anyMatch(w -> w.startsWith("4 questions")));
        assertTrue(ai.calls.stream().anyMatch(c -> c.contains("No duplicates") && c.contains("- A valid onboarding sheet uploads")), "the rules and earlier test cases are in the prompt");

        assertEquals("Automation", g.testCases.get(0).execution);
        assertEquals("Repeated every release", g.testCases.get(0).executionReason);
        assertEquals("Manual", g.testCases.get(1).execution);
        assertTrue(ai.calls.stream().anyMatch(c -> c.contains("9. Manual or Automation")), "the AI is asked to decide");
        assertEquals("Manual", svc.setExecution("u1", g.id, 1, "Manual").execution);
        assertEquals("Set by the tester", g.testCases.get(0).executionReason);
        assertThrows(IllegalArgumentException.class, () -> svc.setExecution("u1", fin(svc, "u1"), 1, "Robot"));
        svc.setExecution("u1", g.id, 1, "Automation");

        // Traceability: every requirement covered
        assertTrue(g.traceability().stream().allMatch(Generation.TraceRow::covered));

        DesignExporter ex = new DesignExporter();
        // Test cases, one row per step
        byte[] tcx = ex.testCasesXlsx(g);
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(tcx))) {
            XSSFSheet s = wb.getSheet("Test Cases");
            for (int i = 0; i < DesignExporter.CASE_COLUMNS.size(); i++) {
                assertEquals(DesignExporter.CASE_COLUMNS.get(i), s.getRow(0).getCell(i).getStringCellValue());
            }
            assertEquals("A valid onboarding sheet uploads", s.getRow(1).getCell(1).getStringCellValue());
            assertEquals("1", s.getRow(2).getCell(2).getStringCellValue());
            assertEquals("Open Policy Manager", s.getRow(2).getCell(3).getStringCellValue());
            assertEquals("Landing page shows", s.getRow(2).getCell(4).getStringCellValue());
            assertEquals("Execution Type", s.getRow(0).getCell(5).getStringCellValue());
            assertEquals("Notes", s.getRow(0).getCell(6).getStringCellValue());
            assertEquals("Automation", s.getRow(1).getCell(5).getStringCellValue());
            assertEquals("Manual", s.getRow(4).getCell(5).getStringCellValue(), "no answer means Manual");
            assertEquals("Is the file kept in the upload list after it is rejected?", s.getRow(4).getCell(6).getStringCellValue());
            XSSFSheet q = wb.getSheet("Questions for BA");
            assertEquals("Q-001", q.getRow(5).getCell(0).getStringCellValue());
            assertEquals("TC 2", q.getRow(8).getCell(0).getStringCellValue());
        }
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(ex.testCasesXlsx(g, false)))) {
            assertEquals(1, wb.getNumberOfSheets(), "saved to a project without the questions sheet");
        }
        List<TestCase> back = new ExcelParser().parse(new ByteArrayInputStream(tcx)).testCases;
        assertEquals(g.testCases.size(), back.size(), "the workbook uploads back into the app");
        assertEquals(2, back.get(0).getSteps().size());

        // Traceability matrix workbook
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(ex.traceabilityXlsx(g)))) {
            assertNotNull(wb.getSheet("Traceability Matrix"));
            assertNotNull(wb.getSheet("Test Scenarios"));
            XSSFSheet m = wb.getSheet("Traceability Matrix");
            assertEquals("REQ-001", m.getRow(5).getCell(0).getStringCellValue());
            assertTrue(m.getRow(5).getCell(8).getStringCellValue().startsWith("Covered"));
            assertTrue(m.getRow(5).getCell(7).getStringCellValue().contains("TC 1"));
        }

        // Flow Word document, with the diagram once the browser has sent it
        svc.saveFlowImage("u1", g.id, png(900, 600));
        byte[] doc = ex.flowDocx(g, svc.flowImage("u1", g.id));
        try (XWPFDocument d = new XWPFDocument(new ByteArrayInputStream(doc))) {
            assertTrue(d.getParagraphs().get(0).getText().startsWith("Business Process Flow: Policy onboarding upload"));
            assertEquals(1, d.getAllPictures().size());
            assertEquals("S3", d.getTables().get(0).getRow(3).getCell(0).getText());
            assertTrue(d.getTables().get(0).getRow(3).getCell(4).getText().contains("Yes → S4"));
        }
        int files = 0;
        try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(ex.zip(g, svc.flowImage("u1", g.id))))) {
            while (z.getNextEntry() != null) files++;
        }
        assertEquals(4, files);

        // Saving to a project keeps the workbook and adds the extra details
        SuiteService suites = new SuiteService(mapper, dir.toString(), "u1");
        Generation fin = g;
        Suite suite = suites.importWorkbook("u1", null, DesignExporter.testCasesName(g), tcx, list -> {
            for (int i = 0; i < list.size(); i++) list.get(i).setPreconditions(fin.testCases.get(i).preconditions);
        });
        assertEquals(g.testCases.size(), suite.getTestCases().size());
        assertEquals("Signed in as an administrator", suite.getTestCases().get(0).getPreconditions());
        assertNotNull(suites.original(suite.getId(), "u1"), "the workbook is kept for Download Excel");

        // Private to its owner; survives a restart; retry and delete
        assertTrue(svc.get(g.id, "u2").isEmpty());
        GenerationService again = new GenerationService(mapper, dir.toString(), settings, ai);
        assertEquals(g.testCases.size(), again.owned(g.id, "u1").testCases.size());
        Generation re = again.retry("u1", g.id);
        re = waitFor(again, re.id, "u1");
        assertEquals(Generation.Status.DONE, re.status);
        assertTrue(again.delete("u1", g.id));
        assertFalse(Files.exists(dir.resolve("generations").resolve(g.id + "-input.json")));
    }

    private static List<GenerationService.Upload> docs() throws Exception {
        return List.of(new GenerationService.Upload("BRS.pdf", pdf("The user can upload an onboarding sheet of up to 5 MB.",
                        "Files over 5 MB are rejected with File too large.", "Only signed-in users can upload the file.",
                        "This line makes the document long enough to count as text.", "And so does this one, for the reader.")),
                new GenerationService.Upload("login.png", png(800, 500)));
    }

    @Test
    void longRuns_pauseAndContinueWhereTheyStopped_andUserPromptsChangeTheTestCases() throws Exception {
        Path dir = Files.createTempDirectory("ajm");
        AiSettings settings = settings(dir, "gsk_test_key_that_is_long_enough_123456");
        FakeAi ai = new FakeAi();
        GenerationService svc = new GenerationService(mapper, dir.toString(), settings, ai);
        svc.setMinutesPerRun(0.000001); // pause after every step

        Generation g = svc.start("u1", "Arenaho Muhali", "p1", "Policy upload", "Write test data as file names", docs());
        g = waitFor(svc, g.id, "u1");
        assertEquals(Generation.Status.PAUSED, g.status);
        assertTrue(g.stage.contains("Continue generating"), g.stage);
        assertEquals(1, g.pictureNotes.size(), "the picture was read before it paused " + g.stage);
        int runs = 1;
        while (g.status == Generation.Status.PAUSED && runs < 20) {
            g = waitFor(svc, svc.continueRun("u1", g.id).id, "u1");
            runs++;
        }
        assertEquals(Generation.Status.DONE, g.status, g.error);
        assertTrue(runs >= 6, "it paused at each step: " + runs + " runs");
        // Nothing was asked twice: one picture, one part of requirements, one flow (plus its JSON retry), one scenarios call, one of each per scenario
        assertEquals((long) g.pictureNotes.size(), ai.calls.stream().filter(c -> c.startsWith("This picture is")).count(), "picture calls");
        assertEquals(1L, ai.calls.stream().filter(c -> c.contains("Extract every testable requirement")).count(), "requirement calls");
        assertEquals(2L, ai.calls.stream().filter(c -> c.contains("Draw the end-to-end")).count());
        assertEquals(1L, ai.calls.stream().filter(c -> c.contains("Group the testing")).count(), "scenario calls");
        assertEquals((long) g.scenarios.size(), ai.calls.stream().filter(c -> c.contains("Write the manual test cases")).count());
        assertEquals((long) g.scenarios.size(), ai.calls.stream().filter(c -> c.contains("Review these test cases against all 9 rules")).count(), "rule check calls");
        assertEquals(3, g.testCases.size());
        assertTrue(ai.calls.stream().filter(c -> c.contains("Draw the end-to-end")).allMatch(c -> c.contains("Write test data as file names")),
                "the user's instructions go to every stage");
        assertThrows(IllegalArgumentException.class, () -> svc.continueRun("u1", fin(svc, "u1")));
        assertThrows(IllegalArgumentException.class, () -> svc.pause("u1", fin(svc, "u1"))); // pausing needs it to be running

        // The user's own prompt after the test cases are written
        assertThrows(IllegalArgumentException.class, () -> svc.refine("u1", "A", fin(svc, "u1"), "  ", null));
        assertThrows(IllegalArgumentException.class, () -> svc.refine("u1", "A", fin(svc, "u1"), "x", "TS_77"));
        List<String> before = g.testCases.stream().map(tc -> tc.title).toList();
        g = svc.refine("u1", "Maria Doe", g.id, "Add a test for an empty file", null);
        g = waitFor(svc, g.id, "u1");
        assertEquals(Generation.Status.DONE, g.status);
        Generation.PromptEntry pe = g.prompts.get(0);
        assertEquals("DONE", pe.status, pe.error);
        assertEquals("Maria Doe", pe.by);
        assertTrue(pe.reply.startsWith("Renamed TC 2"));
        assertEquals(2, pe.added);
        assertEquals(1, pe.changed);
        assertEquals(1, pe.removed);
        assertEquals(List.of("A valid onboarding sheet uploads", "Goes to the first scenario of the batch", "A 6 MB onboarding file is rejected", "An empty file is rejected"),
                g.testCases.stream().map(tc -> tc.title).toList(), "in scenario order");
        assertEquals(List.of(1, 2, 3, 4), g.testCases.stream().map(tc -> tc.number).toList());
        assertEquals("TS_01", g.testCases.get(1).scenarioId, "an unknown scenario goes to the first in the batch");
        assertTrue(g.questions.stream().anyMatch(q -> q.question.startsWith("What message shows for an empty file")));
        assertTrue(ai.calls.stream().anyMatch(c -> c.contains("Add a test for an empty file") && c.contains("No duplicates")), "the rules come with the prompt");

        // A prompt that fails changes nothing
        g = waitFor(svc, svc.refine("u1", "A", g.id, "break it", "TS_02").id, "u1");
        assertEquals("FAILED", g.prompts.get(1).status);
        assertEquals(4, g.testCases.size());

        // Undo puts the test cases back as they were before the last change
        g = svc.undo("u1", g.id);
        assertEquals(before, g.testCases.stream().map(tc -> tc.title).toList());
        assertEquals("UNDONE", g.prompts.get(0).status);
        assertThrows(IllegalArgumentException.class, () -> svc.undo("u1", fin(svc, "u1")));

        // Updated requirements (a file and pasted text): new, changed and no-longer-applicable requirements
        assertThrows(IllegalArgumentException.class, () -> svc.changeRequirements("u1", "A", fin(svc, "u1"), " ", List.of()));
        g = svc.changeRequirements("u1", "Thabo Nkosi", g.id, "Section 5 (sign-in) is out of scope now.",
                List.of(new GenerationService.Upload("BRS v2.txt", "3.2 Files over 10 MB are rejected.\n4.1 Each upload is listed in Upload history.".getBytes())));
        g = waitFor(svc, g.id, "u1");
        Generation.PromptEntry ch = g.prompts.get(g.prompts.size() - 1);
        assertEquals("DONE", ch.status, ch.error);
        assertEquals("requirements", ch.kind);
        assertEquals(List.of("BRS v2.txt"), ch.files);
        assertEquals(1, ch.requirementsNew);
        assertEquals(1, ch.requirementsChanged);
        assertEquals(1, ch.requirementsNotApplicable, "an unknown id is ignored");
        assertEquals("Changed", g.requirements.get(1).status);
        assertTrue(g.requirements.get(1).description.contains("10 MB"));
        assertEquals("Not applicable", g.requirements.get(2).status);
        assertEquals("BRS v2 removes the sign-in check", g.requirements.get(2).changeNote);
        assertEquals("REQ-004", g.requirements.get(3).id);
        assertEquals("New", g.requirements.get(3).status);
        assertEquals(4, g.scenarios.size(), "the new requirement gets its own scenario");
        assertEquals(List.of("REQ-004"), g.scenarios.get(3).requirementIds);
        assertEquals(List.of("A valid onboarding sheet uploads", "An 11 MB file is rejected", "A file of exactly 10 MB is accepted", "The upload appears in Upload history"),
                g.testCases.stream().map(tc -> tc.title).toList());
        assertTrue(g.testCases.stream().noneMatch(tc -> tc.requirementIds.contains("REQ-003")), "no test case points at a requirement that no longer applies");
        assertEquals(1, ch.added);
        assertEquals(2, ch.changed);
        assertTrue(ai.calls.stream().anyMatch(c -> c.contains("REQ-003 no longer applies") && c.contains("Also from the test analyst: Section 5")),
                "the test case prompt lists the changes and the user's note");
        assertTrue(ai.calls.stream().anyMatch(c -> c.contains("Compare the updated material") && c.contains("Upload history") && c.contains("out of scope now")));
        Generation.TraceRow na = g.traceability().get(2);
        assertTrue(na.notApplicable());
        assertTrue(g.warnings.stream().noneMatch(w -> w.contains("no test case yet")), "not-applicable requirements don't count as uncovered");
        assertTrue(g.questions.stream().anyMatch(q -> q.question.startsWith("Does the 10 MB limit")));
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(new DesignExporter().traceabilityXlsx(g)))) {
            XSSFSheet m = wb.getSheet("Traceability Matrix");
            assertEquals("Not applicable", m.getRow(7).getCell(8).getStringCellValue());
            assertTrue(m.getRow(6).getCell(9).getStringCellValue().startsWith("Changed: BRS v2 section 3.2"));
        }
        // Undo puts the requirements back too
        g = svc.undo("u1", g.id);
        assertEquals(3, g.requirements.size());
        assertNull(g.requirements.get(1).status);
        assertEquals(3, g.scenarios.size());
        // Material with no changes leaves everything alone
        g = waitFor(svc, svc.changeRequirements("u1", "A", g.id, "nothing new here", List.of()).id, "u1");
        assertTrue(g.prompts.get(g.prompts.size() - 1).reply.startsWith("No new, changed"));
        assertEquals(3, g.requirements.size());

        // An app restart while running leaves it paused, ready to continue
        Path f = dir.resolve("generations").resolve(g.id + ".json");
        Files.writeString(f, Files.readString(f).replace("\"status\" : \"DONE\"", "\"status\" : \"RUNNING\""));
        GenerationService again = new GenerationService(mapper, dir.toString(), settings, ai);
        assertEquals(Generation.Status.PAUSED, again.owned(g.id, "u1").status);
        assertTrue(again.owned(g.id, "u1").stage.contains("restarted"));
    }

    /** Runs a generation to the end with the given stand-in AI. */
    private Generation generate(GenerationService svc) throws Exception {
        Generation g = svc.start("u1", "A", "p1", "Policy upload", "Write test data as file names", docs());
        return waitFor(svc, g.id, "u1");
    }

    private GenerationService service(FakeAi ai) throws Exception {
        Path dir = Files.createTempDirectory("ajm");
        return new GenerationService(mapper, dir.toString(), settings(dir, "gsk_test_key_that_is_long_enough_123456"), ai);
    }

    @Test
    void casePrompt_carriesTheOpenQuestionsExamplesAndCoverageRule() throws Exception {
        FakeAi ai = new FakeAi();
        Generation g = generate(service(ai));
        assertEquals(Generation.Status.DONE, g.status, g.error);

        // A question from reading the documents is linked to the requirements it affects, by title
        assertEquals(List.of("REQ-002"), g.questions.get(0).requirementIds);

        List<String> casePrompts = ai.calls.stream().filter(c -> c.contains("Write the manual test cases")).toList();
        String contradiction = "Q-001 [Contradiction] Section 3.1 says the limit is 5 MB but section 7 says 10 MB. Which is right? (source: BRS 3.1 and BRS 7) (affects REQ-002)";
        assertFalse(casePrompts.get(0).contains(contradiction), "it isn't about the first scenario's requirement");
        assertTrue(casePrompts.get(1).contains(contradiction), "the scenario it affects sees it");
        assertTrue(casePrompts.get(1).contains("Don't write a test case, step or test data for a value or behaviour that an open question disputes"));
        assertTrue(casePrompts.get(0).contains("Q-002 [Unclear] What message is shown when the file is empty?"), "a question not linked to a requirement goes to every scenario");
        for (String p : casePrompts) {
            assertTrue(p.contains("Write a test case for every testable rule"));
            for (String rule : List.of("Rule 4. DON'T", "Rule 5. DON'T", "Rule 7. Section", "Rule 8. DON'T")) assertTrue(p.contains(rule), rule);
        }
    }

    @Test
    void ruleCheck_replacesTheTestCases_andSeesEverythingItNeeds() throws Exception {
        FakeAi ai = new FakeAi();
        ai.ruleCheck = prompt -> prompt.contains("Test scenario TS_02") ? """
                {"testCases": [{"title": "A file over 5 MB is rejected", "category": "Negative", "priority": "High", "testData": "big.xlsx (6 MB)",
                   "requirementIds": ["REQ-002"], "steps": [{"action": "Upload big.xlsx", "expected": "'File too large' is shown"}, {"action": "Open the upload list", "expected": "big.xlsx is not listed"}],
                   "notes": "Is the file kept in the upload list after it is rejected?", "execution": "Automation", "executionReason": "Validation check"}],
                 "questions": [{"question": "Which limit applies to a file of exactly 5 MB?", "kind": "Contradiction", "source": "BRS 3.1 and BRS 7"}]}"""
                : FakeAi.passRuleCheck(prompt);
        Generation g = generate(service(ai));
        assertEquals(Generation.Status.DONE, g.status, g.error);

        assertEquals(List.of("A valid onboarding sheet uploads", "A file over 5 MB is rejected"), g.testCases.stream().map(tc -> tc.title).toList());
        Generation.GenCase fixed = g.testCases.get(1);
        assertEquals(2, fixed.number);
        assertEquals("TS_02", fixed.scenarioId);
        assertEquals("Is the file kept in the upload list after it is rejected?", fixed.notes, "the Notes column survives");
        assertEquals("Automation", fixed.execution);
        assertTrue(g.testCases.stream().noneMatch(tc -> tc.title.contains("exactly 5 MB")), "the disputed test case is gone");
        Generation.Question raised = g.questions.stream().filter(q -> q.question.startsWith("Which limit applies")).findFirst().orElseThrow();
        assertEquals("Contradiction", raised.kind);
        assertEquals("TS_02", raised.scenarioId);
        assertEquals(List.of("REQ-002"), raised.requirementIds);
        assertTrue(g.uncheckedScenarios.isEmpty());

        String check = ai.calls.stream().filter(c -> c.contains("Review these test cases") && c.contains("Test scenario TS_02")).findFirst().orElseThrow();
        assertTrue(check.contains("9. Manual or Automation") && check.contains("Rule 8. DON'T"), "all the rules and the examples");
        assertTrue(check.contains("Q-001 [Contradiction]"), "the open questions");
        assertTrue(check.contains("Is there a limit on the number of files?"), "the questions just raised");
        assertTrue(check.contains("- A valid onboarding sheet uploads"), "the earlier test cases, for duplicates");
        assertTrue(check.contains("REQ-003: Sign in before uploading"), "the other requirements, for set-up steps");
        assertTrue(check.contains("Write test data as file names"), "the user's instructions");
        assertTrue(check.contains("A file of exactly 5 MB is accepted"), "the test cases to check");
    }

    @Test
    void ruleCheck_thatFails_keepsTheTestCasesAsWritten() throws Exception {
        List<Function<String, String>> failures = List.of(
                p -> { throw new AiClient.AiException("Groq error 500: busy"); },
                p -> { throw new AiClient.AiException("TOO_LONG"); },
                p -> { throw new IllegalStateException("something unexpected"); },
                p -> "Sorry, I can't do that",
                p -> "{\"reply\": \"no test cases\"}",
                p -> "{\"testCases\": [{\"title\": \"No steps at all\"}]}");
        List<String> expected = null;
        for (Function<String, String> failure : failures) {
            FakeAi ai = new FakeAi();
            ai.ruleCheck = p -> p.contains("Test scenario TS_02") ? failure.apply(p) : FakeAi.passRuleCheck(p);
            GenerationService svc = service(ai);
            Generation g = generate(svc);
            assertEquals(Generation.Status.DONE, g.status, g.error);
            assertEquals(3, g.testCases.size());
            List<String> titles = g.testCases.stream().map(tc -> tc.title).toList();
            if (expected == null) expected = titles;
            assertEquals(expected, titles);
            assertEquals(List.of("TS_02"), g.uncheckedScenarios);
            assertEquals(1L, g.warnings.stream().filter(w -> w.startsWith("The rule check didn't finish for TS_02")).count(), g.warnings.toString());
            assertTrue(g.questions.stream().anyMatch(q -> q.question.startsWith("Is there a limit")), "the scenario's own questions are kept");
            // Start over clears it, once the check works again
            ai.ruleCheck = FakeAi::passRuleCheck;
            g = waitFor(svc, svc.retry("u1", g.id).id, "u1");
            assertTrue(g.uncheckedScenarios.isEmpty());
            assertTrue(g.warnings.stream().noneMatch(w -> w.startsWith("The rule check")));
        }
    }

    @Test
    void ruleCheck_mayRemoveEverythingOnlyWithAQuestionSayingWhy() throws Exception {
        // No question anywhere for the scenario: an empty list isn't believed
        FakeAi ai = new FakeAi() {
            @Override
            public String json(String model, String system, String user, List<String> images, int maxTokens, Consumer<String> waiting) {
                String answer = super.json(model, system, user, images, maxTokens, waiting);
                return user.contains("Extract every testable requirement") ? answer.replaceAll("(?s)\"questions\": \\[.*\\]", "\"questions\": []") : answer;
            }
        };
        ai.ruleCheck = p -> p.contains("Test scenario TS_01") ? "{\"testCases\": []}" : FakeAi.passRuleCheck(p);
        Generation g = generate(service(ai));
        assertEquals(List.of("TS_01"), g.uncheckedScenarios);
        assertEquals("A valid onboarding sheet uploads", g.testCases.get(0).title);

        // The scenario is disputed: the empty list stands
        FakeAi disputed = new FakeAi();
        disputed.ruleCheck = p -> p.contains("Test scenario TS_02") ? "{\"testCases\": []}" : FakeAi.passRuleCheck(p);
        g = generate(service(disputed));
        assertEquals(Generation.Status.DONE, g.status, g.error);
        assertTrue(g.uncheckedScenarios.isEmpty());
        assertTrue(g.testCases.stream().noneMatch(tc -> "TS_02".equals(tc.scenarioId)));
    }

    @Test
    void pausingDuringTheRuleCheck_carriesOnFromThatScenario() throws Exception {
        FakeAi ai = new FakeAi();
        GenerationService svc = service(ai);
        boolean[] paused = {false};
        ai.ruleCheck = p -> {
            if (!paused[0] && p.contains("Test scenario TS_02")) {
                paused[0] = true;
                svc.pause("u1", svc.list("u1", null).get(0).id);
                ai.waiting.accept("Waiting for Groq's free-plan limit (10s)…"); // where a pause lands while waiting on Groq
            }
            return FakeAi.passRuleCheck(p);
        };
        Generation g = generate(svc);
        assertEquals(Generation.Status.PAUSED, g.status, g.error);
        assertEquals(1, g.scenariosWritten);
        assertEquals(1, g.testCases.size(), "nothing unchecked was kept");
        assertTrue(g.uncheckedScenarios.isEmpty(), "a pause isn't a failed check");

        g = waitFor(svc, svc.continueRun("u1", g.id).id, "u1");
        assertEquals(Generation.Status.DONE, g.status, g.error);
        assertEquals(3, g.testCases.size());
        assertEquals(List.of(1, 2, 3), g.testCases.stream().map(tc -> tc.number).toList());
        assertTrue(g.uncheckedScenarios.isEmpty());
    }

    @Test
    void answerSize_leavesRoomForThePromptUnderThePlanLimit() throws Exception {
        List<Integer> sizes = Collections.synchronizedList(new ArrayList<>());
        List<Integer> promptChars = Collections.synchronizedList(new ArrayList<>());
        FakeAi ai = new FakeAi() {
            @Override
            public String json(String model, String system, String user, List<String> images, int maxTokens, Consumer<String> waiting) {
                if (user.contains("Write the manual test cases") || user.contains("Review these test cases")) {
                    sizes.add(maxTokens);
                    promptChars.add(system.length() + user.length());
                }
                return super.json(model, system, user, images, maxTokens, waiting);
            }
        };
        assertEquals(Generation.Status.DONE, generate(service(ai)).status);
        assertEquals(6, sizes.size());
        for (int i = 0; i < sizes.size(); i++) {
            assertTrue(sizes.get(i) >= 3000, "enough room for an answer: " + sizes.get(i));
            assertTrue(sizes.get(i) + promptChars.get(i) / 4 <= 7500, "prompt and answer fit: " + sizes.get(i) + " + " + promptChars.get(i) / 4);
        }
    }

    private static String fin(GenerationService svc, String owner) {
        return svc.list(owner, null).get(0).id;
    }

    @Test
    void failures_areReportedClearly() throws Exception {
        Path dir = Files.createTempDirectory("ajm");
        AiSettings settings = settings(dir, "");
        AiClient broken = (model, system, user, images, maxTokens, waiting) -> { throw new AiClient.AiException("Groq refused the API key (401)."); };
        GenerationService svc = new GenerationService(mapper, dir.toString(), settings, broken);
        assertThrows(IllegalArgumentException.class, () -> svc.start("u1", "A", "p1", " ", "x", List.of()));
        assertThrows(IllegalArgumentException.class, () -> svc.start("u1", "A", "p1", "Name", " ", List.of()));
        Generation g = svc.start("u1", "A", "p1", "Pasted only", "The user can reset their password by email.", List.of());
        g = waitFor(svc, g.id, "u1");
        assertEquals(Generation.Status.FAILED, g.status);
        assertEquals("Groq refused the API key (401).", g.error);

        // The real client explains a missing key without calling Groq
        GroqClient groq = new GroqClient(() -> "", mapper);
        AiClient.AiException e = assertThrows(AiClient.AiException.class, () -> groq.json("m", "s", "u", List.of(), 10, null));
        assertTrue(e.getMessage().contains("No Groq API key"));

    }

    @Test
    void keys_comeFromTheKeysFile() throws Exception {
        Path dir = Files.createTempDirectory("ajm");
        Path file = dir.resolve("keys.properties");
        AiSettings settings = new AiSettings(new KeyFile(file.toString()), "");

        // No file yet: no key, and the default models
        assertEquals("", settings.apiKey());
        assertEquals(AiSettings.DEFAULT_TEXT_MODEL, settings.textModel());

        // A file added or changed while the app is running is picked up without a restart
        Files.writeString(file, "# a comment\ngroq.api-key =  gsk_from_the_file \ngroq.vision-model=my/vision\nother.key=abc\n");
        assertEquals("gsk_from_the_file", settings.apiKey());
        assertEquals("my/vision", settings.visionModel());
        assertEquals(AiSettings.DEFAULT_TEXT_MODEL, settings.textModel());
        assertEquals("abc", new KeyFile(file.toString()).get("other.key"), "the file holds any other keys too");
        Files.writeString(file, "groq.api-key=gsk_changed\n");
        Files.setLastModifiedTime(file, java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis() + 5000));
        assertEquals("gsk_changed", settings.apiKey());

        // The file wins; the server setting is only used when the file has no key
        assertEquals("gsk_changed", new AiSettings(new KeyFile(file.toString()), "gsk_server").apiKey());
        assertEquals("gsk_server", new AiSettings(new KeyFile(dir.resolve("none.properties").toString()), "gsk_server").apiKey());
    }

    private static AiSettings settings(Path dir, String key) throws Exception {
        Path file = dir.resolve("keys.properties");
        Files.writeString(file, "groq.api-key=" + key + "\n");
        return new AiSettings(new KeyFile(file.toString()), "");
    }

    @Test
    void longDocuments_areSplitIntoChunks() {
        String big = "Requirement line about uploading files.\n".repeat(1000); // ~40,000 characters
        List<String> chunks = invokeChunks(List.<String[]>of(new String[]{"BRS.pdf", big}, new String[]{"API.yaml", "paths: {}"}));
        assertTrue(chunks.size() >= 4, "split into " + chunks.size());
        assertTrue(chunks.stream().allMatch(c -> c.length() <= 12_500));
        assertTrue(chunks.get(1).contains("=== Document: BRS.pdf (continued) ==="));
        assertTrue(chunks.get(chunks.size() - 1).contains("API.yaml"));
    }

    @SuppressWarnings("unchecked")
    private static List<String> invokeChunks(List<String[]> texts) {
        try {
            var m = GenerationService.class.getDeclaredMethod("chunks", List.class);
            m.setAccessible(true);
            return (List<String>) m.invoke(null, texts);
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException(e);
        }
    }

    // ---- Item 1: Egoli's broken JSON is repaired, retried in smaller pieces, and never loses work ----

    @Test
    void cutOffTestCases_areRepaired_keepingOnlyFinishedCases() throws Exception {
        boolean[] once = {true};
        FakeAi ai = new FakeAi() {
            @Override
            public String json(String model, String system, String user, List<String> images, int maxTokens, Consumer<String> waiting) {
                if (user.contains("Write the manual test cases") && user.contains("Reject a large file") && once[0]) {
                    once[0] = false;
                    calls.add(user);
                    throw new AiClient.JsonFailedException("Egoli returned an answer that wasn't complete.", """
                            {"testCases": [
                              {"title": "A 6 MB file is rejected", "category": "Negative", "priority": "High", "requirementIds": ["REQ-002"],
                               "steps": [{"action": "Choose big.xlsx", "expected": "File is selected"}, {"action": "Click Upload", "expected": "'File too large' is shown"}]},
                              {"title": "A file of exactly 5 MB is acce""");
                }
                return super.json(model, system, user, images, maxTokens, waiting);
            }
        };
        Generation g = generate(service(ai));
        assertEquals(Generation.Status.DONE, g.status, g.error);
        List<String> large = g.testCases.stream().filter(c -> "TS_02".equals(c.scenarioId)).map(c -> c.title).toList();
        assertEquals(List.of("A 6 MB file is rejected"), large, "the finished case is kept, the half-written one is dropped");
        assertEquals(1L, ai.calls.stream().filter(c -> c.contains("Write the manual test cases") && c.contains("Reject a large file")).count(),
                "a repaired answer needs no second call");
    }

    @Test
    void emptyRequirementsAnswer_isAskedAgainInHalves() throws Exception {
        boolean[] once = {true};
        FakeAi ai = new FakeAi() {
            @Override
            public String json(String model, String system, String user, List<String> images, int maxTokens, Consumer<String> waiting) {
                if (user.contains("Extract every testable requirement") && once[0]) {
                    once[0] = false;
                    calls.add(user);
                    throw new AiClient.JsonFailedException("Egoli returned an answer that wasn't complete.", "");
                }
                return super.json(model, system, user, images, maxTokens, waiting);
            }
        };
        Generation g = generate(service(ai));
        assertEquals(Generation.Status.DONE, g.status, g.error);
        List<String> asks = ai.calls.stream().filter(c -> c.contains("Extract every testable requirement")).toList();
        assertEquals(3, asks.size(), "one failed call, then one per half");
        String material = between(asks.get(0)), one = between(asks.get(1)), two = between(asks.get(2));
        assertTrue(one.length() < material.length() && two.length() < material.length() && !one.equals(two), "each half has part of the material:\n" + one + "\n---\n" + two);
        assertEquals(3, g.requirements.size(), "the halves are merged without duplicates");
        assertTrue(g.splitLevels.isEmpty());
    }

    private static String between(String prompt) {
        return prompt.substring(prompt.indexOf("<<<"), prompt.indexOf(">>>"));
    }

    @Test
    void aPartThatKeepsFailing_keepsTheWork_andContinueTriesSmallerPieces() throws Exception {
        boolean[] broken = {true};
        FakeAi ai = new FakeAi() {
            @Override
            public String json(String model, String system, String user, List<String> images, int maxTokens, Consumer<String> waiting) {
                if (user.contains("Group the testing into test scenarios") && broken[0]) {
                    calls.add(user);
                    throw new AiClient.JsonFailedException("Egoli returned an answer that wasn't complete.", "{\"scenarios\": [{\"name\": \"Up");
                }
                return super.json(model, system, user, images, maxTokens, waiting);
            }
        };
        GenerationService svc = service(ai);
        Generation g = generate(svc);
        assertEquals(Generation.Status.FAILED, g.status);
        assertTrue(g.error.startsWith("Egoli returned an incomplete answer for part 1 of 1. Your work so far is kept. "
                + "Continue generating will try this part again in smaller pieces."), g.error);
        assertFalse(g.error.contains("Groq") || g.error.contains("{"), g.error);
        assertEquals(3, g.requirements.size(), "requirements kept");
        assertFalse(g.flow.isEmpty(), "flow kept");
        assertTrue(g.splitLevels.getOrDefault("scenarios", 0) >= 1, g.splitLevels.toString());
        assertEquals(4L, ai.calls.stream().filter(c -> c.contains("Group the testing")).count(), "one call and 3 retries, no more");

        broken[0] = false;
        ai.calls.clear();
        g = waitFor(svc, svc.continueRun("u1", g.id).id, "u1");
        assertEquals(Generation.Status.DONE, g.status, g.error);
        assertEquals(0L, ai.calls.stream().filter(c -> c.contains("Extract every testable requirement") || c.contains("Draw the end-to-end")).count(),
                "finished stages are not asked again");
        String first = ai.calls.stream().filter(c -> c.contains("Group the testing")).findFirst().orElseThrow();
        String reqs = first.substring(first.indexOf("Requirements:"), first.indexOf("Group the testing"));
        long listed = reqs.lines().filter(l -> l.startsWith("REQ-")).count();
        assertTrue(listed >= 1 && listed < g.requirements.size(), "the first call after Continue has only some requirements:\n" + reqs);
        assertTrue(g.splitLevels.isEmpty());
        assertFalse(g.testCases.isEmpty());
    }

    @Test
    void rateLimitPauses_areShownAndTheRunCarriesOn() throws Exception {
        List<String> said = Collections.synchronizedList(new ArrayList<>());
        boolean[] once = {true};
        FakeAi ai = new FakeAi() {
            @Override
            public String json(String model, String system, String user, List<String> images, int maxTokens, Consumer<String> waiting) {
                if (user.contains("Group the testing") && once[0]) {
                    once[0] = false;
                    waiting.accept("Pausing 15s for Egoli's free-plan limit – it carries on by itself");
                }
                return super.json(model, system, user, images, maxTokens, waiting);
            }
        };
        GenerationService svc = service(ai);
        Generation g = svc.start("u1", "A", "p1", "Policy upload", "", docs());
        for (int i = 0; i < 200 && g.status != Generation.Status.DONE && g.status != Generation.Status.FAILED; i++) {
            g = svc.owned(g.id, "u1");
            if (g.stage != null && g.stage.contains("Pausing 15s")) said.add(g.stage);
            Thread.sleep(20);
        }
        assertEquals(Generation.Status.DONE, g.status, g.error);
        assertFalse(g.stage.contains("Pausing"), "the pause message goes away: " + g.stage);
    }

    /** The live progress screen: stages, waits, retries and scenarios come from what really happens. */
    @Test
    void progress_showsTheStageTheWaitTheRetryAndEachScenario() throws Exception {
        java.util.concurrent.Semaphore go = new java.util.concurrent.Semaphore(0), there = new java.util.concurrent.Semaphore(0);
        boolean[] broken = {false};
        FakeAi ai = new FakeAi() {
            void hold() {
                there.release();
                go.acquireUninterruptibly();
            }

            @Override
            public String json(String model, String system, String user, List<String> images, int maxTokens, Consumer<String> waiting) {
                if (user.contains("Group the testing")) {
                    waiting.accept("Pausing 15s for Egoli's free-plan limit – it carries on by itself");
                    hold();
                } else if (user.contains("Write the manual test cases") && user.contains("Reject a large file")) {
                    if (!broken[0]) {
                        broken[0] = true;
                        throw new AiClient.JsonFailedException("Egoli returned an answer that wasn't complete.", "");
                    }
                    hold();
                }
                return super.json(model, system, user, images, maxTokens, waiting);
            }
        };
        GenerationService svc = service(ai);
        String id = svc.start("u1", "A", "p1", "Policy upload", "", docs()).id;

        assertTrue(there.tryAcquire(20, java.util.concurrent.TimeUnit.SECONDS));
        GenerationProgress p = svc.progress("u1", id);
        assertEquals(2, p.stage(), "the traceability matrix");
        assertTrue(p.waitSeconds() > 0 && p.waitSeconds() <= 15, "seconds left: " + p.waitSeconds());
        assertTrue(p.waitForLimit());
        assertEquals("Building the traceability matrix (test scenarios)", p.doing(), "without the wait");
        assertEquals(3, p.requirements());
        assertEquals(2, p.documents());
        assertEquals(0, p.retryAttempt());
        assertThrows(java.util.NoSuchElementException.class, () -> svc.progress("u2", id), "only its owner");
        go.release();

        assertTrue(there.tryAcquire(20, java.util.concurrent.TimeUnit.SECONDS));
        p = svc.progress("u1", id);
        assertEquals(3, p.stage());
        assertEquals("Reject a large file", p.scenario());
        assertEquals(0, p.waitSeconds());
        assertEquals(1, p.retryAttempt());
        assertEquals(3, p.retryOf());
        assertEquals(1, p.scenariosFinished());
        assertEquals(List.of("done", "active"), p.scenarios().stream().limit(2).map(GenerationProgress.ScenarioProgress::state).toList());
        assertEquals(List.of("A valid onboarding sheet uploads"), p.scenarios().get(0).testCases());
        svc.pause("u1", id);
        assertTrue(svc.progress("u1", id).pausing());
        go.release(10);

        assertEquals(Generation.Status.PAUSED, waitFor(svc, id, "u1").status);
        p = svc.progress("u1", id);
        assertEquals("PAUSED", p.status());
        assertFalse(p.pausing());
        assertEquals(0, p.retryAttempt());
        svc.continueRun("u1", id);
        assertEquals(Generation.Status.DONE, waitFor(svc, id, "u1").status);
        p = svc.progress("u1", id);
        assertEquals(5, p.stage());
        assertEquals(100, p.percent());
        assertTrue(p.scenarios().stream().allMatch(x -> "done".equals(x.state())));
        assertFalse(mapper.writeValueAsString(svc.owned(id, "u1")).contains("retryAttempt"), "waits and retries are never saved");
    }

    // ---- Item 1B: generated test cases go straight into Test management ----

    private static final String KEY = "gsk_test_key_that_is_long_enough_123456";

    private record Tm(SuiteService suites, GenerationService gens, ProjectDesignService designs, String home) {}

    private Tm tm(FakeAi ai) throws Exception {
        Path dir = Files.createTempDirectory("ajm-tm");
        SuiteService suites = new SuiteService(mapper, dir.toString(), "u1");
        String home = suites.createProject("u1", "Home").getId();
        GenerationService gens = new GenerationService(mapper, dir.toString(), settings(dir, KEY), ai);
        ProjectDesignService designs = new ProjectDesignService(mapper, dir.toString(), suites, gens);
        gens.whenDone(designs);
        return new Tm(suites, gens, designs, home);
    }

    private static Map<String, TestCase> byGeneratedId(SuiteService suites, String projectId) {
        Map<String, TestCase> out = new java.util.LinkedHashMap<>();
        for (Suite s : suites.suitesIn("u1", projectId)) {
            for (TestCase tc : s.getTestCases()) {
                String key = tc.getOtherFields().get(ProjectDesignService.GENERATED_ID);
                assertNull(out.put(key, tc), "no duplicates: " + key);
            }
        }
        return out;
    }

    private static String suiteOf(SuiteService suites, String projectId, TestCase tc) {
        return suites.suitesIn("u1", projectId).stream().filter(s -> s.getTestCases().contains(tc)).findFirst().orElseThrow().getId();
    }

    @Test
    void aFinishedGenerationBecomesATestManagementProject_andRunningItAgainUpdatesItWithoutDuplicates() throws Exception {
        boolean[] second = {false};
        FakeAi ai = new FakeAi() {
            @Override
            public String json(String model, String system, String user, List<String> images, int maxTokens, Consumer<String> waiting) {
                if (second[0] && user.contains("Write the manual test cases")) {
                    calls.add(user);
                    return user.contains("Reject a large file") ? """
                            {"testCases": [{"title": "A 6 MB file is refused", "category": "Negative", "priority": "High", "requirementIds": ["REQ-002"],
                              "steps": [{"action": "Choose big.xlsx", "expected": "File is selected"}, {"action": "Click Upload", "expected": "'File too large' is shown"}]}]}"""
                            : """
                            {"testCases": [{"title": "A valid onboarding sheet uploads in one go", "category": "Positive", "priority": "Critical",
                              "preconditions": "Signed in as an administrator", "testData": "onboarding.xlsx (1 MB)", "requirementIds": ["REQ-001"],
                              "steps": [{"action": "Open Policy Manager", "expected": "Landing page shows"}, {"action": "Upload onboarding.xlsx", "expected": "Uploaded successfully"}]}]}""";
                }
                return super.json(model, system, user, images, maxTokens, waiting);
            }
        };
        Tm t = tm(ai);
        Generation g = waitFor(t.gens(), t.gens().start("u1", "Arenaho Muhali", t.home(), "Leave request", "Write test data as file names", docs()).id, "u1");
        assertEquals(Generation.Status.DONE, g.status, g.error);
        assertNull(g.tmError);
        String pid = g.tmProjectId;
        assertEquals("Leave request", t.suites().project(pid, "u1").orElseThrow().getName(), "a new project named after the test design");
        assertEquals(List.of("TS_01 Upload a valid file", "TS_02 Reject a large file"),
                t.suites().suitesIn("u1", pid).stream().map(Suite::getName).sorted().toList(), "one suite per scenario");
        assertEquals("Project created in Test management – 3 test cases in 2 suites", g.tmMessage);
        assertTrue(g.stage.endsWith(g.tmMessage), g.stage);

        // the matrix as Excel and PDF, and a hand-made link to a requirement counts straight away
        ProjectDesignService.Matrix unlinked = t.designs().matrix("u1", pid);
        Suite linked = t.suites().suitesIn("u1", pid).get(0);
        TestCase own = t.suites().addCase("u1", linked.getId(), new SuiteService.CaseEdit(null, "Written by hand", null, null, null, null, null, List.of()), null, "A");
        t.suites().linkRequirements("u1", linked.getId(), own.getNumber(), List.of("REQ-003", " REQ-003 "));
        assertThrows(IllegalArgumentException.class, () -> t.suites().linkRequirements("u1", linked.getId(), own.getNumber(), List.of("not an id")));
        ProjectDesignService.Matrix after = t.designs().matrix("u1", pid);
        assertEquals(unlinked.rows().get(2).testCases().size() + 1, after.rows().get(2).testCases().size());
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(new DesignExporter().projectMatrixXlsx("Leave request", after)))) {
            assertEquals("REQ-001", wb.getSheetAt(0).getRow(4).getCell(0).getStringCellValue());
            assertTrue(wb.getSheetAt(0).getRow(4).getCell(6).getStringCellValue().startsWith("Not run"));
        }
        List<ProjectDesignService.MatrixRow> many = new ArrayList<>(after.rows()); // long rows go on over the page
        List<ProjectDesignService.MatrixCase> cases = new ArrayList<>();
        for (int i = 1; i <= 90; i++) cases.add(new ProjectDesignService.MatrixCase("s", i, null, "Test case number " + i + " – naïve 日本", "Passed"));
        for (int n : new int[]{20, 41, 42, 43, 44, 45, 90}) many.add(new ProjectDesignService.MatrixRow("REQ-" + n, "Many test cases", "", "BRS", "", false, cases.subList(0, n)));
        try (PDDocument doc = PDDocument.load(new DesignPdf().matrix("Leave request", new ProjectDesignService.Matrix(1, 10, 9, 90, many)))) {
            String text = new org.apache.pdfbox.text.PDFTextStripper().getText(doc);
            assertTrue(text.contains("Traceability matrix – Leave request") && text.contains("REQ-001") && text.contains("TC 90 Test case number 90"), text.substring(0, 300));
            assertTrue(doc.getNumberOfPages() > 5);
        }
        try (PDDocument doc = PDDocument.load(new DesignPdf().picture("Business process flow", png(900, 600)))) {
            assertEquals(1, doc.getNumberOfPages());
        }
        assertThrows(IllegalArgumentException.class, () -> new DesignPdf().picture("x", "not a picture".getBytes()));
        t.suites().deleteCase("u1", linked.getId(), own.getNumber());

        // every test case exactly as generated, with its requirement ids
        Map<String, TestCase> saved = byGeneratedId(t.suites(), pid);
        assertEquals(g.testCases.size(), saved.size());
        for (Generation.GenCase gc : g.testCases) {
            TestCase tc = saved.get("TC " + gc.number);
            assertEquals(gc.title, tc.getTitle());
            assertEquals(gc.preconditions, tc.getPreconditions());
            assertEquals(gc.testData, tc.getTestData());
            assertEquals(gc.priority, tc.getPriority());
            assertEquals(gc.steps.stream().map(x -> x.action + " → " + x.expected).toList(),
                    tc.getSteps().stream().map(x -> x.getAction() + " → " + x.getExpected()).toList());
            assertEquals(String.join(", ", gc.requirementIds), tc.getOtherFields().getOrDefault("Requirements", ""));
            assertFalse(tc.isEdited(), "saving it isn't a tester's edit");
        }

        // the requirements, flow, scenarios, matrix and documents are kept with the project
        ProjectDesign d = t.designs().design("u1", pid).orElseThrow();
        ProjectDesign.Version v1 = d.latest();
        assertEquals(1, v1.number);
        assertEquals(g.requirements.size(), v1.requirements.size());
        assertEquals(g.flow.size(), v1.flow.size());
        assertEquals(g.scenarios.size(), v1.scenarios.size());
        assertEquals(List.of("BRS.pdf", "login.png"), v1.sources);
        assertTrue(v1.sourceLine.startsWith("Generated from BRS.pdf, login.png on "), v1.sourceLine);
        assertTrue(Files.size(t.designs().source("u1", pid, 1, "BRS.pdf")) > 100);
        assertThrows(java.util.NoSuchElementException.class, () -> t.designs().source("u1", pid, 1, "../design.json"));
        ProjectDesignService.Matrix m = t.designs().matrix("u1", pid);
        assertEquals(g.requirements.size(), m.rows().size());
        assertTrue(m.rows().stream().flatMap(r -> r.testCases().stream()).allMatch(c -> c.status().equals("Not run")));
        assertThrows(java.util.NoSuchElementException.class, () -> t.designs().design("u2", pid), "owner only");

        // a tester runs TC 1 and TC 3 and edits TC 2; then the test design is generated again with fewer, changed test cases
        String s1 = suiteOf(t.suites(), pid, saved.get("TC 1")), s2 = suiteOf(t.suites(), pid, saved.get("TC 2"));
        t.suites().updateResult("u1", s1, saved.get("TC 1").getNumber(), com.tcm.model.Status.PASS, null, null, "Thandi", null);
        t.suites().updateResult("u1", s2, saved.get("TC 3").getNumber(), com.tcm.model.Status.FAIL, null, null, "Thandi", null);
        TestCase tc2 = saved.get("TC 2");
        t.suites().editCase("u1", s2, tc2.getNumber(), new SuiteService.CaseEdit(tc2.getExternalId(), "My own title", tc2.getScenario(),
                tc2.getPriority(), tc2.getPreconditions(), tc2.getTestData(), null, List.of(new SuiteService.StepEdit(0, "Choose big.xlsx", "Selected"))), "Thandi");
        // a hand edit to the requirement links counts in the matrix straight away
        int before = t.designs().matrix("u1", pid).rows().stream().filter(r -> r.requirementId().equals("REQ-003")).findFirst().orElseThrow().testCases().size();
        t.suites().setField("u1", s2, tc2.getNumber(), "Requirements", "REQ-002, REQ-003");
        assertEquals(before + 1, t.designs().matrix("u1", pid).rows().stream().filter(r -> r.requirementId().equals("REQ-003")).findFirst().orElseThrow().testCases().size());

        second[0] = true;
        int projects = t.suites().projects("u1").size();
        g = waitFor(t.gens(), t.gens().retry("u1", g.id).id, "u1");
        assertEquals(Generation.Status.DONE, g.status, g.error);
        assertEquals(pid, g.tmProjectId, "the same project is updated");
        assertEquals(projects, t.suites().projects("u1").size(), "no second project");
        assertEquals(2, t.suites().suitesIn("u1", pid).size(), "the same suites");
        assertTrue(g.tmMessage.startsWith("Project updated in Test management – 2 test cases in 2 suites"), g.tmMessage);

        saved = byGeneratedId(t.suites(), pid);
        assertEquals(List.of("TC 1", "TC 2", "TC 3"), saved.keySet().stream().sorted().toList(), "nothing doubled, nothing run or edited deleted");
        assertEquals("A valid onboarding sheet uploads in one go", saved.get("TC 1").getTitle(), "changed by id");
        assertEquals(com.tcm.model.Status.PASS, saved.get("TC 1").getStatus(), "its result is kept");
        assertEquals("My own title", saved.get("TC 2").getTitle(), "a tester's edit is kept");
        assertEquals("Changed in the latest generation – kept your edits", saved.get("TC 2").getOtherFields().get("Generation"));
        assertEquals(ProjectDesignService.NOT_IN_LATEST, saved.get("TC 3").getOtherFields().get("Generation"));

        d = t.designs().design("u1", pid).orElseThrow();
        assertEquals(2, d.versions.size(), "the first version is kept");
        assertEquals(1, d.versions.get(0).number);
        assertTrue(g.tmChanges.startsWith("Version 2: requirements unchanged; "), g.tmChanges);
        assertTrue(g.tmChanges.contains("1 updated") && g.tmChanges.contains("1 changed but kept with your edits")
                && g.tmChanges.contains("1 kept as Not in latest generation"), g.tmChanges);

        // deleting the test design leaves everything on the project
        assertTrue(t.gens().delete("u1", g.id));
        assertEquals(2, t.designs().design("u1", pid).orElseThrow().versions.size());
        assertTrue(Files.exists(t.designs().source("u1", pid, 1, "BRS.pdf")));
        assertEquals(3, byGeneratedId(t.suites(), pid).size());
    }

    @Test
    void aFailedGenerationMakesNothing_untilTheTesterAsksForWhatsDone() throws Exception {
        FakeAi ai = new FakeAi() {
            @Override
            public String json(String model, String system, String user, List<String> images, int maxTokens, Consumer<String> waiting) {
                if (user.contains("Group the testing")) throw new AiClient.AiException("Egoli couldn't answer (error 500).");
                return super.json(model, system, user, images, maxTokens, waiting);
            }
        };
        Tm t = tm(ai);
        Generation g = waitFor(t.gens(), t.gens().start("u1", "A", t.home(), "Leave request", "", docs()).id, "u1");
        assertEquals(Generation.Status.FAILED, g.status);
        assertNull(g.tmProjectId, "nothing is made on its own");
        assertEquals(1, t.suites().projects("u1").size());

        g = t.gens().makeProjectNow("u1", g.id, null);
        assertNotNull(g.tmProjectId);
        assertTrue(g.tmMessage.endsWith("(partial)"), g.tmMessage);
        ProjectDesign.Version v = t.designs().design("u1", g.tmProjectId).orElseThrow().latest();
        assertTrue(v.partial);
        assertEquals(3, v.requirements.size(), "the requirements done so far are kept");
        assertTrue(v.sourceLine.contains("(partial"), v.sourceLine);
        String gid = g.id;
        assertThrows(java.util.NoSuchElementException.class, () -> t.gens().makeProjectNow("u2", gid, null), "owner only");
    }

    @Test
    void whenMakingTheProjectFails_theTestCasesAreKept_andTryAgainWorks() throws Exception {
        Tm t = tm(new FakeAi());
        Generation.ProjectTarget gone = new Generation.ProjectTarget();
        gone.mode = "existing";
        gone.projectId = "pgone123";
        Generation g = waitFor(t.gens(), t.gens().start("u1", "A", t.home(), "Leave request", "", docs(), gone).id, "u1");
        assertEquals(Generation.Status.DONE, g.status, g.error);
        assertEquals("The project you chose to add the test cases to isn't there any more.", g.tmError);
        assertTrue(g.stage.contains("The Test management project wasn't made") && g.stage.contains("Try again"), g.stage);
        assertEquals(3, g.testCases.size(), "the test cases are kept");

        Generation.ProjectTarget again = new Generation.ProjectTarget();
        again.mode = "existing";
        again.projectId = t.home();
        g = t.gens().makeProjectNow("u1", g.id, again);
        assertNull(g.tmError);
        assertEquals(t.home(), g.tmProjectId, "added to the chosen existing project");
        assertEquals(3, byGeneratedId(t.suites(), t.home()).size());

        Generation.ProjectTarget bad = new Generation.ProjectTarget();
        bad.mode = "sideways";
        assertThrows(IllegalArgumentException.class, () -> t.gens().start("u1", "A", t.home(), "X", "text", List.of(), bad));
    }
}
