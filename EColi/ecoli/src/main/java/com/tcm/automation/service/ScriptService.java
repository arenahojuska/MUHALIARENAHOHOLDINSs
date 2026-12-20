package com.tcm.automation.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tcm.automation.AutomationSettings;
import com.tcm.automation.WaitPolicy;
import com.tcm.automation.model.ActionCatalog;
import com.tcm.automation.model.ActionCatalog.ActionType;
import com.tcm.automation.model.ActionCatalog.Field;
import com.tcm.automation.model.AutomationScript;
import com.tcm.automation.model.AutomationScript.Action;
import com.tcm.automation.model.AutomationScript.Step;
import com.tcm.service.SuiteService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * Automation scripts, with their steps and actions. A script belongs to a project and to the user who owns that
 * project; every call says who is asking, and someone else's script looks as if it doesn't exist.
 */
@Service
public class ScriptService {

    private static final Logger log = LoggerFactory.getLogger(ScriptService.class);
    private static final String FOLDER = "scripts";

    private final Map<String, AutomationScript> scripts = new ConcurrentHashMap<>();
    /** StepCraft's own settings per project (only Default wait up to for now), saved as projects/&lt;id&gt;.json. */
    /** What bringing old scripts up to date changed, per script name: for the log and the tests. */
    private final Map<String, Migration> migrated = new ConcurrentHashMap<>();
    private final List<Consumer<AutomationScript>> beforeDelete = new CopyOnWriteArrayList<>();
    private final List<java.util.function.BiConsumer<AutomationScript, AutomationScript>> afterDuplicate = new CopyOnWriteArrayList<>();
    private final ObjectMapper mapper;
    private final AutomationStore store;
    private final AutomationSettings settings;
    private final SuiteService suites;
    private final ScriptValidator validator;
    private final ObjectBankStore bank;

    public ScriptService(ObjectMapper mapper, AutomationStore store, AutomationSettings settings, SuiteService suites, ScriptValidator validator,
                         ObjectBankStore bank) {
        this.mapper = mapper;
        this.store = store;
        this.settings = settings;
        this.suites = suites;
        this.validator = validator;
        this.bank = bank;
        load();
    }

    /** Runs after a script is duplicated (original, copy); Test Files uses it to copy the files. */
    public void onDuplicate(java.util.function.BiConsumer<AutomationScript, AutomationScript> listener) {
        afterDuplicate.add(listener);
    }

    /** Runs before a script is deleted; the run service uses it to stop the script's run and delete its results. */
    public void onDelete(Consumer<AutomationScript> listener) {
        beforeDelete.add(listener);
    }

    // ------------------------------------------------------------------ waits

    /** What updating one old script changed: actions whose wait got longer (to the 1-minute base), actions that keep a longer wait as Extra wait, and steps whose Stop the run switch went off. */
    public record Migration(int waitsChanged, int extraWaits, int stopSwitchesTurnedOff) {}

    /** The base wait every action gets (1 minute); an action's Extra wait is added to it. */
    public int baseWaitMs() {
        return settings.baseWaitMs();
    }

    /** What loading brought up to date, by script id. */
    public Map<String, Migration> migrated() {
        return Map.copyOf(migrated);
    }

    /**
     * Brings an old script up to date. Version 3: every action (not Fixed Wait) waits the 1-minute base + its Extra
     * wait, where extra = max(0, old Wait up to − base) – so 30,000 becomes 0 and 120,000 becomes 60,000. Files from
     * before version 2 also get: normal steps with Stop on failure on (the old default) turn it off, so a failed step
     * no longer stops the next one; setup steps keep theirs.
     */
    private Migration migrate(AutomationScript s) {
        int waits = 0, extras = 0, stops = 0, base = baseWaitMs();
        for (Step st : s.steps) {
            if (s.version < 2 && !st.setup && st.stopOnFailure) {
                st.stopOnFailure = false;
                stops++;
            }
            for (Action a : st.actions) {
                a.ownWait = false;
                if (!WaitPolicy.usesBase(a)) continue;
                int old = a.waitMs;
                a.extraWaitMs = Math.min(WaitPolicy.MAX_EXTRA_MS, Math.max(0, old - base));
                if (a.extraWaitMs > 0) extras++;
                a.waitMs = settings.waits().effective(a);
                if (a.waitMs != old) waits++;
            }
        }
        s.version = AutomationScript.CURRENT_VERSION;
        return new Migration(waits, extras, stops);
    }

