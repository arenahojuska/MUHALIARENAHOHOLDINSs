package com.tcm.excel;

import com.tcm.model.Status;
import com.tcm.model.Step;
import com.tcm.model.TestCase;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns spreadsheet rows into test cases. Plain Java, no Excel library, so it is easy to test.
 *
 * Supports two layouts (and a mix of them across sheets):
 *   Layout A - one row per test case, all steps in one cell ("1. Do this 2. Do that")
 *   Layout B - one row per step; the test case ID/title is only on its first row
 *
 * Columns are matched by header name, so wording, order and extra columns don't matter.
 */
public class TestCaseExtractor {

    public static final String LAYOUT_ROW_PER_CASE = "One row per test case";
    public static final String LAYOUT_ROW_PER_STEP = "One row per step";

    /** What a column means. */
    enum Role {
        ID, TITLE, SCENARIO, STEPS_TEXT, STEP_ACTION, STEP_NUMBER, STEP_EXPECTED,
        EXPECTED, PRECONDITIONS, TEST_DATA, PRIORITY, STATUS, ACTUAL, COMMENT
    }

    /**
     * Header names per role, in priority order. Headers are normalised to lowercase letters and digits,
     * so "Test_Steps", "Test Steps" and "TEST-STEPS" all become "teststeps".
     * Roles are assigned in this order and each column gets at most one role. For example with
     * the headers "Test Step" + "Step Action", STEP_ACTION claims "Step Action" first, and
     * "Test Step" is then left for STEP_NUMBER.
     */
    private static final LinkedHashMap<Role, List<String>> ALIASES = new LinkedHashMap<>();
    static {
        ALIASES.put(Role.ID, List.of("tcid", "testcaseid", "testid", "caseid", "id", "tcno", "testcaseno",
                "testcasenumber", "testcaseref", "tcnumber", "ref"));
        ALIASES.put(Role.STEPS_TEXT, List.of("teststeps", "steps", "stepstoreproduce", "testprocedure",
                "procedure", "stepsdescription"));
        ALIASES.put(Role.STEP_EXPECTED, List.of("stepexpected", "stepexpectedresult", "stepexpectedresults",
                "expectedstep"));
        ALIASES.put(Role.STEP_ACTION, List.of("stepaction", "stepactions", "action", "actions",
                "stepdescription", "stepdetails", "teststep", "step"));
        ALIASES.put(Role.STEP_NUMBER, List.of("stepno", "stepnumber", "stepnum", "stepid", "teststep", "step",
                "stepsno"));
        ALIASES.put(Role.TITLE, List.of("title", "testcasetitle", "testcasename", "testname", "name", "summary",
                "testcase", "testcasedescription", "description", "testcasesummary", "testscenario", "scenario"));
        ALIASES.put(Role.SCENARIO, List.of("testscenario", "scenario", "feature", "module", "testsuite",
                "functionality"));
        ALIASES.put(Role.EXPECTED, List.of("expectedresult", "expectedresults", "expected", "expectedoutcome",
                "expectedoutput", "expectedbehaviour", "expectedbehavior"));
        ALIASES.put(Role.PRECONDITIONS, List.of("preconditions", "precondition", "prerequisites",
                "prerequisite", "setup"));
        ALIASES.put(Role.TEST_DATA, List.of("testdata", "data", "inputdata", "sampledata", "testinput", "testinputs"));
        ALIASES.put(Role.PRIORITY, List.of("priority", "criticality", "severity"));
        ALIASES.put(Role.STATUS, List.of("status", "result", "executionstatus", "teststatus", "outcome",
                "passfail", "testresult"));
        ALIASES.put(Role.ACTUAL, List.of("actualresult", "actualresults", "actual", "actualoutcome"));
        ALIASES.put(Role.COMMENT, List.of("comments", "comment", "testercomments", "remarks"));
    }

    /** Roles that make a row recognisable as the header of a test case table. */
    private static final Set<Role> CORE_ROLES = EnumSet.of(Role.ID, Role.TITLE, Role.STEPS_TEXT,
            Role.STEP_ACTION, Role.EXPECTED, Role.STEP_EXPECTED);

    public static class Result {
        public final List<TestCase> testCases = new ArrayList<>();
        public final Set<String> layouts = new LinkedHashSet<>();
        public final List<String> skippedSheets = new ArrayList<>();
    }

