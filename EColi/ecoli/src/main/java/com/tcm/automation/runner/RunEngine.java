package com.tcm.automation.runner;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.ViewportSize;
import com.tcm.automation.AutomationSettings;
import com.tcm.automation.model.ActionCatalog;
import com.tcm.automation.model.ActionCatalog.ActionType;
import com.tcm.automation.model.AutomationRun;
import com.tcm.automation.model.AutomationRun.ActionResult;
import com.tcm.automation.model.AutomationRun.ActionStatus;
import com.tcm.automation.model.AutomationRun.Failure;
import com.tcm.automation.model.AutomationRun.Shot;
import com.tcm.automation.model.AutomationScript;
import com.tcm.automation.model.AutomationScript.Action;
import com.tcm.automation.model.AutomationScript.Step;
import com.tcm.automation.service.AutomationStore;
import com.tcm.automation.service.PracticeFiles;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/** Runs one script in a real browser, action by action, recording everything as it goes. Used by one thread only. */
public final class RunEngine {

    private static final Logger log = LoggerFactory.getLogger(RunEngine.class);
    private static final String DRAW_BOX = """
            ([x, y, w, h, color]) => {
              const d = document.createElement('div');
              d.id = '__stepcraft_box';
              Object.assign(d.style, { position: 'fixed', left: (x - 3) + 'px', top: (y - 3) + 'px', width: (w + 6) + 'px', height: (h + 6) + 'px',
                border: '3px solid ' + color, borderRadius: '4px', zIndex: '2147483647', pointerEvents: 'none', boxSizing: 'border-box' });
              document.documentElement.appendChild(d);
            }""";
    private static final String REMOVE_BOX = "() => document.getElementById('__stepcraft_box')?.remove()";

    /** Told about every change, so it can be saved and shown live. */
    public interface Events {
        void run(AutomationRun run);

        void action(AutomationRun run, int index);
    }

    private final AutomationRun run;
    private final AutomationScript script;
    private final AutomationStore store;
    private final PracticeFiles files;
    private final AutomationSettings settings;
    private final Events events;
    private final AtomicBoolean cancelled = new AtomicBoolean();
    private volatile Browsers.Started started;

    private BrowserSession session;
    private final List<String> console = new ArrayList<>();
    private final List<String> network = new ArrayList<>();
    /** Where the test is (tab, iFrame) and how dialogs, new tabs and downloads are handled. */
    private Driver driver;
    private ActionResult current;
    private int fileNumber;
    private String lastPassedShot;
    private String lastPassedName;
    private int shotNumber;
    private Variables vars = new Variables(null, null);

    public RunEngine(AutomationRun run, AutomationScript script, AutomationStore store, PracticeFiles files, AutomationSettings settings, Events events) {
        this.run = run;
        this.script = script;
        this.store = store;
        this.files = files;
        this.settings = settings;
        this.events = events;
    }

    /** Setup steps first, then the others in order. */
    public static List<Step> inRunOrder(AutomationScript s) {
        List<Step> out = new ArrayList<>(s.steps.stream().filter(st -> st.setup).toList());
        out.addAll(s.steps.stream().filter(st -> !st.setup).toList());
        return out;
    }

    /** A result row for every action, in run order, before anything has run. */
    public static List<ActionResult> plan(AutomationScript s) {
        return plan(s, 0);
    }

    /** The same, for one permutation (data row, from 1; 0 when there's no data). */
    public static List<ActionResult> plan(AutomationScript s, int permutation) {
        List<ActionResult> out = new ArrayList<>();
        for (Step st : inRunOrder(s)) {
            for (Action a : st.actions) {
                ActionType t = ActionCatalog.type(a.type);
                ActionResult r = new ActionResult();
                r.permutation = permutation;
                r.stepId = st.id;
                r.actionId = a.id;
                r.stepNumber = s.steps.indexOf(st) + 1;
                r.stepName = st.name;
                r.setupStep = st.setup;
                r.actionNumber = st.actions.indexOf(a) + 1;
                r.actionName = t == null ? a.type : t.name();
                r.type = a.type;
                r.category = t == null ? null : t.category();
                r.summary = summary(a);
                Object saveAs = a.fields == null ? null : a.fields.get("saveAs");
                r.variable = saveAs == null || saveAs.toString().isBlank() ? null : saveAs.toString();
                if (!st.enabled || !a.enabled) {
                    r.status = ActionStatus.SKIPPED;
                    r.detail = "Disabled";
                }
                out.add(r);
            }
        }
        return out;
    }

