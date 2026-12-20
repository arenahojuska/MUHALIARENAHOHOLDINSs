package com.tcm.gen;

import com.tcm.gen.Generation.*;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.util.Units;
import org.apache.poi.xssf.usermodel.*;
import org.apache.poi.xwpf.usermodel.*;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.*;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Downloads for a generation:
 *   - test cases: a workbook (ID, Title, Test Step, Step Action, Step Expected, Execution Type,
 *     Notes), one row per test case followed by one row per step
 *   - traceability matrix: requirements against process steps, scenarios and test cases, with coverage
 *   - business process flow: a Word document with the diagram, the steps and the requirements
 *   - everything in one zip
 */
public class DesignExporter {

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMM yyyy HH:mm").withZone(ZoneId.systemDefault());
    /** AJM Holdings brand colours */
    private static final String BRAND = com.tcm.Theme.BLUE, DEEP = com.tcm.Theme.BLUE_DARK, BODY = com.tcm.Theme.TEXT, LAVENDER = com.tcm.Theme.BLUE_TINT, LILAC = com.tcm.Theme.BORDER;

    /** The columns of the test case workbook: a row per test case, then a row per step. */
    public static final List<String> CASE_COLUMNS = List.of("ID", "Title", "Test Step", "Step Action", "Step Expected", "Execution Type", "Notes");

    // ------------------------------------------------------------------ test cases

    public byte[] testCasesXlsx(Generation g) throws IOException {
        return testCasesXlsx(g, true);
    }

