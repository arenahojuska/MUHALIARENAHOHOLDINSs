package com.tcm.automation.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tcm.automation.AutomationSettings;
import com.tcm.automation.model.AutomationRun;
import com.tcm.automation.model.AutomationRun.ActionResult;
import com.tcm.automation.model.AutomationRun.ActionStatus;
import com.tcm.automation.model.AutomationRun.Status;
import com.tcm.automation.model.AutomationScript;
import com.tcm.automation.model.AutomationScript.Step;
import com.tcm.automation.runner.Browsers;
import com.tcm.automation.runner.RunEngine;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The run queue: Run puts a run on the queue and returns at once, and background workers take it from there
 * (tcm.automation.max-parallel-runs at a time). Saves every change and pushes it to any open Run view.
 */
@Service
public class RunService {

    private static final Logger log = LoggerFactory.getLogger(RunService.class);
    private static final String FOLDER = "runs";
    public static final String CRASHED = "The runner stopped unexpectedly";

    /** A run in a list. */
    public record Summary(String id, String scriptId, String projectId, String scriptName, int number, String startedBy, Instant queuedAt,
                          Instant startedAt, Instant endedAt, Status status, boolean dryRun, Integer passRate, Long durationMs,
                          int permutations, long failedPermutations, Integer rerunOf, String scopeLabel) {
        static Summary of(AutomationRun r) {
            AutomationRun.Totals t = r.totals();
            long failed = r.permutations.stream().filter(p -> p.status == Status.FAILED).count();
            return new Summary(r.id, r.scriptId, r.projectId, r.scriptName, r.number, r.startedBy, r.queuedAt, r.startedAt, r.endedAt, r.status,
                    r.dryRun, t.passRate(), t.durationMs(), r.permutations.size(), failed, r.rerunOf, r.scopeLabel);
        }
    }

    /**
     * Choices from the Run dropdown. rows: the data rows to run (from 1); null means all of them.
     * screenshotMode: for this run only; null means the script's setting. rerunOf: set by Re-run failed.
     */
    public record RunOptions(List<Integer> rows, String screenshotMode, Integer rerunOf, String stepId, String fromActionId) {
        public RunOptions(List<Integer> rows, String screenshotMode, Integer rerunOf) {
            this(rows, screenshotMode, rerunOf, null, null);
        }
    }

    /** The parts of a script a run goes through, and the numbers its steps and actions have on the page. */
    private record Scoped(AutomationScript script, Map<String, Integer> stepNumbers, Map<String, Integer> actionNumbers, String label) {}

    /**
     * Run this step (stepId) and Run from here (stepId + fromActionId): the setup steps first, then the chosen step
     * (from the chosen action to its end). Steps and actions keep the numbers they have on the page.
     */
    private static Scoped scoped(AutomationScript s, RunOptions o) {
        Map<String, Integer> steps = new LinkedHashMap<>(), actions = new LinkedHashMap<>();
        for (int i = 0; i < s.steps.size(); i++) {
            steps.put(s.steps.get(i).id, i + 1);
            for (int j = 0; j < s.steps.get(i).actions.size(); j++) actions.put(s.steps.get(i).actions.get(j).id, j + 1);
        }
        if (o == null || o.stepId() == null || o.stepId().isBlank()) return new Scoped(s, steps, actions, null);
        Step chosen = s.steps.stream().filter(st -> o.stepId().equals(st.id)).findFirst()
                .orElseThrow(() -> new ValidationException("That step isn't in this script any more. Reload the page."));
        chosen.enabled = true; // the tester asked for this step
        String label = "Only step " + steps.get(chosen.id) + " (" + chosen.name + ")";
        if (o.fromActionId() != null && !o.fromActionId().isBlank()) {
            int at = -1;
            for (int j = 0; j < chosen.actions.size(); j++) if (o.fromActionId().equals(chosen.actions.get(j).id)) at = j;
            if (at < 0) throw new ValidationException("That action isn't in this step any more. Save the step and try again.");
            chosen.actions = new ArrayList<>(chosen.actions.subList(at, chosen.actions.size()));
            chosen.actions.get(0).enabled = true;
            label = "From step " + steps.get(chosen.id) + " (" + chosen.name + "), action " + (at + 1);
        }
        boolean setups = s.steps.stream().anyMatch(st -> st != chosen && st.setup && st.enabled);
        s.steps = new ArrayList<>(s.steps.stream().filter(st -> st == chosen || (st.setup && st.enabled)).toList());
        return new Scoped(s, steps, actions, setups ? label + ", after the setup steps" : label);
    }

