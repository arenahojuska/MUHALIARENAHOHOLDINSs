package com.tcm.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tcm.excel.ExcelParser;
import com.tcm.excel.TestCaseExtractor;
import com.tcm.model.Project;
import com.tcm.model.Screenshot;
import com.tcm.model.Status;
import com.tcm.model.Step;
import com.tcm.model.Suite;
import com.tcm.model.TestCase;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Keeps uploaded suites in memory and saves them to a JSON file after every change,
 * so results survive a restart. Every suite belongs to the user who uploaded it, and every
 * method takes that user's id: a suite owned by someone else behaves as if it doesn't exist.
 */
@Service
public class SuiteService {

    private static final Logger log = LoggerFactory.getLogger(SuiteService.class);

    private final Map<String, Suite> suites = new ConcurrentHashMap<>();
    private final Map<String, Project> projects = new ConcurrentHashMap<>();
    private final ObjectMapper mapper;
    private final Path dataFile;

    /**
     * defaultOwner receives suites saved before accounts existed (they have no owner yet).
     */
    @Autowired
    public SuiteService(ObjectMapper mapper, @Value("${tcm.data-dir:data}") String dataDir, UserService users) {
        this(mapper, dataDir, users.firstUserId());
    }

    /** For tests and tools: give suites without an owner to defaultOwner. */
    public SuiteService(ObjectMapper mapper, String dataDir, String defaultOwner) {
        this.mapper = mapper;
        this.dataFile = Paths.get(dataDir).toAbsolutePath().resolve("suites.json");
        load(defaultOwner);
    }

    /** This user's suites, newest first. */
    public List<Suite> all(String ownerId) {
        List<Suite> list = new ArrayList<>();
        for (Suite s : suites.values()) if (Objects.equals(s.getOwnerId(), ownerId)) list.add(s);
        list.sort(Comparator.comparing(Suite::getUploadedAt, Comparator.nullsLast(Comparator.reverseOrder())));
        return list;
    }

    public Optional<Suite> get(String id, String ownerId) {
        Suite s = id == null ? null : suites.get(id);
        return s != null && Objects.equals(s.getOwnerId(), ownerId) ? Optional.of(s) : Optional.empty();
    }

    private Suite owned(String id, String ownerId) {
        return get(id, ownerId).orElseThrow(() -> new NoSuchElementException("Suite not found"));
    }

    public Suite importExcel(String ownerId, String fileName, InputStream in) throws IOException {
        return importExcel(ownerId, null, fileName, in);
    }

    /** Imports an uploaded workbook as a new suite in a project (null: the user's default project). */
    public Suite importExcel(String ownerId, String projectId, String fileName, InputStream in) throws IOException {
        byte[] bytes = in.readAllBytes();
        boolean html = fileName.toLowerCase(Locale.ROOT).matches(".*\\.html?$");
        TestCaseExtractor.Result parsed = html
                ? new TestCaseExtractor().extract(new com.tcm.excel.HtmlTableReader().read(bytes))
                : new ExcelParser().parse(new java.io.ByteArrayInputStream(bytes));
        Suite suite = importParsed(ownerId, projectId, fileName, parsed);
        // Keep a copy of the upload so the export can write results back into the same workbook.
        if (fileName.toLowerCase(Locale.ROOT).matches(".*\\.(xlsx|xlsm)$")) {
            try {
                Files.createDirectories(uploadsDir());
                Files.write(uploadsDir().resolve(suite.getId() + ".xlsx"), bytes);
            } catch (IOException e) {
                log.warn("Could not keep a copy of {}: {}", fileName, e.getMessage());
            }
        }
        return suite;
    }

    /**
     * Imports a workbook made by the app (the test case generator) as a new suite. enrich can add details
     * the workbook has no columns for (preconditions, test data, priority). The workbook is kept, so the
     * suite's Download Excel writes results back into it.
     */
    public synchronized Suite importWorkbook(String ownerId, String projectId, String fileName, byte[] bytes,
                                             java.util.function.Consumer<List<TestCase>> enrich) throws IOException {
        TestCaseExtractor.Result parsed = new ExcelParser().parse(new java.io.ByteArrayInputStream(bytes));
        if (enrich != null) enrich.accept(parsed.testCases);
        Suite suite = importParsed(ownerId, projectId, fileName, parsed);
        Files.createDirectories(uploadsDir());
        Files.write(uploadsDir().resolve(suite.getId() + ".xlsx"), bytes);
        return suite;
    }