    /**
     * The test cases, one row per step, with the questions for the business analyst in the Notes column.
     * withQuestions adds a "Questions for BA" sheet for the questions that have no test case (left out when the
     * workbook is saved to a project, so it isn't read as test cases).
     */
    public byte[] testCasesXlsx(Generation g, boolean withQuestions) throws IOException {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            XSSFSheet s = wb.createSheet("Test Cases");
            Row h = s.createRow(0);
            for (int i = 0; i < CASE_COLUMNS.size(); i++) h.createCell(i).setCellValue(CASE_COLUMNS.get(i));
            int[] widths = {10, 60, 10, 60, 60, 16, 60};
            for (int i = 0; i < widths.length; i++) s.setColumnWidth(i, widths[i] * 256);
            CellStyle wrap = wb.createCellStyle();
            wrap.setWrapText(true);
            wrap.setVerticalAlignment(VerticalAlignment.TOP);
            int r = 1;
            for (GenCase tc : g.testCases) {
                Row row = s.createRow(r++);
                text(row, 1, tc.title, wrap);
                text(row, 5, tc.execution == null ? "Manual" : tc.execution, null);
                text(row, 6, tc.notes, wrap);
                int n = 1;
                for (GenStep st : tc.steps) {
                    Row sr = s.createRow(r++);
                    text(sr, 2, String.valueOf(n++), null);
                    text(sr, 3, st.action, wrap);
                    text(sr, 4, st.expected, wrap);
                }
            }
            if (withQuestions && !g.questions.isEmpty()) questionsSheet(wb, new Styles(wb), g);
            wb.write(out);
            return out.toByteArray();
        }
    }

    /** The questions for the business analyst: gaps, unclear behaviour and contradictions. */
    private void questionsSheet(XSSFWorkbook wb, Styles st, Generation g) {
        XSSFSheet q = wb.createSheet(com.tcm.excel.TestCaseExtractor.QUESTIONS_SHEET);
        title(q, st, "Questions for the Business Analyst", g);
        String[] qh = {"ID", "Type", "Question", "Document section(s)", "Requirements", "Scenario", "Answer"};
        int[] qw = {9, 15, 70, 34, 20, 14, 50};
        int r = header(q, st, 4, qh, qw);
        for (Generation.Question x : g.questions) {
            Row row = q.createRow(r++);
            text(row, 0, x.id, st.bold);
            text(row, 1, x.kind, st.wrap);
            text(row, 2, x.question, st.wrap);
            text(row, 3, x.source, st.wrap);
            text(row, 4, String.join(", ", x.requirementIds), st.wrap);
            text(row, 5, x.scenarioId, st.wrap);
        }
        for (GenCase tc : g.testCases) {
            if (tc.notes == null) continue;
            Row row = q.createRow(r++);
            text(row, 0, "TC " + tc.number, st.bold);
            text(row, 1, "Test case", st.wrap);
            text(row, 2, tc.notes, st.wrap);
            text(row, 3, tc.title, st.wrap);
            text(row, 4, String.join(", ", tc.requirementIds), st.wrap);
            text(row, 5, tc.scenarioId, st.wrap);
        }
        q.createFreezePane(0, 5);
    }

    /** "Policy upload - Test Cases.xlsx" */
    public static String testCasesName(Generation g) {
        return safe(g.name) + " - Test Cases.xlsx";
    }

    // ------------------------------------------------------------------ traceability matrix

    public byte[] traceabilityXlsx(Generation g) throws IOException {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Styles st = new Styles(wb);
            Map<String, FlowStep> steps = g.flow.stream().collect(Collectors.toMap(f -> f.id, f -> f, (a, b) -> a));
            Map<String, Scenario> scen = g.scenarios.stream().collect(Collectors.toMap(x -> x.id, x -> x, (a, b) -> a));

            // Sheet 1: the matrix
            XSSFSheet m = wb.createSheet("Traceability Matrix");
            title(m, st, "Traceability Matrix", g);
            String[] mh = {"Requirement ID", "Requirement", "Description", "Type", "Source", "Process Steps", "Test Scenarios", "Test Cases", "Coverage", "Change"};
            int[] mw = {14, 36, 50, 14, 24, 34, 36, 40, 15, 40};
            int r = header(m, st, 4, mh, mw);
            for (TraceRow row : g.traceability()) {
                Row x = m.createRow(r++);
                Requirement q = row.requirement();
                text(x, 0, q.id, st.bold);
                text(x, 1, q.title, st.wrap);
                text(x, 2, q.description, st.wrap);
                text(x, 3, q.type, st.wrap);
                text(x, 4, q.source, st.wrap);
                text(x, 5, row.steps().stream().map(f -> f.id + " " + f.label).collect(Collectors.joining("\n")), st.wrap);
                text(x, 6, row.scenarios().stream().map(sc -> sc.id + " " + sc.name).collect(Collectors.joining("\n")), st.wrap);
                text(x, 7, row.testCases().stream().map(tc -> "TC " + tc.number + ": " + tc.title).collect(Collectors.joining("\n")), st.wrap);
                if (row.notApplicable()) text(x, 8, "Not applicable", st.wrap);
                else text(x, 8, row.covered() ? "Covered (" + row.testCases().size() + ")" : "Not covered", row.covered() ? st.good : st.bad);
                text(x, 9, q.status == null ? "" : q.status + (q.changeNote == null ? "" : ": " + q.changeNote), st.wrap);
            }
            if (r > 5) m.setAutoFilter(new CellRangeAddress(4, r - 1, 0, mh.length - 1));
            m.createFreezePane(2, 5);

            // Sheet 2: scenarios
            XSSFSheet s = wb.createSheet("Test Scenarios");
            title(s, st, "Test Scenarios", g);
            String[] sh = {"Scenario ID", "Scenario", "Description", "Priority", "Requirements", "Process Steps", "Test Cases"};
            int[] sw = {12, 36, 50, 11, 26, 30, 12};
            r = header(s, st, 4, sh, sw);
            for (Scenario sc : g.scenarios) {
                Row x = s.createRow(r++);
                text(x, 0, sc.id, st.bold);
                text(x, 1, sc.name, st.wrap);
                text(x, 2, sc.description, st.wrap);
                text(x, 3, sc.priority, st.wrap);
                text(x, 4, String.join(", ", sc.requirementIds), st.wrap);
                text(x, 5, sc.stepIds.stream().map(id -> steps.containsKey(id) ? id + " " + steps.get(id).label : id).collect(Collectors.joining("\n")), st.wrap);
                x.createCell(6).setCellValue(g.testCases.stream().filter(tc -> sc.id.equals(tc.scenarioId)).count());
            }

            // Sheet 3: test cases with their links
            XSSFSheet t = wb.createSheet("Test Cases");
            title(t, st, "Test Case Designs", g);
            String[] th = {"TC", "Title", "Scenario", "Category", "Priority", "Execution Type", "Why", "Requirements", "Preconditions", "Test Data", "Steps", "Notes"};
            int[] tw = {6, 44, 30, 12, 10, 15, 34, 20, 36, 30, 8, 50};
            r = header(t, st, 4, th, tw);
            for (GenCase tc : g.testCases) {
                Row x = t.createRow(r++);
                x.createCell(0).setCellValue(tc.number);
                text(x, 1, tc.title, st.wrap);
                Scenario sc = scen.get(tc.scenarioId);
                text(x, 2, sc == null ? tc.scenarioId : sc.id + " " + sc.name, st.wrap);
                text(x, 3, tc.category, st.wrap);
                text(x, 4, tc.priority, st.wrap);
                text(x, 5, tc.execution == null ? "Manual" : tc.execution, "Automation".equals(tc.execution) ? st.good : st.wrap);
                text(x, 6, tc.executionReason, st.wrap);
                text(x, 7, String.join(", ", tc.requirementIds), st.wrap);
                text(x, 8, tc.preconditions, st.wrap);
                text(x, 9, tc.testData, st.wrap);
                x.createCell(10).setCellValue(tc.steps.size());
                text(x, 11, tc.notes, st.wrap);
            }

            if (!g.questions.isEmpty()) questionsSheet(wb, st, g);

            // Sheet 4: summary
            XSSFSheet sum = wb.createSheet("Summary");
            title(sum, st, "Coverage Summary", g);
            long covered = g.traceability().stream().filter(tr -> tr.covered() && !tr.notApplicable()).count();
            long applicable = g.requirements.stream().filter(rq -> !rq.notApplicable()).count();
            Object[][] rows = {
                    {"Requirements", applicable}, {"Covered by a test case", covered},
                    {"Not covered", applicable - covered}, {"Not applicable any more", g.requirements.size() - applicable},
                    {"Process steps", g.flow.size()},
                    {"Test scenarios", g.scenarios.size()}, {"Test cases", g.testCases.size()},
                    {"Test steps", g.testCases.stream().mapToInt(tc -> tc.steps.size()).sum()},
                    {"Automation candidates", g.testCases.stream().filter(tc -> "Automation".equals(tc.execution)).count()},
                    {"Manual", g.testCases.stream().filter(tc -> !"Automation".equals(tc.execution)).count()},
                    {"Questions for the BA", g.questions.size() + (int) g.testCases.stream().filter(tc -> tc.notes != null).count()}};
            sum.setColumnWidth(0, 28 * 256);
            sum.setColumnWidth(1, 14 * 256);
            r = 4;
            for (Object[] row : rows) {
                Row x = sum.createRow(r++);
                text(x, 0, (String) row[0], st.bold);
                x.createCell(1).setCellValue(((Number) row[1]).doubleValue());
            }
            Row pct = sum.createRow(r);
            text(pct, 0, "Coverage", st.bold);
            Cell c = pct.createCell(1);
            c.setCellValue(applicable == 0 ? 0 : covered / (double) applicable);
            c.setCellStyle(st.percent);

            wb.setActiveSheet(0);
            wb.write(out);
            return out.toByteArray();
        }
    }

    public static String traceabilityName(Generation g) {
        return safe(g.name) + " - Traceability Matrix.xlsx";
    }

    /** The matrix on a project's page: requirements × the project's test cases now, with each one's latest result. */
    public byte[] projectMatrixXlsx(String projectName, ProjectDesignService.Matrix matrix) throws IOException {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Styles st = new Styles(wb);
            XSSFSheet m = wb.createSheet("Traceability Matrix");
            text(m.createRow(0), 0, "Traceability Matrix: " + projectName, st.title);
            text(m.createRow(1), 0, "Version " + matrix.version() + " · " + matrix.covered() + " of " + matrix.requirements() + " requirements covered ("
                    + matrix.coveragePercent() + "%)", st.muted);
            String[] heads = {"Requirement ID", "Requirement", "Description", "Type", "Source", "Test Cases", "Latest Run", "Coverage"};
            int r = header(m, st, 3, heads, new int[]{15, 36, 50, 16, 24, 46, 16, 16});
            for (ProjectDesignService.MatrixRow row : matrix.rows()) {
                Row x = m.createRow(r++);
                text(x, 0, row.requirementId(), st.bold);
                text(x, 1, row.title(), st.wrap);
                text(x, 2, row.description(), st.wrap);
                text(x, 3, row.type(), st.wrap);
                text(x, 4, row.source(), st.wrap);
                text(x, 5, row.testCases().stream().map(c -> (c.id() == null ? "TC " + c.number() : c.id()) + " " + c.title()).collect(Collectors.joining("\n")), st.wrap);
                text(x, 6, row.testCases().stream().map(ProjectDesignService.MatrixCase::status).collect(Collectors.joining("\n")), st.wrap);
                if (row.notApplicable()) text(x, 7, "Not applicable", st.wrap);
                else text(x, 7, row.covered() ? "Covered (" + row.testCases().size() + ")" : "Not covered", row.covered() ? st.good : st.bad);
            }
            if (r > 4) m.setAutoFilter(new CellRangeAddress(3, r - 1, 0, heads.length - 1));
            m.createFreezePane(2, 4);
            wb.write(out);
            return out.toByteArray();
        }
    }

    private static void title(XSSFSheet s, Styles st, String what, Generation g) {
        text(s.createRow(0), 0, what + ": " + (g.processName == null ? g.name : g.processName), st.title);
        text(s.createRow(1), 0, "AJM Holdings · generated " + (g.finishedAt == null ? "" : DATE.format(g.finishedAt))
                + (g.createdBy == null ? "" : " for " + g.createdBy), st.muted);
    }

    private static int header(XSSFSheet s, Styles st, int at, String[] names, int[] widths) {
        Row h = s.createRow(at);
        for (int i = 0; i < names.length; i++) {
            text(h, i, names[i], st.header);
            s.setColumnWidth(i, widths[i] * 256);
        }
        return at + 1;
    }

    private static final class Styles {
        final CellStyle header, wrap, bold, title, muted, good, bad, percent;

        Styles(XSSFWorkbook wb) {
            XSSFFont white = wb.createFont();
            white.setBold(true);
            white.setColor(new XSSFColor(rgb(com.tcm.Theme.SURFACE), null));
            XSSFCellStyle h = wb.createCellStyle();
            h.setFont(white);
            h.setFillForegroundColor(new XSSFColor(rgb(BRAND), null));
            h.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            h.setVerticalAlignment(VerticalAlignment.CENTER);
            h.setWrapText(true);
            header = h;
            wrap = wb.createCellStyle();
            wrap.setWrapText(true);
            wrap.setVerticalAlignment(VerticalAlignment.TOP);
            XSSFFont b = wb.createFont();
            b.setBold(true);
            bold = wb.createCellStyle();
            bold.setFont(b);
            bold.setVerticalAlignment(VerticalAlignment.TOP);
            XSSFFont tf = wb.createFont();
            tf.setBold(true);
            tf.setFontHeightInPoints((short) 14);
            tf.setColor(new XSSFColor(rgb(BRAND), null));
            title = wb.createCellStyle();
            title.setFont(tf);
            XSSFFont mf = wb.createFont();
            mf.setColor(new XSSFColor(rgb(BODY), null));
            muted = wb.createCellStyle();
            muted.setFont(mf);
            good = fill(wb, com.tcm.Theme.SUCCESS_BG, com.tcm.Theme.SUCCESS);
            bad = fill(wb, com.tcm.Theme.ERROR_BG, com.tcm.Theme.ERROR);
            percent = wb.createCellStyle();
            percent.setDataFormat(wb.createDataFormat().getFormat("0%"));
        }

        private static CellStyle fill(XSSFWorkbook wb, String bg, String fg) {
            XSSFFont f = wb.createFont();
            f.setBold(true);
            f.setColor(new XSSFColor(rgb(fg), null));
            XSSFCellStyle c = wb.createCellStyle();
            c.setFont(f);
            c.setFillForegroundColor(new XSSFColor(rgb(bg), null));
            c.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            c.setVerticalAlignment(VerticalAlignment.TOP);
            return c;
        }
    }

    // ------------------------------------------------------------------ business process flow (Word)

    public byte[] flowDocx(Generation g, byte[] diagramPng) throws IOException {
        try (XWPFDocument doc = new XWPFDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            styles(doc);
            para(doc, "Heading1", "Business Process Flow: " + (g.processName == null ? g.name : g.processName));
            XWPFParagraph meta = doc.createParagraph();
            run(meta, "AJM Holdings · " + g.name + " · generated " + (g.finishedAt == null ? "" : DATE.format(g.finishedAt))
                    + (g.createdBy == null ? "" : " for " + g.createdBy), false, com.tcm.Theme.TEXT_MUTED);

            if (g.summary != null) {
                para(doc, "Heading2", "Summary");
                run(doc.createParagraph(), g.summary, false, null);
            }
            if (!g.actors.isEmpty()) {
                XWPFParagraph a = doc.createParagraph();
                run(a, "Actors: ", true, null);
                run(a, String.join(", ", g.actors), false, null);
            }

            para(doc, "Heading2", "Process diagram");
            if (diagramPng != null && diagramPng.length > 0) {
                BufferedImage img = ImageIO.read(new ByteArrayInputStream(diagramPng));
                if (img != null) {
                    // Fit the page width (16 cm) and at most 20 cm high
                    double wCm = img.getWidth() / 96.0 * 2.54, hCm = img.getHeight() / 96.0 * 2.54;
                    double scale = Math.min(1, Math.min(16 / wCm, 20 / hCm));
                    XWPFParagraph p = doc.createParagraph();
                    p.setAlignment(ParagraphAlignment.CENTER);
                    try (ByteArrayInputStream in = new ByteArrayInputStream(diagramPng)) {
                        p.createRun().addPicture(in, Document.PICTURE_TYPE_PNG, "process-flow.png",
                                (int) Math.round(wCm * scale * Units.EMU_PER_CENTIMETER), (int) Math.round(hCm * scale * Units.EMU_PER_CENTIMETER));
                    } catch (Exception e) {
                        run(p, "(The diagram couldn't be added.)", false, com.tcm.Theme.TEXT_MUTED);
                    }
                }
            } else {
                run(doc.createParagraph(), "Open this generation in AJM Holdings to see the diagram; it is added here once it has been shown on screen.", false, com.tcm.Theme.TEXT_MUTED);
            }

            para(doc, "Heading2", "Process steps");
            Map<String, FlowStep> byId = g.flow.stream().collect(Collectors.toMap(f -> f.id, f -> f, (a, b) -> a));
            List<String[]> rows = new ArrayList<>();
            rows.add(new String[]{"Step", "Type", "Actor", "Action / decision", "Next", "Requirements"});
            for (FlowStep f : g.flow) {
                String next = f.next.stream().map(l -> (l.label == null ? "" : l.label + " → ") + l.to
                        + (byId.containsKey(l.to) ? " " + byId.get(l.to).label : "")).collect(Collectors.joining("\n"));
                rows.add(new String[]{f.id, cap(f.type), f.actor == null ? "" : f.actor,
                        f.label + (f.description == null ? "" : "\n" + f.description), next, String.join(", ", f.requirementIds)});
            }
            table(doc, rows, new int[]{700, 900, 1300, 3000, 2100, 1300});

            para(doc, "Heading2", "Requirements");
            List<String[]> req = new ArrayList<>();
            req.add(new String[]{"ID", "Requirement", "Type", "Source"});
            for (Requirement q : g.requirements) req.add(new String[]{q.id, q.title + (q.description == null ? "" : "\n" + q.description)
                    + (q.status == null ? "" : "\n[" + q.status + (q.changeNote == null ? "" : ": " + q.changeNote) + "]"), q.type, q.source});
            table(doc, req, new int[]{1100, 5300, 1300, 1600});

            if (!g.questions.isEmpty()) {
                para(doc, "Heading2", "Questions for the business analyst");
                List<String[]> qs = new ArrayList<>();
                qs.add(new String[]{"ID", "Type", "Question", "Document section(s)"});
                for (Generation.Question x : g.questions) qs.add(new String[]{x.id, x.kind, x.question, x.source == null ? "" : x.source});
                table(doc, qs, new int[]{900, 1300, 4900, 2200});
            }

            doc.write(out);
            return out.toByteArray();
        }
    }

    public static String flowName(Generation g) {
        return safe(g.name) + " - Business Process Flow.docx";
    }

    private static void table(XWPFDocument doc, List<String[]> rows, int[] widths) {
        XWPFTable t = doc.createTable(rows.size(), widths.length);
        t.setWidth(Arrays.stream(widths).sum());
        t.setTopBorder(XWPFTable.XWPFBorderType.SINGLE, 4, 0, LILAC);
        t.setBottomBorder(XWPFTable.XWPFBorderType.SINGLE, 4, 0, LILAC);
        t.setLeftBorder(XWPFTable.XWPFBorderType.SINGLE, 4, 0, LILAC);
        t.setRightBorder(XWPFTable.XWPFBorderType.SINGLE, 4, 0, LILAC);
        t.setInsideHBorder(XWPFTable.XWPFBorderType.SINGLE, 4, 0, LILAC);
        t.setInsideVBorder(XWPFTable.XWPFBorderType.SINGLE, 4, 0, LILAC);
        t.setCellMargins(50, 80, 50, 80);
        for (int r = 0; r < rows.size(); r++) {
            XWPFTableRow row = t.getRow(r);
            if (r == 0) row.setRepeatHeader(true);
            for (int c = 0; c < widths.length; c++) {
                XWPFTableCell cell = row.getCell(c);
                cell.setWidth(String.valueOf(widths[c]));
                if (r == 0) cell.setColor(LAVENDER);
                XWPFParagraph p = cell.getParagraphs().get(0);
                p.setSpacingAfter(0);
                String v = rows.get(r)[c] == null ? "" : rows.get(r)[c];
                String[] lines = v.split("\n", -1);
                XWPFRun run = p.createRun();
                run.setFontSize(9);
                if (r == 0) { run.setBold(true); run.setColor(DEEP); }
                for (int i = 0; i < lines.length; i++) {
                    if (i > 0) run.addBreak();
                    run.setText(lines[i], i);
                }
            }
        }
        doc.createParagraph().setSpacingAfter(0);
    }

    private static void para(XWPFDocument doc, String style, String text) {
        XWPFParagraph p = doc.createParagraph();
        p.setStyle(style);
        p.setKeepNext(true);
        p.createRun().setText(text);
    }

    private static void run(XWPFParagraph p, String text, boolean bold, String color) {
        XWPFRun r = p.createRun();
        r.setBold(bold);
        if (color != null) r.setColor(color);
        r.setText(text == null ? "" : text);
    }

    private static void styles(XWPFDocument doc) {
        XWPFStyles styles = doc.createStyles();
        CTFonts fonts = CTFonts.Factory.newInstance();
        fonts.setAscii("Calibri");
        fonts.setHAnsi("Calibri");
        fonts.setCs("Calibri");
        styles.setDefaultFonts(fonts);
        styles.addStyle(style("Normal", "Normal", -1, 21, BODY));
        styles.addStyle(style("Heading1", "heading 1", 0, 32, BRAND));
        styles.addStyle(style("Heading2", "heading 2", 1, 26, DEEP));
        // Landscape-friendly margins are not needed; A4 portrait with 2 cm margins
        CTSectPr sect = doc.getDocument().getBody().addNewSectPr();
        CTPageMar mar = sect.addNewPgMar();
        mar.setLeft(BigInteger.valueOf(1134));
        mar.setRight(BigInteger.valueOf(1134));
        mar.setTop(BigInteger.valueOf(1134));
        mar.setBottom(BigInteger.valueOf(1134));
    }

    private static XWPFStyle style(String id, String name, int level, int halfPoints, String color) {
        CTStyle s = CTStyle.Factory.newInstance();
        s.setStyleId(id);
        s.setType(STStyleType.PARAGRAPH);
        s.addNewName().setVal(name);
        if (level < 0) s.setDefault(true);
        else {
            s.addNewBasedOn().setVal("Normal");
            s.addNewNext().setVal("Normal");
            s.addNewQFormat();
            s.addNewPPr().addNewOutlineLvl().setVal(BigInteger.valueOf(level));
            s.getPPr().addNewSpacing().setBefore(BigInteger.valueOf(level == 0 ? 0 : 240));
            s.getPPr().getSpacing().setAfter(BigInteger.valueOf(100));
        }
        CTRPr rpr = s.addNewRPr();
        rpr.addNewSz().setVal(BigInteger.valueOf(halfPoints));
        rpr.addNewColor().setVal(color);
        if (level >= 0) rpr.addNewB();
        XWPFStyle st = new XWPFStyle(s);
        st.setType(STStyleType.PARAGRAPH);
        return st;
    }

    // ------------------------------------------------------------------ everything

    public byte[] zip(Generation g, byte[] diagramPng) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            put(zip, testCasesName(g), testCasesXlsx(g));
            put(zip, traceabilityName(g), traceabilityXlsx(g));
            put(zip, flowName(g), flowDocx(g, diagramPng));
            if (diagramPng != null) put(zip, safe(g.name) + " - Process Flow Diagram.png", diagramPng);
        }
        return bytes.toByteArray();
    }

    public static String zipName(Generation g) {
        return safe(g.name) + " - Test Design.zip";
    }

    private static void put(ZipOutputStream zip, String name, byte[] data) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(data);
        zip.closeEntry();
    }

    // ------------------------------------------------------------------ helpers

    private static void text(Row row, int col, String value, CellStyle style) {
        Cell c = row.createCell(col);
        if (value != null && !value.isEmpty()) c.setCellValue(value.length() > 32000 ? value.substring(0, 32000) : value);
        if (style != null) c.setCellStyle(style);
    }

    private static byte[] rgb(String hex) {
        return new byte[]{(byte) Integer.parseInt(hex.substring(0, 2), 16), (byte) Integer.parseInt(hex.substring(2, 4), 16),
                (byte) Integer.parseInt(hex.substring(4, 6), 16)};
    }

    private static String cap(String s) {
        return s == null || s.isEmpty() ? "" : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    /** A name Windows accepts as a file name. */
    static String safe(String s) {
        String n = (s == null ? "" : s).replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", " ").replaceAll("\\s+", " ").trim();
        if (n.length() > 100) n = n.substring(0, 100).trim();
        n = n.replaceAll("[. ]+$", "");
        return n.isEmpty() ? "Test design" : n;
    }
}