    /** A short line about what an action works on. */
    public static String summary(Action a) {
        String where = a.locator == null ? null : LocatorBuilder.describe(a.locator);
        String what = null;
        for (String key : List.of("url", "text", "key", "expected", "values", "file", "attribute", "property", "name", "state", "direction")) {
            Object v = a.fields == null ? null : a.fields.get(key);
            if (v != null && !v.toString().isBlank()) { what = v.toString().replaceAll("\\s+", " "); break; }
        }
        if (where != null && what != null) return where + " = " + what;
        return where != null ? where : what == null ? (a.type.equals("wait_time") ? a.waitMs + " ms" : "") : what;
    }

    /** Stops the run, even in the middle of an action. Safe to call from another thread. */
    public void stop() {
        cancelled.set(true);
        Browsers.Started s = started;
        if (s != null) s.kill();
    }

    public void execute() {
        try {
            run.status = AutomationRun.Status.RUNNING;
            run.startedAt = Instant.now();
            events.run(run);
            started = Browsers.start();
            if (cancelled.get()) started.kill();
            runSteps();
            finish();
        } catch (RuntimeException | Error e) {
            if (cancelled.get()) {
                finish();
            } else {
                log.error("Run {} stopped unexpectedly", run.id, e);
                run.error = "The runner stopped unexpectedly";
                for (ActionResult r : run.results) {
                    if (r.status == ActionStatus.RUNNING) r.status = ActionStatus.FAILED;
                    if (r.status == ActionStatus.WAITING) { r.status = ActionStatus.SKIPPED; r.detail = "Skipped – the runner stopped"; }
                }
                for (int k = 0; k < run.permutations.size(); k++) run.permutations.get(k).status = permutationStatus(k, false);
                run.status = AutomationRun.Status.FAILED;
                run.endedAt = Instant.now();
            }
        } finally {
            closeEverything();
            events.run(run);
        }
    }

    private void finish() {
        boolean stopped = cancelled.get();
        boolean failed = false;
        for (int i = 0; i < run.results.size(); i++) {
            ActionResult r = run.results.get(i);
            if (r.status == ActionStatus.WAITING || r.status == ActionStatus.RUNNING) {
                r.status = stopped ? ActionStatus.CANCELLED : ActionStatus.SKIPPED;
                r.detail = stopped ? "Cancelled" : r.detail;
                events.action(run, i);
            }
            failed |= r.status == ActionStatus.FAILED || r.status == ActionStatus.SOFT_FAILED || r.status == ActionStatus.BLOCKED;
        }
        for (int k = 0; k < run.permutations.size(); k++) run.permutations.get(k).status = permutationStatus(k, stopped);
        run.status = stopped ? AutomationRun.Status.CANCELLED : failed ? AutomationRun.Status.FAILED : AutomationRun.Status.PASSED;
        run.endedAt = Instant.now();
    }

    private void closeEverything() {
        if (session != null) session.close();
        session = null;
        Browsers.Started s = started;
        if (s != null) {
            try {
                s.playwright().close();
            } catch (RuntimeException e) {
                s.kill(); // never leave a browser behind
            }
        }
    }

    /** Once per permutation, each in a fresh browser so one data row can't affect the next. Once when there's no data. */
    private void runSteps() {
        if (run.permutations.isEmpty()) {
            vars = new Variables(null, null);
            runOnce(0);
            return;
        }
        for (int k = 0; k < run.permutations.size(); k++) {
            if (cancelled.get()) return;
            AutomationRun.Permutation p = run.permutations.get(k);
            if (session != null) {
                session.close();
                session = null;
                driver = null;
            }
            vars = new Variables(p.request, p.expected);
            lastPassedShot = null;
            lastPassedName = null;
            p.status = AutomationRun.Status.RUNNING;
            events.run(run);
            runOnce(k * perPermutation());
            if (cancelled.get()) return;
            p.status = permutationStatus(k, false);
            events.run(run);
        }
    }