    /** The uploaded workbook, if a copy was kept (uploads from before this version have none). */
    public byte[] original(String id, String ownerId) {
        if (get(id, ownerId).isEmpty()) return null;
        Path p = uploadsDir().resolve(id + ".xlsx");
        try {
            return Files.exists(p) ? Files.readAllBytes(p) : null;
        } catch (IOException e) {
            return null;
        }
    }

    private Path uploadsDir() {
        return dataFile.resolveSibling("uploads");
    }

    /** Stores test cases that have already been extracted from a workbook. */
    public synchronized Suite importParsed(String ownerId, String fileName, TestCaseExtractor.Result parsed) {
        return importParsed(ownerId, null, fileName, parsed);
    }

    public synchronized Suite importParsed(String ownerId, String projectId, String fileName, TestCaseExtractor.Result parsed) {
        if (ownerId == null) throw new IllegalArgumentException("Please sign in.");
        String project = projectFor(ownerId, projectId);
        if (parsed.testCases.isEmpty()) {
            throw new IllegalArgumentException("No test cases found in " + fileName + ". It needs a table with a header row "
                    + "with columns such as Title, Test Steps (or Step Action) and Expected Result.");
        }
        Suite suite = new Suite();
        suite.setId(UUID.randomUUID().toString().substring(0, 8));
        suite.setOwnerId(ownerId);
        suite.setFileName(fileName);
        suite.setName(cleanName(fileName));
        suite.setUploadedAt(Instant.now());
        suite.setLayout(String.join(" + ", parsed.layouts));
        suite.setProjectId(project);
        suite.setTestCases(parsed.testCases);
        suites.put(suite.getId(), suite);
        save();
        return suite;
    }

    /** A change to one step in the test runner. index is 0-based; null fields are left unchanged. */
    public record StepResult(int index, Status outcome, String comment) {}

    /**
     * Updates a test case's result. Any argument left null is not changed.
     * Setting the status to NOT_RUN ("Reset test to active") also clears the step outcomes.
     */
    public synchronized TestCase updateResult(String ownerId, String suiteId, int number, Status status, String actualResult,
                                              String comment, String executedBy, List<StepResult> steps) {
        TestCase tc = find(ownerId, suiteId, number);
        if (steps != null) {
            for (StepResult sr : steps) {
                if (sr.index() < 0 || sr.index() >= tc.getSteps().size()) continue;
                Step step = tc.getSteps().get(sr.index());
                if (sr.outcome() != null) step.setOutcome(sr.outcome());
                if (sr.comment() != null) step.setComment(blankToNull(sr.comment()));
            }
        }
        if (actualResult != null) tc.setActualResult(blankToNull(actualResult));
        if (comment != null) tc.setComment(blankToNull(comment));
        if (status != null) applyOutcome(tc, status, executedBy);
        save();
        return tc;
    }

    /** Sets the same outcome on several test cases at once ("Mark outcome" on selected rows). */
    public synchronized List<TestCase> markOutcome(String ownerId, String suiteId, List<Integer> numbers, Status status,
                                                   String executedBy) {
        if (status == null) throw new IllegalArgumentException("Choose an outcome.");
        List<TestCase> changed = new ArrayList<>();
        for (Integer n : numbers == null ? List.<Integer>of() : numbers) {
            TestCase tc = find(ownerId, suiteId, n);
            applyOutcome(tc, status, executedBy);
            changed.add(tc);
        }
        save();
        return changed;
    }

    private void applyOutcome(TestCase tc, Status status, String executedBy) {
        Instant now = Instant.now();
        tc.setStatus(status);
        if (status == Status.NOT_RUN) {
            tc.setExecutedAt(null);
            tc.setExecutedBy(null);
            for (Step s : tc.getSteps()) {
                s.setOutcome(Status.NOT_RUN);
                s.setComment(null);
            }
        } else {
            tc.setExecutedAt(now);
            tc.setExecutedBy(blankToNull(executedBy));
        }
    }

    private TestCase find(String ownerId, String suiteId, int number) {
        Suite suite = owned(suiteId, ownerId);
        return suite.getTestCases().stream().filter(t -> t.getNumber() == number).findFirst()
                .orElseThrow(() -> new NoSuchElementException("Test case " + number + " not found"));
    }

    public synchronized Suite resetResults(String ownerId, String suiteId) {
        Suite suite = owned(suiteId, ownerId);
        for (TestCase tc : suite.getTestCases()) {
            tc.setStatus(Status.NOT_RUN);
            tc.setActualResult(null);
            tc.setComment(null);
            tc.setExecutedAt(null);
            tc.setExecutedBy(null);
            for (Step s : tc.getSteps()) {
                s.setOutcome(Status.NOT_RUN);
                s.setComment(null);
            }
        }
        save();
        return suite;
    }

