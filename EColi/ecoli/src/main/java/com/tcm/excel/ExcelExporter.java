package com.tcm.excel;

import com.tcm.model.Status;
import com.tcm.model.Step;
import com.tcm.model.Suite;
import com.tcm.model.TestCase;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xddf.usermodel.chart.*;
import org.apache.poi.xssf.usermodel.*;
import org.apache.xmlbeans.XmlCursor;
import org.apache.xmlbeans.XmlObject;
import org.openxmlformats.schemas.drawingml.x2006.chart.CTDLbls;
import org.openxmlformats.schemas.drawingml.x2006.chart.CTDoughnutChart;
import org.openxmlformats.schemas.drawingml.x2006.chart.CTDPt;
import org.openxmlformats.schemas.drawingml.x2006.chart.CTPieSer;
import org.openxmlformats.schemas.drawingml.x2006.main.CTLineProperties;
import org.openxmlformats.schemas.drawingml.x2006.main.CTShapeProperties;
import org.openxmlformats.schemas.drawingml.x2006.main.CTTextBody;
import org.openxmlformats.schemas.drawingml.x2006.main.CTTextCharacterProperties;

import javax.xml.namespace.QName;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * Builds the results workbook.
 *
 * When the original upload is available, the results are written back into it: each test case's row gets
 * its Outcome, Actual Result, Comment, Executed By and Executed At (an existing Status / Actual Result /
 * Comments column is reused, otherwise new columns are added at the end of the header). In a
 * one-row-per-step sheet, each step row also gets that step's outcome.
 *
 * Two sheets are added: "Chart" (outcome table + doughnut chart) and "Results" (one tidy row per test case).
 */
public class ExcelExporter {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
            .withZone(ZoneId.systemDefault());

    /** Order of outcomes in the table and chart. */
    private static final Status[] ORDER = {Status.PASS, Status.FAIL, Status.BLOCKED, Status.NOT_APPLICABLE, Status.NOT_RUN};

    /** Chart colours per outcome (same as the web page). */
    private static final Map<Status, byte[]> RGB = new EnumMap<>(Status.class);
    static {
        RGB.put(Status.PASS, com.tcm.Theme.rgb(com.tcm.Theme.SUCCESS));
        RGB.put(Status.FAIL, com.tcm.Theme.rgb(com.tcm.Theme.ERROR_BRIGHT));
        RGB.put(Status.BLOCKED, com.tcm.Theme.rgb(com.tcm.Theme.NEUTRAL));
        RGB.put(Status.NOT_APPLICABLE, com.tcm.Theme.rgb(com.tcm.Theme.NA));
        RGB.put(Status.NOT_RUN, com.tcm.Theme.rgb(com.tcm.Theme.TEXT_MUTED));
    }

    /** Export without the original file: a new workbook with the Chart and Results sheets. */
    public byte[] export(Suite suite) throws IOException {
        return export(suite, null);
    }

    public byte[] export(Suite suite, byte[] original) throws IOException {
        XSSFWorkbook wb = openOriginal(original);
        boolean fromOriginal = wb != null;
        if (!fromOriginal) wb = new XSSFWorkbook();

        try (XSSFWorkbook book = wb; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Styles st = new Styles(book);
            if (fromOriginal) writeBack(book, suite, st);
            else writeTestCasesSheet(book, suite, st);
            writeChartSheet(book, suite, st);
            writeResults(book, suite, st);
            book.setActiveSheet(0);
            book.setSelectedTab(0);
            book.write(out);
            return out.toByteArray();
        }
    }

    /**
     * Project report: a Chart sheet with the totals and doughnut for every test case in the project,
     * a "By suite" sheet with one row per suite, and "All test cases" listing them with their suite.
     */
    public byte[] exportProject(String projectName, List<Suite> suites) throws IOException {
        try (XSSFWorkbook book = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Styles st = new Styles(book);
            Suite all = new Suite();
            all.setName("Project: " + projectName + " (" + suites.size() + (suites.size() == 1 ? " suite)" : " suites)"));
            List<TestCase> cases = new ArrayList<>();
            for (Suite s : suites) cases.addAll(s.getTestCases());
            all.setTestCases(cases);
            writeChartSheet(book, all, st);
            writeBySuite(book, suites, st);
            writeAllCases(book, suites, st);
            book.setActiveSheet(0);
            book.write(out);
            return out.toByteArray();
        }
    }