    public Result extract(List<SheetData> sheets) {
        Result result = new Result();
        for (SheetData sheet : sheets) {
            // The "Results" summary sheet this app adds to downloads: skip it, or uploading a downloaded
            // file again would give every test case twice.
            if (isResultsSummary(sheet)) continue;
            // The generator's questions for the business analyst aren't test cases
            if (QUESTIONS_SHEET.equalsIgnoreCase(sheet.name().trim())) continue;
            int before = result.testCases.size();
            extractSheet(sheet, result);
            if (result.testCases.size() == before) result.skippedSheets.add(sheet.name());
        }
        int n = 1;
        for (TestCase tc : result.testCases) {
            tc.setNumber(n++);
            if (tc.getTitle() == null) {
                if (tc.getExternalId() != null) tc.setTitle(tc.getExternalId());
                else if (!tc.getSteps().isEmpty()) tc.setTitle(shorten(tc.getSteps().get(0).getAction(), 90));
                else tc.setTitle("Untitled test case");
            }
        }
        return result;
    }

    /** The sheet of questions for the business analyst in a generated test case workbook. */
    public static final String QUESTIONS_SHEET = "Questions for BA";

    /** Header of the Results sheet that ExcelExporter adds to downloads. */
    public static final List<String> RESULTS_HEADER = List.of("No.", "Test Case ID", "Title", "Scenario", "Preconditions",
            "Steps", "Expected Result", "Outcome", "Actual Result", "Comment", "Executed By", "Executed At");

    private static boolean isResultsSummary(SheetData sheet) {
        if (sheet.rows().isEmpty()) return false;
        List<String> first = sheet.rows().get(0);
        if (first.size() < RESULTS_HEADER.size()) return false;
        for (int i = 0; i < RESULTS_HEADER.size(); i++) if (!RESULTS_HEADER.get(i).equals(first.get(i).trim())) return false;
        return true;
    }

    // ------------------------------------------------------------------ one sheet

    private void extractSheet(SheetData sheet, Result result) {
        Header header = findHeader(sheet);
        if (header == null) return;
        Map<Role, Integer> cols = header.roles;
        boolean hasCaseKey = cols.containsKey(Role.ID) || cols.containsKey(Role.TITLE);
        boolean hasStepColumns = cols.containsKey(Role.STEP_ACTION) || cols.containsKey(Role.STEP_EXPECTED);

        TestCase current = null;
        boolean sawRowPerCase = false, sawRowPerStep = false;

        for (int r = header.row + 1; r < sheet.rows().size(); r++) {
            if (isBlankRow(sheet.rows().get(r))) continue;

            String id = get(sheet, r, cols.get(Role.ID));
            String title = get(sheet, r, cols.get(Role.TITLE));
            String stepsText = get(sheet, r, cols.get(Role.STEPS_TEXT));
            String action = get(sheet, r, cols.get(Role.STEP_ACTION));
            String stepNo = get(sheet, r, cols.get(Role.STEP_NUMBER));
            String stepExpected = get(sheet, r, cols.get(Role.STEP_EXPECTED));
            String expected = get(sheet, r, cols.get(Role.EXPECTED));

            // A row starts a new test case when it has an ID or a title. Rows without either are
            // steps of the test case above (Layout B). With neither column, every row is a test case.
            boolean startsNewCase = !hasCaseKey || !id.isEmpty() || !title.isEmpty();

            if (startsNewCase) {
                current = newCase(sheet, r, header, id, title);
                current.setSourceRow(r);
                result.testCases.add(current);

                if (!stepsText.isEmpty()) {
                    addStepsFromText(current, stepsText, expected);
                    if (current.getSteps().size() > 1) sawRowPerCase = true;
                } else if (!action.isEmpty() || !stepExpected.isEmpty()) {
                    // First step written on the same row as the test case.
                    addStep(current, stepNo, action, stepExpected.isEmpty() ? expected : stepExpected).setSourceRow(r);
                } else if (!expected.isEmpty()) {
                    current.setExpectedResult(expected);
                }
            } else if (current != null) {
                sawRowPerStep = true;
                if (!action.isEmpty() || !stepExpected.isEmpty()) {
                    addStep(current, stepNo, action, stepExpected.isEmpty() ? expected : stepExpected).setSourceRow(r);
                } else if (!stepsText.isEmpty()) {
                    // "Steps" column used with one step per row.
                    addStep(current, stepNo, stepsText, expected).setSourceRow(r);
                } else if (!expected.isEmpty()) {
                    current.setExpectedResult(join(current.getExpectedResult(), expected));
                }
            }
        }

        if (sawRowPerCase) result.layouts.add(LAYOUT_ROW_PER_CASE);
        if (sawRowPerStep || (hasStepColumns && !sawRowPerCase)) result.layouts.add(LAYOUT_ROW_PER_STEP);
        if (!sawRowPerCase && !sawRowPerStep && !hasStepColumns) result.layouts.add(LAYOUT_ROW_PER_CASE);
    }