    // ------------------------------------------------------------------ editing a test case

    /**
     * One step in an edited test case. from is the 0-based index of the step it was before the edit
     * (it keeps that step's outcome, comment and screenshots); null for a new step.
     */
    public record StepEdit(Integer from, String action, String expected) {}

    /** The new text of a test case. Every field is replaced, so send them all. */
    public record CaseEdit(String externalId, String title, String scenario, String priority, String preconditions,
                           String testData, String expectedResult, List<StepEdit> steps) {}

    /**
     * Changes a test case's text and steps. Steps can be changed, added, removed and reordered; a step that
     * stays keeps its result and screenshots, and the screenshots of a removed step are deleted.
     */
    public synchronized TestCase editCase(String ownerId, String suiteId, int number, CaseEdit edit, String editedBy) {
        TestCase tc = find(ownerId, suiteId, number);
        applyEdit(suiteId, tc, edit, editedBy);
        save();
        return tc;
    }

    /** Layout name of a suite made from Test case generation (master list 1B). */
    public static final String LAYOUT_GENERATED = "Generated by Test case generation";

    /** A test case exactly as Test case generation wrote it. */
    public record GeneratedCase(String externalId, String title, String scenario, String priority, String preconditions,
                                String testData, List<StepEdit> steps, Map<String, String> otherFields) {}

    /**
     * Adds (number null) or updates a generated test case, without marking it as edited by a tester, so a later
     * generation can still tell the tester's own changes apart. Steps that stay keep their results.
     */
    public synchronized TestCase putGenerated(String ownerId, String suiteId, Integer number, GeneratedCase c) {
        Suite suite = owned(suiteId, ownerId);
        TestCase tc = number == null ? new TestCase() : find(ownerId, suiteId, number);
        String title = clean(c.title());
        if (title == null) throw new IllegalArgumentException("A generated test case has no title.");
        List<Step> old = tc.getSteps(), steps = new ArrayList<>();
        for (StepEdit se : c.steps() == null ? List.<StepEdit>of() : c.steps()) {
            String action = clean(se.action()), expected = clean(se.expected());
            if (action == null && expected == null) continue;
            int i = steps.size();
            Step step = i < old.size() ? old.get(i) : new Step();
            step.setAction(action);
            step.setExpected(expected);
            step.setNumber(i + 1);
            steps.add(step);
        }
        tc.setSteps(steps);
        tc.setExternalId(clean(c.externalId()));
        tc.setTitle(title);
        tc.setScenario(clean(c.scenario()));
        tc.setPriority(clean(c.priority()));
        tc.setPreconditions(clean(c.preconditions()));
        tc.setTestData(clean(c.testData()));
        if (c.otherFields() != null) {
            for (Map.Entry<String, String> e : c.otherFields().entrySet()) {
                if (e.getValue() == null) tc.getOtherFields().remove(e.getKey());
                else tc.getOtherFields().put(e.getKey(), e.getValue());
            }
        }
        if (number == null) {
            int max = suite.getTestCases().stream().mapToInt(TestCase::getNumber).max().orElse(0);
            tc.setNumber(max + 1);
            suite.getTestCases().add(tc);
        }
        save();
        return tc;
    }

    /** Sets (or with null removes) one extra field of a test case, like "Generation": "Not in latest generation". */
    public synchronized TestCase setField(String ownerId, String suiteId, int number, String field, String value) {
        TestCase tc = find(ownerId, suiteId, number);
        if (value == null) tc.getOtherFields().remove(field);
        else tc.getOtherFields().put(field, value);
        save();
        return tc;
    }

    /**
     * Links a test case to requirements (master list 1B): the matrix and the counts work from this field. Null leaves
     * the links as they are; an empty list removes them.
     */
    public synchronized TestCase linkRequirements(String ownerId, String suiteId, int number, List<String> ids) {
        List<String> clean = checkRequirementIds(ids);
        if (clean == null) return find(ownerId, suiteId, number);
        return setField(ownerId, suiteId, number, "Requirements", clean.isEmpty() ? null : String.join(", ", clean));
    }

    /** The ids without spaces and doubles; null stays null. Refuses anything that isn't an id. */
    public static List<String> checkRequirementIds(List<String> ids) {
        if (ids == null) return null;
        if (ids.size() > 200) throw new IllegalArgumentException("A test case can cover 200 requirements at most.");
        List<String> out = new ArrayList<>();
        for (String id : ids) {
            String s = id == null ? "" : id.trim();
            if (!s.matches("[A-Za-z0-9._-]{1,60}")) throw new IllegalArgumentException("\"" + s + "\" isn't a requirement ID. Use an ID like REQ-001.");
            if (!out.contains(s)) out.add(s);
        }
        return out;
    }