    // ------------------------------------------------------------------ scripts

    public List<AutomationScript> inProject(String ownerId, String projectId) {
        return scripts.values().stream()
                .filter(s -> Objects.equals(s.ownerId, ownerId) && Objects.equals(s.projectId, projectId))
                .sorted(Comparator.comparing((AutomationScript s) -> s.createdAt).thenComparing(s -> s.id))
                .toList();
    }

    public List<AutomationScript> all(String ownerId) {
        return scripts.values().stream().filter(s -> Objects.equals(s.ownerId, ownerId))
                .sorted(Comparator.comparing((AutomationScript s) -> s.createdAt).thenComparing(s -> s.id)).toList();
    }

    public Optional<AutomationScript> get(String id, String ownerId) {
        AutomationScript s = id == null ? null : scripts.get(id);
        return s != null && Objects.equals(s.ownerId, ownerId) ? Optional.of(s) : Optional.empty();
    }

    public AutomationScript owned(String id, String ownerId) {
        return get(id, ownerId).orElseThrow(() -> new NoSuchElementException("Script not found"));
    }

    /** A private copy of a script, which later edits don't change. */
    public AutomationScript snapshot(String id, String ownerId) {
        synchronized (this) {
            AutomationScript s = copy(owned(id, ownerId));
            settings.waits().apply(s);
            return s;
        }
    }

    public synchronized AutomationScript create(String ownerId, String by, String projectId, String name, String description) {
        suites.project(projectId, ownerId).orElseThrow(() -> new NoSuchElementException("Project not found"));
        AutomationScript s = new AutomationScript();
        s.id = newId("sc");
        s.ownerId = ownerId;
        s.projectId = projectId;
        s.name = clean(name);
        s.description = cleanOrNull(description);
        s.version = AutomationScript.CURRENT_VERSION;
        s.settings.headless = settings.headless();
        s.createdAt = s.updatedAt = Instant.now();
        s.createdBy = s.updatedBy = by;
        check(validator.details(s));
        put(s);
        return s;
    }

    /** What the SETTINGS tab can change. */
    public record Details(String name, String description, String status, Integer defaultWaitMs, String screenshotMode, Boolean headless) {}

    public synchronized AutomationScript update(String ownerId, String by, String id, Details d) {
        AutomationScript s = owned(id, ownerId);
        AutomationScript next = copy(s);
        if (d.name() != null) next.name = clean(d.name());
        if (d.description() != null) next.description = cleanOrNull(d.description());
        if (d.status() != null) next.status = d.status();
        if (d.screenshotMode() != null) next.settings.screenshotMode = d.screenshotMode();
        if (d.headless() != null) next.settings.headless = d.headless();
        check(validator.details(next));
        return commit(next, by);
    }

    /** Saves the Data Sources tables (Request Data and Expected Data) as a whole. */
    public synchronized AutomationScript updateData(String ownerId, String by, String id, AutomationScript.DataTables data) {
        AutomationScript next = copy(owned(id, ownerId));
        AutomationScript.DataTables d = data == null ? new AutomationScript.DataTables() : data;
        if (d.request == null) d.request = new AutomationScript.DataTable();
        if (d.expected == null) d.expected = new AutomationScript.DataTable();
        for (AutomationScript.DataTable t : List.of(d.request, d.expected)) {
            if (t.columns == null) t.columns = new ArrayList<>();
            if (t.rows == null) t.rows = new ArrayList<>();
            t.columns.replaceAll(c -> c == null ? "" : c.trim());
            for (List<String> r : t.rows) if (r != null) r.replaceAll(v -> v == null ? "" : v);
        }
        check(validator.data(d));
        next.data = d;
        return commit(next, by);
    }

    public synchronized AutomationScript duplicate(String ownerId, String by, String id) {
        AutomationScript s = copy(owned(id, ownerId));
        s.id = newId("sc");
        s.name = trimTo(s.name + " (copy)");
        s.runCount = 0;
        s.createdAt = s.updatedAt = Instant.now();
        s.createdBy = s.updatedBy = by;
        for (Step st : s.steps) {
            st.id = newId("st");
            for (Action a : st.actions) a.id = newId("ac");
        }
        put(s);
        AutomationScript original = owned(id, ownerId);
        for (var l : afterDuplicate) l.accept(original, s);
        return s;
    }