    private void writeBySuite(XSSFWorkbook wb, List<Suite> suites, Styles st) {
        Sheet s = wb.createSheet("By suite");
        String[] headers = {"Suite", "Test points", "Passed", "Failed", "Blocked", "Not applicable", "Active", "Run", "Pass rate"};
        int[] widths = {45, 12, 10, 10, 10, 15, 10, 10, 11};
        Row h = s.createRow(0);
        for (int i = 0; i < headers.length; i++) {
            put(h, i, headers[i], st.header);
            s.setColumnWidth(i, widths[i] * 256);
        }
        s.createFreezePane(1, 1);
        int r = 1;
        int[] sum = new int[6];
        for (Suite suite : suites) {
            Map<Status, Integer> c = suite.counts();
            int total = suite.getTestCases().size();
            int[] v = {total, c.get(Status.PASS), c.get(Status.FAIL), c.get(Status.BLOCKED), c.get(Status.NOT_APPLICABLE), c.get(Status.NOT_RUN)};
            Row row = s.createRow(r++);
            put(row, 0, suite.getName(), st.wrap);
            for (int i = 0; i < v.length; i++) { row.createCell(i + 1).setCellValue(v[i]); sum[i] += v[i]; }
            rates(row, v, st);
        }
        Row t = s.createRow(r);
        put(t, 0, "Whole project", st.bold);
        for (int i = 0; i < sum.length; i++) {
            Cell c = t.createCell(i + 1);
            c.setCellValue(sum[i]);
            c.setCellStyle(st.bold);
        }
        rates(t, sum, st);
    }

    /** Run % and pass rate cells, from {total, passed, failed, blocked, n/a, active}. */
    private static void rates(Row row, int[] v, Styles st) {
        int run = v[0] - v[5];
        Cell runPct = row.createCell(7);
        runPct.setCellValue(v[0] == 0 ? 0 : run / (double) v[0]);
        runPct.setCellStyle(st.percent);
        Cell pass = row.createCell(8);
        if (run == 0) pass.setCellValue("–");
        else { pass.setCellValue(v[1] / (double) run); pass.setCellStyle(st.percent); }
    }

    private void writeAllCases(XSSFWorkbook wb, List<Suite> suites, Styles st) {
        Sheet s = wb.createSheet("All test cases");
        String[] headers = {"Suite", "No.", "Test Case ID", "Title", "Scenario", "Priority", "Outcome", "Actual Result",
                "Comment", "Executed By", "Executed At"};
        int[] widths = {32, 6, 22, 50, 26, 10, 14, 40, 32, 18, 17};
        Row h = s.createRow(0);
        for (int i = 0; i < headers.length; i++) {
            put(h, i, headers[i], st.header);
            s.setColumnWidth(i, widths[i] * 256);
        }
        s.createFreezePane(0, 1);
        int r = 1;
        for (Suite suite : suites) {
            for (TestCase tc : suite.getTestCases()) {
                Row row = s.createRow(r++);
                put(row, 0, suite.getName(), st.wrap);
                row.createCell(1).setCellValue(tc.getNumber());
                put(row, 2, tc.getExternalId(), st.wrap);
                put(row, 3, tc.getTitle(), st.wrap);
                put(row, 4, tc.getScenario(), st.wrap);
                put(row, 5, tc.getPriority(), st.wrap);
                put(row, 6, tc.getStatus().label(), st.status.get(tc.getStatus()));
                put(row, 7, tc.getActualResult(), st.wrap);
                put(row, 8, tc.getComment(), st.wrap);
                put(row, 9, tc.getExecutedBy(), st.wrap);
                put(row, 10, tc.getExecutedAt() == null ? null : TIME.format(tc.getExecutedAt()), st.wrap);
            }
        }
        if (r > 1) s.setAutoFilter(new CellRangeAddress(0, r - 1, 0, headers.length - 1));
    }