    /** An empty suite made for a scenario of a generated test design. */
    public synchronized Suite createGeneratedSuite(String ownerId, String projectId, String name, String fileName) {
        Suite suite = createSuite(ownerId, projectId, name);
        suite.setLayout(LAYOUT_GENERATED);
        suite.setFileName(fileName);
        save();
        return suite;
    }

    /** Layout name of a suite created in the app rather than uploaded. */
    public static final String LAYOUT_CREATED = "Created in the app";

    /** An empty suite to add test cases to by hand. */
    public synchronized Suite createSuite(String ownerId, String name) {
        return createSuite(ownerId, null, name);
    }

    public synchronized Suite createSuite(String ownerId, String projectId, String name) {
        if (ownerId == null) throw new IllegalArgumentException("Please sign in.");
        String project = projectFor(ownerId, projectId);
        String n = clean(name);
        if (n == null) throw new IllegalArgumentException("Give the suite a name.");
        if (n.length() > 200) throw new IllegalArgumentException("The name is too long (200 characters at most).");
        Suite suite = new Suite();
        suite.setId(UUID.randomUUID().toString().substring(0, 8));
        suite.setOwnerId(ownerId);
        suite.setName(n.replace('\n', ' '));
        suite.setUploadedAt(Instant.now());
        suite.setLayout(LAYOUT_CREATED);
        suite.setProjectId(project);
        suites.put(suite.getId(), suite);
        save();
        return suite;
    }

    /**
     * Adds a new test case at the end of a suite, numbered after the last one. sheet is the sheet of the
     * uploaded workbook it belongs with (for the Excel download); when null or unknown, the last test case's sheet is used.
     */
    public synchronized TestCase addCase(String ownerId, String suiteId, CaseEdit edit, String sheet, String addedBy) {
        Suite suite = owned(suiteId, ownerId);
        if (suite.getTestCases().size() >= 5000) throw new IllegalArgumentException("A suite can have up to 5,000 test cases.");
        TestCase tc = new TestCase();
        applyEdit(suiteId, tc, edit, addedBy); // validates before anything is added
        int max = 0;
        String lastSheet = null;
        Set<String> sheets = new HashSet<>();
        for (TestCase t : suite.getTestCases()) {
            max = Math.max(max, t.getNumber());
            if (t.getSheet() != null) { sheets.add(t.getSheet()); lastSheet = t.getSheet(); }
        }
        tc.setNumber(max + 1);
        tc.setSheet(sheet != null && sheets.contains(sheet) ? sheet : lastSheet);
        tc.setStepRows(new ArrayList<>());
        suite.getTestCases().add(tc);
        save();
        return tc;
    }

    /**
     * Deletes a test case (and its screenshots). The test cases after it move up one number, so the
     * numbers stay 1 to N. Returns the updated suite.
     */
    public synchronized Suite deleteCase(String ownerId, String suiteId, int number) {
        Suite suite = owned(suiteId, ownerId);
        TestCase tc = find(ownerId, suiteId, number);
        suite.getTestCases().remove(tc);
        if (tc.getSheet() != null && tc.getSourceRow() != null) {
            List<Integer> rows = suite.getRemovedRows().computeIfAbsent(tc.getSheet(), k -> new ArrayList<>());
            rows.add(tc.getSourceRow());
            if (tc.getStepRows() != null) rows.addAll(tc.getStepRows());
            else for (Step st : tc.getSteps()) if (st.getSourceRow() != null) rows.add(st.getSourceRow());
        }
        for (Screenshot s : allScreenshots(tc)) {
            try {
                Files.deleteIfExists(screenshotsDir(suiteId).resolve(s.fileName()));
            } catch (IOException e) {
                log.warn("Could not delete screenshot {}: {}", s.getId(), e.getMessage());
            }
        }
        int n = 1;
        for (TestCase t : suite.getTestCases()) t.setNumber(n++);
        save();
        return suite;
    }

