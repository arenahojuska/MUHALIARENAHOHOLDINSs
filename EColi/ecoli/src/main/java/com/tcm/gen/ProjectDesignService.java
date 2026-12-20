package com.tcm.gen;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tcm.model.Project;
import com.tcm.model.Status;
import com.tcm.model.Suite;
import com.tcm.model.TestCase;
import com.tcm.service.SuiteService;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Master list item 1B: when Test case generation finishes, its test cases become a Test management project – one suite
 * per scenario, every test case exactly as generated with its requirement ids – and a full copy of the requirements,
 * business process flow, scenarios, traceability matrix and source documents is kept with the project, as versions.
 * Running it again updates the same project: new test cases are added, changed ones updated by test case id, and test
 * cases a tester ran or edited are never deleted (they're marked "Not in latest generation" instead).
 */
@Service
public class ProjectDesignService implements GenerationService.WhenDone {

    private static final Logger log = LoggerFactory.getLogger(ProjectDesignService.class);
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm z", Locale.ENGLISH);

    /** Extra fields on a generated test case. */
    public static final String GENERATED_ID = "Generated ID", GENERATION = "Generation", REQUIREMENTS = "Requirements";
    public static final String NOT_IN_LATEST = "Not in latest generation";

    private final ObjectMapper mapper;
    private final Path dir;
    private final SuiteService suites;
    private final GenerationService generations;
    private final ZoneId zone;
    /** One lock per project, so two updates of the same project never mix. */
    private final Map<String, Object> locks = new ConcurrentHashMap<>();

    @org.springframework.beans.factory.annotation.Autowired
    public ProjectDesignService(ObjectMapper mapper, @Value("${tcm.data-dir:data}") String dataDir, SuiteService suites,
                                GenerationService generations) {
        this(mapper, dataDir, suites, generations, ZoneId.systemDefault());
    }

    ProjectDesignService(ObjectMapper mapper, String dataDir, SuiteService suites, GenerationService generations, ZoneId zone) {
        this.mapper = mapper;
        this.dir = Path.of(dataDir).resolve("project-designs");
        this.suites = suites;
        this.generations = generations;
        this.zone = zone;
    }

    @PostConstruct
    void register() {
        generations.whenDone(this);
    }

    // ------------------------------------------------------------------ making and updating the project

    @Override
    public void makeProject(Generation g, boolean partial) throws IOException {
        Project project = target(g);
        synchronized (locks.computeIfAbsent(project.getId(), k -> new Object())) {
            ProjectDesign d = read(project.getId()).orElseGet(ProjectDesign::new);
            d.projectId = project.getId();
            d.ownerId = g.ownerId;
            ProjectDesign.Version before = d.latest();

            // 1. one suite per scenario that has test cases (the same suite as last time when it's still there)
            Map<String, Suite> inProject = new LinkedHashMap<>();
            for (Suite s : suites.suitesIn(g.ownerId, project.getId())) inProject.put(s.getId(), s);
            Map<String, String> scenarioSuite = new LinkedHashMap<>();
            Set<String> withCases = new HashSet<>();
            for (Generation.GenCase gc : g.testCases) withCases.add(gc.scenarioId);
            for (Generation.Scenario sc : g.scenarios) {
                if (!withCases.contains(sc.id)) continue; // no empty suites
                String suiteId = d.scenarioSuites.get(g.id + "/" + sc.id);
                if (suiteId == null || !inProject.containsKey(suiteId)) {
                    String name = suiteName(sc);
                    suiteId = inProject.values().stream().filter(s -> name.equalsIgnoreCase(s.getName())
                                    && SuiteService.LAYOUT_GENERATED.equals(s.getLayout())).map(Suite::getId).findFirst()
                            .orElseGet(() -> suites.createGeneratedSuite(g.ownerId, project.getId(), name, g.name).getId());
                }
                scenarioSuite.put(sc.id, suiteId);
            }
            scenarioSuite.forEach((sc, suiteId) -> d.scenarioSuites.put(g.id + "/" + sc, suiteId));

            // 2. the test cases this test design put in the project before, by generated id
            Set<String> mine = new HashSet<>();
            d.scenarioSuites.forEach((k, suiteId) -> { if (k.startsWith(g.id + "/")) mine.add(suiteId); });
            Map<String, Found> existing = new LinkedHashMap<>();
            for (Suite s : suites.suitesIn(g.ownerId, project.getId())) {
                if (!mine.contains(s.getId())) continue;
                for (TestCase tc : s.getTestCases()) {
                    String key = tc.getOtherFields().get(GENERATED_ID);
                    if (key != null && !existing.containsKey(key)) existing.put(key, new Found(s.getId(), tc));
                }
            }

            int added = 0, updated = 0, keptEdits = 0, marked = 0, removed = 0;
            Set<String> latest = new HashSet<>();
            for (Generation.GenCase gc : g.testCases) {
                String key = caseId(gc);
                latest.add(key);
                String suiteId = scenarioSuite.get(gc.scenarioId);
                if (suiteId == null) {
                    // a test case of a scenario that's gone: it goes with the first scenario's suite, or a "More" suite
                    suiteId = scenarioSuite.isEmpty() ? suites.createGeneratedSuite(g.ownerId, project.getId(), "More test cases", g.name).getId()
                            : scenarioSuite.values().iterator().next();
                    scenarioSuite.put(gc.scenarioId, suiteId);
                    d.scenarioSuites.put(g.id + "/" + gc.scenarioId, suiteId);
                }
                SuiteService.GeneratedCase data = generated(g, gc);
                Found f = existing.get(key);
                if (f == null) {
                    suites.putGenerated(g.ownerId, suiteId, null, data);
                    added++;
                } else if (f.tc.isEdited()) {
                    // a tester changed it: their version stays
                    if (!same(f.tc, data)) {
                        suites.setField(g.ownerId, f.suiteId, f.tc.getNumber(), GENERATION, "Changed in the latest generation – kept your edits");
                        keptEdits++;
                    } else {
                        suites.setField(g.ownerId, f.suiteId, f.tc.getNumber(), GENERATION, null);
                    }
                } else {
                    if (!same(f.tc, data)) updated++;
                    suites.putGenerated(g.ownerId, f.suiteId, f.tc.getNumber(), withField(data, GENERATION, null));
                }
            }
            // 3. test cases the latest generation no longer has: kept (and marked) when run or edited, otherwise removed
            List<Found> gone = existing.entrySet().stream().filter(e -> !latest.contains(e.getKey())).map(Map.Entry::getValue).toList();
            for (Found f : gone) {
                if (f.tc.isEdited() || f.tc.getStatus() != Status.NOT_RUN) {
                    if (!NOT_IN_LATEST.equals(f.tc.getOtherFields().get(GENERATION))) {
                        suites.setField(g.ownerId, f.suiteId, f.tc.getNumber(), GENERATION, NOT_IN_LATEST);
                    }
                    marked++;
                }
            }
            // removing changes the numbers after it, so it goes from the last test case backwards
            List<Found> remove = new ArrayList<>(gone.stream().filter(f -> !f.tc.isEdited() && f.tc.getStatus() == Status.NOT_RUN).toList());
            remove.sort(Comparator.comparing((Found f) -> f.suiteId).thenComparing(f -> -f.tc.getNumber()));
            for (Found f : remove) {
                suites.deleteCase(g.ownerId, f.suiteId, f.tc.getNumber());
                removed++;
            }

            // 4. the data, as a new version, with the source documents
            ProjectDesign.Version v = version(g, partial, d.versions.size() + 1);
            copySources(g, project.getId(), v);
            v.changes = changes(before, v, added, updated, keptEdits, marked, removed);
            d.versions.add(v);
            if (!d.generationIds.contains(g.id)) d.generationIds.add(g.id);
            write(d);

            Set<String> used = new HashSet<>(scenarioSuite.values());
            int suiteCount = (int) suites.suitesIn(g.ownerId, project.getId()).stream().filter(s -> used.contains(s.getId())).count();
            g.tmProjectId = project.getId();
            g.tmChanges = v.changes;
            g.tmMessage = (before == null ? "Project created in Test management – " : "Project updated in Test management – ")
                    + g.testCases.size() + " test case" + (g.testCases.size() == 1 ? "" : "s") + " in " + suiteCount + " suite" + (suiteCount == 1 ? "" : "s")
                    + (partial ? " (partial)" : "");
            log.info("Generation {} → project {} ({}): {}", g.id, project.getId(), project.getName(), v.changes);
        }
    }

    /** The project to fill: the one made before, the chosen existing one, or a new one named after the test design. */
    private Project target(Generation g) {
        if (g.tmProjectId != null) {
            Optional<Project> p = suites.project(g.tmProjectId, g.ownerId);
            if (p.isPresent()) return p.get();
        }
        Generation.ProjectTarget t = g.target == null ? new Generation.ProjectTarget() : g.target;
        if ("existing".equals(t.mode)) {
            return suites.project(t.projectId, g.ownerId)
                    .orElseThrow(() -> new NoSuchElementException("The project you chose to add the test cases to isn't there any more."));
        }
        String name = t.name != null && !t.name.isBlank() ? t.name.trim() : g.name;
        String tryName = name;
        for (int n = 2; n < 100; n++) {
            String want = tryName;
            if (suites.projects(g.ownerId).stream().noneMatch(p -> p.getName().equalsIgnoreCase(want))) break;
            tryName = name + " (" + n + ")";
        }
        return suites.createProject(g.ownerId, tryName);
    }

    private record Found(String suiteId, TestCase tc) {}

    /** "TC 7": the test case id the generation gave it, used to find it again on the next run. */
    public static String caseId(Generation.GenCase gc) {
        return "TC " + gc.number;
    }

    private static String suiteName(Generation.Scenario sc) {
        String n = (sc.id == null ? "" : sc.id + " ") + (sc.name == null ? "" : sc.name);
        n = n.trim().replaceAll("\\s+", " ");
        return n.isEmpty() ? "Scenario" : n.length() > 200 ? n.substring(0, 200) : n;
    }

    /** The test case exactly as generated – never shortened or reworded. */
    private static SuiteService.GeneratedCase generated(Generation g, Generation.GenCase gc) {
        List<SuiteService.StepEdit> steps = new ArrayList<>();
        for (Generation.GenStep s : gc.steps) steps.add(new SuiteService.StepEdit(null, s.action, s.expected));
        Map<String, String> other = new LinkedHashMap<>();
        other.put(GENERATED_ID, caseId(gc));
        other.put(REQUIREMENTS, gc.requirementIds.isEmpty() ? null : String.join(", ", gc.requirementIds));
        other.put("Category", gc.category);
        other.put("Notes", gc.notes);
        other.put("Execution Type", gc.execution == null ? "Manual" : gc.execution);
        other.put("Test design", g.name);
        String scenario = g.scenarios.stream().filter(s -> s.id.equals(gc.scenarioId)).findFirst()
                .map(s -> s.id + " " + s.name).orElse(gc.scenarioId);
        return new SuiteService.GeneratedCase(caseId(gc), gc.title, scenario, gc.priority, gc.preconditions, gc.testData, steps, other);
    }

    private static SuiteService.GeneratedCase withField(SuiteService.GeneratedCase c, String key, String value) {
        Map<String, String> other = new LinkedHashMap<>(c.otherFields());
        other.put(key, value);
        return new SuiteService.GeneratedCase(c.externalId(), c.title(), c.scenario(), c.priority(), c.preconditions(), c.testData(), c.steps(), other);
    }

    /** Whether the saved test case already says what was generated. */
    private static boolean same(TestCase tc, SuiteService.GeneratedCase c) {
        if (!Objects.equals(norm(tc.getTitle()), norm(c.title())) || !Objects.equals(norm(tc.getPreconditions()), norm(c.preconditions()))
                || !Objects.equals(norm(tc.getTestData()), norm(c.testData())) || !Objects.equals(norm(tc.getPriority()), norm(c.priority()))
                || !Objects.equals(norm(tc.getOtherFields().get(REQUIREMENTS)), norm(c.otherFields().get(REQUIREMENTS)))) return false;
        List<SuiteService.StepEdit> want = c.steps().stream().filter(s -> norm(s.action()) != null || norm(s.expected()) != null).toList();
        if (tc.getSteps().size() != want.size()) return false;
        for (int i = 0; i < want.size(); i++) {
            if (!Objects.equals(norm(tc.getSteps().get(i).getAction()), norm(want.get(i).action()))
                    || !Objects.equals(norm(tc.getSteps().get(i).getExpected()), norm(want.get(i).expected()))) return false;
        }
        return true;
    }

    private static String norm(String s) {
        if (s == null) return null;
        String t = s.replace("\r\n", "\n").strip();
        return t.isEmpty() ? null : t;
    }

    private ProjectDesign.Version version(Generation g, boolean partial, int number) {
        ProjectDesign.Version v = new ProjectDesign.Version();
        v.number = number;
        v.at = Instant.now();
        v.by = g.createdBy;
        v.generationId = g.id;
        v.generationName = g.name;
        v.model = g.model;
        v.partial = partial;
        v.processName = g.processName;
        v.summary = g.summary;
        v.actors = new ArrayList<>(g.actors);
        v.requirements = copy(g.requirements, Generation.Requirement.class);
        v.flow = copy(g.flow, Generation.FlowStep.class);
        v.scenarios = copy(g.scenarios, Generation.Scenario.class);
        v.questions = copy(g.questions, Generation.Question.class);
        for (Generation.TraceRow row : g.traceability()) {
            v.matrix.put(row.requirement().id, row.testCases().stream().map(ProjectDesignService::caseId).toList());
        }
        v.testCases = g.testCases.size();
        List<String> names = g.sources.stream().map(s -> s.name).filter(Objects::nonNull).toList();
        Instant made = g.finishedAt != null ? g.finishedAt : v.at;
        v.sourceLine = "Generated from " + (names.isEmpty() ? "pasted text" : String.join(", ", names)) + " on " + WHEN.format(made.atZone(zone))
                + (partial ? " (partial – from what was done so far)" : "");
        return v;
    }

    private <T> List<T> copy(List<T> list, Class<T> type) {
        return mapper.convertValue(list, mapper.getTypeFactory().constructCollectionType(List.class, type));
    }

    private void copySources(Generation g, String projectId, ProjectDesign.Version v) throws IOException {
        List<Path> files = generations.sourceFiles(g.ownerId, g.id);
        if (files.isEmpty()) return;
        Path to = Files.createDirectories(projectDir(projectId).resolve("sources").resolve("v" + v.number));
        for (Path f : files) {
            Files.copy(f, to.resolve(f.getFileName().toString()), StandardCopyOption.REPLACE_EXISTING);
            v.sources.add(f.getFileName().toString());
        }
    }

    /** "Version 2: 1 new requirement, 1 changed; 3 test cases added, 2 updated, 1 kept as Not in latest generation." */
    private static String changes(ProjectDesign.Version before, ProjectDesign.Version v, int added, int updated, int keptEdits, int marked, int removed) {
        List<String> parts = new ArrayList<>();
        if (before == null) {
            parts.add(v.requirements.size() + " requirement" + (v.requirements.size() == 1 ? "" : "s") + ", " + v.flow.size() + " process steps, "
                    + added + " test case" + (added == 1 ? "" : "s"));
        } else {
            Map<String, String> was = new HashMap<>();
            for (Generation.Requirement r : before.requirements) was.put(r.id, r.title + "\n" + r.description);
            int newReqs = 0, changedReqs = 0;
            Set<String> now = new HashSet<>();
            for (Generation.Requirement r : v.requirements) {
                now.add(r.id);
                if (!was.containsKey(r.id)) newReqs++;
                else if (!was.get(r.id).equals(r.title + "\n" + r.description)) changedReqs++;
            }
            long goneReqs = was.keySet().stream().filter(id -> !now.contains(id)).count();
            List<String> req = new ArrayList<>();
            if (newReqs > 0) req.add(newReqs + " new requirement" + (newReqs == 1 ? "" : "s"));
            if (changedReqs > 0) req.add(changedReqs + " changed");
            if (goneReqs > 0) req.add(goneReqs + " removed");
            parts.add(req.isEmpty() ? "requirements unchanged" : String.join(", ", req));
            boolean flowChanged = !flowText(before.flow).equals(flowText(v.flow));
            if (flowChanged) parts.add("the process flow changed");
            List<String> tc = new ArrayList<>();
            if (added > 0) tc.add(added + " test case" + (added == 1 ? "" : "s") + " added");
            if (updated > 0) tc.add(updated + " updated");
            if (keptEdits > 0) tc.add(keptEdits + " changed but kept with your edits");
            if (marked > 0) tc.add(marked + " kept as " + NOT_IN_LATEST);
            if (removed > 0) tc.add(removed + " not run, removed");
            parts.add(tc.isEmpty() ? "test cases unchanged" : String.join(", ", tc));
        }
        return "Version " + v.number + ": " + String.join("; ", parts) + ".";
    }

    private static String flowText(List<Generation.FlowStep> flow) {
        StringBuilder b = new StringBuilder();
        for (Generation.FlowStep s : flow) {
            b.append(s.id).append('|').append(s.type).append('|').append(s.label).append('|');
            for (Generation.Link l : s.next) b.append(l.to).append(',');
            b.append('\n');
        }
        return b.toString();
    }

    // ------------------------------------------------------------------ reading it back (the project tabs, R4)

    /** The project's design data, for its owner. Empty when the project wasn't generated. */
    public Optional<ProjectDesign> design(String ownerId, String projectId) {
        suites.project(projectId, ownerId).orElseThrow(() -> new NoSuchElementException("Project not found"));
        return read(projectId).filter(d -> Objects.equals(d.ownerId, ownerId));
    }

    /** One version (1 = the first). */
    public ProjectDesign.Version version(String ownerId, String projectId, int number) {
        ProjectDesign d = design(ownerId, projectId).orElseThrow(() -> new NoSuchElementException("This project wasn't made by Test case generation."));
        return d.versions.stream().filter(v -> v.number == number).findFirst().orElseThrow(() -> new NoSuchElementException("Version not found"));
    }

    /** A source document of a version, for download. */
    public Path source(String ownerId, String projectId, int number, String name) {
        ProjectDesign.Version v = version(ownerId, projectId, number);
        if (!v.sources.contains(name)) throw new NoSuchElementException("Document not found");
        Path p = projectDir(projectId).resolve("sources").resolve("v" + number).resolve(name).normalize();
        if (!p.startsWith(projectDir(projectId)) || !Files.isRegularFile(p)) throw new NoSuchElementException("Document not found");
        return p;
    }

    /** A test case in the live matrix, with its latest run status. */
    public record MatrixCase(String suiteId, int number, String id, String title, String status) {}

    public record MatrixRow(String requirementId, String title, String description, String source, String type,
                            boolean notApplicable, List<MatrixCase> testCases) {
        public boolean covered() {
            return !testCases.isEmpty();
        }
    }

    /** Requirements × test cases, worked out from the project's test cases now – so hand edits count straight away. */
    public record Matrix(int version, int requirements, int covered, int coveragePercent, List<MatrixRow> rows) {}

    public Matrix matrix(String ownerId, String projectId) {
        ProjectDesign.Version v = design(ownerId, projectId).map(ProjectDesign::latest).orElse(null);
        List<Generation.Requirement> reqs = v == null ? List.of() : v.requirements;
        List<Suite> inProject = suites.suitesIn(ownerId, projectId);
        List<MatrixRow> rows = new ArrayList<>();
        for (Generation.Requirement r : reqs) {
            List<MatrixCase> cases = new ArrayList<>();
            for (Suite s : inProject) {
                for (TestCase tc : s.getTestCases()) {
                    if (requirementIds(tc).contains(r.id)) {
                        cases.add(new MatrixCase(s.getId(), tc.getNumber(), tc.getExternalId(), tc.getTitle(), runStatus(tc.getStatus())));
                    }
                }
            }
            rows.add(new MatrixRow(r.id, r.title, r.description, r.source, r.type, r.notApplicable(), cases));
        }
        List<MatrixRow> counted = rows.stream().filter(x -> !x.notApplicable()).toList();
        int covered = (int) counted.stream().filter(MatrixRow::covered).count();
        int pct = counted.isEmpty() ? 0 : Math.round(100f * covered / counted.size());
        return new Matrix(v == null ? 0 : v.number, counted.size(), covered, pct, rows);
    }

    /** The requirement ids a test case says it covers (its Requirements field, which testers can change). */
    public static Set<String> requirementIds(TestCase tc) {
        String s = tc.getOtherFields().get(REQUIREMENTS);
        if (s == null || s.isBlank()) return Set.of();
        Set<String> out = new LinkedHashSet<>();
        for (String part : s.split("[,;\\s]+")) if (!part.isBlank()) out.add(part.trim());
        return out;
    }

    private static String runStatus(Status s) {
        return switch (s) {
            case PASS -> "Passed";
            case FAIL -> "Failed";
            case BLOCKED -> "Blocked";
            case NOT_APPLICABLE -> "Not applicable";
            default -> "Not run";
        };
    }

    /** Deletes a project's design data (when the project is deleted). */
    public void deleteProject(String ownerId, String projectId) {
        Optional<ProjectDesign> d = read(projectId);
        if (d.isEmpty() || !Objects.equals(d.get().ownerId, ownerId)) return;
        Path p = projectDir(projectId);
        try (var walk = Files.walk(p)) {
            for (Path f : walk.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(f);
        } catch (IOException e) {
            log.warn("Could not delete the design data of project {}: {}", projectId, e.getMessage());
        }
    }

    // ------------------------------------------------------------------ storage

    private Path projectDir(String projectId) {
        if (projectId == null || !projectId.matches("[A-Za-z0-9_-]{1,64}")) throw new NoSuchElementException("Project not found");
        return dir.resolve(projectId);
    }

    private Optional<ProjectDesign> read(String projectId) {
        Path f = projectDir(projectId).resolve("design.json");
        if (!Files.exists(f)) return Optional.empty();
        try {
            return Optional.of(mapper.readValue(f.toFile(), ProjectDesign.class));
        } catch (IOException e) {
            log.warn("Could not read {}: {}", f, e.getMessage());
            return Optional.empty();
        }
    }

    private void write(ProjectDesign d) throws IOException {
        Path f = Files.createDirectories(projectDir(d.projectId)).resolve("design.json");
        Path tmp = f.resolveSibling("design.json.tmp");
        mapper.writerWithDefaultPrettyPrinter().writeValue(tmp.toFile(), d);
        Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING);
    }
}