    private TestCase newCase(SheetData sheet, int r, Header header, String id, String title) {
        Map<Role, Integer> cols = header.roles;
        TestCase tc = new TestCase();
        tc.setSheet(sheet.name());
        tc.setExternalId(blankToNull(id));
        tc.setTitle(blankToNull(title));
        tc.setScenario(blankToNull(get(sheet, r, cols.get(Role.SCENARIO))));
        tc.setPreconditions(blankToNull(get(sheet, r, cols.get(Role.PRECONDITIONS))));
        tc.setTestData(blankToNull(get(sheet, r, cols.get(Role.TEST_DATA))));
        tc.setPriority(blankToNull(get(sheet, r, cols.get(Role.PRIORITY))));
        tc.setStatus(Status.fromText(get(sheet, r, cols.get(Role.STATUS))));
        tc.setActualResult(blankToNull(get(sheet, r, cols.get(Role.ACTUAL))));
        tc.setComment(blankToNull(get(sheet, r, cols.get(Role.COMMENT))));
        for (Map.Entry<Integer, String> other : header.otherColumns.entrySet()) {
            String v = get(sheet, r, other.getKey());
            if (!v.isEmpty()) tc.getOtherFields().put(other.getValue(), v);
        }
        return tc;
    }

    private Step addStep(TestCase tc, String stepNo, String action, String expected) {
        int number = tc.getSteps().size() + 1;
        try {
            if (!stepNo.isEmpty()) number = (int) Double.parseDouble(stepNo.trim());
        } catch (NumberFormatException ignored) { }
        Step step = new Step(number, stripNumbering(action), blankToNull(expected));
        tc.getSteps().add(step);
        return step;
    }

    /**
     * Layout A: split "1. Open site 2. Log in" into separate steps. If the expected-result cell is
     * numbered the same way, each step gets its own expected result; otherwise the expected result
     * applies to the whole test case.
     */
    private void addStepsFromText(TestCase tc, String stepsText, String expectedText) {
        List<String> steps = StepSplitter.split(stepsText);
        if (steps.size() == 1) {
            tc.getSteps().add(new Step(1, steps.get(0), blankToNull(expectedText)));
            return;
        }
        // Expected results labelled "Step 2: ... Step 5: ..." go to those steps, even when some steps have none.
        Map<Integer, String> labelled = StepSplitter.byStepNumber(expectedText);
        labelled.keySet().removeIf(k -> k > steps.size());
        long labels = labelled.keySet().stream().filter(k -> k > 0).count();
        // Two or more labels, or one at the very start: a passing mention of "step 3" in a sentence doesn't count.
        boolean byLabel = (labels >= 2 || (labels == 1 && !labelled.containsKey(0)))
                && StepSplitter.split(expectedText).size() != steps.size();
        if (byLabel) {
            for (int i = 0; i < steps.size(); i++) tc.getSteps().add(new Step(i + 1, steps.get(i), labelled.get(i + 1)));
            if (labelled.containsKey(0)) tc.setExpectedResult(labelled.get(0));
            return;
        }
        List<String> expected = expectedText.isEmpty() ? List.of() : StepSplitter.split(expectedText);
        boolean perStep = expected.size() == steps.size();
        for (int i = 0; i < steps.size(); i++) {
            tc.getSteps().add(new Step(i + 1, steps.get(i), perStep ? expected.get(i) : null));
        }
        if (!perStep && !expectedText.isEmpty()) tc.setExpectedResult(expectedText);
    }

    // ------------------------------------------------------------------ header detection

    /**
     * Where the header row is in a sheet and which columns already hold results.
     * Used when writing outcomes back into the uploaded workbook. Column indexes are 0-based; null = no such column.
     */
    public record HeaderInfo(int row, Integer statusCol, Integer actualCol, Integer commentCol, int lastCol,
                             Map<String, Integer> fields) {
        /** Column of a field such as "TITLE", "STEP_ACTION" or "EXPECTED", or null when the sheet has none. */
        public Integer col(String field) { return fields.get(field); }
    }