    public void delete(String ownerId, String id) {
        AutomationScript s = owned(id, ownerId);
        for (Consumer<AutomationScript> l : beforeDelete) l.accept(s); // outside the lock: stopping a run can take a moment
        synchronized (this) {
            scripts.remove(id);
            store.delete(key(id));
        }
    }

    /** A project that's being deleted takes its scripts, their runs and its Object Bank with it. */
    public void deleteProject(String ownerId, String projectId) {
        for (AutomationScript s : inProject(ownerId, projectId)) delete(ownerId, s.id);
        if (suites.project(projectId, ownerId).isPresent()) bank.deleteProject(projectId);
    }

    /** Takes the next run number. */
    public synchronized int nextRunNumber(String ownerId, String id) {
        AutomationScript s = owned(id, ownerId);
        s.runCount++;
        write(s);
        return s.runCount;
    }

    // ------------------------------------------------------------------ steps

    public synchronized AutomationScript addStep(String ownerId, String by, String id, Step step) {
        AutomationScript s = copy(owned(id, ownerId));
        Step st = step == null ? new Step() : step;
        if (st.name == null || st.name.isBlank()) st.name = "Step " + (s.steps.size() + 1);
        if (step == null || step.id == null) {
            st.browser.headless = s.settings.headless;
        }
        if (step == null) st.stopOnFailure = st.setup;
        st.id = newId("st");
        prepare(s, st);
        s.steps.add(st);
        check(stepProblems(s, st, s.steps.size()));
        return commit(s, by);
    }

    public synchronized AutomationScript updateStep(String ownerId, String by, String id, String stepId, Step body) {
        AutomationScript s = copy(owned(id, ownerId));
        int at = stepIndex(s, stepId);
        body.id = stepId;
        prepare(s, body);
        s.steps.set(at, body);
        check(stepProblems(s, body, at + 1));
        return commit(s, by);
    }

    public synchronized AutomationScript deleteStep(String ownerId, String by, String id, String stepId) {
        AutomationScript s = copy(owned(id, ownerId));
        s.steps.remove(stepIndex(s, stepId));
        return commit(s, by);
    }

    public synchronized AutomationScript duplicateStep(String ownerId, String by, String id, String stepId) {
        AutomationScript s = copy(owned(id, ownerId));
        int at = stepIndex(s, stepId);
        Step st = mapper.convertValue(s.steps.get(at), Step.class);
        st.id = newId("st");
        st.name = trimTo(st.name + " (copy)");
        for (Action a : st.actions) {
            a.id = newId("ac");
            freshVariable(s, st, a);
        }
        s.steps.add(at + 1, st);
        return commit(s, by);
    }

    public synchronized AutomationScript reorderSteps(String ownerId, String by, String id, List<String> stepIds) {
        AutomationScript s = copy(owned(id, ownerId));
        Map<String, Step> byId = new LinkedHashMap<>();
        for (Step st : s.steps) byId.put(st.id, st);
        if (stepIds == null || !new HashSet<>(stepIds).equals(byId.keySet()) || stepIds.size() != byId.size()) {
            throw new ValidationException("The list of steps has changed. Reload the page and try again.");
        }
        s.steps = new ArrayList<>(stepIds.stream().map(byId::get).toList());
        return commit(s, by);
    }

    // ------------------------------------------------------------------ actions

    public synchronized AutomationScript addAction(String ownerId, String by, String id, String stepId, Action action) {
        AutomationScript s = copy(owned(id, ownerId));
        int at = stepIndex(s, stepId);
        Step st = s.steps.get(at);
        action.id = null;
        st.actions.add(action);
        prepare(s, st);
        check(stepProblems(s, st, at + 1));
        return commit(s, by);
    }

    public synchronized AutomationScript updateAction(String ownerId, String by, String id, String stepId, String actionId, Action action) {
        AutomationScript s = copy(owned(id, ownerId));
        int at = stepIndex(s, stepId);
        Step st = s.steps.get(at);
        action.id = actionId;
        st.actions.set(actionIndex(st, actionId), action);
        prepare(s, st);
        check(stepProblems(s, st, at + 1));
        return commit(s, by);
    }

    public synchronized AutomationScript deleteAction(String ownerId, String by, String id, String stepId, String actionId) {
        AutomationScript s = copy(owned(id, ownerId));
        Step st = s.steps.get(stepIndex(s, stepId));
        st.actions.remove(actionIndex(st, actionId));
        return commit(s, by);
    }