    private void applyEdit(String suiteId, TestCase tc, CaseEdit edit, String editedBy) {
        if (edit == null) throw new IllegalArgumentException("Nothing to save.");
        String title = clean(edit.title());
        if (title == null) throw new IllegalArgumentException("The test case needs a title.");
        if (title.length() > 2000) throw new IllegalArgumentException("The title is too long (2,000 characters at most).");

        List<Step> old = tc.getSteps();
        List<Step> steps = new ArrayList<>();
        Set<Integer> kept = new HashSet<>();
        for (StepEdit se : edit.steps() == null ? List.<StepEdit>of() : edit.steps()) {
            String action = clean(se.action()), expected = clean(se.expected());
            if (action == null && expected == null) continue; // empty step rows are dropped
            Step step;
            if (se.from() != null && se.from() >= 0 && se.from() < old.size() && kept.add(se.from())) {
                step = old.get(se.from());
            } else {
                step = new Step();
            }
            step.setAction(action);
            step.setExpected(expected);
            step.setNumber(steps.size() + 1);
            steps.add(step);
        }
        if (steps.size() > 500) throw new IllegalArgumentException("A test case can have up to 500 steps.");

        // Remember where the steps were in the uploaded sheet, the first time this test case is edited.
        if (tc.getStepRows() == null) {
            List<Integer> rows = new ArrayList<>();
            for (Step s : old) if (s.getSourceRow() != null) rows.add(s.getSourceRow());
            tc.setStepRows(rows);
        }
        // Screenshots of removed steps go too.
        for (int i = 0; i < old.size(); i++) {
            if (kept.contains(i)) continue;
            for (Screenshot s : old.get(i).getScreenshots()) {
                try {
                    Files.deleteIfExists(screenshotsDir(suiteId).resolve(s.fileName()));
                } catch (IOException e) {
                    log.warn("Could not delete screenshot {}: {}", s.getId(), e.getMessage());
                }
            }
        }

        tc.setSteps(steps);
        tc.setExternalId(clean(edit.externalId()));
        tc.setTitle(title);
        tc.setScenario(clean(edit.scenario()));
        tc.setPriority(clean(edit.priority()));
        tc.setPreconditions(clean(edit.preconditions()));
        tc.setTestData(clean(edit.testData()));
        tc.setExpectedResult(clean(edit.expectedResult()));
        tc.setEdited(true);
        tc.setEditedBy(blankToNull(editedBy));
        tc.setEditedAt(Instant.now());
    }

    /** Trims text, turns Windows line breaks into plain ones, and treats blank as nothing. */
    private static String clean(String s) {
        if (s == null) return null;
        String t = s.replace("\r\n", "\n").strip();
        return t.isEmpty() ? null : t;
    }

    // ------------------------------------------------------------------ screenshots

    /** Largest screenshot accepted, in bytes. */
    public static final long MAX_SCREENSHOT_BYTES = 10L * 1024 * 1024;
    /** Most screenshots on one step (or one test case without steps). */
    public static final int MAX_SCREENSHOTS_PER_STEP = 20;

    /** A stored screenshot: what the app knows about it, and where the image is on disk. */
    public record ScreenshotFile(Screenshot meta, Path path) {}

    /**
     * Adds a screenshot to a step (stepIndex is 0-based), or to the test case as a whole when stepIndex is null.
     * Only real PNG, JPEG or GIF images are accepted. Returns the updated test case.
     */
    public synchronized TestCase addScreenshot(String ownerId, String suiteId, int number, Integer stepIndex,
                                               byte[] bytes, String addedBy) throws IOException {
        TestCase tc = find(ownerId, suiteId, number);
        List<Screenshot> list = screenshotList(tc, stepIndex);
        if (bytes == null || bytes.length == 0) throw new IllegalArgumentException("The screenshot is empty.");
        if (bytes.length > MAX_SCREENSHOT_BYTES) {
            throw new IllegalArgumentException("That screenshot is over 10 MB. Save it as a smaller PNG or JPG and try again.");
        }
        if (list.size() >= MAX_SCREENSHOTS_PER_STEP) {
            throw new IllegalArgumentException("A step can have up to " + MAX_SCREENSHOTS_PER_STEP + " screenshots.");
        }
        String format = imageFormat(bytes);
        if (format == null) throw new IllegalArgumentException("Only PNG, JPG and GIF images can be added as screenshots.");
        java.awt.image.BufferedImage img;
        try {
            img = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(bytes));
        } catch (IOException | RuntimeException e) {
            img = null;
        }
        if (img == null) throw new IllegalArgumentException("That file couldn't be read as an image.");

