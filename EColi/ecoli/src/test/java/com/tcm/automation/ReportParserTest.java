package com.tcm.automation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tcm.automation.importer.Report;
import com.tcm.automation.importer.ReportParser;
import com.tcm.automation.service.ValidationException;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/** Part 2E: reading TestFlow Report Steps reports from PDF, JSON and HTML. No AI is involved here. */
class ReportParserTest {

    private static final Path SAMPLES = Path.of("docs", "samples");
    private final ReportParser parser = new ReportParser(new ObjectMapper());

    private Report read(String file) throws Exception {
        return parser.parse(file, Files.readAllBytes(SAMPLES.resolve(file)));
    }

    @Test
    void theJsonSampleIsReadExactly() throws Exception {
        Report r = read("TestFlow_Report_Steps_Sample.json");
        assertEquals("json", r.format);
        assertEquals("Leave request flow", r.sessionName);
        assertEquals(43, r.steps.size());
        assertEquals(43, r.declaredSteps);
        // p1, p2, p3, p5 (new tab), p3 again after Switch tab, p4 – going back to a page starts a new group
        assertEquals(6, r.groups.size());
        assertEquals("Leave policy (new tab)", r.groups.get(3).title);
        assertEquals("New leave request", r.groups.get(4).title);
        assertEquals(29, r.groups.get(4).steps.get(0).number);
        Report.Step copy = r.steps.get(27);
        assertEquals("copy", copy.actionType);
        assertNull(copy.xpath);
        assertEquals("15 working days", copy.value);
        assertEquals("//div[@id='sig-source'] → //div[@id='sig-target']", r.steps.get(33).xpath);
    }

    @Test
    void theHtmlSampleGivesTheSameAsTheJson() throws Exception {
        Report json = read("TestFlow_Report_Steps_Sample.json");
        Report html = read("TestFlow_Report_Steps_Sample.html");
        assertEquals("html", html.format);
        assertSame(json, html, false);
    }

    @Test
    void thePdfSampleGivesTheSameAsTheJson() throws Exception {
        Report json = read("TestFlow_Report_Steps_Sample.json");
        Report pdf = read("TestFlow_Report_Steps_Sample.pdf");
        assertEquals("pdf", pdf.format);
        assertEquals("Leave request flow", pdf.sessionName);
        assertEquals(43, pdf.declaredSteps);
        assertEquals("1536x864", pdf.window);
        assertTrue(pdf.notes.isEmpty(), pdf.notes.toString());
        assertSame(json, pdf, true);
        // every XPath and value is in the PDF's text exactly as written
        for (Report.Step s : pdf.steps) {
            if (s.xpath != null) assertTrue(pdf.sourceText.replace("\n", "").contains(s.xpath), "xpath of step " + s.number);
            if (s.value != null) assertTrue(pdf.sourceText.replace("\n", "").contains(s.value), "value of step " + s.number);
        }
    }

    /** Same steps, groups, XPaths, values, notes and times. PDF descriptions are compared after fixing the lost quote characters. */
    private static void assertSame(Report expected, Report actual, boolean pdfDescriptions) {
        assertEquals(expected.steps.size(), actual.steps.size());
        assertEquals(expected.groups.size(), actual.groups.size());
        for (int g = 0; g < expected.groups.size(); g++) {
            assertEquals(expected.groups.get(g).title, actual.groups.get(g).title, "group " + (g + 1));
            assertEquals(expected.groups.get(g).url, actual.groups.get(g).url, "group " + (g + 1));
            assertEquals(expected.groups.get(g).steps.size(), actual.groups.get(g).steps.size(), "group " + (g + 1));
        }
        for (int i = 0; i < expected.steps.size(); i++) {
            Report.Step e = expected.steps.get(i), a = actual.steps.get(i);
            String at = "step " + e.number;
            assertEquals(e.number, a.number, at);
            assertEquals(e.group, a.group, at);
            assertEquals(e.actionType, a.actionType, at);
            assertEquals(e.label, a.label, at);
            assertEquals(e.xpath, a.xpath, at);
            assertEquals(e.value, a.value, at);
            assertEquals(e.note, a.note, at);
            assertEquals(e.time, a.time, at);
            assertEquals(e.description, pdfDescriptions ? ReportParser.normaliseDescription(a.description) : a.description, at);
        }
    }