    /** Puts back the page's step and action numbers (the run only has part of the script). */
    private static List<ValidationException.Problem> renumber(List<ValidationException.Problem> in, Scoped sc) {
        List<ValidationException.Problem> out = new ArrayList<>();
        for (ValidationException.Problem p : in) {
            out.add(new ValidationException.Problem(p.stepId(), p.stepId() == null ? p.stepNumber() : sc.stepNumbers().getOrDefault(p.stepId(), p.stepNumber()),
                    p.stepName(), p.actionId(), p.actionId() == null ? p.actionNumber() : sc.actionNumbers().getOrDefault(p.actionId(), p.actionNumber()),
                    p.actionName(), p.field(), p.fieldLabel(), p.message()));
        }
        return out;
    }

    private static void renumber(AutomationRun run, Scoped sc) {
        for (ActionResult r : run.results) {
            r.stepNumber = sc.stepNumbers().getOrDefault(r.stepId, r.stepNumber);
            r.actionNumber = sc.actionNumbers().getOrDefault(r.actionId, r.actionNumber);
        }
    }

    private static void applyScope(AutomationRun run, RunOptions o, Scoped sc) {
        if (sc.label() == null) return;
        run.scope = o.fromActionId() == null || o.fromActionId().isBlank() ? "step" : "from";
        run.stepId = o.stepId();
        run.fromActionId = o.fromActionId() == null || o.fromActionId().isBlank() ? null : o.fromActionId();
        run.scopeLabel = sc.label();
    }

    private final Map<String, AutomationRun> runs = new ConcurrentHashMap<>();
    /** Runs on the queue or going, by script. */
    private final Map<String, Active> active = new ConcurrentHashMap<>();
    private final Map<String, List<SseEmitter>> watchers = new ConcurrentHashMap<>();
    private final ObjectMapper mapper;
    private final AutomationStore store;
    private final AutomationSettings settings;
    private final ScriptService scripts;
    private final ScriptValidator validator;
    private final PracticeFiles files;
    private final Browsers browsers;
    private final ObjectBankStore bank;
    private final TestFiles testFiles;
    private final ExecutorService workers;

    private static final class Active {
        final AutomationRun run;
        volatile RunEngine engine;

        Active(AutomationRun run) {
            this.run = run;
        }
    }

    public RunService(ObjectMapper mapper, AutomationStore store, AutomationSettings settings, ScriptService scripts, ScriptValidator validator,
                      PracticeFiles files, Browsers browsers, ObjectBankStore bank, TestFiles testFiles) {
        this.mapper = mapper;
        this.store = store;
        this.settings = settings;
        this.scripts = scripts;
        this.validator = validator;
        this.files = files;
        this.browsers = browsers;
        this.bank = bank;
        this.testFiles = testFiles;
        this.workers = Executors.newFixedThreadPool(settings.maxParallelRuns(), r -> {
            Thread t = new Thread(r, "stepcraft-runner");
            t.setDaemon(true);
            return t;
        });
        load();
        scripts.onDelete(this::scriptDeleted);
    }

    // ------------------------------------------------------------------ starting and stopping

    /** Puts a run on the queue and returns at once. */
    public synchronized AutomationRun start(String ownerId, String by, String scriptId) {
        return start(ownerId, by, scriptId, null);
    }