        Screenshot s = new Screenshot();
        s.setId(UUID.randomUUID().toString().replace("-", "").substring(0, 16));
        s.setFormat(format);
        s.setWidth(img.getWidth());
        s.setHeight(img.getHeight());
        s.setSize(bytes.length);
        s.setAddedBy(blankToNull(addedBy));
        s.setAddedAt(Instant.now());
        Path dir = screenshotsDir(suiteId);
        Files.createDirectories(dir);
        Files.write(dir.resolve(s.fileName()), bytes);
        list.add(s);
        save();
        return tc;
    }

    /** Finds one of this user's screenshots in a suite. */
    public synchronized Optional<ScreenshotFile> screenshot(String ownerId, String suiteId, String shotId) {
        Optional<Suite> suite = get(suiteId, ownerId);
        if (suite.isEmpty() || shotId == null) return Optional.empty();
        for (TestCase tc : suite.get().getTestCases()) {
            for (Screenshot s : allScreenshots(tc)) {
                if (s.getId().equals(shotId)) {
                    Path p = screenshotsDir(suiteId).resolve(s.fileName());
                    return Files.exists(p) ? Optional.of(new ScreenshotFile(s, p)) : Optional.empty();
                }
            }
        }
        return Optional.empty();
    }

    /** The image bytes for a screenshot, or null if it's missing (used for Word documents). */
    public byte[] screenshotBytes(String suiteId, Screenshot s) {
        try {
            Path p = screenshotsDir(suiteId).resolve(s.fileName());
            return Files.exists(p) ? Files.readAllBytes(p) : null;
        } catch (IOException e) {
            return null;
        }
    }

    /** Removes a screenshot from a test case (any of its steps) and deletes the image. Returns the updated test case. */
    public synchronized TestCase deleteScreenshot(String ownerId, String suiteId, int number, String shotId) {
        TestCase tc = find(ownerId, suiteId, number);
        Screenshot removed = null;
        List<List<Screenshot>> lists = new ArrayList<>();
        lists.add(tc.getScreenshots());
        for (Step st : tc.getSteps()) lists.add(st.getScreenshots());
        for (List<Screenshot> l : lists) {
            for (Iterator<Screenshot> it = l.iterator(); it.hasNext(); ) {
                Screenshot s = it.next();
                if (s.getId().equals(shotId)) {
                    removed = s;
                    it.remove();
                }
            }
        }
        if (removed == null) throw new NoSuchElementException("Screenshot not found");
        try {
            Files.deleteIfExists(screenshotsDir(suiteId).resolve(removed.fileName()));
        } catch (IOException e) {
            log.warn("Could not delete screenshot {}: {}", removed.getId(), e.getMessage());
        }
        save();
        return tc;
    }

    private static List<Screenshot> screenshotList(TestCase tc, Integer stepIndex) {
        if (stepIndex == null) return tc.getScreenshots();
        if (stepIndex < 0 || stepIndex >= tc.getSteps().size()) {
            throw new IllegalArgumentException("Test case " + tc.getNumber() + " has no step " + (stepIndex + 1) + ".");
        }
        return tc.getSteps().get(stepIndex).getScreenshots();
    }

    private static List<Screenshot> allScreenshots(TestCase tc) {
        List<Screenshot> all = new ArrayList<>(tc.getScreenshots());
        for (Step st : tc.getSteps()) all.addAll(st.getScreenshots());
        return all;
    }

    /** Recognises PNG, JPEG and GIF by their first bytes (not by the file name, which can lie). */
    static String imageFormat(byte[] b) {
        if (b.length >= 8 && (b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') return "png";
        if (b.length >= 3 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF) return "jpg";
        if (b.length >= 6 && b[0] == 'G' && b[1] == 'I' && b[2] == 'F' && b[3] == '8') return "gif";
        return null;
    }

    private Path screenshotsDir(String suiteId) {
        if (suiteId == null || !suiteId.matches("[A-Za-z0-9-]+")) throw new IllegalArgumentException("Bad suite id");
        return dataFile.resolveSibling("screenshots").resolve(suiteId);
    }

    private void deleteScreenshotsOf(String suiteId) {
        Path dir = screenshotsDir(suiteId);
        if (!Files.isDirectory(dir)) return;
        try (var files = Files.list(dir)) {
            for (Path p : files.toList()) Files.deleteIfExists(p);
            Files.deleteIfExists(dir);
        } catch (IOException e) {
            log.warn("Could not delete the screenshots of suite {}: {}", suiteId, e.getMessage());
        }
    }

    // ------------------------------------------------------------------ projects

    /** Name of the project that suites from before projects existed are put in. */
    public static final String DEFAULT_PROJECT = "General";

    /** This user's projects, oldest first. */
    public List<Project> projects(String ownerId) {
        List<Project> list = new ArrayList<>();
        for (Project p : projects.values()) if (Objects.equals(p.getOwnerId(), ownerId)) list.add(p);
        list.sort(Comparator.comparing(Project::getCreatedAt, Comparator.nullsFirst(Comparator.naturalOrder()))
                .thenComparing(Project::getName));
        return list;
    }

    public Optional<Project> project(String id, String ownerId) {
        Project p = id == null ? null : projects.get(id);
        return p != null && Objects.equals(p.getOwnerId(), ownerId) ? Optional.of(p) : Optional.empty();
    }

    private Project ownedProject(String id, String ownerId) {
        return project(id, ownerId).orElseThrow(() -> new NoSuchElementException("Project not found"));
    }

    /** The suites in one of this user's projects, newest first. */
    public List<Suite> suitesIn(String ownerId, String projectId) {
        ownedProject(projectId, ownerId);
        return all(ownerId).stream().filter(s -> projectId.equals(s.getProjectId())).toList();
    }

    public synchronized Project createProject(String ownerId, String name) {
        if (ownerId == null) throw new IllegalArgumentException("Please sign in.");
        String n = clean(name);
        if (n == null) throw new IllegalArgumentException("Give the project a name.");
        if (n.length() > 200) throw new IllegalArgumentException("The name is too long (200 characters at most).");
        n = n.replace('\n', ' ');
        for (Project p : projects(ownerId)) {
            if (p.getName().equalsIgnoreCase(n)) throw new IllegalArgumentException("You already have a project called \"" + p.getName() + "\".");
        }
        Project p = new Project();
        p.setId("p" + UUID.randomUUID().toString().substring(0, 7));
        p.setOwnerId(ownerId);
        p.setName(n);
        p.setCreatedAt(Instant.now());
        projects.put(p.getId(), p);
        saveProjects();
        return p;
    }

    public synchronized Project renameProject(String ownerId, String projectId, String name) {
        Project p = ownedProject(projectId, ownerId);
        String n = clean(name);
        if (n == null) throw new IllegalArgumentException("Give the project a name.");
        n = n.replace('\n', ' ');
        for (Project other : projects(ownerId)) {
            if (other != p && other.getName().equalsIgnoreCase(n)) throw new IllegalArgumentException("You already have a project called \"" + other.getName() + "\".");
        }
        p.setName(n);
        saveProjects();
        return p;
    }

    /** Deletes a project and every suite in it (with their Excel copies and screenshots). Returns how many suites went. */
    public synchronized int deleteProject(String ownerId, String projectId) {
        ownedProject(projectId, ownerId);
        List<String> ids = suitesIn(ownerId, projectId).stream().map(Suite::getId).toList();
        int n = deleteMany(ownerId, ids);
        projects.remove(projectId);
        saveProjects();
        return n;
    }

    /** Moves a suite into another of this user's projects. */
    public synchronized Suite moveSuite(String ownerId, String suiteId, String projectId) {
        Suite suite = owned(suiteId, ownerId);
        suite.setProjectId(ownedProject(projectId, ownerId).getId());
        save();
        return suite;
    }

    /** The project a new suite goes in: the one asked for (it must be this user's), or their default project. */
    private String projectFor(String ownerId, String projectId) {
        if (projectId != null && !projectId.isBlank()) return ownedProject(projectId, ownerId).getId();
        return defaultProject(ownerId).getId();
    }

    /** The user's "General" project, created when needed. */
    private synchronized Project defaultProject(String ownerId) {
        for (Project p : projects(ownerId)) if (p.getName().equalsIgnoreCase(DEFAULT_PROJECT)) return p;
        Project p = new Project();
        p.setId("p" + UUID.randomUUID().toString().substring(0, 7));
        p.setOwnerId(ownerId);
        p.setName(DEFAULT_PROJECT);
        p.setCreatedAt(Instant.now());
        projects.put(p.getId(), p);
        saveProjects();
        return p;
    }

    public synchronized Suite rename(String ownerId, String suiteId, String name) {
        Suite suite = owned(suiteId, ownerId);
        if (name != null && !name.isBlank()) suite.setName(name.trim());
        save();
        return suite;
    }

    public synchronized boolean delete(String ownerId, String id) {
        return deleteMany(ownerId, List.of(id)) == 1;
    }

    /** Deletes this user's suites with the given ids (others are ignored) and their Excel copies. Returns how many. */
    public synchronized int deleteMany(String ownerId, Collection<String> ids) {
        int removed = 0;
        for (String id : ids) {
            if (get(id, ownerId).isEmpty()) continue;
            suites.remove(id);
            removed++;
            try {
                Files.deleteIfExists(uploadsDir().resolve(id + ".xlsx"));
            } catch (IOException e) {
                log.warn("Could not delete the copy of suite {}: {}", id, e.getMessage());
            }
            deleteScreenshotsOf(id);
        }
        if (removed > 0) save();
        return removed;
    }

    /** Numbers for the profile page. */
    public record Stats(int suites, int testPoints, int executed, int passed, int failed, int executedByMe, Instant lastUpload) {}

    public synchronized Stats stats(String ownerId, String myName) {
        int tp = 0, ex = 0, pass = 0, fail = 0, mine = 0;
        Instant last = null;
        List<Suite> mineList = all(ownerId);
        for (Suite s : mineList) {
            if (s.getUploadedAt() != null && (last == null || s.getUploadedAt().isAfter(last))) last = s.getUploadedAt();
            for (TestCase tc : s.getTestCases()) {
                tp++;
                if (tc.getStatus() != Status.NOT_RUN) ex++;
                if (tc.getStatus() == Status.PASS) pass++;
                if (tc.getStatus() == Status.FAIL) fail++;
                if (tc.getExecutedBy() != null && tc.getExecutedBy().equals(myName)) mine++;
            }
        }
        return new Stats(mineList.size(), tp, ex, pass, fail, mine, last);
    }

    // ------------------------------------------------------------------ persistence

    private Path projectsFile() {
        return dataFile.resolveSibling("projects.json");
    }

    private void load(String defaultOwner) {
        Path pf = projectsFile();
        if (Files.exists(pf)) {
            try {
                for (Project p : mapper.readValue(pf.toFile(), new TypeReference<List<Project>>() {})) projects.put(p.getId(), p);
            } catch (IOException e) {
                log.error("Could not read {}: {}", pf, e.getMessage());
            }
        }
        if (!Files.exists(dataFile)) return;
        try {
            List<Suite> list = mapper.readValue(dataFile.toFile(), new TypeReference<List<Suite>>() {});
            int adopted = 0;
            for (Suite s : list) {
                if (s.getOwnerId() == null) {
                    s.setOwnerId(defaultOwner);
                    adopted++;
                }
                suites.put(s.getId(), s);
            }
            log.info("Loaded {} suite(s) from {}", list.size(), dataFile);
            // Suites from before projects existed (or whose project is gone) go in their owner's default project.
            int placed = 0;
            for (Suite s : list) {
                Project p = s.getProjectId() == null ? null : projects.get(s.getProjectId());
                if (p == null || !Objects.equals(p.getOwnerId(), s.getOwnerId())) {
                    s.setProjectId(defaultProject(s.getOwnerId()).getId());
                    placed++;
                }
            }
            if (placed > 0) {
                log.info("Put {} suite(s) into a \"{}\" project", placed, DEFAULT_PROJECT);
                adopted += placed;
            }
            if (adopted > 0) {
                log.info("Gave {} suite(s) uploaded before sign-in existed to user {}", adopted, defaultOwner);
                save();
            }
        } catch (IOException e) {
            log.error("Could not read {}: {}", dataFile, e.getMessage());
        }
    }

    private synchronized void save() {
        try {
            Files.createDirectories(dataFile.getParent());
            Path tmp = dataFile.resolveSibling("suites.json.tmp");
            List<Suite> everything = new ArrayList<>(suites.values());
            everything.sort(Comparator.comparing(Suite::getUploadedAt, Comparator.nullsLast(Comparator.reverseOrder())));
            mapper.writerWithDefaultPrettyPrinter().writeValue(tmp.toFile(), everything);
            try {
                Files.move(tmp, dataFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, dataFile, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            log.error("Could not save {}: {}", dataFile, e.getMessage());
        }
    }

    private synchronized void saveProjects() {
        try {
            Files.createDirectories(dataFile.getParent());
            Path tmp = projectsFile().resolveSibling("projects.json.tmp");
            List<Project> list = new ArrayList<>(projects.values());
            list.sort(Comparator.comparing(Project::getCreatedAt, Comparator.nullsFirst(Comparator.naturalOrder())));
            mapper.writerWithDefaultPrettyPrinter().writeValue(tmp.toFile(), list);
            try {
                Files.move(tmp, projectsFile(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, projectsFile(), StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            log.error("Could not save {}: {}", projectsFile(), e.getMessage());
        }
    }

    private static String cleanName(String fileName) {
        String n = fileName == null ? "Test suite" : fileName.replaceAll("(?i)\\.(xlsx|xlsm|xls|html|htm)$", "");
        return n.replace('_', ' ').replaceAll("\\s+", " ").trim();
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}