    public synchronized AutomationScript duplicateAction(String ownerId, String by, String id, String stepId, String actionId) {
        AutomationScript s = copy(owned(id, ownerId));
        Step st = s.steps.get(stepIndex(s, stepId));
        int at = actionIndex(st, actionId);
        Action a = mapper.convertValue(st.actions.get(at), Action.class);
        a.id = newId("ac");
        freshVariable(s, st, a);
        st.actions.add(at + 1, a);
        return commit(s, by);
    }

    public synchronized AutomationScript reorderActions(String ownerId, String by, String id, String stepId, List<String> actionIds) {
        AutomationScript s = copy(owned(id, ownerId));
        Step st = s.steps.get(stepIndex(s, stepId));
        Map<String, Action> byId = new LinkedHashMap<>();
        for (Action a : st.actions) byId.put(a.id, a);
        if (actionIds == null || !new HashSet<>(actionIds).equals(byId.keySet()) || actionIds.size() != byId.size()) {
            throw new ValidationException("The list of actions has changed. Reload the page and try again.");
        }
        st.actions = new ArrayList<>(actionIds.stream().map(byId::get).toList());
        return commit(s, by);
    }

    // ------------------------------------------------------------------ import from a report (Part 2E)

    /**
     * Saves imported steps in one go: into a new script (scriptId null) or at the end of an existing one, with its
     * Request Data. Nothing is saved when any step has a problem. With dryRun, only checks.
     */
    public synchronized AutomationScript importSteps(String ownerId, String by, String projectId, String scriptId, String name, List<Step> steps,
                                                     AutomationScript.DataTables data, String importedFrom, Instant importedAt, boolean dryRun) {
        AutomationScript s;
        if (scriptId == null) {
            suites.project(projectId, ownerId).orElseThrow(() -> new NoSuchElementException("Project not found"));
            s = new AutomationScript();
            s.id = newId("sc");
            s.ownerId = ownerId;
            s.projectId = projectId;
            s.name = trimTo(clean(name));
            s.version = AutomationScript.CURRENT_VERSION;
                s.settings.headless = settings.headless();
            s.createdAt = Instant.now();
            s.createdBy = by;
            check(validator.details(s));
        } else {
            s = copy(owned(scriptId, ownerId));
        }
        if (data != null) {
            check(validator.data(data));
            s.data = data;
        }
        int first = s.steps.size();
        for (Step st : mapper.convertValue(steps, new com.fasterxml.jackson.core.type.TypeReference<List<Step>>() {})) {
            st.id = newId("st");
            if (st.name == null || st.name.isBlank()) st.name = "Step " + (s.steps.size() + 1);
            st.name = trimTo(clean(st.name));
            prepare(s, st);
            s.steps.add(st);
        }
        List<ValidationException.Problem> problems = new ArrayList<>();
        for (int i = first; i < s.steps.size(); i++) problems.addAll(stepProblems(s, s.steps.get(i), i + 1));
        check(problems);
        if (dryRun) return s;
        s.importedFrom = importedFrom;
        s.importedAt = importedAt;
        return commit(s, by);
    }

    // ------------------------------------------------------------------ helpers

    /** Gives a step's actions ids, and drops fields their type doesn't have. */
    private void prepare(AutomationScript s, Step st) {
        st.name = st.name == null ? null : clean(st.name);
        st.description = cleanOrNull(st.description);
        st.type = "Web UI";
        if (st.actions == null) st.actions = new ArrayList<>();
        Set<String> used = new HashSet<>();
        for (Action a : st.actions) {
            if (a.id == null || a.id.isBlank() || !used.add(a.id)) {
                a.id = newId("ac");
                used.add(a.id);
            }
            a.description = cleanOrNull(a.description);
            // Every action but Fixed Wait waits the base + its Extra wait; what the client sent as waitMs is ignored
            a.ownWait = false;
            if (WaitPolicy.usesBase(a)) a.waitMs = settings.waits().effective(a);
            if (a.locator != null) a.locator.bankName = null; // only filled in at run time
            ActionType type = ActionCatalog.type(a.type);
            if (type == null) continue;
            Map<String, Object> kept = new LinkedHashMap<>();
            for (Field f : type.fields()) {
                Object v = a.fields == null ? null : a.fields.get(f.key());
                if (v == null && f.defaultValue() != null) v = f.defaultValue();
                if (v != null) kept.put(f.key(), v);
            }
            a.fields = kept;
            if ("none".equals(type.locator())) a.locator = null;
            if ("optional".equals(type.locator()) && a.locator != null && (a.locator.value == null || a.locator.value.isBlank())) a.locator = null;
        }
    }

