package com.tcm;

import com.tcm.excel.ExcelExporter;
import com.tcm.excel.ExcelParser;
import com.tcm.excel.SheetData;
import com.tcm.excel.StepSplitter;
import com.tcm.excel.TestCaseExtractor;
import com.tcm.model.Status;
import com.tcm.model.Suite;
import com.tcm.model.TestCase;
import com.tcm.word.WordExporter;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.List;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.*;

/** Run with: mvn test */
class ExcelParserTest {

    private TestCaseExtractor.Result parse(String resource) throws Exception {
        try (InputStream in = getClass().getResourceAsStream("/" + resource)) {
            assertNotNull(in, "missing test file " + resource);
            return new ExcelParser().parse(in);
        }
    }

    @Test
    void layoutA_oneRowPerTestCase_stepsInOneCell() throws Exception {
        TestCaseExtractor.Result r = parse("Test_Cases__Add_Product_to_Cart_PROC-001.xlsx");
        assertEquals(24, r.testCases.size());
        assertTrue(r.layouts.contains(TestCaseExtractor.LAYOUT_ROW_PER_CASE));

        TestCase first = r.testCases.get(0);
        assertEquals(1, first.getNumber());
        assertEquals("DA_TC_142732_TS_01_001", first.getExternalId());
        assertTrue(first.getTitle().startsWith("Minimum valid quantity"));
        assertEquals("Add Product to Cart – Happy Path", first.getScenario());
        assertEquals(5, first.getSteps().size());
        assertEquals("Navigate to the Product Details page for Widget A.", first.getSteps().get(0).getAction());
        assertTrue(first.getExpectedResult().contains("cart icon count increments to 1"));
        assertEquals(24, r.testCases.get(23).getNumber());
    }

    @Test
    void layoutB_oneRowPerStep() throws Exception {
        TestCaseExtractor.Result r = parse("RML_Production_Support_Releases_Group_policy_1.xlsx");
        assertEquals(11, r.testCases.size());
        assertTrue(r.layouts.contains(TestCaseExtractor.LAYOUT_ROW_PER_STEP));

        TestCase first = r.testCases.get(0);
        assertEquals("158137", first.getExternalId());
        assertEquals("The system must have the capability to upload documents", first.getTitle());
        assertEquals(8, first.getSteps().size());
        assertEquals("Policy Manager landing page is displayed", first.getSteps().get(0).getExpected());
        assertEquals("Design", first.getOtherFields().get("State"));
        assertEquals(214, r.testCases.stream().mapToInt(t -> t.getSteps().size()).sum());
    }

    @Test
    void genericLayoutB_headerBelowTitleRow_statusImported() {
        List<List<String>> rows = List.of(
                List.of("Test Case Suite Report"),
                List.of(),
                List.of("TC No", "Test Case Name", "Step", "Expected Result", "Status"),
                List.of("TC-1", "Login works", "Open the site", "Login page shows", "Passed"),
                List.of("", "", "Enter user and password", "Fields accept input", ""),
                List.of("", "", "Click Login", "Dashboard shows", ""),
                List.of("TC-2", "Logout works", "Click Logout", "Login page shows", "Failed"));
        TestCaseExtractor.Result r = new TestCaseExtractor().extract(List.of(new SheetData("S", rows)));
        assertEquals(2, r.testCases.size());
        assertEquals(3, r.testCases.get(0).getSteps().size());
        assertEquals(Status.PASS, r.testCases.get(0).getStatus());
        assertEquals(Status.FAIL, r.testCases.get(1).getStatus());
    }

    @Test
    void splitter_handlesLinesInlineNumbersAndPrices() {
        assertEquals(List.of("Open site", "Log in"), StepSplitter.split("1. Open site\n2. Log in"));
        assertEquals(List.of("Open site", "Log in"), StepSplitter.split("Open site\nLog in"));
        assertEquals(List.of("Open site.", "Log in."), StepSplitter.split("1. Open site. 2. Log in."));
        assertEquals(1, StepSplitter.split("Pay R150.00 with qty 8. Then check").size());
        assertEquals(List.of("Open the page and keep reading", "Click Save"),
                StepSplitter.split("1) Open the page\nand keep reading\n2) Click Save"));
    }

