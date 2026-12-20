package com.tcm;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.tcm.excel.ExcelExporter;
import com.tcm.excel.ExcelParser;
import com.tcm.excel.TestCaseExtractor;
import com.tcm.model.Status;
import com.tcm.model.Step;
import com.tcm.model.Suite;
import com.tcm.model.TestCase;
import com.tcm.service.SuiteService;
import com.tcm.service.SuiteService.CaseEdit;
import com.tcm.service.SuiteService.StepEdit;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Editing test cases in the app, and getting the edits back in the Excel download. Run with: mvn test */
class EditTest {

    private final ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    private static byte[] sample(String name) throws Exception {
        try (InputStream in = EditTest.class.getResourceAsStream("/" + name)) {
            return in.readAllBytes();
        }
    }

    /** The test cases in the downloaded workbook's original sheet(s) (not the added Results sheet). */
    private static List<TestCase> reread(byte[] xlsx, String sheet) throws Exception {
        TestCaseExtractor.Result r = new ExcelParser().parse(new ByteArrayInputStream(xlsx));
        return r.testCases.stream().filter(t -> sheet.equals(t.getSheet())).toList();
    }

    private static List<String> actions(TestCase tc) {
        return tc.getSteps().stream().map(Step::getAction).toList();
    }

    @Test
    void oneRowPerStep_editsAreWrittenBackIntoTheSheet() throws Exception {
        String file = "RML_Production_Support_Releases_Group_policy_1.xlsx";
        Path dir = Files.createTempDirectory("testflow");
        SuiteService svc = new SuiteService(mapper, dir.toString(), "u1");
        Suite suite = svc.importExcel("u1", file, new ByteArrayInputStream(sample(file)));
        String id = suite.getId();
        TestCase before1 = suite.getTestCases().get(0), before2 = suite.getTestCases().get(1);
        String sheet = before1.getSheet();
        int originalSteps = before1.getSteps().size();
        List<String> test2Steps = new ArrayList<>(actions(before2));

        svc.updateResult("u1", id, 1, null, null, null, "A",
                List.of(new SuiteService.StepResult(0, Status.PASS, null), new SuiteService.StepResult(1, Status.FAIL, "broke")));

        // Change step 2, drop step 3, move step 1 to the end, add two new steps
        List<StepEdit> steps = new ArrayList<>();
        steps.add(new StepEdit(1, "Click Upload (edited)", "Upload menu opens"));
        for (int i = 3; i < originalSteps; i++) steps.add(new StepEdit(i, before1.getSteps().get(i).getAction(), before1.getSteps().get(i).getExpected()));
        steps.add(new StepEdit(0, before1.getSteps().get(0).getAction(), before1.getSteps().get(0).getExpected()));
        steps.add(new StepEdit(null, "New step A", "A happens"));
        steps.add(new StepEdit(null, "New step B", null));
        steps.add(new StepEdit(null, "  ", ""));   // empty: dropped
        TestCase edited = svc.editCase("u1", id, 1, new CaseEdit("158137-X", "Upload documents (edited)", null, "High",
                "Logged in", null, null, steps), "Arenaho Muhali");

        assertEquals(originalSteps - 1 + 2, edited.getSteps().size());
        assertEquals("Click Upload (edited)", edited.getSteps().get(0).getAction());
        assertEquals(Status.FAIL, edited.getSteps().get(0).getOutcome(), "a kept step keeps its result");
        assertEquals("broke", edited.getSteps().get(0).getComment());
        assertEquals(Status.PASS, edited.getSteps().get(originalSteps - 2).getOutcome(), "moved step keeps its result");
        assertEquals(1, edited.getSteps().get(0).getNumber());
        assertTrue(edited.isEdited());
        assertEquals("Arenaho Muhali", edited.getEditedBy());

        byte[] out = new ExcelExporter().export(svc.get(id, "u1").get(), svc.original(id, "u1"));
        List<TestCase> back = reread(out, sheet);
        assertEquals(suite.getTestCases().size(), back.size(), "same number of test cases after adding rows");
        TestCase t1 = back.get(0);
        assertEquals("Upload documents (edited)", t1.getTitle());
        assertEquals("158137-X", t1.getExternalId());
        assertEquals(actions(edited), actions(t1), "the sheet has the edited steps, in the new order");
        assertEquals("A happens", t1.getSteps().get(t1.getSteps().size() - 2).getExpected());
        assertEquals(test2Steps, actions(back.get(1)), "the next test case is untouched");
        assertEquals(before2.getTitle(), back.get(1).getTitle());

        // Fewer steps than before: the leftover rows are emptied, and nothing else moves
        svc.editCase("u1", id, 2, new CaseEdit(before2.getExternalId(), before2.getTitle(), null, null, null, null, null,
                List.of(new StepEdit(0, "Only step", "Done"))), "A");
        back = reread(new ExcelExporter().export(svc.get(id, "u1").get(), svc.original(id, "u1")), sheet);
        assertEquals(List.of("Only step"), actions(back.get(1)));
        assertEquals(actions(svc.get(id, "u1").get().getTestCases().get(2)), actions(back.get(2)));
        assertEquals(suite.getTestCases().size(), back.size());
    }