    private XSSFWorkbook openOriginal(byte[] original) {
        if (original == null || original.length == 0) return null;
        try {
            XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(original));
            addCellReferences(wb);
            return wb;
        } catch (Exception e) {
            return null; // not an .xlsx (e.g. old .xls) or unreadable: fall back to a new workbook
        }
    }

    /**
     * Some generated files leave out each row's and cell's position.
     * Excel copes, but moving rows in Apache POI doesn't, so the positions are written in.
     */
    private static void addCellReferences(XSSFWorkbook wb) {
        for (Sheet sheet : wb) {
            for (Row r : sheet) {
                XSSFRow row = (XSSFRow) r;
                if (!row.getCTRow().isSetR()) row.getCTRow().setR(row.getRowNum() + 1L);
                for (Cell c : row) {
                    XSSFCell cell = (XSSFCell) c;
                    if (cell.getCTCell().getR() == null) cell.getCTCell().setR(cell.getAddress().formatAsString());
                }
            }
        }
    }

    // ------------------------------------------------------------------ results written into the original

    private void writeBack(XSSFWorkbook wb, Suite suite, Styles st) {
        Map<String, SheetData> sheets = new HashMap<>();
        for (SheetData sd : new WorkbookReader().read(wb)) sheets.put(sd.name(), sd);
        TestCaseExtractor extractor = new TestCaseExtractor();

        // Test cases from the upload (they have a row), and ones added in the app (no row yet), per sheet
        Map<String, List<TestCase>> bySheet = new LinkedHashMap<>();
        Map<String, List<TestCase>> added = new LinkedHashMap<>();
        for (TestCase tc : suite.getTestCases()) {
            if (tc.getSheet() == null) continue;
            (tc.getSourceRow() != null ? bySheet : added).computeIfAbsent(tc.getSheet(), k -> new ArrayList<>()).add(tc);
        }
        Set<String> sheetNames = new LinkedHashSet<>(bySheet.keySet());
        sheetNames.addAll(added.keySet());
        sheetNames.addAll(suite.getRemovedRows().keySet());

        for (String name : sheetNames) {
            Sheet sheet = wb.getSheet(name);
            SheetData data = sheets.get(name);
            if (sheet == null || data == null) continue;
            TestCaseExtractor.HeaderInfo hi = extractor.locateHeader(data);
            if (hi == null) continue;

            // Rows of test cases deleted in the app are emptied first, before any rows move.
            for (Integer gone : suite.getRemovedRows().getOrDefault(name, List.of())) {
                Row r = sheet.getRow(gone);
                if (r != null && gone > hi.row()) for (Cell c : r) c.setBlank();
            }

            Row header = row(sheet, hi.row());
            int next = hi.lastCol() + 1;
            Cols cols = new Cols(
                    hi.statusCol() != null ? hi.statusCol() : addColumn(sheet, header, next++, "Outcome", 14, st),
                    hi.actualCol() != null ? hi.actualCol() : addColumn(sheet, header, next++, "Actual Result", 40, st),
                    hi.commentCol() != null ? hi.commentCol() : addColumn(sheet, header, next++, "Tester Comment", 35, st),
                    addColumn(sheet, header, next++, "Executed By", 18, st),
                    addColumn(sheet, header, next, "Executed At", 17, st));

            // Bottom to top, so that rows added for new steps don't move test cases still to be written.
            List<TestCase> cases = new ArrayList<>(bySheet.getOrDefault(name, List.of()));
            cases.sort(Comparator.comparing(TestCase::getSourceRow).reversed());
            for (TestCase tc : cases) writeCase(sheet, hi, tc, tc.getSourceRow(), cols, st);

            // Test cases added in the app go at the end of the sheet, in number order.
            for (TestCase tc : added.getOrDefault(name, List.of())) {
                writeCase(sheet, hi, tc, sheet.getLastRowNum() + 1, cols, st);
            }
        }
    }

    /** Result columns of a sheet. */
    private record Cols(int outcome, int actual, int comment, int by, int at) {}

    private void writeCase(Sheet sheet, TestCaseExtractor.HeaderInfo hi, TestCase tc, int caseRow, Cols cols, Styles st) {
        Map<Step, Integer> stepRows = tc.isEdited() ? writeEdits(sheet, hi, tc, caseRow) : null;
        Row r = row(sheet, caseRow);
        put(r, cols.outcome(), tc.getStatus().label(), st.status.get(tc.getStatus()));
        put(r, cols.actual(), tc.getActualResult(), null);
        put(r, cols.comment(), tc.getComment(), null);
        put(r, cols.by(), tc.getExecutedBy(), null);
        put(r, cols.at(), tc.getExecutedAt() == null ? null : TIME.format(tc.getExecutedAt()), null);

        for (Step step : tc.getSteps()) {
            Integer sr = stepRows != null ? stepRows.get(step) : step.getSourceRow();
            if (sr == null || sr == caseRow) continue;
            Row stepRow = row(sheet, sr);
            boolean run = step.getOutcome() != Status.NOT_RUN;
            put(stepRow, cols.outcome(), run ? step.getOutcome().label() : null, run ? st.status.get(step.getOutcome()) : null);
            put(stepRow, cols.comment(), step.getComment(), null);
        }
    }

    // ------------------------------------------------------------------ edits written into the original

    /**
     * Writes a test case that was edited in the app back into its rows: ID, title, scenario, preconditions,
     * test data, priority, expected result and the steps. With one row per step, the steps go into the rows
     * they came from; extra steps get new rows inserted under them, and rows of removed steps are emptied.
     * With all steps in one cell, the cell is rewritten as "1. ... 2. ...".
     * Returns the row each step was written to (one-row-per-step layout), so its outcome lands on that row.
     */
    private Map<Step, Integer> writeEdits(Sheet sheet, TestCaseExtractor.HeaderInfo hi, TestCase tc, int caseRow) {
        Map<Step, Integer> stepRows = new IdentityHashMap<>();
        Row r = row(sheet, caseRow);
        putIf(r, hi.col("ID"), tc.getExternalId());
        putIf(r, hi.col("TITLE"), tc.getTitle());
        putIf(r, hi.col("SCENARIO"), tc.getScenario());
        putIf(r, hi.col("PRECONDITIONS"), tc.getPreconditions());
        putIf(r, hi.col("TEST_DATA"), tc.getTestData());
        putIf(r, hi.col("PRIORITY"), tc.getPriority());

        Integer stepsText = hi.col("STEPS_TEXT"), action = hi.col("STEP_ACTION"), number = hi.col("STEP_NUMBER");
        Integer stepExpected = hi.col("STEP_EXPECTED"), expected = hi.col("EXPECTED");
        List<Step> steps = tc.getSteps();
        List<Integer> original = tc.getStepRows() == null ? new ArrayList<>() : new ArrayList<>(tc.getStepRows());
        Collections.sort(original);
        boolean rowPerStep = !original.isEmpty() || (stepsText == null && action != null);

        if (rowPerStep && (action != null || stepsText != null)) {
            int actionCol = action != null ? action : stepsText;
            Integer expCol = stepExpected != null ? stepExpected : expected;
            List<Integer> rows = new ArrayList<>(original);
            if (rows.isEmpty()) rows.add(caseRow); // the first step can sit on the test case's own row
            int extra = steps.size() - rows.size();
            if (extra > 0) {
                int last = rows.get(rows.size() - 1);
                if (last < sheet.getLastRowNum()) sheet.shiftRows(last + 1, sheet.getLastRowNum(), extra, true, false);
                for (int k = 1; k <= extra; k++) rows.add(last + k);
            }
            for (int i = 0; i < rows.size(); i++) {
                Row sr = row(sheet, rows.get(i));
                Step step = i < steps.size() ? steps.get(i) : null;
                if (number != null && number != actionCol) put(sr, number, step == null ? null : String.valueOf(step.getNumber()), null);
                put(sr, actionCol, step == null ? null : step.getAction(), null);
                if (expCol != null) put(sr, expCol, step == null ? null : step.getExpected(), null);
                if (step != null) stepRows.put(step, rows.get(i));
            }
            // The overall expected result: in its own column, or in the shared one when no step sits on this row
            boolean stepOnCaseRow = stepRows.containsValue(caseRow);
            if (expected != null && (stepExpected != null || !stepOnCaseRow)) put(r, expected, tc.getExpectedResult(), null);
        } else if (stepsText != null) {
            put(r, stepsText, numbered(steps.stream().map(Step::getAction).toList()), null);
            if (expected != null) {
                boolean perStep = steps.stream().anyMatch(s -> s.getExpected() != null);
                String exp = perStep ? numbered(steps.stream().map(s -> s.getExpected() == null ? "" : s.getExpected()).toList())
                        : tc.getExpectedResult();
                if (perStep && tc.getExpectedResult() != null) exp = exp + "\n" + tc.getExpectedResult();
                put(r, expected, exp, null);
            }
        } else if (expected != null) {
            put(r, expected, tc.getExpectedResult(), null);
        }
        return stepRows;
    }

    /** "1. First\n2. Second"; a single step is written without a number. */
    private static String numbered(List<String> items) {
        if (items.isEmpty()) return null;
        if (items.size() == 1) return items.get(0);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) b.append('\n');
            b.append(i + 1).append(". ").append(items.get(i) == null ? "" : items.get(i));
        }
        return b.toString();
    }

    private static void putIf(Row r, Integer col, String value) {
        if (col != null) put(r, col, value, null);
    }

    private int addColumn(Sheet sheet, Row header, int col, String title, int width, Styles st) {
        put(header, col, title, st.header);
        sheet.setColumnWidth(col, width * 256);
        return col;
    }

    private static Row row(Sheet sheet, int index) {
        Row r = sheet.getRow(index);
        return r != null ? r : sheet.createRow(index);
    }

    /** Writes a text cell (or clears it when value is null). A null style keeps the cell's own formatting. */
    private static void put(Row row, int col, String value, CellStyle style) {
        Cell c = row.getCell(col);
        if (c == null) c = row.createCell(col);
        // Blank first: some exports use "inline" text cells, and writing over one directly leaves the
        // old text in place for Excel to show. Blanking rebuilds the cell (keeping its formatting).
        c.setBlank();
        if (value != null) c.setCellValue(value.length() > 32000 ? value.substring(0, 32000) : value);
        if (style != null) c.setCellStyle(style);
    }

    // ------------------------------------------------------------------ Test Cases sheet (no uploaded workbook)

    /**
     * For a suite created in the app (or uploaded as an old .xls): a "Test Cases" sheet in the one-row-per-step
     * layout, with the results. It can be uploaded again as it is.
     */
    private void writeTestCasesSheet(XSSFWorkbook wb, Suite suite, Styles st) {
        Sheet s = wb.createSheet(uniqueName(wb, "Test Cases"));
        String[] headers = {"ID", "Title", "Scenario", "Priority", "Preconditions", "Test Data", "Test Step",
                "Step Action", "Step Expected", "Expected Result", "Outcome", "Actual Result", "Comments",
                "Executed By", "Executed At"};
        int[] widths = {16, 50, 24, 10, 32, 28, 9, 50, 45, 40, 14, 36, 32, 18, 17};
        Row h = s.createRow(0);
        for (int i = 0; i < headers.length; i++) {
            put(h, i, headers[i], st.header);
            s.setColumnWidth(i, widths[i] * 256);
        }
        s.createFreezePane(2, 1);
        int r = 1;
        for (TestCase tc : suite.getTestCases()) {
            Row row = s.createRow(r++);
            put(row, 0, tc.getExternalId(), st.wrap);
            put(row, 1, tc.getTitle(), st.wrap);
            put(row, 2, tc.getScenario(), st.wrap);
            put(row, 3, tc.getPriority(), st.wrap);
            put(row, 4, tc.getPreconditions(), st.wrap);
            put(row, 5, tc.getTestData(), st.wrap);
            put(row, 9, tc.getExpectedResult(), st.wrap);
            put(row, 10, tc.getStatus().label(), st.status.get(tc.getStatus()));
            put(row, 11, tc.getActualResult(), st.wrap);
            put(row, 12, tc.getComment(), st.wrap);
            put(row, 13, tc.getExecutedBy(), st.wrap);
            put(row, 14, tc.getExecutedAt() == null ? null : TIME.format(tc.getExecutedAt()), st.wrap);
            // Steps on the rows below the test case, as in a one-row-per-step sheet
            for (Step step : tc.getSteps()) {
                Row sr = s.createRow(r++);
                sr.createCell(6).setCellValue(step.getNumber());
                put(sr, 7, step.getAction(), st.wrap);
                put(sr, 8, step.getExpected(), st.wrap);
                boolean run = step.getOutcome() != Status.NOT_RUN;
                put(sr, 10, run ? step.getOutcome().label() : null, run ? st.status.get(step.getOutcome()) : null);
                put(sr, 12, step.getComment(), st.wrap);
            }
        }
        if (r > 1) s.setAutoFilter(new CellRangeAddress(0, r - 1, 0, headers.length - 1));
    }

    // ------------------------------------------------------------------ Chart sheet

    private void writeChartSheet(XSSFWorkbook wb, Suite suite, Styles st) {
        XSSFSheet s = wb.createSheet(uniqueName(wb, "Chart"));
        s.setColumnWidth(0, 20 * 256);
        s.setColumnWidth(1, 13 * 256);
        s.setColumnWidth(2, 12 * 256);
        s.setColumnWidth(3, 4 * 256);

        Map<Status, Integer> c = suite.counts();
        int total = suite.getTestCases().size();
        int run = total - c.get(Status.NOT_RUN);

        put(row(s, 0), 0, "Test results", st.title);
        put(row(s, 1), 0, suite.getName(), st.muted);
        put(row(s, 2), 0, "Exported from AJM Holdings, " + TIME.format(Instant.now()), st.muted);

        Row h = row(s, 4);
        put(h, 0, "Outcome", st.header);
        put(h, 1, "Test points", st.header);
        put(h, 2, "% of total", st.header);
        int first = 5;
        for (int i = 0; i < ORDER.length; i++) {
            Row r = row(s, first + i);
            put(r, 0, ORDER[i].label(), st.status.get(ORDER[i]));
            r.createCell(1).setCellValue(c.get(ORDER[i]));
            Cell p = r.createCell(2);
            p.setCellValue(total == 0 ? 0 : c.get(ORDER[i]) / (double) total);
            p.setCellStyle(st.percent);
        }
        Row t = row(s, first + ORDER.length);
        put(t, 0, "Total", st.bold);
        Cell tc = t.createCell(1);
        tc.setCellValue(total);
        tc.setCellStyle(st.bold);

        Row r1 = row(s, first + ORDER.length + 2);
        put(r1, 0, "Run", st.bold);
        put(r1, 1, run + " of " + total + (total == 0 ? "" : " (" + Math.round(run * 100.0 / total) + "%)"), null);
        Row r2 = row(s, first + ORDER.length + 3);
        put(r2, 0, "Pass rate", st.bold);
        put(r2, 1, run == 0 ? "–" : c.get(Status.PASS) + " passed of " + run + " run ("
                + Math.round(c.get(Status.PASS) * 100.0 / run) + "%)", null);

        addDoughnut(s, total, c);
    }

    /**
     * A native Excel doughnut chart: one slice per outcome that has at least one test, one colour per
     * outcome, the count on each slice and the total in the title.
     */
    private void addDoughnut(XSSFSheet s, int total, Map<Status, Integer> counts) {
        List<Status> shown = new ArrayList<>();
        for (Status k : ORDER) if (counts.get(k) > 0) shown.add(k);
        String[] labels = new String[shown.size()];
        Integer[] values = new Integer[shown.size()];
        for (int i = 0; i < shown.size(); i++) {
            labels[i] = shown.get(i).label();
            values[i] = counts.get(shown.get(i));
        }

        XSSFDrawing drawing = s.createDrawingPatriarch();
        XSSFClientAnchor anchor = drawing.createAnchor(0, 0, 0, 0, 4, 4, 12, 26);
        XSSFChart chart = drawing.createChart(anchor);
        chart.setTitleText(total + " test points");
        chart.setTitleOverlay(false);
        XDDFChartLegend legend = chart.getOrAddLegend();
        legend.setPosition(LegendPosition.BOTTOM);

        XDDFDoughnutChartData data = (XDDFDoughnutChartData) chart.createData(ChartTypes.DOUGHNUT, null, null);
        data.setVaryColors(true);
        XDDFChartData.Series series = data.addSeries(XDDFDataSourcesFactory.fromArray(labels),
                XDDFDataSourcesFactory.fromArray(values));
        series.setTitle("Outcome", null);
        chart.plot(data);

        // Hole size, slice colours and value labels are set on the chart XML: the XDDF API has no per-slice
        // colours, and XDDF's setHoleSize needs a schema type the slim poi-ooxml-lite jar doesn't include.
        CTDoughnutChart doughnut = chart.getCTChart().getPlotArea().getDoughnutChartArray(0);
        setVal(doughnut.isSetHoleSize() ? doughnut.getHoleSize() : doughnut.addNewHoleSize(), "55");
        setVal(doughnut.isSetFirstSliceAng() ? doughnut.getFirstSliceAng() : doughnut.addNewFirstSliceAng(), "0");
        CTPieSer ser = doughnut.getSerArray(0);
        byte[] white = com.tcm.Theme.rgb(com.tcm.Theme.SURFACE);
        for (int i = 0; i < shown.size(); i++) {
            CTDPt pt = ser.addNewDPt();
            pt.addNewIdx().setVal(i);
            pt.addNewBubble3D().setVal(false);
            CTShapeProperties sp = pt.addNewSpPr();
            sp.addNewSolidFill().addNewSrgbClr().setVal(RGB.get(shown.get(i)));
            CTLineProperties ln = sp.addNewLn();
            ln.setW(19050); // 1.5pt white gap between slices
            ln.addNewSolidFill().addNewSrgbClr().setVal(white);
        }
        CTDLbls lbls = ser.addNewDLbls();
        labelText(lbls.addNewTxPr(), white);
        lbls.addNewShowLegendKey().setVal(false);
        lbls.addNewShowVal().setVal(true);
        lbls.addNewShowCatName().setVal(false);
        lbls.addNewShowSerName().setVal(false);
        lbls.addNewShowPercent().setVal(false);
        lbls.addNewShowBubbleSize().setVal(false);
        lbls.addNewShowLeaderLines().setVal(false);
    }

    /** Sets an element's val="..." attribute as plain text, without xmlbeans type checks. */
    private static void setVal(XmlObject element, String value) {
        XmlCursor cur = element.newCursor();
        try {
            cur.setAttributeText(new QName("val"), value);
        } finally {
            cur.dispose();
        }
    }

    private static void labelText(CTTextBody body, byte[] color) {
        body.addNewBodyPr();
        body.addNewLstStyle();
        CTTextCharacterProperties rp = body.addNewP().addNewPPr().addNewDefRPr();
        rp.setB(true);
        rp.setSz(1100);
        rp.addNewSolidFill().addNewSrgbClr().setVal(color);
    }

    // ------------------------------------------------------------------ Results sheet

    private void writeResults(XSSFWorkbook wb, Suite suite, Styles st) {
        Sheet s = wb.createSheet(uniqueName(wb, "Results"));
        String[] headers = TestCaseExtractor.RESULTS_HEADER.toArray(new String[0]);
        int[] widths = {6, 24, 45, 28, 35, 60, 50, 14, 40, 35, 18, 17};

        Row h = s.createRow(0);
        for (int i = 0; i < headers.length; i++) {
            put(h, i, headers[i], st.header);
            s.setColumnWidth(i, widths[i] * 256);
        }
        s.createFreezePane(0, 1);

        int r = 1;
        for (TestCase tc : suite.getTestCases()) {
            Row row = s.createRow(r++);
            int c = 0;
            row.createCell(c++).setCellValue(tc.getNumber());
            put(row, c++, tc.getExternalId(), st.wrap);
            put(row, c++, tc.getTitle(), st.wrap);
            put(row, c++, tc.getScenario(), st.wrap);
            put(row, c++, tc.getPreconditions(), st.wrap);
            put(row, c++, formatSteps(tc.getSteps()), st.wrap);
            put(row, c++, formatExpected(tc), st.wrap);
            put(row, c++, tc.getStatus().label(), st.status.get(tc.getStatus()));
            put(row, c++, tc.getActualResult(), st.wrap);
            put(row, c++, tc.getComment(), st.wrap);
            put(row, c++, tc.getExecutedBy(), st.wrap);
            put(row, c, tc.getExecutedAt() == null ? null : TIME.format(tc.getExecutedAt()), st.wrap);
        }
        if (r > 1) s.setAutoFilter(new CellRangeAddress(0, r - 1, 0, headers.length - 1));
    }

    private String formatSteps(List<Step> steps) {
        StringBuilder sb = new StringBuilder();
        for (Step step : steps) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(step.getNumber()).append(". ").append(step.getAction() == null ? "" : step.getAction());
            if (step.getOutcome() != Status.NOT_RUN) sb.append("  [").append(step.getOutcome().label()).append(']');
            if (step.getComment() != null) sb.append("  (").append(step.getComment()).append(')');
        }
        return sb.toString();
    }

    private String formatExpected(TestCase tc) {
        StringBuilder sb = new StringBuilder();
        if (tc.getExpectedResult() != null) sb.append(tc.getExpectedResult());
        for (Step step : tc.getSteps()) {
            if (step.getExpected() == null) continue;
            if (sb.length() > 0) sb.append('\n');
            sb.append(step.getNumber()).append(". ").append(step.getExpected());
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------ helpers

    /** "Chart", or "Chart (2)" if the uploaded workbook already has a sheet with that name. */
    private static String uniqueName(Workbook wb, String base) {
        String name = base;
        for (int i = 2; wb.getSheet(name) != null; i++) name = base + " (" + i + ")";
        return name;
    }

    private static byte[] rgb(int r, int g, int b) {
        return new byte[]{(byte) r, (byte) g, (byte) b};
    }

    private static class Styles {
        final CellStyle header, wrap, bold, title, muted, percent;
        final Map<Status, CellStyle> status = new EnumMap<>(Status.class);

        Styles(XSSFWorkbook wb) {
            Font boldFont = wb.createFont();
            boldFont.setBold(true);

            Font headerFont = wb.createFont();
            headerFont.setBold(true);
            headerFont.setColor(IndexedColors.WHITE.getIndex());

            XSSFFont titleFont = wb.createFont();
            titleFont.setBold(true);
            titleFont.setFontHeightInPoints((short) 14);
            titleFont.setColor(new XSSFColor(com.tcm.Theme.rgb(com.tcm.Theme.BLUE_DARK), null)); // TestFlow blue

            Font mutedFont = wb.createFont();
            mutedFont.setColor(IndexedColors.GREY_50_PERCENT.getIndex());

            XSSFCellStyle h = wb.createCellStyle();
            h.setFont(headerFont);
            h.setFillForegroundColor(new XSSFColor(com.tcm.Theme.rgb(com.tcm.Theme.BLUE), null)); // header bars: TestFlow blue
            h.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            h.setVerticalAlignment(VerticalAlignment.CENTER);
            header = h;

            wrap = wb.createCellStyle();
            wrap.setWrapText(true);
            wrap.setVerticalAlignment(VerticalAlignment.TOP);

            bold = wb.createCellStyle();
            bold.setFont(boldFont);

            title = wb.createCellStyle();
            title.setFont(titleFont);

            muted = wb.createCellStyle();
            muted.setFont(mutedFont);

            percent = wb.createCellStyle();
            percent.setDataFormat(wb.createDataFormat().getFormat("0%"));

            status.put(Status.PASS, fill(wb, boldFont, com.tcm.Theme.SUCCESS_BG));
            status.put(Status.FAIL, fill(wb, boldFont, com.tcm.Theme.ERROR_BG));
            status.put(Status.BLOCKED, fill(wb, boldFont, com.tcm.Theme.NEUTRAL_BG));
            status.put(Status.NOT_APPLICABLE, fill(wb, boldFont, com.tcm.Theme.NA_BG));
            status.put(Status.NOT_RUN, fill(wb, null, com.tcm.Theme.NEUTRAL_BG));
        }

        private CellStyle fill(XSSFWorkbook wb, Font font, String hex) {
            XSSFCellStyle s = wb.createCellStyle();
            if (font != null) s.setFont(font);
            s.setFillForegroundColor(new XSSFColor(com.tcm.Theme.rgb(hex), null));
            s.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            s.setVerticalAlignment(VerticalAlignment.TOP);
            return s;
        }
    }
}