    private int perPermutation() {
        return run.permutations.isEmpty() ? run.results.size() : run.results.size() / run.permutations.size();
    }

    /** A permutation's status from its results. */
    private AutomationRun.Status permutationStatus(int k, boolean stopped) {
        int per = perPermutation();
        boolean failed = false, cancelledOne = false;
        for (int i = k * per; i < (k + 1) * per && i < run.results.size(); i++) {
            ActionStatus st = run.results.get(i).status;
            failed |= st == ActionStatus.FAILED || st == ActionStatus.SOFT_FAILED || st == ActionStatus.BLOCKED;
            cancelledOne |= st == ActionStatus.CANCELLED;
        }
        if (failed) return AutomationRun.Status.FAILED;
        if (cancelledOne || stopped && run.permutations.get(k).status != AutomationRun.Status.PASSED) return AutomationRun.Status.CANCELLED;
        return AutomationRun.Status.PASSED;
    }

    /**
     * Goes through the script once; its results start at offset. A failed action skips the rest of its step (unless it
     * has Continue on failure) and the run goes on with the next step, unless the step's "Stop the run if this step
     * fails" is on: then the rest of the permutation is skipped.
     */
    private void runOnce(int offset) {
        String stoppedBy = null;
        int index = offset;
        for (Step st : inRunOrder(script)) {
            int first = index;
            index += st.actions.size();
            if (!st.enabled) continue;
            if (stoppedBy != null) {
                for (int i = first; i < index; i++) skip(i, "Stopped: step " + stoppedBy + " failed");
                continue;
            }
            boolean hardFailure = false;
            boolean skipRest = false;
            String blocked = null;
            boolean opened = st.actions.stream().noneMatch(a -> a.enabled) || openBrowserFor(st, first);
            if (!opened) { hardFailure = true; skipRest = true; }
            if (opened && driver != null) driver.startStep(st);
            for (int i = 0; i < st.actions.size(); i++) {
                if (cancelled.get()) return;
                ActionResult r = run.results.get(first + i);
                Action a = st.actions.get(i);
                if (!a.enabled || r.status != ActionStatus.WAITING) continue;
                if (blocked != null) { block(first + i, blocked); continue; }
                if (skipRest) { skip(first + i, "Skipped – previous action failed"); continue; }
                String needs = blockedBy(a, offset);
                if (needs != null) {
                    blocked = needs;
                    hardFailure = true;
                    block(first + i, blocked);
                    continue;
                }
                if ("retry_block".equals(a.type)) {
                    i += retryBlock(st, i, first, a, r);
                } else {
                    runAction(a, r, first + i, st.actions, i);
                }
                if (cancelled.get()) return;
                if (r.status == ActionStatus.FAILED && !a.continueOnFailure) {
                    hardFailure = true;
                    skipRest = true;
                }
            }
            if (hardFailure && st.stopOnFailure) stoppedBy = st.name;
        }
    }

    /**
     * Why an action can't run: it uses a {{var.…}} that should have been saved, in this permutation, by an action that
     * failed, was blocked or was skipped. Null when it can run.
     */
    private String blockedBy(Action a, int offset) {
        for (Variables.Use use : Variables.uses(a)) {
            if (!Variables.VAR.equals(use.ref().source()) || vars.saved().containsKey(use.ref().name())) continue;
            int end = Math.min(run.results.size(), offset + perPermutation());
            for (int i = offset; i < end; i++) {
                ActionResult p = run.results.get(i);
                if (!use.ref().name().equals(p.variable)) continue;
                String what = switch (p.status) {
                    case FAILED, SOFT_FAILED -> "it failed";
                    case BLOCKED -> "it was blocked too";
                    case SKIPPED, CANCELLED -> "it was skipped";
                    default -> null;
                };
                if (what != null) {
                    return "Needs " + use.ref().text() + ", which Step " + p.stepNumber + " · Action " + p.actionNumber + " (" + p.actionName + ") should have saved, but " + what + ".";
                }
            }
        }
        return null;
    }