    @Test
    void stepsInOneCell_areRewrittenAsANumberedList() throws Exception {
        String file = "Test_Cases__Add_Product_to_Cart_PROC-001.xlsx";
        Path dir = Files.createTempDirectory("testflow");
        SuiteService svc = new SuiteService(mapper, dir.toString(), "u1");
        Suite suite = svc.importExcel("u1", file, new ByteArrayInputStream(sample(file)));
        String id = suite.getId();
        TestCase tc = suite.getTestCases().get(0);
        String sheet = tc.getSheet();
        boolean perStepExpected = tc.getSteps().stream().anyMatch(s -> s.getExpected() != null);

        svc.editCase("u1", id, 1, new CaseEdit(tc.getExternalId(), "Add one item (edited)", tc.getScenario(), tc.getPriority(),
                "Shop is open", tc.getTestData(), tc.getExpectedResult(),
                List.of(new StepEdit(0, "Open the product page", perStepExpected ? "Page opens" : null),
                        new StepEdit(null, "Click Add to Cart", perStepExpected ? "Cart shows 1" : null),
                        new StepEdit(null, "Open the cart", perStepExpected ? "1 item listed" : null))), "A");

        List<TestCase> back = reread(new ExcelExporter().export(svc.get(id, "u1").get(), svc.original(id, "u1")), sheet);
        assertEquals(suite.getTestCases().size(), back.size());
        assertEquals("Add one item (edited)", back.get(0).getTitle());
        assertEquals("Shop is open", back.get(0).getPreconditions());
        assertEquals(List.of("Open the product page", "Click Add to Cart", "Open the cart"), actions(back.get(0)));
        if (perStepExpected) assertEquals("Cart shows 1", back.get(0).getSteps().get(1).getExpected());
        assertEquals(actions(suite.getTestCases().get(1)), actions(back.get(1)));
    }

    @Test
    void titleIsRequired_andRemovedStepsLoseTheirScreenshots() throws Exception {
        String file = "Test_Cases__Add_Product_to_Cart_PROC-001.xlsx";
        Path dir = Files.createTempDirectory("testflow");
        SuiteService svc = new SuiteService(mapper, dir.toString(), "u1");
        String id = svc.importExcel("u1", file, new ByteArrayInputStream(sample(file))).getId();
        TestCase tc = svc.get(id, "u1").get().getTestCases().get(0);

        assertThrows(IllegalArgumentException.class, () -> svc.editCase("u1", id, 1,
                new CaseEdit(null, "   ", null, null, null, null, null, List.of()), "A"));
        assertThrows(java.util.NoSuchElementException.class, () -> svc.editCase("u2", id, 1,
                new CaseEdit(null, "Mine now", null, null, null, null, null, List.of()), "Maria"));

        java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(20, 20, java.awt.image.BufferedImage.TYPE_INT_RGB);
        java.io.ByteArrayOutputStream png = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(img, "png", png);
        svc.addScreenshot("u1", id, 1, tc.getSteps().size() - 1, png.toByteArray(), "A");
        String shotId = svc.get(id, "u1").get().getTestCases().get(0).getSteps().get(tc.getSteps().size() - 1).getScreenshots().get(0).getId();
        Path shot = svc.screenshot("u1", id, shotId).get().path();

        svc.editCase("u1", id, 1, new CaseEdit(null, "Shorter", null, null, null, null, null,
                List.of(new StepEdit(0, "Just one", null))), "A");
        assertFalse(Files.exists(shot), "screenshot of the removed step is deleted");
        assertEquals(1, svc.get(id, "u1").get().getTestCases().get(0).getSteps().size());
    }