    @Test
    void export_writesOutcomesIntoTheOriginalAndAddsChartSheet() throws Exception {
        byte[] original;
        try (InputStream in = getClass().getResourceAsStream("/RML_Production_Support_Releases_Group_policy_1.xlsx")) {
            original = in.readAllBytes();
        }
        TestCaseExtractor.Result r = new ExcelParser().parse(new ByteArrayInputStream(original));
        r.testCases.get(0).setStatus(Status.PASS);
        r.testCases.get(1).setStatus(Status.NOT_APPLICABLE);
        r.testCases.get(0).getSteps().get(1).setOutcome(Status.FAIL);
        Suite suite = new Suite();
        suite.setId("t");
        suite.setName("RML");
        suite.setTestCases(r.testCases);

        byte[] out = new ExcelExporter().export(suite, original);

        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(out))) {
            XSSFSheet data = wb.getSheet("Test Cases");
            int outcomeCol = -1;
            for (int c = 0; c < data.getRow(0).getLastCellNum(); c++) {
                if ("Outcome".equals(data.getRow(0).getCell(c).getStringCellValue())) outcomeCol = c;
            }
            assertTrue(outcomeCol >= 0, "Outcome column added");
            assertEquals("Passed", data.getRow(r.testCases.get(0).getSourceRow()).getCell(outcomeCol).getStringCellValue());
            assertEquals("Not applicable", data.getRow(r.testCases.get(1).getSourceRow()).getCell(outcomeCol).getStringCellValue());
            int stepRow = r.testCases.get(0).getSteps().get(1).getSourceRow();
            assertEquals("Failed", data.getRow(stepRow).getCell(outcomeCol).getStringCellValue());

            XSSFSheet chart = wb.getSheet("Chart");
            assertNotNull(chart);
            assertEquals(1, chart.getDrawingPatriarch().getCharts().size());
            assertNotNull(wb.getSheet("Results"));
        }
    }

    @Test
    void word_documentHasHeadingDetailsAndOneScreenshotBoxPerStep() throws Exception {
        TestCaseExtractor.Result r = parse("RML_Production_Support_Releases_Group_policy_1.xlsx");
        TestCase tc = r.testCases.get(0);
        Suite suite = new Suite();
        suite.setName("RML");
        suite.setTestCases(r.testCases);

        byte[] docx = new WordExporter().document(suite, tc);
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(docx))) {
            assertEquals("1. The system must have the capability to upload documents", doc.getParagraphs().get(0).getText());
            assertEquals("Heading1", doc.getParagraphs().get(0).getStyle());
            // details table + one screenshot box per step
            assertEquals(1 + tc.getSteps().size(), doc.getTables().size());
            assertEquals("158137", doc.getTables().get(0).getRow(1).getCell(1).getText());
        }
        assertEquals("1. The system must have the capability to upload documents.docx", WordExporter.fileName(tc));
    }

    @Test
    void word_zipHasOneDocumentPerTestCase_andSafeFileNames() throws Exception {
        TestCaseExtractor.Result r = parse("RML_Production_Support_Releases_Group_policy_1.xlsx");
        Suite suite = new Suite();
        suite.setName("RML");
        suite.setTestCases(r.testCases);
        byte[] zip = new WordExporter().zip(suite, r.testCases);
        int files = 0;
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            while (in.getNextEntry() != null) files++;
        }
        assertEquals(11, files);

        TestCase odd = new TestCase();
        odd.setNumber(7);
        odd.setTitle("Verify: the \"upload\" works / fails? <yes>|no...  ");
        assertEquals("7. Verify the upload works - fails yesno.docx", WordExporter.fileName(odd));
    }
}
