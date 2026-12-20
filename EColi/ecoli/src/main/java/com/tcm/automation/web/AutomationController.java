package com.tcm.automation.web;

import com.tcm.automation.model.ActionCatalog;
import com.tcm.automation.model.AutomationRun;
import com.tcm.automation.model.AutomationScript;
import com.tcm.automation.model.AutomationScript.Action;
import com.tcm.automation.model.AutomationScript.Step;
import com.tcm.automation.runner.Browsers;
import com.tcm.automation.runner.LocatorTester;
import com.tcm.automation.service.PracticeFiles;
import com.tcm.automation.service.RunService;
import com.tcm.automation.service.SampleScripts;
import com.tcm.automation.service.ScriptService;
import com.tcm.automation.service.ValidationException;
import com.tcm.model.User;
import com.tcm.service.SuiteService;
import com.tcm.web.AuthInterceptor;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;

/** The Automation (StepCraft) area: scripts, steps and actions. Every address needs a signed-in user. */
@RestController
@RequestMapping("/api/automation")
public class AutomationController {

    private final Browsers browsers;
    private final ScriptService scripts;
    private final PracticeFiles practiceFiles;
    private final SuiteService suites;
    private final RunService runs;
    private final LocatorTester locatorTester;
    private final SampleScripts samples;
    private final com.tcm.automation.service.ObjectBankStore bank;

    public AutomationController(Browsers browsers, ScriptService scripts, PracticeFiles practiceFiles, SuiteService suites, RunService runs,
                                LocatorTester locatorTester, SampleScripts samples, com.tcm.automation.service.ObjectBankStore bank) {
        this.bank = bank;
        this.runs = runs;
        this.locatorTester = locatorTester;
        this.samples = samples;
        this.browsers = browsers;
        this.scripts = scripts;
        this.practiceFiles = practiceFiles;
        this.suites = suites;
    }

    public record NewScript(String name, String description) {}

    public record Order(List<String> ids) {}

    /** Says the area is up, and whether the test browser is installed. */
    @GetMapping("/health")
    public Map<String, Object> health() {
        Browsers.Status b = browsers.chromium();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("status", "OK");
        out.put("browserInstalled", b.installed());
        out.put("browserPath", b.path());
        out.put("message", b.message());
        return out;
    }