    /** The step's own rules, plus: every "From Object Bank" points to an item this project has. */
    private List<ValidationException.Problem> stepProblems(AutomationScript s, Step st, int number) {
        List<ValidationException.Problem> out = new ArrayList<>(validator.step(st, number, variablesOutside(s, st)));
        out.addAll(bank.missing(s.projectId, st, number));
        return out;
    }

    private static Set<String> variablesOutside(AutomationScript s, Step except) {
        Set<String> out = new HashSet<>();
        for (Step st : s.steps) {
            if (Objects.equals(st.id, except.id)) continue;
            for (Action a : st.actions) {
                Object v = a.fields == null ? null : a.fields.get("saveAs");
                if (v != null && !v.toString().isBlank()) out.add(v.toString().trim());
            }
        }
        return out;
    }

    /** A copy of an action can't keep the same Save as variable name, because names are unique within a script. */
    private static void freshVariable(AutomationScript s, Step copy, Action a) {
        Object v = a.fields == null ? null : a.fields.get("saveAs");
        if (v == null || v.toString().isBlank()) return;
        Set<String> used = new HashSet<>();
        for (Step st : s.steps) for (Action x : st.actions) if (x != a && x.fields.get("saveAs") != null) used.add(x.fields.get("saveAs").toString());
        for (Action x : copy.actions) if (x != a && x.fields.get("saveAs") != null) used.add(x.fields.get("saveAs").toString());
        String base = v.toString();
        String name = base + "_copy";
        for (int n = 2; used.contains(name); n++) name = base + "_copy" + n;
        a.fields.put("saveAs", name);
    }

    private static int stepIndex(AutomationScript s, String stepId) {
        for (int i = 0; i < s.steps.size(); i++) if (s.steps.get(i).id.equals(stepId)) return i;
        throw new NoSuchElementException("Step not found");
    }

    private static int actionIndex(Step st, String actionId) {
        for (int i = 0; i < st.actions.size(); i++) if (st.actions.get(i).id.equals(actionId)) return i;
        throw new NoSuchElementException("Action not found");
    }

    private static void check(List<ValidationException.Problem> problems) {
        if (!problems.isEmpty()) throw new ValidationException(problems);
    }

    private AutomationScript commit(AutomationScript s, String by) {
        s.updatedAt = Instant.now();
        s.updatedBy = by;
        put(s);
        return s;
    }

    private void put(AutomationScript s) {
        int n = 1;
        for (Step st : s.steps) {
            st.order = n++;
            int m = 1;
            for (Action a : st.actions) a.order = m++;
        }
        write(s);
        scripts.put(s.id, s);
    }

    private void write(AutomationScript s) {
        try {
            store.save(key(s.id), mapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(s));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not save the script", e);
        }
    }

    private AutomationScript copy(AutomationScript s) {
        return mapper.convertValue(s, AutomationScript.class);
    }

    private void load() {
        for (String k : store.list(FOLDER)) {
            if (!k.endsWith(".json")) continue;
            try {
                AutomationScript s = mapper.readValue(store.read(k).orElseThrow(), AutomationScript.class);
                if (s.version < AutomationScript.CURRENT_VERSION) {
                    Migration m = migrate(s);
                    migrated.put(s.id, m);
                    write(s);
                    log.info("Brought script '{}' ({}) up to date: {} action(s) now wait at least the {} default, {} keep a longer wait as Extra wait, {} step(s) no longer stop the run on failure",
                            s.name, s.id, m.waitsChanged(), WaitPolicy.time(baseWaitMs()), m.extraWaits(), m.stopSwitchesTurnedOff());
                }
                settings.waits().apply(s); // the base wait may have changed in application.properties
                scripts.put(s.id, s);
            } catch (IOException | RuntimeException e) {
                log.warn("Could not read {}: {}", k, e.getMessage());
            }
        }
    }

    private static String key(String id) {
        return FOLDER + "/" + id + ".json";
    }

    private static String newId(String prefix) {
        return prefix + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }

    private static String clean(String s) {
        return s == null ? "" : s.trim().replaceAll("\\s+", " ");
    }

    private static String cleanOrNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static String trimTo(String s) {
        return s.length() <= 120 ? s : s.substring(0, 120).trim();
    }
}