    @Test
    void theOrangeHrmPdfIsReadAndHasNoPersonalEmail() throws Exception {
        Report r = read("orangehrm-recording.pdf");
        assertEquals(20, r.steps.size());
        assertEquals(20, r.declaredSteps);
        assertEquals(2, r.groups.size());
        assertEquals("980x625", r.window);
        // the address in the page header and step 1 is wrapped over three lines in the PDF
        String url = "https://orangehrm.com/?gad_source=1&gad_campaignid=23663876557&gbraid=0AAAAAD-fcWtGIZwh10NnfgrKk-D_8Bpq3"
                + "&gclid=Cj0KCQiA0JPZBhDlARIsABD51_FshcmjyLFYGzCFFMbI77MNU8a5xtczyoKYbka7JP_D-bp5DyfxzeIaAvLIEALw_wcB";
        assertEquals(url, r.groups.get(0).url);
        assertEquals(url, r.steps.get(0).value);
        assertEquals("open", r.steps.get(0).actionType);
        assertTrue(r.steps.get(0).description.startsWith("Opened "), "description on the line after the label");
        assertEquals("21:28:43", r.steps.get(0).time);
        assertEquals("Position-based, ask developers for a data-testid", r.steps.get(2).note, "Info is read like a Note");
        assertEquals("tester@example.com", r.steps.get(15).value);
        assertEquals("//*[@id='Form_submitForm_EmailHomePage']", r.steps.get(15).xpath);
        assertEquals("https://orangehrm.com/", r.groups.get(1).url);
        assertEquals("navigate", r.steps.get(19).actionType);
        // the real email was blanked out: the only email address left anywhere in the text is the test one
        java.util.regex.Matcher emails = java.util.regex.Pattern.compile("[\\w.+-]+@[\\w-]+(\\.[\\w-]+)+").matcher(r.sourceText);
        int found = 0;
        while (emails.find()) {
            assertEquals("tester@example.com", emails.group(), "no personal email in the sample");
            found++;
        }
        assertEquals(1, found);
        assertFalse(r.sourceText.toLowerCase().contains("gmail"));
    }

    @Test
    void aPromptDialogStepAndAnInfoRowAreRead() throws Exception {
        Report r = parser.parse("prompt-dialog.json", Files.readAllBytes(Path.of("src", "test", "resources", "import", "prompt-dialog.json")));
        assertEquals(4, r.steps.size());
        assertEquals("alert", r.steps.get(2).actionType);
        assertEquals("“What is your name?” → OK: “Thandi “TJ” Mokoena”", r.steps.get(2).value);
        assertEquals("note", r.steps.get(3).actionType, "Info is treated like Note");
    }

    @Test
    void wrongFilesGetClearMessages() throws Exception {
        assertMessage("isn't a report file", () -> parser.parse("notes.txt", "hello".getBytes()));
        assertMessage("is empty", () -> parser.parse("r.pdf", new byte[0]));
        assertMessage("20 MB at most", () -> parser.parse("big.pdf", new byte[(int) ReportParser.MAX_BYTES + 1]));
        assertMessage("isn't a TestFlow Report Steps export", () -> parser.parse("r.json", "{\"format\":\"other\",\"version\":1}".getBytes()));
        assertMessage("format version 2", () -> parser.parse("r.json", "{\"format\":\"testflow-report-steps\",\"version\":2,\"steps\":[]}".getBytes()));
        assertMessage("can't be read", () -> parser.parse("r.json", "{not json".getBytes()));
        assertMessage("tf-report-data block is missing", () -> parser.parse("r.html", "<html><body>Report</body></html>".getBytes(StandardCharsets.UTF_8)));
        assertMessage("can't be opened as a PDF", () -> parser.parse("r.pdf", "not a pdf".getBytes()));
    }

    @Test
    void aScannedPdfAndATooLongPdfAreRefused() throws Exception {
        // a "scan": one page with only a picture on it
        byte[] scan;
        try (PDDocument d = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            d.addPage(page);
            BufferedImage img = new BufferedImage(200, 100, BufferedImage.TYPE_INT_RGB);
            try (PDPageContentStream cs = new PDPageContentStream(d, page)) {
                cs.drawImage(LosslessFactory.createFromImage(d, img), 50, 500);
            }
            d.save(out);
            scan = out.toByteArray();
        }
        assertMessage(ReportParser.NO_TEXT, () -> parser.parse("scan.pdf", scan));

        byte[] tooLong;
        try (PDDocument d = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (int i = 0; i < 61; i++) d.addPage(new PDPage());
            d.save(out);
            tooLong = out.toByteArray();
        }
        assertMessage("61 pages", () -> parser.parse("long.pdf", tooLong));
    }

    @Test
    void descriptionsAreNormalisedButNothingElse() {
        assertEquals("Ticked “Remember me”", ReportParser.normaliseDescription("Ticked “Remember meˮ"));
    }

    private static void assertMessage(String part, org.junit.jupiter.api.function.Executable run) {
        ValidationException e = assertThrows(ValidationException.class, run);
        assertTrue(e.getMessage().contains(part), e.getMessage());
    }
}
