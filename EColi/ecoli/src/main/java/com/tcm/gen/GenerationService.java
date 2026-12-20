package com.tcm.gen;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tcm.gen.Generation.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.*;
import java.time.Instant;
import java.util.regex.Pattern;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * The test case generator. From uploaded requirements (BRS, screen pictures, API specifications) it asks
 * the AI, in stages, for:
 *   1. the requirements (read from each document, in chunks so long documents fit Groq's limits)
 *   2. the business process flow (steps, decisions, actors), linked to the requirements
 *   3. the test scenarios, linked to requirements and flow steps (the traceability matrix)
 *   4. the test case designs for each scenario, with steps and expected results, then a rule check of them
 * Runs in the background, one generation at a time; the page shows its progress.
 * Each generation belongs to the user who started it and is saved in data/generations/.
 */
@Service
public class GenerationService {

    private static final Logger log = LoggerFactory.getLogger(GenerationService.class);

    /** Characters of document text per request when reading requirements (about 3,000 tokens). */
    static final int CHUNK_CHARS = 12_000;
    /** Most document text read per generation. */
    static final int MAX_TEXT_CHARS = 400_000;
    static final int MAX_REQUIREMENTS = 150;
    /** Most test cases asked for per scenario, and the fewer asked for when that answer comes back too long. */
    static final int MOST_CASES = 8;
    static final int FEWER_CASES = 3;
    /** Most open questions shown in a prompt (contradictions first). */
    static final int MAX_OPEN_QUESTIONS = 25;
    /** Groq's free plan allows about 8,000 tokens a minute, and a request counts its prompt plus the longest answer allowed. */
    static final int TOKENS_PER_REQUEST = 7_500;
    static final int MIN_ANSWER_TOKENS = 3_000;

    private static final String SYSTEM = """
            You are a senior test analyst at AJM Holdings. You read business requirement specifications (BRS), \
            screen designs and API specifications, and you produce test design artefacts: requirements, business \
            process flows, traceability and manual test cases. Answer with exactly one JSON object in the shape \
            asked for and nothing else. Write plain, clear English. Keep exact names, values, limits and messages \
            from the material.
            Rules you always follow:
            1. Only use what is in the document. Never make up processes, screens, fields, statuses, messages, systems \
            or rules. If something seems missing, raise it as a question for the business analyst instead.
            2. Don't guess. If the document doesn't say what should happen, don't invent error messages, values or \
            behaviour; raise it as a question for the business analyst.
            3. Don't pick a side on contradictions. If two parts of the document disagree, don't choose one; raise the \
            conflict as a question naming both sections that disagree.""";

    /** The test case writing rules (from the AJM Holdings test design standard). */
    static final String CASE_RULES = """
            Rules for the test cases:
            1. Only use what is in the document. Only write test cases for what the requirements say. Do not make up new \
            processes, screens, fields, statuses, messages, systems or rules. If something seems missing, add it as a \
            question (in "notes" of the related test case, or in "questions" if there is no test case for it) instead \
            of writing a test case for it. Don't make up record IDs, employee numbers or reference numbers either; \
            describe the record instead, such as "a request with status Pending".
            2. Don't guess. If the document doesn't say what should happen, don't guess or invent error messages, values \
            or behaviour. Add it as a question for the business analyst instead.
            3. One clear expected result. Every step's expected result is one definite result. Never write "either...or" \
            or give two possible correct results. If the document doesn't say which result is right, add it as a question.
            4. Different test data goes in one test case as separate steps. If test cases would have the same steps and \
            only the test data differs, write one test case where each data value is its own step.
            5. Keep small checks together. Don't make separate test cases for small checks of the same scenario, such as \
            "the action is blocked", "the error message is shown" and "nothing is saved"; put them as checks inside one test case.
            6. No duplicates. Don't write two test cases that check the same thing, even with a different label or \
            permutation (such as Integration, Boundary or Negative), and don't repeat a test case already written for an \
            earlier scenario. Keep one, with one priority based on business impact.
            7. Don't pick a side on contradictions. If two parts of the document contradict each other, don't choose one. \
            Add the conflict as a question naming both sections that disagree, and write no test case for either side \
            of it. Values both sections agree on can still be tested.
            8. No vague words. Expected results say exactly what the tester will see: the exact message text from the \
            document, the field values, or what is saved. Don't use words like appropriate, correct, valid, typical, \
            gracefully, successfully, user-friendly or accordingly on their own.
            9. Manual or Automation. Mark each test case "Automation" when it is worth automating: the steps and \
            expected results are exact and repeatable, it will be run again in regression, it is an API, calculation, \
            validation or data-driven check, or it would be slow to repeat by hand. Mark it "Manual" when it needs a \
            person's judgement (look and feel, usability, reading a document or email for meaning), is a one-off, \
            depends on hardware, third parties or set-up that can't be scripted, or the requirement is still unclear \
            (it has a question in its notes). Give the reason in a few words.
            Examples of rules 4, 5, 7 and 8. The library names and values are made up to show the pattern; never copy them \
            into a test case.
            Rule 4. DON'T: one test case, "Saving with Phone and Email both empty shows an error", with no step for each \
            field on its own.
            DO: one test case, "Phone and Email are required", with a step for each value: leave Phone empty and click Save \
            -> 'Phone is required' is shown; leave Email empty and click Save -> 'Email is required' is shown; leave both \
            empty and click Save -> both messages are shown.
            Rule 5. DON'T: two test cases, "A loan is blocked at the 5 book limit" and "No loan is saved at the 5 book limit".
            DO: one test case, "A loan is blocked at the 5 book limit", with the steps: click Borrow -> 'Loan limit reached' \
            is shown; open My Loans -> the book is not listed.
            Rule 7. Section 2 says fines start after 7 days and section 9 says after 10 days. DON'T: test cases "A fine is \
            charged on day 8" and "No fine is charged on day 8".
            DO: no test case for days 8 to 10, and in "questions": "Section 2 says fines start after 7 days but section 9 \
            says after 10 days. Which is right?" A test case for day 11 is fine: both sections agree on it.
            Rule 8. DON'T: "The system processes the return", "Return succeeds", "The system determines a fine is due".
            DO: "The loan status changes to Returned and 'Book returned' is shown", using the status and message from the \
            document. If the document doesn't say what the tester will see, add a question.""";

    /** Words rule 8 doesn't allow on their own in an expected result. */
    static final Pattern VAGUE = Pattern.compile("\\b(appropriate(ly)?|correct(ly)?|valid|typical(ly)?|graceful(ly)?|successful(ly)?|user-friendly|accordingly|either)\\b",
            Pattern.CASE_INSENSITIVE);

    private final Map<String, Generation> all = new ConcurrentHashMap<>();
    private final ObjectMapper mapper;
    private final Path dir;
    private final AiSettings settings;
    private final AiClient ai;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "test-case-generator");
        t.setDaemon(true);
        return t;
    });
    private final DocumentReader reader = new DocumentReader();

    @Autowired
    public GenerationService(ObjectMapper mapper, @Value("${tcm.data-dir:data}") String dataDir, AiSettings settings) {
        this(mapper, dataDir, settings, new GroqClient(settings::apiKey, mapper));
    }

    /** For tests: use a stand-in AI. */
    public GenerationService(ObjectMapper mapper, String dataDir, AiSettings settings, AiClient ai) {
        this.mapper = mapper;
        this.dir = Paths.get(dataDir).toAbsolutePath().resolve("generations");
        this.settings = settings;
        this.ai = ai;
        load();
    }

    // ------------------------------------------------------------------ public API

    public record Upload(String name, byte[] bytes) {}

    /** Reads the uploads, saves them, and queues the generation. Returns at once; the work runs in the background. */
    public Generation start(String ownerId, String createdBy, String projectId, String name, String notes, List<Upload> files) throws IOException {
        return start(ownerId, createdBy, projectId, name, notes, files, null);
    }

    /** @param target where the test cases go in Test management when it's done (null: a new project, named after it) */
    public Generation start(String ownerId, String createdBy, String projectId, String name, String notes, List<Upload> files, Generation.ProjectTarget target) throws IOException {
        checkTarget(target);
        if (ownerId == null) throw new IllegalArgumentException("Please sign in.");
        String n = name == null ? "" : name.trim().replaceAll("\\s+", " ");
        if (n.isEmpty()) throw new IllegalArgumentException("Give it a name, for example the process or feature it covers.");
        if (n.length() > 120) throw new IllegalArgumentException("The name is too long (120 characters at most).");
        if ((files == null || files.isEmpty()) && (notes == null || notes.isBlank())) {
            throw new IllegalArgumentException("Add at least one document or picture, or paste the requirements as text.");
        }
        if (files != null && files.size() > 12) throw new IllegalArgumentException("Upload up to 12 files at a time.");

        List<DocumentReader.Read> inputs = new ArrayList<>();
        for (Upload f : files == null ? List.<Upload>of() : files) inputs.add(reader.read(f.name(), f.bytes()));

        Generation g = new Generation();
        g.id = "g" + UUID.randomUUID().toString().replace("-", "").substring(0, 11);
        g.ownerId = ownerId;
        g.projectId = projectId;
        g.name = n;
        g.createdBy = createdBy;
        g.createdAt = Instant.now();
        g.notes = blankToNull(notes);
        g.stage = "Waiting to start";
        if (target != null) g.target = target;
        for (DocumentReader.Read r : inputs) {
            g.sources.add(new SourceInfo(r.name(), r.kind(), r.text().length(),
                    r.note() != null ? r.note() : r.images().isEmpty() ? null : r.images().size() + " picture" + (r.images().size() == 1 ? "" : "s")));
        }
        Files.createDirectories(dir);
        mapper.writeValue(inputFile(g.id).toFile(), inputs);
        // The original files, for the Source tab of the Test management project
        if (files != null && !files.isEmpty()) {
            Path sd = Files.createDirectories(sourcesDir(g.id));
            Set<String> used = new HashSet<>();
            for (Upload f : files) {
                String safe = safeFileName(f.name());
                for (int k = 2; !used.add(safe.toLowerCase(Locale.ROOT)); k++) safe = k + "-" + safeFileName(f.name());
                Files.write(sd.resolve(safe), f.bytes());
            }
        }
        all.put(g.id, g);
        save(g);
        queue(g);
        return g;
    }

    /** Runs a finished or failed generation again from the same documents. */
    public synchronized Generation retry(String ownerId, String id) {
        Generation g = owned(id, ownerId);
        if (g.status == Status.QUEUED || g.status == Status.RUNNING) throw new IllegalArgumentException("It's still running.");
        if (!Files.exists(inputFile(id))) throw new IllegalArgumentException("The documents for this one are no longer stored. Start a new one.");
        g.status = Status.QUEUED;
        g.stage = "Waiting to start";
        g.progress = 0;
        g.error = null;
        g.warnings.clear();
        g.requirements.clear();
        g.flow.clear();
        g.scenarios.clear();
        g.testCases.clear();
        g.questions.clear();
        g.actors.clear();
        g.hasFlowImage = false;
        g.suiteId = null;
        g.finishedAt = null;
        // Start over: everything again except the picture descriptions (the pictures haven't changed)
        g.task = "generate";
        g.requirementPartsDone = 0;
        g.requirementParts = 0;
        g.scenariosWritten = 0;
        g.workedMillis = 0;
        g.uncheckedScenarios.clear();
        g.splitLevels.clear();
        g.processName = null;
        g.summary = null;
        g.prompts.clear();
        g.undoCases = null;
        g.undoQuestions = null;
        save(g);
        queue(g);
        return g;
    }

    public List<Generation> list(String ownerId, String projectId) {
        return all.values().stream()
                .filter(g -> Objects.equals(g.ownerId, ownerId) && (projectId == null || Objects.equals(g.projectId, projectId)))
                .sorted(Comparator.comparing((Generation g) -> g.createdAt).reversed())
                .toList();
    }

    public Optional<Generation> get(String id, String ownerId) {
        Generation g = id == null ? null : all.get(id);
        return g != null && Objects.equals(g.ownerId, ownerId) ? Optional.of(g) : Optional.empty();
    }

    public Generation owned(String id, String ownerId) {
        return get(id, ownerId).orElseThrow(() -> new NoSuchElementException("Generation not found"));
    }

    public synchronized boolean delete(String ownerId, String id) {
        Generation g = get(id, ownerId).orElse(null);
        if (g == null) return false;
        all.remove(id);
        try {
            Files.deleteIfExists(file(id));
            Files.deleteIfExists(inputFile(id));
            Files.deleteIfExists(flowImage(id));
            Path sd = sourcesDir(id);
            if (Files.isDirectory(sd)) {
                try (var files = Files.list(sd)) {
                    for (Path f : files.toList()) Files.deleteIfExists(f);
                }
                Files.deleteIfExists(sd);
            }
        } catch (IOException e) {
            log.warn("Could not delete generation {}: {}", id, e.getMessage());
        }
        return true;
    }

    /** Generations in a project that's being deleted go with it. */
    public void deleteProject(String ownerId, String projectId) {
        for (Generation g : list(ownerId, projectId)) delete(ownerId, g.id);
    }

    /** Makes or updates the Test management project of a test design (master list 1B); set by the project service. */
    public interface WhenDone {
        /** Fills in g.tmProjectId, g.tmMessage and g.tmChanges; throws with a message the tester can read when it can't. */
        void makeProject(Generation g, boolean partial) throws Exception;
    }

    private volatile WhenDone whenDone;

    public void whenDone(WhenDone w) {
        this.whenDone = w;
    }

    /** Runs the project step; a failure is kept in g.tmError and never loses the test cases. */
    private void makeProject(Generation g, boolean partial) {
        try {
            g.tmError = null;
            whenDone.makeProject(g, partial);
        } catch (Exception e) {
            log.warn("Generation {}: the Test management project wasn't made", g.id, e);
            g.tmError = e instanceof IllegalArgumentException || e instanceof NoSuchElementException ? e.getMessage()
                    : "it couldn't be saved (" + e.getClass().getSimpleName() + ").";
        }
        save(g);
    }

    /**
     * "Create the project" by hand: after a failure to make it (Try again), or from a stopped or failed generation
     * ("Create the project from what's done so far", marked as partial). Nothing is made while it's still running.
     */
    public Generation makeProjectNow(String ownerId, String id, Generation.ProjectTarget target) {
        Generation g = owned(id, ownerId);
        if (whenDone == null) throw new IllegalStateException("Test management isn't available.");
        if (g.status == Status.QUEUED || g.status == Status.RUNNING) throw new IllegalArgumentException("Wait for it to finish or pause first.");
        if (g.testCases.isEmpty() && g.requirements.isEmpty()) throw new IllegalArgumentException("There's nothing to put in a project yet.");
        synchronized (this) {
            if (target != null && g.tmProjectId == null) {
                checkTarget(target);
                g.target = target;
            }
        }
        boolean partial = g.status != Status.DONE;
        makeProject(g, partial);
        if (g.tmError != null) throw new IllegalArgumentException("The Test management project wasn't made: " + g.tmError);
        return g;
    }

    /** Checks the generate form's project choice on the server. */
    public static void checkTarget(Generation.ProjectTarget t) {
        if (t == null) return;
        if (t.mode == null || t.mode.isBlank()) t.mode = "new";
        if (!t.mode.equals("new") && !t.mode.equals("existing")) throw new IllegalArgumentException("Choose New project or Add to an existing project.");
        if (t.mode.equals("existing") && (t.projectId == null || t.projectId.isBlank())) throw new IllegalArgumentException("Choose the project to add the test cases to.");
        t.name = t.name == null ? null : t.name.trim().replaceAll("\\s+", " ");
        if (t.name != null && t.name.length() > 200) throw new IllegalArgumentException("The project name is too long (200 characters at most).");
        if (t.name != null && t.name.isEmpty()) t.name = null;
    }

    /** The original uploaded files of a generation (kept so the project's Source tab can offer them). */
    public List<Path> sourceFiles(String ownerId, String id) {
        owned(id, ownerId);
        Path d = sourcesDir(id);
        if (!Files.isDirectory(d)) return List.of();
        try (var files = Files.list(d)) {
            return files.filter(Files::isRegularFile).sorted().toList();
        } catch (IOException e) {
            return List.of();
        }
    }

    private Path sourcesDir(String id) {
        return dir.resolve(id + "-sources");
    }

    public synchronized void markSaved(String ownerId, String id, String suiteId) {
        Generation g = owned(id, ownerId);
        g.suiteId = suiteId;
        save(g);
    }

    /** The picture of the flow diagram drawn in the browser, used in the Word document. */
    public synchronized void saveFlowImage(String ownerId, String id, byte[] png) throws IOException {
        Generation g = owned(id, ownerId);
        if (png == null || png.length < 8 || (png[0] & 0xFF) != 0x89 || png[1] != 'P') throw new IllegalArgumentException("Send a PNG picture.");
        if (png.length > 8 * 1024 * 1024) throw new IllegalArgumentException("The picture is too big.");
        Files.createDirectories(dir);
        Files.write(flowImage(id), png);
        g.hasFlowImage = true;
        save(g);
    }

    public byte[] flowImage(String ownerId, String id) {
        owned(id, ownerId);
        try {
            Path p = flowImage(id);
            return Files.exists(p) ? Files.readAllBytes(p) : null;
        } catch (IOException e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ the pipeline

    private void queue(Generation g) {
        worker.submit(() -> run(g));
    }

    /** Thrown inside a run to stop it cleanly with the work so far kept (status PAUSED). */
    static final class PauseSignal extends RuntimeException {
        PauseSignal(String why) { super(why, null, false, false); }
    }

    /** Ids of runs the user asked to pause; checked between steps and while waiting on Groq. */
    private final Set<String> pauseRequested = ConcurrentHashMap.newKeySet();
    private long millisPerRun = 4 * 60_000L;

    /**
     * How long one run may go on before it pauses itself (so nothing times out); Continue generating carries on
     * from there. 0 means no limit.
     */
    @Value("${tcm.generation.minutes-per-run:4}")
    public void setMinutesPerRun(double minutes) {
        this.millisPerRun = minutes <= 0 ? 0 : Math.max(1, (long) (minutes * 60_000));
    }

    /**
     * Runs all the stages, skipping what an earlier run already finished (Continue generating). Each stage saves
     * its results as it goes. Public so tests can run it without the background thread.
     */
    public void run(Generation g) {
        if (!all.containsKey(g.id)) return; // deleted while waiting
        long started = System.currentTimeMillis();
        int[] unitsThisRun = {0};
        // Between steps: pause when asked, or when this run has gone on long enough (and has done something)
        Runnable checkpoint = () -> {
            if (pauseRequested.remove(g.id)) throw new PauseSignal("asked");
            if (millisPerRun > 0 && unitsThisRun[0] > 0 && System.currentTimeMillis() - started > millisPerRun) throw new PauseSignal("time");
        };
        try {
            g.status = Status.RUNNING;
            g.live.startedAt = Instant.now();
            g.task = "generate";
            g.error = null;
            g.warnings.clear();
            if (pauseRequested.remove(g.id)) throw new PauseSignal("asked");
            List<DocumentReader.Read> inputs = mapper.readValue(inputFile(g.id).toFile(), new TypeReference<List<DocumentReader.Read>>() {});
            step(g, 2, "Reading the documents");

            // 1. Pictures (screens, scanned pages) → descriptions the text model can use (kept, so never asked twice)
            List<String[]> texts = new ArrayList<>(); // [source name, text]
            if (g.notes != null) texts.add(new String[]{"Instructions and notes from the test analyst", g.notes});
            int pics = inputs.stream().mapToInt(r -> r.images().size()).sum(), done = 0;
            for (DocumentReader.Read r : inputs) {
                if (!r.text().isBlank()) texts.add(new String[]{r.name(), r.text()});
                for (int i = 0; i < r.images().size(); i++) {
                    done++;
                    String label = r.images().size() > 1 ? r.name() + ", page " + (i + 1) : r.name();
                    PictureNote known = g.pictureNotes.stream().filter(x -> label.equals(x.label)).findFirst().orElse(null);
                    if (known == null) {
                        checkpoint.run();
                        step(g, 2 + 8 * done / Math.max(1, pics), "Reading picture " + done + " of " + pics + " (" + r.name() + ")");
                        known = new PictureNote(label, describePicture(g, label, r.images().get(i)));
                        g.pictureNotes.add(known);
                        unitsThisRun[0]++;
                        save(g);
                    }
                    texts.add(new String[]{label, known.text});
                }
            }
            int total = texts.stream().mapToInt(t -> t[1].length()).sum();
            if (total > MAX_TEXT_CHARS) {
                g.warnings.add("The documents are very long, so only the first " + (MAX_TEXT_CHARS / 1000) + ",000 characters were read.");
            }

            // 2. Requirements, part by part
            List<String> chunks = chunks(texts);
            g.requirementParts = chunks.size();
            for (int i = g.requirementPartsDone; i < chunks.size(); i++) {
                checkpoint.run();
                step(g, 10 + 30 * i / chunks.size(), "Finding the requirements (part " + (i + 1) + " of " + chunks.size() + ")");
                final int part = i;
                JsonNode out = askInParts(g, "req-" + (i + 1), i + 1, chunks.size(), lines(chunks.get(i)),
                        some -> requirementsPrompt(g, String.join("\n", some), part + 1, chunks.size()), 4000, SafeJson.hasLists("requirements"));
                if (g.processName == null && !str(out, "processName").isBlank()) g.processName = str(out, "processName");
                Set<String> have = new HashSet<>();
                for (Requirement q : g.requirements) have.add(norm(q.title));
                for (JsonNode r : out.path("requirements")) {
                    String title = str(r, "title");
                    if (title.isBlank() || !have.add(norm(title)) || g.requirements.size() >= MAX_REQUIREMENTS) continue;
                    Requirement q = new Requirement();
                    q.id = String.format("REQ-%03d", g.requirements.size() + 1);
                    q.title = title;
                    q.description = str(r, "description");
                    q.type = or(str(r, "type"), "Functional");
                    q.source = str(r, "source");
                    g.requirements.add(q);
                }
                readQuestions(g, out.path("questions"), null, null);
                g.requirementPartsDone = i + 1;
                unitsThisRun[0]++;
                save(g);
            }
            if (g.requirements.isEmpty()) throw new AiClient.AiException("No requirements could be found in the documents. Check they contain requirement text, or add instructions describing what to test.");
            g.processName = or(g.processName, g.name);

            // 3. Business process flow
            if (g.flow.isEmpty()) {
                checkpoint.run();
                step(g, 40, "Found " + g.requirements.size() + " requirements. Drawing the business process flow");
                JsonNode flow = askInParts(g, "flow", 1, 1, List.of("all"), some -> flowPrompt(g), 5000, SafeJson.hasLists("steps"));
                g.processName = or(str(flow, "processName"), g.processName);
                g.summary = str(flow, "summary");
                g.actors.clear();
                for (JsonNode a : flow.path("actors")) if (!a.asText().isBlank()) g.actors.add(a.asText().trim());
                readFlow(g, flow.path("steps"));
                unitsThisRun[0]++;
                save(g);
            }

            // 4. Test scenarios (requirements ↔ flow steps ↔ scenarios)
            Set<String> reqIds = ids(g.requirements.stream().map(r -> r.id).toList());
            if (g.scenarios.isEmpty()) {
                checkpoint.run();
                step(g, 50, "Building the traceability matrix (test scenarios)");
                JsonNode sc = askInParts(g, "scenarios", 1, 1, new ArrayList<>(g.requirements), some -> scenariosPrompt(g, some), 4000, SafeJson.hasLists("scenarios"));
                int s = 1;
                Set<String> stepIds = ids(g.flow.stream().map(f -> f.id).toList());
                List<Scenario> found = new ArrayList<>();
                for (JsonNode x : sc.path("scenarios")) {
                    if (str(x, "name").isBlank()) continue;
                    Scenario t = new Scenario();
                    t.id = String.format("TS_%02d", s++);
                    t.name = str(x, "name");
                    t.description = str(x, "description");
                    t.priority = priority(str(x, "priority"));
                    t.requirementIds = known(x.path("requirementIds"), reqIds);
                    t.stepIds = known(x.path("stepIds"), stepIds);
                    found.add(t);
                }
                if (found.isEmpty()) throw new AiClient.AiException("Egoli didn't return any test scenarios. Click Continue generating to try that step again.");
                // Any requirement no scenario covers gets its own scenario, so nothing is left untested
                for (Requirement q : g.requirements) {
                    if (found.stream().noneMatch(t -> t.requirementIds.contains(q.id))) {
                        Scenario t = new Scenario();
                        t.id = String.format("TS_%02d", s++);
                        t.name = q.title;
                        t.description = q.description;
                        t.priority = "Medium";
                        t.requirementIds.add(q.id);
                        found.add(t);
                    }
                }
                g.scenarios.addAll(found);
                g.scenariosWritten = 0;
                unitsThisRun[0]++;
                save(g);
            }

            // 5. Test cases, one scenario at a time
            for (int i = g.scenariosWritten; i < g.scenarios.size(); i++) {
                checkpoint.run();
                Scenario t = g.scenarios.get(i);
                step(g, 55 + 44 * i / g.scenarios.size(), "Writing test cases for scenario " + (i + 1) + " of " + g.scenarios.size() + ": " + t.name);
                JsonNode out;
                List<String> reqs = t.requirementIds.isEmpty() ? List.of("") : new ArrayList<>(t.requirementIds);
                try {
                    out = askInParts(g, "cases-" + t.id, i + 1, g.scenarios.size(), reqs,
                            some -> casesPrompt(g, only(t, some), MOST_CASES), answerTokens(casesPrompt(g, t, MOST_CASES), 6000), SafeJson.hasLists("testCases"));
                } catch (AiClient.AiException e) {
                    if (!"TOO_LONG".equals(e.getMessage())) throw e;
                    out = askInParts(g, "cases-" + t.id, i + 1, g.scenarios.size(), reqs,
                            some -> casesPrompt(g, only(t, some), FEWER_CASES), answerTokens(casesPrompt(g, t, FEWER_CASES), 8000), SafeJson.hasLists("testCases"));
                }
                List<GenCase> draft = new ArrayList<>();
                for (JsonNode x : out.path("testCases")) {
                    GenCase tc = readCase(x, t, reqIds);
                    if (tc != null) draft.add(tc);
                }
                step(g, 55 + 44 * i / g.scenarios.size(), "Checking the test cases against the rules for scenario " + (i + 1) + " of " + g.scenarios.size() + ": " + t.name);
                Checked checked = ruleCheck(g, t, draft, out.path("questions"), reqIds);
                for (GenCase tc : checked.cases()) {
                    // Rule 6: the same checks under another name are kept once, with the higher priority
                    GenCase same = duplicateOf(g, tc);
                    if (same != null) { merge(same, tc); continue; }
                    tc.number = g.testCases.size() + 1;
                    g.testCases.add(tc);
                }
                readQuestions(g, out.path("questions"), t, reqIds);
                readQuestions(g, checked.questions(), t, reqIds);
                g.scenariosWritten = i + 1;
                unitsThisRun[0]++;
                save(g);
            }
            if (g.testCases.isEmpty()) throw new AiClient.AiException("Egoli didn't return any test cases. Click Start over to run it again.");

            finishWarnings(g);
            g.model = settings.textModel();
            String finished = "Done: " + g.requirements.size() + " requirements, " + g.flow.size() + " process steps, "
                    + g.scenarios.size() + " scenarios, " + g.testCases.size() + " test cases";
            // Stage 5: the Test management project (master list 1B). A failure there never loses the test cases.
            if (whenDone != null && (g.target == null || g.target.create || g.tmProjectId != null)) {
                step(g, 99, "Test management project: saving " + g.testCases.size() + " test cases");
                makeProject(g, false);
            }
            g.status = Status.DONE;
            g.progress = 100;
            g.stage = finished + (g.tmMessage != null && g.tmError == null ? ". " + g.tmMessage : "")
                    + (g.tmError != null ? ". The Test management project wasn't made: " + g.tmError + " Your test cases are kept – click Try again." : "");
        } catch (PauseSignal p) {
            // The message first: anyone who sees PAUSED must also see why
            g.stage = ("asked".equals(p.getMessage()) ? "Paused. " : "Paused after " + minutes(millisPerRun) + " so nothing times out. ")
                    + whereItGot(g) + " Click Continue generating to carry on.";
            g.status = Status.PAUSED;
        } catch (IncompleteAnswer e) {
            fail(g, e.getMessage() + " " + whereItGot(g));
        } catch (AiClient.AiException e) {
            fail(g, ("TOO_LONG".equals(e.getMessage()) ? "Egoli's answer was too long. Try again with fewer documents." : e.getMessage())
                    + (g.requirementPartsDone > 0 ? " The work done so far is kept: " + whereItGot(g) : ""));
        } catch (Exception e) {
            log.error("Generation {} failed", g.id, e);
            fail(g, "Something went wrong: " + e.getMessage());
        } finally {
            pauseRequested.remove(g.id);
            g.finishedAt = Instant.now();
            g.live.pausing = false;
            g.live.calm();
            g.workedMillis += System.currentTimeMillis() - started;
            g.live.startedAt = null;
            if (all.containsKey(g.id)) save(g);
        }
    }

    /** "3 of 8 scenarios have test cases (12 so far)." and the like. */
    static String whereItGot(Generation g) {
        if (!g.scenarios.isEmpty()) return g.scenariosWritten + " of " + g.scenarios.size() + " scenarios have test cases (" + g.testCases.size() + " so far).";
        if (!g.flow.isEmpty()) return "Requirements and process flow are done; test scenarios are next.";
        if (g.requirementPartsDone > 0) return g.requirementPartsDone + " of " + Math.max(g.requirementParts, g.requirementPartsDone)
                + " parts of the documents read (" + g.requirements.size() + " requirements so far).";
        if (!g.pictureNotes.isEmpty()) return g.pictureNotes.size() + " picture" + (g.pictureNotes.size() == 1 ? "" : "s") + " read.";
        return "Nothing written yet.";
    }

    private static String minutes(long millis) {
        double m = millis / 60_000.0;
        if (m < 1) return Math.max(1, Math.round(millis / 1000.0)) + " seconds";
        return m == Math.rint(m) ? (long) m + (m == 1 ? " minute" : " minutes") : String.format(Locale.ROOT, "%.1f minutes", m);
    }

    /** A scenario's test cases after the rule check, and any questions the check raised. */
    private record Checked(List<GenCase> cases, JsonNode questions) {}

    /**
     * A second AI call reviews a scenario's test cases against all the rules and returns a corrected list. If that
     * doesn't work, for any reason, the test cases stay as written and the scenario is listed in the warnings: a
     * failed check never stops the generation. Pausing still works while it waits on Groq.
     */
    private Checked ruleCheck(Generation g, Scenario t, List<GenCase> draft, JsonNode draftQuestions, Set<String> reqIds) {
        if (draft.isEmpty()) return new Checked(draft, mapper.createArrayNode());
        try {
            String prompt = checkPrompt(g, t, draft, draftQuestions);
            JsonNode out = ask(g, settings.textModel(), prompt, List.of(), answerTokens(prompt, 8000));
            if (!out.path("testCases").isArray()) throw new AiClient.AiException("The answer had no test cases in it.");
            List<GenCase> fixed = new ArrayList<>();
            for (JsonNode x : out.path("testCases")) {
                GenCase tc = readCase(x, t, reqIds);
                if (tc == null || tc.steps.isEmpty()) throw new AiClient.AiException("The answer had a test case with no title or steps.");
                fixed.add(tc);
            }
            // Removing everything is only right when a question says why (all of it is disputed or unknown)
            boolean explained = out.path("questions").size() > 0 || draftQuestions.size() > 0 || !openQuestions(g, t).isEmpty();
            if (fixed.isEmpty() && !explained) throw new AiClient.AiException("The answer removed every test case without a question saying why.");
            return new Checked(fixed, out.path("questions"));
        } catch (PauseSignal p) {
            throw p;
        } catch (RuntimeException e) {
            log.warn("Rule check of {} in generation {} failed, keeping the test cases as written: {}", t.id, g.id, e.getMessage());
            g.uncheckedScenarios.add(t.id);
            return new Checked(draft, mapper.createArrayNode());
        }
    }

    /** The longest answer to allow: what was wanted, less anything that would take the request over the plan's limit. */
    private static int answerTokens(String prompt, int wanted) {
        int promptTokens = (SYSTEM.length() + prompt.length()) / 4; // about 4 characters a token
        return Math.max(MIN_ANSWER_TOKENS, Math.min(wanted, TOKENS_PER_REQUEST - promptTokens));
    }

    /** Builds a test case from the AI's JSON, for scenario t (or the scenario it names). Null when it has no title. */
    private GenCase readCase(JsonNode x, Scenario t, Set<String> reqIds) {
        GenCase tc = new GenCase();
        tc.title = str(x, "title");
        if (tc.title.isBlank()) return null;
        tc.scenarioId = t.id;
        tc.category = or(str(x, "category"), "Positive");
        tc.priority = priority(or(str(x, "priority"), t.priority));
        tc.preconditions = blankToNull(str(x, "preconditions"));
        tc.testData = blankToNull(str(x, "testData"));
        tc.notes = blankToNull(notesText(x.path("notes")));
        tc.requirementIds = known(x.path("requirementIds"), reqIds);
        tc.execution = execution(str(x, "execution"));
        tc.executionReason = blankToNull(str(x, "executionReason"));
        // Written for this scenario, so it covers the scenario's requirements too
        for (String r : t.requirementIds) if (!tc.requirementIds.contains(r)) tc.requirementIds.add(r);
        for (JsonNode st : x.path("steps")) {
            String action = str(st, "action");
            if (!action.isBlank()) tc.steps.add(new GenStep(action, blankToNull(str(st, "expected"))));
        }
        return tc;
    }

    /** "Manual" or "Automation" (anything that says automat... counts as Automation). */
    static String execution(String s) {
        return s != null && s.toLowerCase(Locale.ROOT).contains("automat") ? "Automation" : "Manual";
    }

    private static void merge(GenCase same, GenCase tc) {
        for (String r : tc.requirementIds) if (!same.requirementIds.contains(r)) same.requirementIds.add(r);
        if (rank(tc.priority) < rank(same.priority)) same.priority = tc.priority;
        if (tc.notes != null && (same.notes == null || !same.notes.contains(tc.notes)))
            same.notes = same.notes == null ? tc.notes : same.notes + "\n" + tc.notes;
    }

    /** The warnings worked out from the results (kept in step with the test cases after every change). */
    private static void finishWarnings(Generation g) {
        g.warnings.removeIf(w -> w.startsWith("Check the expected results") || w.contains("for the business analyst")
                || w.contains("no test case yet") || w.startsWith("The rule check didn't finish"));
        if (!g.uncheckedScenarios.isEmpty()) g.warnings.add("The rule check didn't finish for " + String.join(", ", g.uncheckedScenarios)
                + ", so those test cases are as first written. Review them against the rules.");
        // Rule 8 / rule 3: point out expected results that still use vague words or give two results
        List<String> vague = g.testCases.stream().filter(tc -> tc.steps.stream()
                .anyMatch(st -> st.expected != null && VAGUE.matcher(st.expected).find())).map(tc -> "TC " + tc.number).toList();
        if (!vague.isEmpty()) g.warnings.add("Check the expected results of " + String.join(", ", vague.subList(0, Math.min(12, vague.size())))
                + (vague.size() > 12 ? " and " + (vague.size() - 12) + " more" : "")
                + ": they use words like \"successfully\", \"valid\" or \"either\". Make sure each says exactly what the tester will see.");
        long asks = g.questions.size() + g.testCases.stream().filter(tc -> tc.notes != null).count();
        if (asks > 0) g.warnings.add(asks + " question" + (asks == 1 ? "" : "s")
                + " for the business analyst (see the Questions tab and the Notes column).");
        long uncovered = g.traceability().stream().filter(r -> !r.covered() && !r.notApplicable()).count();
        if (uncovered > 0) g.warnings.add(uncovered + " requirement" + (uncovered == 1 ? " has" : "s have") + " no test case yet (see the traceability matrix).");
    }

    // ------------------------------------------------------------------ continue, pause, and the user's own prompts

    /** Carries on a paused or stopped generation from where it got to. */
    public synchronized Generation continueRun(String ownerId, String id) {
        Generation g = owned(id, ownerId);
        if (g.status == Status.QUEUED || g.status == Status.RUNNING) throw new IllegalArgumentException("It's still running.");
        if (g.status == Status.DONE) throw new IllegalArgumentException("It's already finished.");
        if (!Files.exists(inputFile(id))) throw new IllegalArgumentException("The documents for this one are no longer stored. Start a new one.");
        g.status = Status.QUEUED;
        g.task = "generate";
        g.error = null;
        g.stage = "Waiting to continue";
        g.finishedAt = null;
        save(g);
        queue(g);
        return g;
    }

    /** What the live progress screen shows. */
    public GenerationProgress progress(String ownerId, String id) {
        Generation g = owned(id, ownerId);
        return GenerationProgress.of(g, Files.exists(inputFile(id)));
    }

    /** Asks a running generation to stop after the step it's on (or straight away while waiting on Groq). */
    public synchronized Generation pause(String ownerId, String id) {
        Generation g = owned(id, ownerId);
        if (g.status != Status.QUEUED && g.status != Status.RUNNING) throw new IllegalArgumentException("It isn't running.");
        if (!"generate".equals(g.task)) throw new IllegalArgumentException("Wait for your prompt to finish.");
        pauseRequested.add(id);
        g.live.pausing = true;
        g.stage = "Pausing after this step…";
        save(g);
        return g;
    }

    /**
     * The user's own prompt after the test cases are written, e.g. "Add negative tests for the amount field".
     * Runs in the background; the test cases change only if it all works. scenarioId limits it to one scenario.
     */
    public synchronized Generation refine(String ownerId, String by, String id, String prompt, String scenarioId) {
        Generation g = owned(id, ownerId);
        if (g.status != Status.DONE) throw new IllegalArgumentException(g.status == Status.RUNNING || g.status == Status.QUEUED
                ? "Wait for it to finish first." : "Finish generating first (Continue generating).");
        String text = prompt == null ? "" : prompt.trim();
        if (text.isEmpty()) throw new IllegalArgumentException("Type what you'd like Egoli to change.");
        if (text.length() > 4000) throw new IllegalArgumentException("The prompt is too long (4,000 characters at most).");
        if (scenarioId != null && !scenarioId.isBlank() && g.scenarios.stream().noneMatch(s -> s.id.equals(scenarioId))) {
            throw new IllegalArgumentException("That scenario isn't in this test design.");
        }
        PromptEntry e = new PromptEntry();
        e.id = "p" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        e.text = text;
        e.scenarioId = scenarioId == null || scenarioId.isBlank() ? null : scenarioId;
        e.by = by;
        e.at = Instant.now();
        e.status = "RUNNING";
        g.prompts.add(e);
        while (g.prompts.size() > 40) g.prompts.remove(0);
        g.status = Status.QUEUED;
        g.task = "refine";
        g.stage = "Waiting to apply your prompt";
        save(g);
        worker.submit(() -> runRefine(g, e));
        return g;
    }

    /**
     * Updated requirements (files and/or pasted text): the AI works out which requirements are new, changed or no
     * longer apply, then updates the affected test cases. Runs in the background; nothing changes unless it all works.
     */
    public synchronized Generation changeRequirements(String ownerId, String by, String id, String text, List<Upload> files) throws IOException {
        Generation g = owned(id, ownerId);
        if (g.status != Status.DONE) throw new IllegalArgumentException(g.status == Status.RUNNING || g.status == Status.QUEUED
                ? "Wait for it to finish first." : "Finish generating first (Continue generating).");
        String t = text == null ? "" : text.trim();
        if (t.isEmpty() && (files == null || files.isEmpty())) throw new IllegalArgumentException("Add the updated requirements as a file, or paste them as text.");
        if (t.length() > 60_000) throw new IllegalArgumentException("The text is too long (60,000 characters at most). Upload it as a file instead.");
        if (files != null && files.size() > 12) throw new IllegalArgumentException("Upload up to 12 files at a time.");
        List<DocumentReader.Read> inputs = new ArrayList<>();
        for (Upload f : files == null ? List.<Upload>of() : files) inputs.add(reader.read(f.name(), f.bytes()));
        PromptEntry e = new PromptEntry();
        e.id = "p" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        e.kind = "requirements";
        e.text = t.isEmpty() ? null : t;
        e.by = by;
        e.at = Instant.now();
        e.status = "RUNNING";
        for (DocumentReader.Read r : inputs) e.files.add(r.name());
        g.prompts.add(e);
        while (g.prompts.size() > 40) g.prompts.remove(0);
        g.status = Status.QUEUED;
        g.task = "refine";
        g.stage = "Waiting to read the updated requirements";
        save(g);
        worker.submit(() -> runChange(g, e, inputs));
        return g;
    }

    /** The tester's own call on whether a test case is Manual or Automation. */
    public synchronized GenCase setExecution(String ownerId, String id, int number, String execution) {
        Generation g = owned(id, ownerId);
        if (g.status != Status.DONE) throw new IllegalArgumentException("Wait for it to finish first.");
        if (execution == null || !(execution.equals("Manual") || execution.equals("Automation"))) throw new IllegalArgumentException("Choose Manual or Automation.");
        GenCase tc = g.testCases.stream().filter(c -> c.number == number).findFirst().orElseThrow(() -> new NoSuchElementException("Test case not found"));
        if (!execution.equals(tc.execution)) {
            tc.execution = execution;
            tc.executionReason = "Set by the tester";
            save(g);
        }
        return tc;
    }

    /** Puts back the test cases from before the last prompt. */
    public synchronized Generation undo(String ownerId, String id) {
        Generation g = owned(id, ownerId);
        if (g.status != Status.DONE) throw new IllegalArgumentException("Wait for it to finish first.");
        if (g.undoCases == null) throw new IllegalArgumentException("There's nothing to undo.");
        g.testCases = g.undoCases;
        g.questions = g.undoQuestions == null ? new ArrayList<>() : g.undoQuestions;
        if (g.undoRequirements != null) g.requirements = g.undoRequirements;
        if (g.undoScenarios != null) g.scenarios = g.undoScenarios;
        g.undoCases = null;
        g.undoQuestions = null;
        g.undoRequirements = null;
        g.undoScenarios = null;
        for (int i = g.prompts.size() - 1; i >= 0; i--) {
            PromptEntry e = g.prompts.get(i);
            if ("DONE".equals(e.status)) { e.status = "UNDONE"; break; }
        }
        if (g.suiteId != null) g.suiteId = null;
        finishWarnings(g);
        g.stage = "Done: " + g.testCases.size() + " test cases (last prompt undone)";
        // The project made from this test design followed the change, so it follows the undo too
        if (whenDone != null && g.tmProjectId != null) makeProject(g, false);
        save(g);
        return g;
    }

    /** Applies a prompt: all test cases in one go when they're small enough, otherwise scenario by scenario. */
    public void runRefine(Generation g, PromptEntry e) {
        runChange(g, e, null);
    }

    /** A prompt (material null), or updated requirements followed by the test case changes they need. */
    void runChange(Generation g, PromptEntry e, List<DocumentReader.Read> material) {
        if (!all.containsKey(g.id)) return;
        List<GenCase> before = copyCases(g.testCases);
        List<Question> questionsBefore = mapper.convertValue(g.questions, new TypeReference<List<Question>>() {});
        List<Requirement> reqsBefore = mapper.convertValue(g.requirements, new TypeReference<List<Requirement>>() {});
        List<Scenario> scenariosBefore = mapper.convertValue(g.scenarios, new TypeReference<List<Scenario>>() {});
        String what = material == null ? "your prompt" : "the updated requirements";
        boolean committed = false;
        try {
            g.status = Status.RUNNING;
            g.task = "refine";
            List<Scenario> scope;
            String instruction = e.text;
            if (material != null) {
                List<String> changes = applyRequirementChanges(g, e, material);
                if (changes.isEmpty()) {
                    e.status = "DONE";
                    e.reply = "No new, changed or no-longer-applicable requirements were found in what you added, so the test cases weren't changed.";
                    g.stage = "Done: no requirement changes found";
                    committed = true;
                    return;
                }
                Set<String> touched = changedIds(g, reqsBefore);
                scope = g.scenarios.stream().filter(s -> s.requirementIds.stream().anyMatch(touched::contains)).toList();
                if (scope.isEmpty()) scope = g.scenarios;
                instruction = "The requirements changed. Update the test cases to match:\n- " + String.join("\n- ", changes)
                        + "\nWrite new test cases for new requirements, change the test cases that check changed requirements, and remove "
                        + "test cases (or the steps) that only check requirements that no longer apply. Leave other test cases exactly as they are."
                        + (e.text == null ? "" : "\nAlso from the test analyst: " + e.text);
            } else {
                scope = e.scenarioId == null ? g.scenarios
                        : g.scenarios.stream().filter(s -> s.id.equals(e.scenarioId)).toList();
            }
            Set<String> reqIds = ids(g.requirements.stream().map(r -> r.id).toList());

            // The new list, scenario by scenario (scenarios outside the scope keep theirs)
            Map<String, List<GenCase>> byScenario = new LinkedHashMap<>();
            for (Scenario s : g.scenarios) byScenario.put(s.id, new ArrayList<>());
            for (GenCase tc : before) byScenario.computeIfAbsent(tc.scenarioId, k -> new ArrayList<>()).add(tc);

            List<List<Scenario>> batches = new ArrayList<>();
            int size = scope.stream().mapToInt(s -> compactCases(byScenario.getOrDefault(s.id, List.of())).length()).sum();
            if (scope.size() == 1 || size <= REFINE_ONE_GO_CHARS) batches.add(scope);
            else for (Scenario s : scope) batches.add(List.of(s));

            List<String> replies = new ArrayList<>();
            int[] counts = new int[3]; // added, changed, removed
            List<Question> newQuestions = new ArrayList<>();
            for (int b = 0; b < batches.size(); b++) {
                List<Scenario> batch = batches.get(b);
                int base = material == null ? 5 : 40;
                step(g, base + (95 - base) * b / batches.size(), batches.size() == 1 ? "Applying " + what + " to the test cases"
                        : "Applying " + what + " to scenario " + (b + 1) + " of " + batches.size() + ": " + batch.get(0).name);
                List<GenCase> current = new ArrayList<>();
                for (Scenario s : batch) current.addAll(byScenario.getOrDefault(s.id, List.of()));
                JsonNode out = ask(g, settings.textModel(), refinePrompt(g, instruction, batch, current), List.of(), 8000);
                if (!out.has("testCases") || !out.path("testCases").isArray()) throw new AiClient.AiException("Egoli's answer had no test cases in it. Try the prompt again.");
                Map<Integer, GenCase> old = new HashMap<>();
                for (GenCase tc : current) old.put(tc.number, tc);
                Map<String, List<GenCase>> fresh = new LinkedHashMap<>();
                for (Scenario s : batch) fresh.put(s.id, new ArrayList<>());
                Set<Integer> kept = new HashSet<>();
                for (JsonNode x : out.path("testCases")) {
                    String sid = str(x, "scenarioId");
                    Scenario t = batch.stream().filter(s -> s.id.equals(sid)).findFirst().orElse(batch.get(0));
                    GenCase tc = readCase(x, t, reqIds);
                    if (tc == null) continue;
                    int num = x.path("number").asInt(0);
                    GenCase was = num > 0 ? old.get(num) : null;
                    if (was != null && kept.add(num)) {
                        if (!signature(was).equals(signature(tc)) || !Objects.equals(was.title, tc.title)
                                || !Objects.equals(was.notes, tc.notes) || !Objects.equals(was.testData, tc.testData)
                                || !Objects.equals(was.execution, tc.execution)) counts[1]++;
                    } else counts[0]++;
                    fresh.get(t.id).add(tc);
                }
                counts[2] += (int) old.keySet().stream().filter(n -> !kept.contains(n)).count();
                byScenario.putAll(fresh);
                if (!str(out, "reply").isBlank()) replies.add(str(out, "reply"));
                Generation tmp = new Generation();
                tmp.questions = new ArrayList<>(g.questions);
                tmp.questions.addAll(newQuestions);
                int had = tmp.questions.size();
                readQuestions(tmp, out.path("questions"), batch.size() == 1 ? batch.get(0) : null, reqIds);
                newQuestions.addAll(tmp.questions.subList(had, tmp.questions.size()));
            }

            // Everything worked: put the new test cases in, numbered 1 to N again
            List<GenCase> next = new ArrayList<>();
            for (List<GenCase> list : byScenario.values()) next.addAll(list);
            // Requirements that no longer apply: their ids come off the test cases; a test case left with none goes
            Set<String> gone = new HashSet<>();
            for (Requirement r : g.requirements) if (r.notApplicable()) gone.add(r.id);
            if (!gone.isEmpty()) {
                int had = next.size();
                next.removeIf(tc -> !tc.requirementIds.isEmpty() && gone.containsAll(tc.requirementIds));
                counts[2] += had - next.size();
                for (GenCase tc : next) tc.requirementIds.removeIf(gone::contains);
            }
            if (next.isEmpty()) throw new AiClient.AiException("That would remove every test case, so nothing was changed.");
            for (int i = 0; i < next.size(); i++) next.get(i).number = i + 1;
            g.undoCases = before;
            g.undoQuestions = questionsBefore;
            g.undoRequirements = material == null ? null : reqsBefore;
            g.undoScenarios = material == null ? null : scenariosBefore;
            g.testCases = next;
            committed = true;
            g.questions.addAll(newQuestions);
            e.added = counts[0];
            e.changed = counts[1];
            e.removed = counts[2];
            e.reply = replies.isEmpty() ? "Done." : String.join(" ", replies);
            e.status = "DONE";
            if (g.suiteId != null) {
                g.suiteId = null; // the saved suite has the old test cases; Save to project makes a new one
                e.reply += " (The suite saved earlier keeps the old test cases; Save to project again for these.)";
            }
            finishWarnings(g);
            g.stage = "Done: " + g.testCases.size() + " test cases after " + what;
        } catch (AiClient.AiException ex) {
            e.status = "FAILED";
            e.error = "TOO_LONG".equals(ex.getMessage()) ? "The answer was too long. Apply it to one scenario at a time." : ex.getMessage();
            g.stage = "Couldn't apply " + what + "; nothing was changed.";
        } catch (Exception ex) {
            log.error("Change on generation {} failed", g.id, ex);
            e.status = "FAILED";
            e.error = "Something went wrong: " + ex.getMessage();
            g.stage = "Couldn't apply " + what + "; nothing was changed.";
        } finally {
            if (!committed) {
                // Put everything back as it was
                g.testCases = before;
                g.questions = questionsBefore;
                g.requirements = reqsBefore;
                g.scenarios = scenariosBefore;
            }
            finishWarnings(g);
            // The project made from this test design follows the change (master list 1B)
            if (committed && whenDone != null && g.tmProjectId != null) makeProject(g, false);
            g.status = Status.DONE;
            g.task = "generate";
            g.progress = 100;
            if (all.containsKey(g.id)) save(g);
        }
    }

    /** Requirement ids that are new, or whose status changed, compared with before. */
    private static Set<String> changedIds(Generation g, List<Requirement> before) {
        Map<String, Requirement> was = new HashMap<>();
        for (Requirement r : before) was.put(r.id, r);
        Set<String> out = new HashSet<>();
        for (Requirement r : g.requirements) {
            Requirement w = was.get(r.id);
            if (w == null || !Objects.equals(w.status, r.status) || !Objects.equals(w.description, r.description)
                    || !Objects.equals(w.title, r.title)) out.add(r.id);
        }
        return out;
    }

    /**
     * Reads the updated requirements and changes g.requirements (and scenarios, for new ones) to match.
     * Returns one line per change, for the test case prompt; empty when nothing changed.
     */
    private List<String> applyRequirementChanges(Generation g, PromptEntry e, List<DocumentReader.Read> material) {
        List<String[]> texts = new ArrayList<>();
        if (e.text != null) texts.add(new String[]{"Pasted by the test analyst", e.text});
        int pics = material.stream().mapToInt(r -> r.images().size()).sum(), done = 0;
        for (DocumentReader.Read r : material) {
            if (!r.text().isBlank()) texts.add(new String[]{r.name(), r.text()});
            for (int i = 0; i < r.images().size(); i++) {
                done++;
                step(g, 3 + 10 * done / Math.max(1, pics), "Reading picture " + done + " of " + pics + " (" + r.name() + ")");
                String label = r.images().size() > 1 ? r.name() + ", page " + (i + 1) : r.name();
                texts.add(new String[]{label, describePicture(g, label, r.images().get(i))});
            }
        }
        List<String> chunks = chunks(texts);
        List<String> lines = new ArrayList<>();
        Set<String> scenarioIds = ids(g.scenarios.stream().map(s -> s.id).toList());
        for (int i = 0; i < chunks.size(); i++) {
            step(g, 15 + 25 * i / chunks.size(), "Comparing the updated requirements with the current ones"
                    + (chunks.size() > 1 ? " (part " + (i + 1) + " of " + chunks.size() + ")" : ""));
            JsonNode out = ask(g, settings.textModel(), changePrompt(g, chunks.get(i)), List.of(), 5000);
            for (JsonNode x : out.path("changed")) {
                Requirement r = byId(g, str(x, "id"));
                if (r == null || r.notApplicable()) continue;
                String desc = str(x, "description");
                if (desc.isBlank() || desc.equals(r.description)) continue;
                String old = r.description;
                r.title = or(str(x, "title"), r.title);
                r.description = desc;
                if (!"New".equals(r.status)) r.status = "Changed";
                r.changeNote = blankToNull(str(x, "reason"));
                lines.add(r.id + " changed: " + r.title + " — " + desc + " (was: " + cut(old, 300) + ")");
                e.requirementsChanged++;
            }
            for (JsonNode x : out.path("notApplicable")) {
                Requirement r = byId(g, str(x, "id"));
                if (r == null || r.notApplicable()) continue;
                r.status = "Not applicable";
                r.changeNote = blankToNull(str(x, "reason"));
                lines.add(r.id + " no longer applies: " + r.title + (r.changeNote == null ? "" : " (" + r.changeNote + ")"));
                e.requirementsNotApplicable++;
            }
            Set<String> have = new HashSet<>();
            for (Requirement q : g.requirements) have.add(norm(q.title));
            for (JsonNode x : out.path("new")) {
                String title = str(x, "title");
                if (title.isBlank() || !have.add(norm(title))) continue;
                Requirement q = new Requirement();
                q.id = String.format("REQ-%03d", g.requirements.size() + 1);
                q.title = title;
                q.description = str(x, "description");
                q.type = or(str(x, "type"), "Functional");
                q.source = or(str(x, "source"), e.files.isEmpty() ? "Pasted text" : String.join(", ", e.files));
                q.status = "New";
                q.changeNote = "Added " + java.time.LocalDate.now();
                g.requirements.add(q);
                String sid = str(x, "scenarioId");
                Scenario home = scenarioIds.contains(sid) ? g.scenarios.stream().filter(s -> s.id.equals(sid)).findFirst().orElse(null) : null;
                if (home == null) {
                    home = new Scenario();
                    home.id = String.format("TS_%02d", g.scenarios.size() + 1);
                    home.name = title;
                    home.description = q.description;
                    home.priority = "Medium";
                    g.scenarios.add(home);
                    scenarioIds.add(home.id);
                }
                home.requirementIds.add(q.id);
                lines.add(q.id + " is new: " + title + " — " + q.description + " (scenario " + home.id + ")");
                e.requirementsNew++;
            }
            readQuestions(g, out.path("questions"), null, ids(g.requirements.stream().map(r -> r.id).toList()));
        }
        return lines;
    }

    private static Requirement byId(Generation g, String id) {
        return g.requirements.stream().filter(r -> r.id.equalsIgnoreCase(id == null ? "" : id.trim())).findFirst().orElse(null);
    }

    private String changePrompt(Generation g, String material) {
        StringBuilder r = new StringBuilder();
        for (Requirement q : g.requirements) {
            r.append(q.id).append(q.notApplicable() ? " [no longer applies]" : "").append(": ").append(q.title)
                    .append(" — ").append(cut(q.description, 300)).append('\n');
        }
        StringBuilder sc = new StringBuilder();
        for (Scenario s : g.scenarios) sc.append(s.id).append(": ").append(s.name).append('\n');
        return """
                Business process: %s
                Current requirements:
                %s
                Test scenarios:
                %s
                Updated requirements from the test analyst (documents or pasted text):
                <<<
                %s
                >>>
                Compare the updated material with the current requirements and work out what changed. Return JSON:
                {"changed": [{"id": "REQ-003", "title": "short name", "description": "the new wording, with exact values and messages", "reason": "what changed, and the section that says so"}],
                 "notApplicable": [{"id": "REQ-005", "reason": "why it no longer applies, and the section that says so"}],
                 "new": [{"title": "short name, at most 12 words", "description": "one or two sentences with exact values and messages",
                   "type": "Functional | Business rule | Validation | Interface/API | UI | Non-functional", "source": "document and section",
                   "scenarioId": "the existing scenario it belongs to, or empty for a new one"}],
                 "questions": [{"question": "...", "kind": "Gap | Unclear | Contradiction", "source": "both sections, for a contradiction"}]}
                Rules: a requirement the material doesn't mention stays as it is (don't list it). Mark a requirement \
                "notApplicable" only when the material says it is removed, out of scope, replaced or no longer needed. \
                List it as "changed" only when the material changes what it says. Don't invent requirements. If the \
                material contradicts itself or a current requirement in a way it doesn't explain, don't choose: add a \
                question naming both sections.%s""".formatted(g.processName, r, sc, material, analyst(g));
    }

    /** Up to this many characters of test cases go to the AI in one prompt; more goes scenario by scenario. */
    static final int REFINE_ONE_GO_CHARS = 12_000;

    private List<GenCase> copyCases(List<GenCase> list) {
        return mapper.convertValue(list, new TypeReference<List<GenCase>>() {});
    }

    /** The test cases as compact JSON for a prompt. */
    private String compactCases(List<GenCase> list) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (GenCase tc : list) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("number", tc.number);
            m.put("scenarioId", tc.scenarioId);
            m.put("title", tc.title);
            m.put("category", tc.category);
            m.put("priority", tc.priority);
            if (tc.preconditions != null) m.put("preconditions", tc.preconditions);
            if (tc.testData != null) m.put("testData", tc.testData);
            m.put("requirementIds", tc.requirementIds);
            List<Map<String, String>> steps = new ArrayList<>();
            for (GenStep st : tc.steps) {
                Map<String, String> sm = new LinkedHashMap<>();
                sm.put("action", st.action);
                sm.put("expected", st.expected == null ? "" : st.expected);
                steps.add(sm);
            }
            m.put("steps", steps);
            if (tc.notes != null) m.put("notes", tc.notes);
            m.put("execution", tc.execution == null ? "Manual" : tc.execution);
            if (tc.executionReason != null) m.put("executionReason", tc.executionReason);
            out.add(m);
        }
        try {
            return mapper.writeValueAsString(out);
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
    }

    /** Adds the AI's questions for the business analyst, skipping ones already asked. */
    private void readQuestions(Generation g, JsonNode arr, Scenario t, Set<String> reqIds) {
        for (JsonNode x : arr) {
            String text = x.isTextual() ? x.asText().trim() : str(x, "question");
            if (text.isBlank()) continue;
            String key = text.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim();
            if (g.questions.stream().anyMatch(q -> q.question.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim().equals(key))) continue;
            Question q = new Question();
            q.id = String.format("Q-%03d", g.questions.size() + 1);
            q.question = text;
            q.source = x.isTextual() ? null : blankToNull(str(x, "source"));
            String kind = x.isTextual() ? "" : str(x, "kind").toLowerCase(Locale.ROOT);
            q.kind = kind.startsWith("contra") ? "Contradiction" : kind.startsWith("gap") || kind.startsWith("miss") ? "Gap" : "Unclear";
            if (reqIds != null && !x.isTextual()) q.requirementIds = known(x.path("requirementIds"), reqIds);
            // While reading the documents the requirements have no ids yet, so the AI names them by title
            for (JsonNode title : x.path("requirements")) {
                g.requirements.stream().filter(r -> norm(r.title).equals(norm(title.asText()))).findFirst()
                        .filter(r -> !q.requirementIds.contains(r.id)).ifPresent(r -> q.requirementIds.add(r.id));
            }
            if (t != null) {
                q.scenarioId = t.id;
                if (q.requirementIds.isEmpty()) q.requirementIds.addAll(t.requirementIds);
            }
            g.questions.add(q);
        }
    }

    /** "notes" may come back as text or as a list of questions. */
    private static String notesText(JsonNode n) {
        if (n.isArray()) {
            List<String> out = new ArrayList<>();
            for (JsonNode x : n) if (!x.asText().isBlank()) out.add(x.asText().trim());
            return String.join("\n", out);
        }
        return n.isMissingNode() || n.isNull() ? "" : n.asText().trim();
    }

    /** An earlier test case with the same steps and expected results, if there is one. */
    static GenCase duplicateOf(Generation g, GenCase tc) {
        String sig = signature(tc);
        String title = norm(tc.title);
        for (GenCase o : g.testCases) if (norm(o.title).equals(title) || (!sig.isEmpty() && signature(o).equals(sig))) return o;
        return null;
    }

    private static String signature(GenCase tc) {
        StringBuilder b = new StringBuilder();
        for (GenStep st : tc.steps) b.append(norm(st.action)).append('>').append(norm(st.expected)).append('|');
        return b.toString();
    }

    private static String norm(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim();
    }

    private static int rank(String priority) {
        return switch (priority == null ? "" : priority) {
            case "Critical" -> 0;
            case "High" -> 1;
            case "Medium" -> 2;
            default -> 3;
        };
    }

    private void fail(Generation g, String message) {
        g.status = Status.FAILED;
        g.error = message;
        g.stage = "Stopped";
    }

    private void step(Generation g, int progress, String stage) {
        g.progress = "refine".equals(g.task) ? Math.min(99, progress) : Math.max(g.progress, Math.min(99, progress));
        g.stage = stage;
        save(g);
    }

    /**
     * Asks Egoli and reads its JSON answer. A broken answer is repaired if it can be, otherwise asked again (up to 3
     * times, each time safer). Used by the steps that can't be split (rule check, prompts, pictures, changes).
     */
    private JsonNode ask(Generation g, String model, String prompt, List<String> images, int maxTokens) {
        String before = g.stage;
        try {
            return SafeJson.withRetries(ai, new SafeJson.Request(model, SYSTEM, prompt, images, maxTokens, settings.retryMaxTokens(), before),
                    SafeJson.ANY, waiting(g, before), n -> { g.live.waitUntil = null; g.live.retryPart = 0; g.live.retrySmaller = false; g.live.retryAttempt = n; g.stage = before + " · Retrying (attempt " + n + " of " + SafeJson.RETRIES + ")"; save(g); });
        } catch (AiClient.JsonFailedException e) {
            throw new AiClient.AiException("Egoli's answer couldn't be read. Try running it again.");
        } finally {
            g.live.calm();
            g.stage = before;
        }
    }

    private static final java.util.regex.Pattern WAIT_SECONDS = java.util.regex.Pattern.compile("(\\d+)s\\b");

    /** Shows rate-limit waits on the progress line, and lets Pause stop the wait. */
    private Consumer<String> waiting(Generation g, String before) {
        return msg -> {
            if ("generate".equals(g.task) && pauseRequested.remove(g.id)) throw new PauseSignal("asked");
            java.util.regex.Matcher m = WAIT_SECONDS.matcher(msg);
            g.live.waitUntil = m.find() ? Instant.now().plusSeconds(Long.parseLong(m.group(1))) : null;
            g.live.waitForLimit = msg.contains("free-plan limit");
            g.stage = before + " · " + msg;
            save(g);
        };
    }

    /** Egoli couldn't give valid JSON for a part, even in smaller pieces. The work done so far is kept. */
    static class IncompleteAnswer extends AiClient.AiException {
        IncompleteAnswer(int part, int parts, boolean smaller) {
            super("Egoli returned an incomplete answer for part " + part + " of " + parts + ". Your work so far is kept. "
                    + "Continue generating will try this part again" + (smaller ? " in smaller pieces." : "."));
        }
    }

    /** The deepest halving reached for a part; Continue generating starts one level deeper (at most 3: eighths). */
    private static final int MOST_SPLITS = 3;

    /**
     * Asks Egoli for one part of the work. If the JSON fails it is repaired, or asked again with the items split in
     * half (each half again if needed) and the answers merged, up to 3 retries. If that still fails, the part is
     * remembered so Continue generating starts with smaller pieces, and IncompleteAnswer is thrown.
     *
     * @param key    names the part in Generation.splitLevels
     * @param items  what can be split (lines of the document, requirements); one item can't be split
     * @param prompt the request for some of the items
     */
    private <T> JsonNode askInParts(Generation g, String key, int part, int parts, List<T> items, Function<List<T>, String> prompt,
                                    int maxTokens, Predicate<JsonNode> valid) {
        String before = g.stage;
        int start = Math.min(MOST_SPLITS, g.splitLevels.getOrDefault(key, 0));
        int[] retries = {0}, deepest = {start};
        try {
            List<JsonNode> answers = solve(g, key, part, parts, items, prompt, maxTokens, valid, start, 0, retries, deepest, before);
            g.splitLevels.remove(key);
            return merge(answers);
        } catch (AiClient.JsonFailedException e) {
            boolean canSplit = items.size() > 1;
            if (canSplit) g.splitLevels.put(key, Math.min(MOST_SPLITS, deepest[0] + 1));
            log.warn("Generation {}: part {} of {} ({}) failed after {} retries", g.id, part, parts, key, retries[0]);
            throw new IncompleteAnswer(part, parts, canSplit);
        } finally {
            g.live.calm();
            g.stage = before;
        }
    }

    private <T> List<JsonNode> solve(Generation g, String key, int part, int parts, List<T> items, Function<List<T>, String> prompt,
                                     int maxTokens, Predicate<JsonNode> valid, int splitFirst, int depth, int[] retries, int[] deepest, String before) {
        deepest[0] = Math.max(deepest[0], depth);
        if (splitFirst > 0 && items.size() > 1) return halves(g, key, part, parts, items, prompt, maxTokens, valid, splitFirst - 1, depth, retries, deepest, before);
        String label = key + " (part " + part + " of " + parts + (depth > 0 ? ", piece of " + items.size() : "") + ")";
        try {
            return List.of(SafeJson.once(ai, new SafeJson.Request(settings.textModel(), SYSTEM, prompt.apply(items), List.of(), maxTokens, settings.retryMaxTokens(), label),
                    retries[0] > 0 || depth > 0, valid, waiting(g, before)));
        } catch (AiClient.JsonFailedException e) {
            if (retries[0] >= SafeJson.RETRIES) throw e;
            retries[0]++;
            boolean split = items.size() > 1;
            g.live.waitUntil = null;
            g.live.retryPart = part;
            g.live.retrySmaller = split;
            g.live.retryAttempt = retries[0];
            g.stage = before + " · Retrying part " + part + (split ? " in smaller pieces" : "") + " (attempt " + retries[0] + " of " + SafeJson.RETRIES + ")";
            save(g);
            return split ? halves(g, key, part, parts, items, prompt, maxTokens, valid, 0, depth, retries, deepest, before)
                    : solve(g, key, part, parts, items, prompt, maxTokens, valid, 0, depth, retries, deepest, before);
        }
    }

    private <T> List<JsonNode> halves(Generation g, String key, int part, int parts, List<T> items, Function<List<T>, String> prompt,
                                      int maxTokens, Predicate<JsonNode> valid, int splitFirst, int depth, int[] retries, int[] deepest, String before) {
        int mid = items.size() / 2;
        List<JsonNode> out = new ArrayList<>(solve(g, key, part, parts, items.subList(0, mid), prompt, maxTokens, valid, splitFirst, depth + 1, retries, deepest, before));
        out.addAll(solve(g, key, part, parts, items.subList(mid, items.size()), prompt, maxTokens, valid, splitFirst, depth + 1, retries, deepest, before));
        return out;
    }

    /** One answer from several: lists are joined in order, other fields come from the first answer that has them. */
    private JsonNode merge(List<JsonNode> answers) {
        if (answers.size() == 1) return answers.get(0);
        ObjectNode out = mapper.createObjectNode();
        for (JsonNode a : answers) {
            a.fields().forEachRemaining(f -> {
                JsonNode have = out.get(f.getKey());
                if (f.getValue().isArray()) {
                    ArrayNode list = have != null && have.isArray() ? (ArrayNode) have : out.putArray(f.getKey());
                    list.addAll((ArrayNode) f.getValue());
                } else if (have == null || have.isNull() || (have.isTextual() && have.asText().isBlank())) {
                    out.set(f.getKey(), f.getValue());
                }
            });
        }
        return out;
    }

    /** The lines of a document part, so it can be halved at a line break. */
    private static List<String> lines(String chunk) {
        List<String> out = new ArrayList<>(Arrays.asList(chunk.split("\n")));
        return out.isEmpty() ? List.of(chunk) : out;
    }

    /** A copy of the scenario that covers only some of its requirements (to write its test cases in halves). */
    private static Scenario only(Scenario t, List<String> requirementIds) {
        if (requirementIds.size() == t.requirementIds.size() || (requirementIds.size() == 1 && requirementIds.get(0).isEmpty())) return t;
        Scenario s = new Scenario();
        s.id = t.id;
        s.name = t.name;
        s.description = t.description;
        s.priority = t.priority;
        s.requirementIds = new ArrayList<>(requirementIds);
        s.stepIds = t.stepIds;
        return s;
    }

    JsonNode parse(String answer) {
        if (answer == null) return null;
        String s = answer.replaceAll("```(?:json)?", "").trim();
        int a = s.indexOf('{'), b = s.lastIndexOf('}');
        if (a < 0 || b <= a) return null;
        try {
            JsonNode n = mapper.readTree(s.substring(a, b + 1));
            return n.isObject() ? n : null;
        } catch (IOException e) {
            return null;
        }
    }

    private String describePicture(Generation g, String label, String jpeg) {
        String prompt = """
                This picture is "%s" from a requirements pack (a screen design, screenshot, diagram or scanned page). \
                Describe everything a test analyst needs from it. Return JSON: \
                {"title": "what it is", "description": "what it is for and what it shows", \
                "elements": ["each field, button, link, table, menu or label you can read, with type and any visible rule, e.g. 'Policy number (text box, required)'"], \
                "rules": ["business rules, validations, messages, statuses or flow shown, and any requirement text you can read"]}""".formatted(label);
        JsonNode n = ask(g, settings.visionModel(), prompt, List.of(jpeg), 3000);
        StringBuilder b = new StringBuilder();
        b.append(or(str(n, "title"), label)).append('\n');
        if (!str(n, "description").isBlank()) b.append(str(n, "description")).append('\n');
        for (JsonNode e : n.path("elements")) b.append("- ").append(e.asText()).append('\n');
        if (n.path("rules").size() > 0) b.append("Rules and messages:\n");
        for (JsonNode e : n.path("rules")) b.append("- ").append(e.asText()).append('\n');
        return b.toString().trim();
    }

    /** Splits the document text into pieces of about CHUNK_CHARS, keeping each document's name with it. */
    static List<String> chunks(List<String[]> texts) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        int used = 0;
        for (String[] t : texts) {
            String text = t[1];
            if (used >= MAX_TEXT_CHARS) break;
            if (used + text.length() > MAX_TEXT_CHARS) text = text.substring(0, MAX_TEXT_CHARS - used);
            used += text.length();
            int pos = 0;
            while (pos < text.length()) {
                int room = CHUNK_CHARS - cur.length();
                if (room < 1500 && cur.length() > 0) {
                    out.add(cur.toString());
                    cur.setLength(0);
                    room = CHUNK_CHARS;
                }
                int end = Math.min(text.length(), pos + room);
                if (end < text.length()) { // break at a paragraph or line end if there's one nearby
                    int nl = text.lastIndexOf('\n', end);
                    if (nl > pos + room / 2) end = nl + 1;
                }
                cur.append("\n=== Document: ").append(t[0]).append(pos > 0 ? " (continued)" : "").append(" ===\n");
                cur.append(text, pos, end);
                pos = end;
            }
        }
        if (cur.length() > 0) out.add(cur.toString());
        return out;
    }

    // ------------------------------------------------------------------ prompts

    private String requirementsPrompt(Generation g, String chunk, int part, int parts) {
        return """
                Below is part %d of %d of the requirements material for "%s".%s
                Extract every testable requirement in it: functional behaviour, business rules, validations, calculations, \
                screen behaviour, statuses and messages, API operations (endpoint, method, request fields, responses, \
                error codes) and non-functional needs. Merge duplicates. Return JSON:
                {"processName": "short name of the business process this material describes, or empty",
                 "requirements": [{"title": "short name, at most 12 words",
                   "description": "one or two sentences on what must happen, with exact values, limits and messages as written",
                   "type": "Functional | Business rule | Validation | Interface/API | UI | Non-functional",
                   "source": "document name, and section or page if known"}],
                 "questions": [{"question": "a question for the business analyst",
                   "kind": "Gap | Unclear | Contradiction",
                   "source": "the section(s) it concerns; for a contradiction, both sections that disagree",
                   "requirements": ["the title of each requirement above that it affects, written exactly the same"]}]}
                Only list requirements the material actually states. Where the material leaves out what should happen, is \
                unclear, or two parts contradict each other, don't fill it in or choose a side: add a question instead.
                Material:
                <<<
                %s
                >>>""".formatted(part, parts, g.name, g.notes == null ? "" : "\nInstructions from the test analyst: " + g.notes, chunk);
    }

    private String flowPrompt(Generation g) {
        StringBuilder r = new StringBuilder();
        for (Requirement q : g.requirements) r.append(q.id).append(": ").append(q.title).append(" — ").append(cut(q.description, 180)).append('\n');
        return """
                Business process: %s
                Requirements:
                %s
                Draw the end-to-end business process flow these requirements describe, as a flowchart. Return JSON:
                {"processName": "name of the process", "summary": "two or three sentences describing the process",
                 "actors": ["who or what takes part, e.g. Customer, Administrator, System, Payment API"],
                 "steps": [{"id": "S1", "type": "start | task | decision | end", "actor": "one of the actors",
                   "label": "short action or question, at most 8 words", "description": "one sentence",
                   "next": [{"to": "S2", "label": "the condition for a decision branch, e.g. Yes, No, Valid, Invalid; empty otherwise"}],
                   "requirementIds": ["REQ-001"]}]}
                Rules: exactly one start step and at least one end step; decisions have two or more next links, each with a label; \
                include error and alternative paths the requirements describe; link every requirement to the steps it applies to; \
                8 to 30 steps; ids S1, S2, S3 and so on. Only include steps the requirements describe.%s""".formatted(g.processName, r, analyst(g));
    }

    private String scenariosPrompt(Generation g) {
        return scenariosPrompt(g, g.requirements);
    }

    /** The scenarios request for some of the requirements (all of them, or half when Egoli's JSON failed). */
    private String scenariosPrompt(Generation g, List<Requirement> reqs) {
        StringBuilder st = new StringBuilder();
        for (FlowStep f : g.flow) {
            st.append(f.id).append(" [").append(f.type).append("] ").append(f.actor == null ? "" : f.actor + ": ").append(f.label);
            if (!f.requirementIds.isEmpty()) st.append(" (").append(String.join(", ", f.requirementIds)).append(')');
            st.append('\n');
        }
        StringBuilder r = new StringBuilder();
        for (Requirement q : reqs) r.append(q.id).append(": ").append(q.title).append('\n');
        return """
                Process: %s
                Process steps:
                %s
                Requirements:
                %s
                Group the testing into test scenarios. Each scenario is one thing to test end to end: the happy path, each \
                alternative path and decision branch, each group of validations, error handling, and each API operation. \
                Return JSON:
                {"scenarios": [{"name": "short scenario name", "description": "one sentence",
                   "priority": "Critical | High | Medium | Low",
                   "requirementIds": ["REQ-001"], "stepIds": ["S1", "S2"]}]}
                Every requirement must be covered by at least one scenario. 4 to 20 scenarios. Only make scenarios for what \
                the requirements describe, and don't make two scenarios that test the same thing under a different label \
                (such as Integration, Boundary or Negative).%s""".formatted(g.processName, st, r, analyst(g));
    }

    private String casesPrompt(Generation g, Scenario t, int most) {
        StringBuilder r = new StringBuilder();
        for (Requirement q : g.requirements) if (t.requirementIds.contains(q.id)) r.append(q.id).append(": ").append(q.title).append(" — ").append(q.description).append('\n');
        StringBuilder st = new StringBuilder();
        for (FlowStep f : g.flow) if (t.stepIds.contains(f.id)) st.append(f.id).append(": ").append(f.label).append(f.description == null || f.description.isBlank() ? "" : " — " + f.description).append('\n');
        return """
                Process: %s. %s
                Test scenario %s: %s — %s
                Requirements this scenario covers:
                %s
                Process steps involved:
                %s
                Test cases already written for earlier scenarios (don't repeat them):
                %s
                Open questions for the business analyst (these are not settled):
                %s
                Don't write a test case, step or test data for a value or behaviour that an open question disputes or \
                leaves unknown, on either side. Leave it to the Questions for BA, and don't ask it again.
                Write the manual test cases for this scenario (at most %d test cases; fewer is better when the rules \
                below say to combine). Each test case has concrete steps a tester can follow, and each step has its \
                expected result. Use the exact names, values and messages from the requirements.
                Write a test case for every testable rule in the requirements above: each validation message, limit, \
                calculation and status change. Go through the requirements one at a time so none is missed. Test a limit \
                at the limit and just past it, a calculation with worked numbers, and each allowed value of a list as its \
                own step. If a requirement gives a rule but not what happens when it is broken, test what it does say and \
                add a question.%s
                %s
                Return JSON:
                {"testCases": [{"title": "what is being verified, in one sentence",
                   "category": "Positive | Negative | Boundary | Alternative",
                   "priority": "Critical | High | Medium | Low (by business impact)",
                   "preconditions": "what must be true before starting", "testData": "the data to use",
                   "requirementIds": ["REQ-001"],
                   "steps": [{"action": "what the tester does", "expected": "exactly what the tester will see"}],
                   "notes": "questions for the business analyst about this test case, or empty",
                   "execution": "Manual | Automation", "executionReason": "why, in a few words"}],
                 "questions": [{"question": "a question for the business analyst about something in this scenario \
                that has no test case because the document doesn't say what should happen",
                   "kind": "Gap | Unclear | Contradiction",
                   "source": "the section(s) it concerns; for a contradiction, both sections that disagree",
                   "requirementIds": ["REQ-001"]}]}"""
                .formatted(g.processName, g.summary == null ? "" : g.summary, t.id, t.name, t.description == null ? "" : t.description,
                        r.isEmpty() ? "(none listed)\n" : r, st.isEmpty() ? "(none listed)\n" : st, written(g),
                        questionLines(openQuestions(g, t)), most,
                        g.notes == null ? "" : "\nInstructions from the test analyst: " + g.notes, CASE_RULES);
    }

    /** The prompt for the rule check of a scenario's test cases. */
    private String checkPrompt(Generation g, Scenario t, List<GenCase> draft, JsonNode draftQuestions) {
        StringBuilder r = new StringBuilder(), others = new StringBuilder();
        for (Requirement q : g.requirements) {
            if (t.requirementIds.contains(q.id)) r.append(q.id).append(": ").append(q.title).append(" — ").append(q.description).append('\n');
            else others.append(q.id).append(": ").append(q.title).append('\n');
        }
        StringBuilder st = new StringBuilder();
        for (FlowStep f : g.flow) if (t.stepIds.contains(f.id)) st.append(f.id).append(": ").append(f.label).append('\n');
        return """
                Process: %s.
                Test scenario %s: %s — %s
                Requirements this scenario covers:
                %s
                Other requirements of this process (preconditions and set-up steps may use these):
                %s
                Process steps involved:
                %s
                Test cases already written for earlier scenarios:
                %s
                Open questions for the business analyst (these are not settled):
                %s
                Questions just raised for this scenario (JSON):
                %s
                Test cases to check (JSON):
                %s
                Review these test cases against all 9 rules below and return the corrected list. Go through them one at \
                a time and make these corrections:
                - Rules 1 and 2: remove anything not in the requirements (screens, fields, statuses, messages, made-up record \
                IDs or numbers, behaviour). Rewrite the step without it, or remove the test case, and add a question if \
                something needed is missing.
                - Rule 3: give each step one definite expected result.
                - Rule 4: when test cases differ only by test data, make them one test case with each data value as a \
                step, and add a step for each value the test data should cover on its own.
                - Rule 5: merge small checks of the same scenario into one test case.
                - Rule 6: merge test cases that check the same thing, even under different titles, and remove any that \
                repeats a test case already written for an earlier scenario.
                - Rule 7: remove test cases, steps and test data for a value or behaviour that an open question disputes \
                or leaves unknown, on either side. Make sure a question covers it.
                - Rule 8: replace vague expected results with exactly what the tester will see, from the requirements. If \
                the requirements don't say, add a question instead of inventing it.
                - Rule 9: mark a test case with a question in its notes Manual.
                - Test data: check it matches the title. Work out dates, counts and totals one at a time, following the \
                requirements' counting rules (for example, count the working days in a date range). If the data doesn't \
                give the result the title says, change the data.
                Keep whatever already follows the rules exactly as it is, including notes, execution and executionReason. \
                When merging, keep every step that checks something different, all the notes and the higher priority. \
                Don't add test cases for anything new. Don't repeat a question already listed above.%s
                %s
                Return JSON:
                {"testCases": [{"title": "...", "category": "Positive | Negative | Boundary | Alternative",
                   "priority": "Critical | High | Medium | Low", "preconditions": "...", "testData": "...", "requirementIds": ["REQ-001"],
                   "steps": [{"action": "...", "expected": "exactly what the tester will see"}], "notes": "questions for the BA, or empty",
                   "execution": "Manual | Automation", "executionReason": "why, in a few words"}],
                 "questions": [{"question": "...", "kind": "Gap | Unclear | Contradiction", "source": "...", "requirementIds": ["REQ-001"]}]}"""
                .formatted(g.processName, t.id, t.name, t.description == null ? "" : t.description,
                        r.isEmpty() ? "(none listed)\n" : r, others.isEmpty() ? "(none)\n" : others, st.isEmpty() ? "(none listed)\n" : st,
                        written(g), questionLines(openQuestions(g, t)), draftQuestions.size() == 0 ? "(none)" : draftQuestions.toString(),
                        compactCases(draft), analyst(g), CASE_RULES);
    }

    /**
     * The questions so far that bear on a scenario: those about its requirements, and those not linked to any
     * requirement (they could affect anything). Contradictions first, then gaps, then the rest.
     */
    private static List<Question> openQuestions(Generation g, Scenario t) {
        return g.questions.stream()
                .filter(q -> q.requirementIds.isEmpty() || q.requirementIds.stream().anyMatch(t.requirementIds::contains))
                .sorted(Comparator.comparingInt(q -> "Contradiction".equals(q.kind) ? 0 : "Gap".equals(q.kind) ? 1 : 2))
                .limit(MAX_OPEN_QUESTIONS)
                .toList();
    }

    private static String questionLines(List<Question> list) {
        if (list.isEmpty()) return "(none so far)";
        StringBuilder b = new StringBuilder();
        for (Question q : list) {
            b.append(q.id).append(" [").append(q.kind).append("] ").append(cut(q.question, 300));
            if (q.source != null) b.append(" (source: ").append(cut(q.source, 120)).append(')');
            if (!q.requirementIds.isEmpty()) b.append(" (affects ").append(String.join(", ", q.requirementIds)).append(')');
            b.append('\n');
        }
        return b.toString().trim();
    }

    /** The user's own instructions, for every prompt. */
    private static String analyst(Generation g) {
        return g.notes == null ? "" : "\nInstructions from the test analyst (follow them, within the rules): " + g.notes;
    }

    private String refinePrompt(Generation g, String instruction, List<Scenario> batch, List<GenCase> current) {
        Set<String> reqs = new LinkedHashSet<>();
        for (Scenario s : batch) reqs.addAll(s.requirementIds);
        for (GenCase tc : current) reqs.addAll(tc.requirementIds);
        StringBuilder r = new StringBuilder();
        for (Requirement q : g.requirements) if (reqs.contains(q.id) || batch.size() == g.scenarios.size())
            r.append(q.id).append(q.status == null ? "" : " [" + q.status + "]").append(": ").append(q.title).append(" — ").append(cut(q.description, 300)).append('\n');
        StringBuilder sc = new StringBuilder();
        for (Scenario s : batch) sc.append(s.id).append(": ").append(s.name).append(s.description == null ? "" : " — " + s.description)
                .append(" (").append(String.join(", ", s.requirementIds)).append(")\n");
        return """
                Process: %s. %s
                Requirements:
                %s
                Test scenarios:
                %s
                Current test cases (JSON):
                %s
                The test analyst's prompt:
                <<<
                %s
                >>>
                Apply the prompt to these test cases. Return the complete new list for these scenarios: test cases the \
                prompt doesn't touch come back exactly as they are, with the same "number"; changed ones keep their \
                "number"; new ones have no "number"; removed ones are left out. Each test case has the "scenarioId" of \
                one of the scenarios above. If the prompt doesn't apply to these scenarios, return them unchanged and say \
                so in "reply". If the prompt asks for something the requirements don't support, don't invent it: say so \
                in "reply" and add it to "questions".
                %s
                Return JSON:
                {"reply": "one to three sentences on what you changed",
                 "testCases": [{"number": 1, "scenarioId": "TS_01", "title": "...", "category": "Positive | Negative | Boundary | Alternative",
                   "priority": "Critical | High | Medium | Low", "preconditions": "...", "testData": "...", "requirementIds": ["REQ-001"],
                   "steps": [{"action": "...", "expected": "exactly what the tester will see"}], "notes": "questions for the BA, or empty",
                   "execution": "Manual | Automation", "executionReason": "why, in a few words"}],
                 "questions": [{"question": "...", "kind": "Gap | Unclear | Contradiction", "source": "...", "requirementIds": ["REQ-001"]}]}"""
                .formatted(g.processName, g.summary == null ? "" : g.summary, r.isEmpty() ? "(none listed)\n" : r, sc,
                        compactCases(current), instruction, CASE_RULES);
    }

    /** The titles written so far (the most recent 60), so later scenarios don't repeat them. */
    private static String written(Generation g) {
        if (g.testCases.isEmpty()) return "(none yet)";
        List<GenCase> last = g.testCases.subList(Math.max(0, g.testCases.size() - 60), g.testCases.size());
        StringBuilder b = new StringBuilder();
        for (GenCase tc : last) b.append("- ").append(cut(tc.title, 140)).append('\n');
        return b.toString();
    }

    // ------------------------------------------------------------------ reading the AI's answers

    private void readFlow(Generation g, JsonNode steps) {
        Set<String> reqIds = ids(g.requirements.stream().map(r -> r.id).toList());
        Map<String, String> renamed = new HashMap<>();
        int n = 1;
        for (JsonNode x : steps) {
            if (str(x, "label").isBlank()) continue;
            FlowStep f = new FlowStep();
            f.id = "S" + n++;
            renamed.put(str(x, "id"), f.id);
            String type = str(x, "type").toLowerCase(Locale.ROOT);
            f.type = List.of("start", "task", "decision", "end").contains(type) ? type : "task";
            f.actor = blankToNull(str(x, "actor"));
            f.label = str(x, "label");
            f.description = blankToNull(str(x, "description"));
            f.requirementIds = known(x.path("requirementIds"), reqIds);
            for (JsonNode l : x.path("next")) f.next.add(new Link(str(l, "to"), blankToNull(str(l, "label"))));
            g.flow.add(f);
        }
        if (g.flow.isEmpty()) throw new AiClient.AiException("Egoli didn't return a process flow. Try running it again.");
        // Ids may have been renumbered: fix the links, and drop links to steps that don't exist
        Set<String> valid = ids(g.flow.stream().map(f -> f.id).toList());
        for (FlowStep f : g.flow) {
            for (Link l : f.next) l.to = renamed.getOrDefault(l.to, l.to);
            f.next.removeIf(l -> !valid.contains(l.to) || l.to.equals(f.id));
        }
        // A start and an end, so the diagram reads properly
        if (g.flow.stream().noneMatch(f -> "start".equals(f.type))) g.flow.get(0).type = "start";
        if (g.flow.stream().noneMatch(f -> "end".equals(f.type))) {
            FlowStep last = g.flow.get(g.flow.size() - 1);
            if (last.next.isEmpty()) last.type = "end";
        }
        for (FlowStep f : g.flow) if (f.actor != null && !g.actors.contains(f.actor)) g.actors.add(f.actor);
    }

    private static List<String> known(JsonNode arr, Set<String> valid) {
        List<String> out = new ArrayList<>();
        for (JsonNode x : arr) {
            String id = x.asText().trim().toUpperCase(Locale.ROOT);
            if (valid.contains(id) && !out.contains(id)) out.add(id);
        }
        return out;
    }

    private static Set<String> ids(List<String> list) {
        return new HashSet<>(list);
    }

    static String priority(String p) {
        String s = p == null ? "" : p.trim().toLowerCase(Locale.ROOT);
        if (s.startsWith("crit") || s.equals("p1")) return "Critical";
        if (s.startsWith("high") || s.equals("p2")) return "High";
        if (s.startsWith("low") || s.equals("p4")) return "Low";
        return "Medium";
    }

    private static String str(JsonNode n, String field) {
        JsonNode v = n == null ? null : n.get(field);
        if (v == null || v.isNull()) return "";
        if (v.isArray()) {
            List<String> parts = new ArrayList<>();
            for (JsonNode x : v) parts.add(x.asText());
            return String.join("; ", parts).trim();
        }
        return v.asText("").trim();
    }

    private static String or(String a, String b) {
        return a == null || a.isBlank() ? b : a;
    }

    private static String cut(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max).trim() + "…";
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    // ------------------------------------------------------------------ storage

    private Path file(String id) {
        return dir.resolve(id + ".json");
    }

    /** A file name without folders or odd characters. */
    static String safeFileName(String name) {
        String n = name == null ? "" : name.replace('\\', '/');
        n = n.substring(n.lastIndexOf('/') + 1).replaceAll("[^A-Za-z0-9._ ()-]", "_").trim();
        if (n.isEmpty() || n.chars().allMatch(c -> c == '.')) n = "document";
        return n.length() > 120 ? n.substring(n.length() - 120) : n;
    }

    private Path inputFile(String id) {
        return dir.resolve(id + "-input.json");
    }

    private Path flowImage(String id) {
        return dir.resolve(id + "-flow.png");
    }

    private synchronized void save(Generation g) {
        try {
            Files.createDirectories(dir);
            g.updatedAt = Instant.now();
            Path tmp = dir.resolve(g.id + ".json.tmp");
            mapper.writerWithDefaultPrettyPrinter().writeValue(tmp.toFile(), g);
            try {
                Files.move(tmp, file(g.id), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, file(g.id), StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            log.error("Could not save generation {}: {}", g.id, e.getMessage());
        }
    }

    private void load() {
        if (!Files.isDirectory(dir)) return;
        try (DirectoryStream<Path> files = Files.newDirectoryStream(dir, "g*.json")) {
            for (Path p : files) {
                if (p.getFileName().toString().endsWith("-input.json")) continue;
                try {
                    Generation g = mapper.readValue(p.toFile(), Generation.class);
                    if (g.status == Status.QUEUED || g.status == Status.RUNNING) {
                        if ("refine".equals(g.task)) {
                            g.status = Status.DONE;
                            g.task = "generate";
                            g.prompts.stream().filter(x -> "RUNNING".equals(x.status)).forEach(x -> {
                                x.status = "FAILED";
                                x.error = "The app restarted while this was running; nothing was changed. Try the prompt again.";
                            });
                        } else {
                            g.status = Status.PAUSED;
                            g.stage = "Stopped because the app restarted. " + whereItGot(g) + " Click Continue generating to carry on.";
                        }
                        save(g);
                    }
                    all.put(g.id, g);
                } catch (IOException e) {
                    log.warn("Could not read {}: {}", p, e.getMessage());
                }
            }
        } catch (IOException e) {
            log.error("Could not read {}: {}", dir, e.getMessage());
        }
    }
}