    private void block(int index, String why) {
        ActionResult r = run.results.get(index);
        if (r.status != ActionStatus.WAITING) return;
        r.status = ActionStatus.BLOCKED;
        r.detail = why;
        events.action(run, index);
    }

    /**
     * Retry Block Until Passes: runs the next actions as a block, again and again, until they all pass or its Wait up
     * to runs out. The block's results show the last try. Returns how many actions after it were part of the block.
     */
    private int retryBlock(Step st, int i, int first, Action a, ActionResult r) {
        int n;
        try {
            n = Integer.parseInt(ActionPerformer.text(a, "count").trim());
        } catch (NumberFormatException e) {
            n = 0;
        }
        int last = Math.min(st.actions.size() - 1, i + Math.max(n, 0));
        r.status = ActionStatus.RUNNING;
        r.startedAt = Instant.now();
        events.action(run, first + i);
        long t0 = System.currentTimeMillis(), until = t0 + a.waitMs;
        int tries = 0;
        ActionResult failedAt;
        while (true) {
            tries++;
            failedAt = null;
            for (int j = i + 1; j <= last; j++) {
                if (!st.actions.get(j).enabled) continue;
                ActionResult rb = run.results.get(first + j);
                reset(rb);
                if (failedAt != null) continue;
                runAction(st.actions.get(j), rb, first + j, st.actions, j);
                if (cancelled.get()) return last - i;
                if (rb.status == ActionStatus.FAILED) failedAt = rb;
            }
            if (failedAt == null || System.currentTimeMillis() >= until) break;
            driver.page().waitForTimeout(500);
        }
        for (int j = i + 1; j <= last; j++) {
            ActionResult rb = run.results.get(first + j);
            if (st.actions.get(j).enabled && rb.status == ActionStatus.WAITING) {
                rb.status = ActionStatus.SKIPPED;
                rb.detail = "Skipped – an earlier action in the block failed";
                events.action(run, first + j);
            }
        }
        r.durationMs = System.currentTimeMillis() - t0;
        String block = "actions " + (i + 2) + "–" + (last + 1);
        if (failedAt == null) {
            r.status = ActionStatus.PASSED;
            r.notes.add("The block (" + block + ") passed on try " + tries + ".");
        } else {
            r.status = ActionStatus.FAILED;
            r.failure = new Failure();
            r.failure.reason = "The block (" + block + ") still failed after " + tries + " tr" + (tries == 1 ? "y" : "ies") + " in " + ErrorExplainer.seconds((int) r.durationMs.longValue())
                    + ": action " + failedAt.actionNumber + " (" + failedAt.actionName + ") – " + (failedAt.failure == null ? "it failed" : failedAt.failure.reason);
            r.failure.suggestion = "Raise the Extra wait of Retry Block Until Passes, or look at why that action fails.";
            r.failure.url = driver.page().url();
            if (failedAt.failure != null) r.failure.screenshot = failedAt.failure.screenshot;
            r.failure.lastPassedScreenshot = lastPassedShot;
            r.failure.lastPassedName = lastPassedName;
        }
        events.action(run, first + i);
        return last - i;
    }

    /** A result back to Waiting, for the next try of a Retry Block. */
    private static void reset(ActionResult r) {
        r.status = ActionStatus.WAITING;
        r.detail = null;
        r.startedAt = null;
        r.durationMs = null;
        r.value = null;
        r.failure = null;
        r.screenshots = new ArrayList<>();
        r.notes = new ArrayList<>();
        r.consoleErrors = new ArrayList<>();
        r.networkErrors = new ArrayList<>();
        r.used = new ArrayList<>();
        r.files = new ArrayList<>();
    }

    private void skip(int index, String why) {
        ActionResult r = run.results.get(index);
        if (r.status != ActionStatus.WAITING) return;
        r.status = ActionStatus.SKIPPED;
        r.detail = why;
        events.action(run, index);
    }