    /** The same, with the Run dropdown's choices. */
    public synchronized AutomationRun start(String ownerId, String by, String scriptId, RunOptions options) {
        RunOptions o = options == null ? new RunOptions(null, null, null) : options;
        Scoped sc = scoped(scripts.snapshot(scriptId, ownerId), o);
        AutomationScript s = sc.script();
        if (active.containsKey(scriptId)) throw new ValidationException("This script is already running");
        if (o.screenshotMode() != null && !AutomationScript.SHOTS_AFTER.equals(o.screenshotMode())
                && !AutomationScript.SHOTS_BEFORE_AND_AFTER.equals(o.screenshotMode())) {
            throw new ValidationException("Choose when to take screenshots.");
        }
        List<Integer> rows = chosenRows(s, o.rows());
        List<ValidationException.Problem> problems = renumber(checks(s), sc);
        if (!problems.isEmpty()) throw new ValidationException(problems);
        AutomationRun run = newRun(s, ownerId, by);
        applyScope(run, o, sc);
        run.screenshotMode = o.screenshotMode();
        run.rerunOf = o.rerunOf();
        if (rows.isEmpty()) {
            run.results = RunEngine.plan(s);
        } else {
            run.results = new ArrayList<>();
            for (int row : rows) {
                AutomationRun.Permutation p = new AutomationRun.Permutation();
                p.row = row;
                p.request = s.data.request.row(row);
                p.expected = s.data.expected.row(row);
                run.permutations.add(p);
                run.results.addAll(RunEngine.plan(s, row));
            }
        }
        renumber(run, sc);
        Active a = new Active(run);
        active.put(scriptId, a);
        runs.put(run.id, run);
        write(run);
        workers.submit(() -> work(a, s));
        return run;
    }

    /**
     * Everything checked before a run (and by Dry run). Object Bank items are looked up first, so the script that
     * runs, and is checked, has the items' locators in it.
     */
    private List<ValidationException.Problem> checks(AutomationScript s) {
        List<ValidationException.Problem> out = new ArrayList<>(bank.resolve(s));
        out.addAll(validator.whole(s));
        for (int i = 0; i < s.steps.size(); i++) {
            Step st = s.steps.get(i);
            for (int j = 0; j < st.actions.size(); j++) {
                AutomationScript.Action a = st.actions.get(j);
                Object f = a.fields == null ? null : a.fields.get("file");
                if (!st.enabled || !a.enabled || !"upload_file".equals(a.type) || f == null || !f.toString().startsWith(TestFiles.PREFIX)) continue;
                String name = f.toString().substring(TestFiles.PREFIX.length());
                if (!name.isEmpty() && !testFiles.exists(s.id, name)) {
                    out.add(new ValidationException.Problem(st.id, i + 1, st.name, a.id, j + 1, "Upload File", "file", "File",
                            "The test file " + name + " isn't in Test Files any more. Upload it again or choose another file."));
                }
            }
        }
        return out;
    }

    /** The data rows a run goes through, in order; empty when the script has no data rows (it runs once). */
    private static List<Integer> chosenRows(AutomationScript s, List<Integer> wanted) {
        int total = s.data == null ? 0 : s.data.permutations();
        List<Integer> out = new ArrayList<>();
        if (total == 0) {
            if (wanted != null && !wanted.isEmpty()) throw new ValidationException("This script has no data rows any more. Run it without choosing rows.");
            return out;
        }
        if (wanted == null) {
            for (int i = 1; i <= total; i++) out.add(i);
            return out;
        }
        if (wanted.isEmpty()) throw new ValidationException("Choose at least one row to run.");
        for (Integer n : new java.util.TreeSet<>(wanted)) {
            if (n == null || n < 1 || n > total) {
                throw new ValidationException("Row " + n + " isn't in the data tables any more (there " + (total == 1 ? "is 1 row" : "are " + total + " rows") + ").");
            }
            out.add(n);
        }
        return out;
    }

