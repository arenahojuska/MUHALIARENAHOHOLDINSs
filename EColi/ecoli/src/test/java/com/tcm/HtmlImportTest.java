package com.tcm;

import com.tcm.excel.HtmlTableReader;
import com.tcm.excel.SheetData;
import com.tcm.excel.StepSplitter;
import com.tcm.excel.TestCaseExtractor;
import com.tcm.model.Step;
import com.tcm.model.TestCase;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Test cases from an HTML report (a page with a table). Run with: mvn test */
class HtmlImportTest {

    private static List<TestCase> read(byte[] html) {
        return new TestCaseExtractor().extract(new HtmlTableReader().read(html)).testCases;
    }

    @Test
    void executionReportExport_givesThreeTestCasesWithStepsAndExpectedResults() throws Exception {
        byte[] html;
        try (InputStream in = getClass().getResourceAsStream("/Test_Cases_Download_Execution_Report_PROC-015.html")) {
            html = in.readAllBytes();
        }
        List<TestCase> tcs = read(html);
        assertEquals(3, tcs.size());

        TestCase t1 = tcs.get(0);
        assertEquals("PE_TC_000000_TS_117_001", t1.getExternalId());
        assertTrue(t1.getTitle().startsWith("Dialog shows the correct title"));
        assertEquals("Critical", t1.getPriority(), "Criticality column");
        assertTrue(t1.getTestData().startsWith("Single project: Retail Banking Platform"), "Sample Data column");
        assertTrue(t1.getPreconditions().contains("\"Retail Banking Platform\""), "entities decoded");
        assertEquals("Download Execution Report Dialog — Content", t1.getScenario());
        assertEquals(5, t1.getSteps().size());
        assertEquals("Observe the dialog title.", t1.getSteps().get(0).getAction(), "\"Step 1\" removed");
        assertEquals("title reads \"Download Execution Report\".", t1.getSteps().get(0).getExpected());
        assertTrue(t1.getSteps().get(4).getExpected().startsWith("\"Not included\" lists"));
        assertFalse(t1.getOtherFields().containsKey("Requirement"), "a cell with only a dash counts as empty");
        assertTrue(t1.getOtherFields().containsKey("Business Process"));

        // Expected results labelled Step 2, 5, 6, 7 land on those steps
        TestCase t2 = tcs.get(1);
        assertEquals(7, t2.getSteps().size());
        assertNull(t2.getSteps().get(0).getExpected());
        assertEquals("dialog closes; no file is downloaded.", t2.getSteps().get(1).getExpected());
        assertNull(t2.getSteps().get(2).getExpected());
        assertTrue(t2.getSteps().get(6).getExpected().startsWith("a toast appears"));

        // No step labels in the expected result: it's the expected result for the whole test
        TestCase t3 = tcs.get(2);
        assertEquals(2, t3.getSteps().size());
        assertTrue(t3.getExpectedResult().startsWith("Text below the title reads"));
        assertNull(t3.getSteps().get(0).getExpected());
    }

    @Test
    void filterBarReport_givesTenTestCases_withExpectedResultsOnTheirSteps() throws Exception {
        byte[] html;
        try (InputStream in = getClass().getResourceAsStream("/Test_Cases_Filter_Bar_PROC-011.html")) {
            html = in.readAllBytes();
        }
        List<TestCase> tcs = read(html);
        assertEquals(10, tcs.size());
        assertEquals("PE_TC_000000_TS_84_001", tcs.get(0).getExternalId());
        assertEquals("PE_TC_000000_TS_90_001", tcs.get(9).getExternalId());
        assertEquals("Medium", tcs.get(7).getPriority());
        // Step 2, 3 and 6 have expected results; 1, 4 and 5 don't
        TestCase t1 = tcs.get(0);
        assertEquals(6, t1.getSteps().size());
        assertNull(t1.getSteps().get(0).getExpected());
        assertEquals("there is no \"All projects\" option.", t1.getSteps().get(2).getExpected());
        assertTrue(t1.getSteps().get(5).getExpected().contains("cannot be deselected — it remains selected"));
        // A step with two sentences stays one step
        assertEquals("Close the dropdown with one project selected (e.g. \"Retail Banking Platform\"). Observe the closed control.",
                tcs.get(1).getSteps().get(3).getAction());
        // No "Step N:" labels: one expected result for the whole test
        assertEquals("The Grouping dropdown closes.", tcs.get(7).getExpectedResult());
        assertEquals("Reload Button — Icon; Toast Messages; Results as at Update", tcs.get(8).getScenario());
    }

    @Test
    void simpleTables_lineBreaks_entities_andMissingClosingTags() {
        String html = "<html><head><title>Login</title><style>td{color:red}</style></head><body>"
                + "<table><tr><th>TC ID<th>Title<th>Steps<th>Expected Result"
                + "<tr><td>L-1<td>Valid login &amp; dashboard<td><ol><li>Open site</li><li>Sign in</li></ol><td>1. Page opens<br/>2. Dashboard opens"
                + "<tr><td>L-2</td><td colspan=1>Wrong password</td><td>Enter wrong password</td><td>Error &#39;Wrong&#39; shown</td></tr>"
                + "</table></body></html>";
        List<SheetData> sheets = new HtmlTableReader().read(html.getBytes(StandardCharsets.UTF_8));
        assertEquals(1, sheets.size());
        assertEquals("Login", sheets.get(0).name());
        List<TestCase> tcs = read(html.getBytes(StandardCharsets.UTF_8));
        assertEquals(2, tcs.size());
        assertEquals("Valid login & dashboard", tcs.get(0).getTitle());
        assertEquals(List.of("Open site", "Sign in"), tcs.get(0).getSteps().stream().map(Step::getAction).toList());
        assertEquals("Dashboard opens", tcs.get(0).getSteps().get(1).getExpected());
        assertEquals("Error 'Wrong' shown", tcs.get(1).getSteps().get(0).getExpected());
        assertTrue(read("<p>no table here</p>".getBytes(StandardCharsets.UTF_8)).isEmpty());
    }

    @Test
    void stepLabels() {
        assertEquals(List.of("Open", "Click"), StepSplitter.split("Step 1 Open\nStep 2 Click"));
        assertEquals(List.of("Open", "Click"), StepSplitter.split("Step 1: Open Step 2: Click"));
        var m = StepSplitter.byStepNumber("Intro. Step 2: closes. Step 5: downloads.");
        assertEquals("Intro.", m.get(0));
        assertEquals("closes.", m.get(2));
        assertEquals("downloads.", m.get(5));
        // Prices and quantities are still not mistaken for steps
        assertEquals(1, StepSplitter.split("Pay R150.00 with qty 8. Then check").size());
    }
}