    /** Keeps the open browser when the settings match; otherwise opens one. Returns false if it can't. */
    private boolean openBrowserFor(Step st, int firstResult) {
        boolean touch = st.actions.stream().anyMatch(x -> x.enabled && "tap".equals(x.type));
        if (session != null && session.suits(st.browser) && (!touch || session.touch())) return true;
        boolean replacing = session != null;
        if (replacing) session.close();
        driver = null;
        try {
            session = BrowserSession.open(started.playwright(), st.browser, touch);
        } catch (BrowserSession.BrowserMissing e) {
            session = null;
            run.error = e.getMessage();
            for (int i = 0; i < st.actions.size(); i++) {
                if (st.actions.get(i).enabled) {
                    ActionResult r = run.results.get(firstResult + i);
                    r.status = ActionStatus.FAILED;
                    r.failure = new Failure();
                    r.failure.reason = e.getMessage();
                    events.action(run, firstResult + i);
                    break;
                }
            }
            events.run(run);
            return false;
        }
        driver = new Driver(session.context(), session.page(), files, settings, n -> com.tcm.automation.service.TestFiles.read(store, script.id, n),
                this::saveRunFile, this::watch);
        if (run.browser == null) {
            run.browser = switch (st.browser.type) {
                case "chrome" -> "Google Chrome";
                case "msedge" -> "Microsoft Edge";
                default -> "Chromium";
            };
            run.headless = st.browser.headless;
        }
        if (replacing) {
            String note = "A new browser was opened for step " + st.name + " because its browser settings are different, so the login/session was lost.";
            run.notes.add(note);
            for (int i = 0; i < st.actions.size(); i++) {
                if (st.actions.get(i).enabled) { run.results.get(firstResult + i).notes.add(note); break; }
            }
        }
        events.run(run);
        return true;
    }

    /** Every tab: console errors and failed requests go with the action that was running. */
    private void watch(Page page) {
        page.onConsoleMessage(m -> { if ("error".equals(m.type())) console.add(m.text()); });
        page.onPageError(e -> console.add(e));
        page.onResponse(res -> { if (res.status() >= 400) network.add(res.request().method() + " " + res.url() + " → " + res.status() + " " + res.statusText()); });
        page.onRequestFailed(req -> network.add(req.method() + " " + req.url() + " → failed to load (" + req.failure() + ")"));
    }

    /** Save Download: the file is kept with the run, and the result links to it. */
    private String saveRunFile(String name, byte[] bytes) {
        String safe = name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_");
        if (safe.isBlank()) safe = "download";
        String file = String.format("file-%03d-%s", ++fileNumber, safe.length() > 100 ? safe.substring(safe.length() - 100) : safe);
        store.save("runs/" + run.id + "/files/" + file, bytes);
        if (current != null) current.files.add(new AutomationRun.RunFile(file, name, bytes.length));
        return name;
    }