    /** Everything the action cards are built from. */
    @GetMapping("/catalog")
    public Map<String, Object> catalog() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("categories", ActionCatalog.CATEGORIES);
        out.put("types", ActionCatalog.TYPES);
        out.put("locatorTypes", ActionCatalog.LOCATOR_TYPES);
        out.put("roles", ActionCatalog.ROLES);
        out.put("practiceFiles", practiceFiles.names());
        out.put("samples", Map.of("project", SampleScripts.PROJECT, "scripts", SampleScripts.NAMES));
        return out;
    }

    /** A script in a list. */
    public record ScriptSummary(String id, String projectId, String name, String description, String status, int steps, int actions, Object lastRun) {
        static ScriptSummary of(AutomationScript s, Object lastRun) {
            return new ScriptSummary(s.id, s.projectId, s.name, s.description, s.status, s.steps.size(),
                    s.steps.stream().mapToInt(st -> st.actions.size()).sum(), lastRun);
        }
    }

    public record ProjectScripts(String id, String name, List<ScriptSummary> scripts) {}

    /** Everything the Automation home page and the left tree need. */
    @GetMapping("/overview")
    public Map<String, Object> overview(@RequestAttribute(AuthInterceptor.USER) User user) {
        List<ProjectScripts> projects = suites.projects(user.getId()).stream()
                .map(p -> new ProjectScripts(p.getId(), p.getName(), scripts.inProject(user.getId(), p.getId()).stream()
                        .map(s -> ScriptSummary.of(s, runs.lastRun(s.id).orElse(null))).toList()))
                .toList();
        Map<String, String> projectNames = new LinkedHashMap<>();
        projects.forEach(p -> projectNames.put(p.id(), p.name()));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("projects", projects);
        out.put("baseWaitMs", scripts.baseWaitMs());
        out.put("recentRuns", runs.recent(user.getId(), 10));
        out.put("projectNames", projectNames);
        out.put("passed", runs.count(user.getId(), AutomationRun.Status.PASSED));
        out.put("failed", runs.count(user.getId(), AutomationRun.Status.FAILED));
        return out;
    }

    // ------------------------------------------------------------------ scripts

    @GetMapping("/projects/{projectId}/scripts")
    public List<AutomationScript> list(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String projectId) {
        return scripts.inProject(user.getId(), projectId);
    }

    @PostMapping("/projects/{projectId}/scripts")
    public AutomationScript create(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String projectId, @RequestBody NewScript body) {
        return scripts.create(user.getId(), user.getName(), projectId, body.name(), body.description());
    }

    @GetMapping("/scripts/{id}")
    public AutomationScript get(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id) {
        return scripts.owned(id, user.getId());
    }

    @PutMapping("/scripts/{id}")
    public AutomationScript update(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id, @RequestBody ScriptService.Details body) {
        return scripts.update(user.getId(), user.getName(), id, body);
    }

    @DeleteMapping("/scripts/{id}")
    public ResponseEntity<Void> delete(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id) {
        scripts.delete(user.getId(), id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/scripts/{id}/duplicate")
    public AutomationScript duplicate(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id) {
        return scripts.duplicate(user.getId(), user.getName(), id);
    }

    // ------------------------------------------------------------------ steps

    @PostMapping("/scripts/{id}/steps")
    public AutomationScript addStep(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id, @RequestBody(required = false) Step body) {
        return scripts.addStep(user.getId(), user.getName(), id, body);
    }

    @PutMapping("/scripts/{id}/steps/{stepId}")
    public AutomationScript updateStep(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id, @PathVariable String stepId, @RequestBody Step body) {
        return scripts.updateStep(user.getId(), user.getName(), id, stepId, body);
    }

    @DeleteMapping("/scripts/{id}/steps/{stepId}")
    public AutomationScript deleteStep(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id, @PathVariable String stepId) {
        return scripts.deleteStep(user.getId(), user.getName(), id, stepId);
    }

    @PostMapping("/scripts/{id}/steps/{stepId}/duplicate")
    public AutomationScript duplicateStep(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id, @PathVariable String stepId) {
        return scripts.duplicateStep(user.getId(), user.getName(), id, stepId);
    }

    @PostMapping("/scripts/{id}/steps/order")
    public AutomationScript reorderSteps(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id, @RequestBody Order body) {
        return scripts.reorderSteps(user.getId(), user.getName(), id, body.ids());
    }

    // ------------------------------------------------------------------ actions

    @PostMapping("/scripts/{id}/steps/{stepId}/actions")
    public AutomationScript addAction(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id, @PathVariable String stepId, @RequestBody Action body) {
        return scripts.addAction(user.getId(), user.getName(), id, stepId, body);
    }

    @PutMapping("/scripts/{id}/steps/{stepId}/actions/{actionId}")
    public AutomationScript updateAction(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id, @PathVariable String stepId,
                                         @PathVariable String actionId, @RequestBody Action body) {
        return scripts.updateAction(user.getId(), user.getName(), id, stepId, actionId, body);
    }

    @DeleteMapping("/scripts/{id}/steps/{stepId}/actions/{actionId}")
    public AutomationScript deleteAction(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id, @PathVariable String stepId, @PathVariable String actionId) {
        return scripts.deleteAction(user.getId(), user.getName(), id, stepId, actionId);
    }

    @PostMapping("/scripts/{id}/steps/{stepId}/actions/{actionId}/duplicate")
    public AutomationScript duplicateAction(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id, @PathVariable String stepId, @PathVariable String actionId) {
        return scripts.duplicateAction(user.getId(), user.getName(), id, stepId, actionId);
    }

    @PostMapping("/scripts/{id}/steps/{stepId}/actions/order")
    public AutomationScript reorderActions(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id, @PathVariable String stepId, @RequestBody Order body) {
        return scripts.reorderActions(user.getId(), user.getName(), id, stepId, body.ids());
    }

    /** field: a locator field of the action (like "target"); empty for the action's own locator. */
    public record LocatorTest(Step step, int actionIndex, String field) {}

    /** Test locator: step is what's in the editor, saved or not. */
    @PostMapping("/scripts/{id}/test-locator")
    public LocatorTester.Result testLocator(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id, @RequestBody LocatorTest body) {
        AutomationScript snap = scripts.snapshot(id, user.getId());
        bank.resolve(snap);
        if (body.step() != null) bank.resolve(snap.projectId, body.step());
        return locatorTester.test(snap, body.step(), body.actionIndex(), body.field() == null || body.field().isBlank() ? null : body.field());
    }

    /** Adds the StepCraft Demo project and its sample scripts. */
    @PostMapping("/samples")
    public Map<String, String> addSamples(@RequestAttribute(AuthInterceptor.USER) User user) {
        return Map.of("projectId", samples.add(user.getId(), user.getName()));
    }

    // ------------------------------------------------------------------ runs

    /** rows: the data rows to run (from 1), null for all. screenshotMode: for this run only. */
    public record RunRequest(Boolean dryRun, List<Integer> rows, String screenshotMode, String stepId, String fromActionId) {}

    /** Starts a run (it goes on the queue), or does a dry run. */
    @PostMapping("/scripts/{id}/runs")
    public Map<String, Object> run(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id, @RequestBody(required = false) RunRequest body) {
        RunService.RunOptions o = body == null ? null : new RunService.RunOptions(body.rows(), body.screenshotMode(), null, body.stepId(), body.fromActionId());
        AutomationRun r = body != null && Boolean.TRUE.equals(body.dryRun()) ? runs.dryRun(user.getId(), user.getName(), id, o)
                : runs.start(user.getId(), user.getName(), id, o);
        return Map.of("id", r.id);
    }

    /** Runs again only the permutations that failed in this run. */
    @PostMapping("/runs/{id}/rerun-failed")
    public Map<String, Object> rerunFailed(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id) {
        return Map.of("id", runs.rerunFailed(user.getId(), user.getName(), id).id);
    }

    /** Saves the Data Sources tables. */
    @PutMapping("/scripts/{id}/data")
    public AutomationScript updateData(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id, @RequestBody AutomationScript.DataTables body) {
        return scripts.updateData(user.getId(), user.getName(), id, body);
    }

    @GetMapping("/scripts/{id}/runs")
    public Map<String, Object> runsOf(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id) {
        List<RunService.Summary> list = runs.summaries(user.getId(), id);
        return Map.of("runs", list, "running", runs.isRunning(id));
    }

    @GetMapping(value = "/runs/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    public byte[] getRun(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id) {
        return runs.json(id, user.getId());
    }

    @PostMapping("/runs/{id}/stop")
    public ResponseEntity<Void> stop(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id) {
        runs.stop(user.getId(), id);
        return ResponseEntity.noContent().build();
    }

    /** Live updates for the Run view. */
    @GetMapping(value = "/runs/{id}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter events(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id) {
        return runs.watch(id, user.getId());
    }

    /** A screenshot, for its owner only. It never changes, so the browser may keep it. */
    @GetMapping("/runs/{id}/screenshots/{file}")
    public ResponseEntity<byte[]> screenshot(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id, @PathVariable String file) {
        byte[] png = runs.screenshot(id, user.getId(), file).orElseThrow(() -> new NoSuchElementException("Screenshot not found"));
        return ResponseEntity.ok().contentType(MediaType.IMAGE_PNG).cacheControl(CacheControl.maxAge(Duration.ofDays(1)).cachePrivate()).body(png);
    }

    /** A file kept by Save Download, for the run's owner. */
    @GetMapping("/runs/{id}/files/{file}")
    public ResponseEntity<byte[]> runFile(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id, @PathVariable String file) {
        byte[] b = runs.runFile(id, user.getId(), file).orElseThrow(() -> new NoSuchElementException("File not found"));
        String name = file.replaceFirst("^file-\\d{3}-", "");
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_OCTET_STREAM)
                .header(org.springframework.http.HttpHeaders.CONTENT_DISPOSITION,
                        org.springframework.http.ContentDisposition.attachment().filename(name, java.nio.charset.StandardCharsets.UTF_8).build().toString())
                .body(b);
    }

    /** Validation problems come back with enough detail to show each one next to its field. */
    @ExceptionHandler(ValidationException.class)
    public ResponseEntity<Map<String, Object>> invalid(ValidationException e) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("error", e.getMessage());
        out.put("problems", e.problems());
        return ResponseEntity.badRequest().body(out);
    }
}