    /** Runs only the permutations that failed in a finished run, with the data as it is now. */
    public synchronized AutomationRun rerunFailed(String ownerId, String by, String runId) {
        AutomationRun old = owned(runId, ownerId);
        if (!old.status.finished()) throw new ValidationException("Wait for this run to finish first.");
        if (old.permutations.isEmpty()) throw new ValidationException("Re-run failed is for scripts with data rows. Use Run again instead.");
        List<Integer> rows = old.permutations.stream().filter(p -> p.status == Status.FAILED).map(p -> p.row).toList();
        if (rows.isEmpty()) throw new ValidationException("No permutation failed in this run.");
        return start(ownerId, by, old.scriptId, new RunOptions(rows, old.screenshotMode, old.number, old.stepId, old.fromActionId));
    }

    private AutomationRun newRun(AutomationScript s, String ownerId, String by) {
        AutomationRun run = new AutomationRun();
        run.id = "r" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        run.scriptId = s.id;
        run.projectId = s.projectId;
        run.ownerId = ownerId;
        run.scriptName = s.name;
        run.number = scripts.nextRunNumber(ownerId, s.id);
        run.startedBy = by;
        run.queuedAt = Instant.now();
        return run;
    }

    /** Checks the whole script without opening a browser, and saves the result as a run. */
    public synchronized AutomationRun dryRun(String ownerId, String by, String scriptId) {
        return dryRun(ownerId, by, scriptId, null);
    }

    /** The same for Run this step / Run from here (options' rows and screenshots don't matter to a dry run). */
    public synchronized AutomationRun dryRun(String ownerId, String by, String scriptId, RunOptions options) {
        Scoped sc = scoped(scripts.snapshot(scriptId, ownerId), options);
        AutomationScript s = sc.script();
        AutomationRun run = newRun(s, ownerId, by);
        if (options != null) applyScope(run, options, sc);
        run.dryRun = true;
        run.startedAt = run.queuedAt;
        run.problems = new ArrayList<>(renumber(checks(s), sc));
        for (int i = 0; i < s.steps.size(); i++) {
            Step st = s.steps.get(i);
            if (!st.enabled || st.browser == null) continue;
            String missing = browsers.missing(st.browser.type);
            if (missing != null) {
                run.problems.add(new ValidationException.Problem(st.id, i + 1, st.name, null, 0, null, "browser.type", "Browser type", missing));
            }
        }
        run.status = run.problems.isEmpty() ? Status.PASSED : Status.FAILED;
        run.endedAt = Instant.now();
        runs.put(run.id, run);
        write(run);
        prune(s.id);
        return run;
    }

    private void work(Active a, AutomationScript s) {
        AutomationRun run = a.run;
        try {
            if (run.status.finished()) return; // stopped while it was waiting
            RunEngine engine = new RunEngine(run, s, store, files, settings, new RunEngine.Events() {
                @Override
                public void run(AutomationRun r) {
                    write(r);
                    publish(r.id, "run", head(r));
                }

                @Override
                public void action(AutomationRun r, int index) {
                    write(r);
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("index", index);
                    m.put("result", r.results.get(index));
                    m.put("totals", r.totals());
                    publish(r.id, "action", m);
                }
            });
            a.engine = engine;
            engine.execute();
        } catch (Throwable e) {
            log.error("Run {} crashed", run.id, e);
            run.status = Status.FAILED;
            run.error = CRASHED;
            run.endedAt = Instant.now();
            write(run);
        } finally {
            active.remove(run.scriptId, a);
            finishWatchers(run);
            prune(run.scriptId);
        }
    }