    @Test
    void addedAndDeletedTestCases_showInTheDownload() throws Exception {
        String file = "RML_Production_Support_Releases_Group_policy_1.xlsx";
        Path dir = Files.createTempDirectory("testflow");
        SuiteService svc = new SuiteService(mapper, dir.toString(), "u1");
        Suite suite = svc.importExcel("u1", file, new ByteArrayInputStream(sample(file)));
        String id = suite.getId();
        int total = suite.getTestCases().size();
        String sheet = suite.getTestCases().get(0).getSheet();
        String third = suite.getTestCases().get(2).getTitle();
        String secondTitle = suite.getTestCases().get(1).getTitle();

        TestCase added = svc.addCase("u1", id, new CaseEdit("NEW-1", "My own test", null, "High", null, null, null,
                List.of(new StepEdit(null, "Open the app", "It opens"), new StepEdit(null, "Log out", "Login page"))), null, "Arenaho Muhali");
        assertEquals(total + 1, added.getNumber());
        assertEquals(sheet, added.getSheet(), "goes with the last sheet");
        svc.updateResult("u1", id, added.getNumber(), Status.PASS, null, null, "A", null);
        assertThrows(IllegalArgumentException.class, () -> svc.addCase("u1", id,
                new CaseEdit(null, " ", null, null, null, null, null, List.of()), null, "A"));
        assertEquals(total + 1, svc.get(id, "u1").get().getTestCases().size(), "a refused test case isn't added");

        // Delete test case 2: the rest move up a number
        Suite after = svc.deleteCase("u1", id, 2);
        assertEquals(total, after.getTestCases().size());
        assertEquals(third, after.getTestCases().get(1).getTitle());
        assertEquals(2, after.getTestCases().get(1).getNumber());
        assertEquals(total, after.getTestCases().get(total - 1).getNumber());
        assertThrows(java.util.NoSuchElementException.class, () -> svc.deleteCase("u2", id, 1));

        // Survives a restart
        assertEquals(total, new SuiteService(mapper, dir.toString(), "u1").get(id, "u1").get().getTestCases().size());

        byte[] out = new ExcelExporter().export(svc.get(id, "u1").get(), svc.original(id, "u1"));
        List<TestCase> back = reread(out, sheet);
        List<String> titles = back.stream().map(TestCase::getTitle).toList();
        assertEquals(total, back.size(), "deleted one gone, new one there: " + titles);
        assertFalse(titles.contains(secondTitle), "the deleted test case's rows are emptied");
        TestCase last = back.get(back.size() - 1);
        assertEquals("My own test", last.getTitle());
        assertEquals("NEW-1", last.getExternalId());
        assertEquals(List.of("Open the app", "Log out"), actions(last));
        assertEquals(Status.PASS, last.getStatus(), "its outcome is written too");

        // Uploading the download again gives the same test cases (the Results sheet is skipped)
        assertEquals(total, new ExcelParser().parse(new ByteArrayInputStream(out)).testCases.size());
    }

    @Test
    void suiteCreatedInTheApp_downloadsATestCasesSheetThatCanBeUploadedAgain() throws Exception {
        Path dir = Files.createTempDirectory("testflow");
        SuiteService svc = new SuiteService(mapper, dir.toString(), "u1");
        assertThrows(IllegalArgumentException.class, () -> svc.createSuite("u1", "  "));
        Suite s = svc.createSuite("u1", "Login regression");
        assertEquals(SuiteService.LAYOUT_CREATED, s.getLayout());
        assertTrue(s.getTestCases().isEmpty());
        assertTrue(svc.get(s.getId(), "u2").isEmpty());

        svc.addCase("u1", s.getId(), new CaseEdit("LG-1", "Valid login", "Login", "High", "User exists", "user1 / Pass1", null,
                List.of(new StepEdit(null, "Enter username and password", "Fields accept input"),
                        new StepEdit(null, "Click Sign in", "Dashboard opens"))), null, "A");
        svc.addCase("u1", s.getId(), new CaseEdit("LG-2", "Wrong password", "Login", null, null, null, "Error shown",
                List.of()), null, "A");
        svc.updateResult("u1", s.getId(), 1, Status.FAIL, "Spinner never stops", null, "A",
                List.of(new SuiteService.StepResult(1, Status.FAIL, "stuck")));
        assertNull(svc.get(s.getId(), "u1").get().getTestCases().get(0).getSheet());

        byte[] out = new ExcelExporter().export(svc.get(s.getId(), "u1").get(), svc.original(s.getId(), "u1"));
        TestCaseExtractor.Result r = new ExcelParser().parse(new ByteArrayInputStream(out));
        assertEquals(2, r.testCases.size(), "Test Cases sheet only, not the Results sheet");
        TestCase t1 = r.testCases.get(0);
        assertEquals("Valid login", t1.getTitle());
        assertEquals("LG-1", t1.getExternalId());
        assertEquals("User exists", t1.getPreconditions());
        assertEquals("user1 / Pass1", t1.getTestData());
        assertEquals(List.of("Enter username and password", "Click Sign in"), actions(t1));
        assertEquals("Dashboard opens", t1.getSteps().get(1).getExpected());
        assertEquals(Status.FAIL, t1.getStatus());
        assertEquals("Spinner never stops", t1.getActualResult());
        assertEquals("Error shown", r.testCases.get(1).getExpectedResult());
    }
}