    public HeaderInfo locateHeader(SheetData sheet) {
        Header h = findHeader(sheet);
        if (h == null) return null;
        int last = sheet.rows().get(h.row).size() - 1;
        for (int c = last; c >= 0; c--) {
            if (!clean(sheet.cell(h.row, c)).isEmpty()) { last = c; break; }
        }
        Map<String, Integer> fields = new HashMap<>();
        for (Map.Entry<Role, Integer> e : h.roles.entrySet()) fields.put(e.getKey().name(), e.getValue());
        return new HeaderInfo(h.row, h.roles.get(Role.STATUS), h.roles.get(Role.ACTUAL), h.roles.get(Role.COMMENT), last, fields);
    }

    private static class Header {
        int row;
        final Map<Role, Integer> roles = new EnumMap<>(Role.class);
        final Map<Integer, String> otherColumns = new LinkedHashMap<>();
    }

    /** Looks at the first 30 rows and picks the one that looks most like a header row. */
    private Header findHeader(SheetData sheet) {
        Header best = null;
        int bestScore = 0;
        int last = Math.min(sheet.rows().size(), 30);
        for (int r = 0; r < last; r++) {
            Header h = matchHeader(sheet.rows().get(r), r);
            long core = h.roles.keySet().stream().filter(CORE_ROLES::contains).count();
            boolean usable = h.roles.containsKey(Role.TITLE) || h.roles.containsKey(Role.STEPS_TEXT)
                    || h.roles.containsKey(Role.STEP_ACTION);
            int score = h.roles.size() + (int) core;
            if (usable && core >= 2 && score > bestScore) {
                best = h;
                bestScore = score;
            }
        }
        return best;
    }

    private Header matchHeader(List<String> cells, int rowIndex) {
        Header h = new Header();
        h.row = rowIndex;
        Map<Integer, String> norm = new LinkedHashMap<>();
        Map<Integer, String> label = new LinkedHashMap<>();
        for (int c = 0; c < cells.size(); c++) {
            String text = clean(cells.get(c));
            if (text.isEmpty()) continue;
            norm.put(c, normalise(text));
            label.put(c, text.replace('_', ' ').replaceAll("\\s+", " ").trim());
        }
        Set<Integer> taken = new HashSet<>();
        for (Map.Entry<Role, List<String>> e : ALIASES.entrySet()) {
            Integer col = findColumn(norm, e.getValue(), taken);
            if (col != null) {
                h.roles.put(e.getKey(), col);
                taken.add(col);
            }
        }
        for (Map.Entry<Integer, String> e : label.entrySet()) {
            if (!taken.contains(e.getKey())) h.otherColumns.put(e.getKey(), e.getValue());
        }
        return h;
    }

    private static Integer findColumn(Map<Integer, String> norm, List<String> aliases, Set<Integer> taken) {
        for (String alias : aliases) {
            for (Map.Entry<Integer, String> e : norm.entrySet()) {
                if (!taken.contains(e.getKey()) && e.getValue().equals(alias)) return e.getKey();
            }
        }
        return null;
    }

    static String normalise(String s) {
        return s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    // ------------------------------------------------------------------ text helpers

    private static String get(SheetData sheet, int row, Integer col) {
        return clean(sheet.cell(row, col));
    }

    /** Normalises line endings and non-breaking spaces, trims. */
    static String clean(String s) {
        if (s == null) return "";
        return s.replace("\r\n", "\n").replace('\r', '\n').replace(' ', ' ').trim();
    }

    private static boolean isBlankRow(List<String> row) {
        for (String v : row) if (!clean(v).isEmpty()) return false;
        return true;
    }

    private static final Pattern LEADING_NUMBER = Pattern.compile("^\\s*(?:step\\s*\\d{1,3}\\s*[.):-]?|\\d{1,3}\\s*[.):-])\\s+",
            Pattern.CASE_INSENSITIVE);

    static String stripNumbering(String s) {
        if (s == null) return null;
        Matcher m = LEADING_NUMBER.matcher(s);
        return m.find() ? s.substring(m.end()).trim() : s.trim();
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }

    private static String join(String a, String b) {
        return a == null ? b : a + "\n" + b;
    }

    private static String shorten(String s, int max) {
        if (s == null) return null;
        return s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }
}