    /** Stops a run: remaining actions show as Cancelled. */
    public AutomationRun stop(String ownerId, String runId) {
        AutomationRun run = owned(runId, ownerId);
        synchronized (this) {
            Active a = active.get(run.scriptId);
            if (a == null || a.run != run) return run;
            RunEngine engine = a.engine;
            if (engine != null) {
                engine.stop();
                return run;
            }
            // Still waiting for its turn
            for (ActionResult r : run.results) {
                if (r.status == ActionStatus.WAITING) { r.status = ActionStatus.CANCELLED; r.detail = "Cancelled"; }
            }
            run.status = Status.CANCELLED;
            run.endedAt = Instant.now();
            write(run);
            publish(run.id, "run", head(run));
            return run;
        }
    }

    /** A script that's being deleted: its run is stopped first, then its results go too. */
    private void scriptDeleted(AutomationScript s) {
        Active a = active.get(s.id);
        if (a != null) {
            stop(s.ownerId, a.run.id);
            long until = System.currentTimeMillis() + 30_000;
            while (active.containsKey(s.id) && System.currentTimeMillis() < until) {
                try {
                    Thread.sleep(100);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        for (AutomationRun r : forScript(s.id)) remove(r);
    }

    private void remove(AutomationRun r) {
        runs.remove(r.id);
        store.delete(key(r.id));
        store.deleteFolder(FOLDER + "/" + r.id);
    }

    /** Keeps the newest runs of a script; older runs and their screenshots go. */
    private void prune(String scriptId) {
        List<AutomationRun> all = forScript(scriptId);
        for (int i = settings.keepRuns(); i < all.size(); i++) {
            if (all.get(i).status.finished()) remove(all.get(i));
        }
    }

    // ------------------------------------------------------------------ reading

    private List<AutomationRun> forScript(String scriptId) {
        return runs.values().stream().filter(r -> Objects.equals(r.scriptId, scriptId))
                .sorted(Comparator.comparing((AutomationRun r) -> r.queuedAt).reversed()).toList();
    }

    public AutomationRun owned(String id, String ownerId) {
        AutomationRun r = id == null ? null : runs.get(id);
        if (r == null || !Objects.equals(r.ownerId, ownerId)) throw new NoSuchElementException("Run not found");
        return r;
    }

    public boolean isRunning(String scriptId) {
        return active.containsKey(scriptId);
    }

    public List<Summary> summaries(String ownerId, String scriptId) {
        scripts.owned(scriptId, ownerId);
        return forScript(scriptId).stream().map(Summary::of).toList();
    }

    /** The newest real run of a script (dry runs don't count), for the coloured dot. */
    public Optional<Summary> lastRun(String scriptId) {
        return forScript(scriptId).stream().filter(r -> !r.dryRun).findFirst().map(Summary::of);
    }

    public List<Summary> recent(String ownerId, int most) {
        return runs.values().stream().filter(r -> Objects.equals(r.ownerId, ownerId))
                .sorted(Comparator.comparing((AutomationRun r) -> r.queuedAt).reversed()).limit(most).map(Summary::of).toList();
    }

    public long count(String ownerId, Status status) {
        return runs.values().stream().filter(r -> Objects.equals(r.ownerId, ownerId) && !r.dryRun && r.status == status).count();
    }

    /** The run as saved: always a complete picture, even while the worker is changing it. */
    public byte[] json(String id, String ownerId) {
        AutomationRun r = owned(id, ownerId);
        if (r.status.finished() && !isRunning(r.scriptId)) {
            try {
                return mapper.writeValueAsBytes(r); // nothing changes it any more, and this can't be out of date
            } catch (JsonProcessingException e) {
                log.warn("Could not read run {} from memory: {}", id, e.getMessage());
            }
        }
        return store.read(key(id)).orElseThrow(() -> new NoSuchElementException("Run not found"));
    }

    /** A file kept by Save Download, for the run's owner. */
    public Optional<byte[]> runFile(String id, String ownerId, String file) {
        owned(id, ownerId);
        if (file == null || !file.matches("file-\\d{3}-[^/\\\\]+") || file.contains("..")) return Optional.empty();
        return store.read(FOLDER + "/" + id + "/files/" + file);
    }

    public Optional<byte[]> screenshot(String id, String ownerId, String file) {
        owned(id, ownerId);
        if (file == null || !file.matches("shot-\\d+-(before|after)\\.png")) return Optional.empty();
        return store.read(FOLDER + "/" + id + "/" + file);
    }

    // ------------------------------------------------------------------ live updates

    /** Everything about a run except its action results. */
    private Map<String, Object> head(AutomationRun r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("status", r.status);
        m.put("startedAt", r.startedAt);
        m.put("endedAt", r.endedAt);
        m.put("browser", r.browser);
        m.put("headless", r.headless);
        m.put("error", r.error);
        m.put("notes", new ArrayList<>(r.notes));
        m.put("permutations", r.permutations);
        m.put("totals", r.totals());
        return m;
    }

    public SseEmitter watch(String id, String ownerId) {
        AutomationRun run = owned(id, ownerId);
        SseEmitter emitter = new SseEmitter(0L);
        if (run.status.finished()) {
            send(emitter, "run", head(run));
            emitter.complete();
            return emitter;
        }
        List<SseEmitter> list = watchers.computeIfAbsent(id, k -> new CopyOnWriteArrayList<>());
        list.add(emitter);
        Runnable gone = () -> list.remove(emitter);
        emitter.onCompletion(gone);
        emitter.onTimeout(gone);
        emitter.onError(e -> gone.run());
        send(emitter, "run", head(run));
        return emitter;
    }

    private void publish(String id, String event, Object data) {
        List<SseEmitter> list = watchers.get(id);
        if (list == null) return;
        for (SseEmitter e : list) if (!send(e, event, data)) list.remove(e);
    }

    private boolean send(SseEmitter e, String event, Object data) {
        try {
            e.send(SseEmitter.event().name(event).data(mapper.writeValueAsString(data), MediaType.TEXT_PLAIN));
            return true;
        } catch (IOException | IllegalStateException ex) {
            return false;
        }
    }

    private void finishWatchers(AutomationRun run) {
        List<SseEmitter> list = watchers.remove(run.id);
        if (list == null) return;
        for (SseEmitter e : list) {
            send(e, "run", head(run));
            e.complete();
        }
    }

    // ------------------------------------------------------------------ storage

    /** Saves a run. A save that fails is logged and the run carries on: it must never end a test. */
    private synchronized void write(AutomationRun r) {
        try {
            store.save(key(r.id), mapper.writeValueAsBytes(r));
        } catch (JsonProcessingException | RuntimeException e) {
            log.error("Could not save run {}: {}", r.id, e.getMessage());
        }
    }

    private static String key(String id) {
        return FOLDER + "/" + id + ".json";
    }

    /** Reads saved runs. Anything that was going when the app stopped ended there, so it's marked as failed. */
    private void load() {
        for (String k : store.list(FOLDER)) {
            if (!k.endsWith(".json")) continue;
            try {
                AutomationRun r = mapper.readValue(store.read(k).orElseThrow(), AutomationRun.class);
                if (!r.status.finished()) {
                    r.status = Status.FAILED;
                    r.error = CRASHED;
                    r.endedAt = Instant.now();
                    for (ActionResult a : r.results) {
                        if (a.status == ActionStatus.RUNNING) a.status = ActionStatus.FAILED;
                        if (a.status == ActionStatus.WAITING) { a.status = ActionStatus.SKIPPED; a.detail = "Skipped – the runner stopped"; }
                    }
                    write(r);
                }
                runs.put(r.id, r);
            } catch (IOException | RuntimeException e) {
                log.warn("Could not read {}: {}", k, e.getMessage());
            }
        }
    }

    /** Stops whatever is running when the app shuts down, so no browser is left open. */
    @PreDestroy
    void shutdown() {
        for (Active a : active.values()) {
            RunEngine e = a.engine;
            if (e != null) e.stop();
        }
        workers.shutdownNow();
    }
}