    private void runAction(Action a, ActionResult r, int index, List<Action> stepActions, int stepIndex) {
        current = r;
        com.microsoft.playwright.Frame frameBefore = driver.frame();
        Page pageBefore = driver.page();
        r.status = ActionStatus.RUNNING;
        r.startedAt = Instant.now();
        events.action(run, index);
        console.clear();
        network.clear();
        driver.beginAction(stepActions, stepIndex, vars);
        if (driver.frameName() != null) r.notes.add("Inside the iFrame " + driver.frameName());
        long t0 = System.currentTimeMillis();
        String mode = run.screenshotMode != null ? run.screenshotMode : script.settings.screenshotMode;
        if (AutomationScript.SHOTS_BEFORE_AND_AFTER.equals(mode)) screenshot(r, "before");
        Throwable error = null;
        Variables.Missing missing = null;
        Action original = a;
        try {
            Variables.Resolved filled = vars.resolve(original);
            a = filled.action();
            r.used = new ArrayList<>(filled.used());
            if (!r.used.isEmpty()) r.summary = summary(a);
        } catch (Variables.Missing m) {
            missing = m;
            error = m;
        }
        if (missing == null) {
            try {
                String raw = driver.perform(a);
                r.value = raw;
                if (ActionCatalog.type(a.type).get() && r.value == null) r.value = "(nothing)";
                if (driver.openDialog() != null) throw new IllegalStateException("A dialog opened");
                if (r.variable != null) vars.save(r.variable, raw);
            } catch (RuntimeException | AssertionError e) {
                error = e;
            }
        }
        r.durationMs = System.currentTimeMillis() - t0;
        if (cancelled.get()) {
            r.status = ActionStatus.CANCELLED;
            r.detail = "Cancelled";
            events.action(run, index);
            return;
        }
        boolean passed = error == null;
        r.status = passed ? ActionStatus.PASSED : ActionStatus.FAILED;
        ActionCatalog.ActionType kind = ActionCatalog.type(a.type);
        if (!passed && kind != null && kind.assertion() && Boolean.TRUE.equals(a.fields.get("soft"))) {
            r.status = ActionStatus.SOFT_FAILED; // marked amber; the step carries on and the test ends as Failed
        }
        Page page = driver.page();
        try {
            if (missing != null) {
                r.failure = new Failure();
                r.failure.reason = missing.getMessage();
                r.failure.suggestion = "Make sure the action that saves this variable passes, or turn off its Continue on failure.";
                r.failure.url = driver.page().url();
                r.failure.technical = missing.getMessage();
                screenshot(r, "after");
            } else {
                if (!passed) {
                    r.failure = FailureReader.explain(a, error, page, driver.frame(), driver.openDialog());
                    r.failure.waited = ErrorExplainer.waited(a, r.durationMs, error.getMessage());
                }
                boxAndShoot(a, r, page == pageBefore ? frameBefore : null, passed);
            }
            if (passed) {
                if (!r.screenshots.isEmpty()) {
                    lastPassedShot = r.screenshots.get(r.screenshots.size() - 1).file;
                    lastPassedName = "Step " + r.stepNumber + " · Action " + r.actionNumber + " · " + r.actionName;
                }
            } else {
                if (!r.screenshots.isEmpty()) r.failure.screenshot = r.screenshots.get(r.screenshots.size() - 1).file;
                r.failure.lastPassedScreenshot = lastPassedShot;
                r.failure.lastPassedName = lastPassedName;
            }
        } catch (RuntimeException e) {
            if (!cancelled.get()) r.notes.add("Couldn't take the screenshot: " + ErrorExplainer.firstLine(e.getMessage()));
        }
        r.consoleErrors = new ArrayList<>(console);
        r.networkErrors = new ArrayList<>(network);
        r.notes.addAll(driver.notes());
        current = null;
        if (cancelled.get() && r.status != ActionStatus.FAILED) { r.status = ActionStatus.CANCELLED; r.detail = "Cancelled"; }
        events.action(run, index);
    }

    /** frame is where the element was looked for; null when the action moved to another tab (no box then). */
    private void boxAndShoot(Action a, ActionResult r, com.microsoft.playwright.Frame frame, boolean passed) {
        Page page = driver.page();
        boolean boxed = false;
        if (a.locator != null && frame != null) {
            boxed = drawBox(a, frame, page, passed ? "#107C10" : "#D13438");
            if (!boxed) r.notes.add("element not on screen");
        }
        screenshot(r, "after");
        if (boxed) page.evaluate(REMOVE_BOX);
    }

    /** The box goes on the page itself, over where the element is, even when the element is inside an iFrame. */
    private boolean drawBox(Action a, com.microsoft.playwright.Frame frame, Page page, String color) {
        try {
            Locator target = LocatorBuilder.build(frame, a.locator).first();
            com.microsoft.playwright.options.BoundingBox box = target.boundingBox(new Locator.BoundingBoxOptions().setTimeout(2000));
            if (box == null) return false;
            double x = box.x, y = box.y, w = box.width, h = box.height;
            ViewportSize view = page.viewportSize();
            if (w <= 0 || h <= 0 || x + w <= 0 || y + h <= 0 || (view != null && (x >= view.width || y >= view.height))) return false;
            page.evaluate(DRAW_BOX, List.of(x, y, w, h, color));
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static double num(Object o) {
        return o instanceof Number n ? n.doubleValue() : 0;
    }

    private void screenshot(ActionResult r, String when) {
        byte[] png = (driver != null ? driver.page() : session.page()).screenshot(new Page.ScreenshotOptions().setFullPage(false).setTimeout(20_000));
        String name = String.format("shot-%03d-%s.png", ++shotNumber, when);
        store.save("runs/" + run.id + "/" + name, png);
        r.screenshots.add(new Shot(name, when));
    }
}
