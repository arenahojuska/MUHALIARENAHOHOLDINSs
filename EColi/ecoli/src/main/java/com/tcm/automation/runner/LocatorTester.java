package com.tcm.automation.runner;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.PlaywrightException;
import com.microsoft.playwright.options.WaitForSelectorState;
import com.tcm.automation.AutomationSettings;
import com.tcm.automation.model.ActionCatalog;
import com.tcm.automation.model.AutomationRun.Failure;
import com.tcm.automation.model.AutomationScript;
import com.tcm.automation.model.AutomationScript.Action;
import com.tcm.automation.model.AutomationScript.Step;
import com.tcm.automation.service.PracticeFiles;
import com.tcm.automation.service.ScriptValidator;
import org.springframework.stereotype.Component;

import java.util.Base64;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The Test locator button: runs the actions before this one in a background browser (setup steps first, nothing
 * saved) and counts what the locator matches. One test at a time, for at most 60 seconds.
 */
@Component
public class LocatorTester {

    public static final int LIMIT_SECONDS = 60;
    private static final int LOOK_MS = 5000;
    private static final String DRAW_BOXES = """
            els => {
              for (const e of els) {
                const r = e.getBoundingClientRect();
                if (!r.width || !r.height) continue;
                const d = document.createElement('div');
                d.className = '__stepcraft_match';
                Object.assign(d.style, { position: 'fixed', left: (r.x - 3) + 'px', top: (r.y - 3) + 'px', width: (r.width + 6) + 'px', height: (r.height + 6) + 'px',
                  border: '3px solid BOX_COLOUR', borderRadius: '4px', zIndex: '2147483647', pointerEvents: 'none', boxSizing: 'border-box' });
                document.documentElement.appendChild(d);
              }
            }""".replace("BOX_COLOUR", "#" + com.tcm.Theme.BLUE); // drawn inside the tested page, which has its own styles

    /** count is null when it couldn't get that far. image is a base64 PNG with the matches boxed. */
    public record Result(Integer count, String message, String image) {}

    private final PracticeFiles files;
    private final AutomationSettings settings;
    private final com.tcm.automation.service.AutomationStore store;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "stepcraft-locator-test");
        t.setDaemon(true);
        return t;
    });

    public LocatorTester(PracticeFiles files, AutomationSettings settings, com.tcm.automation.service.AutomationStore store) {
        this.files = files;
        this.settings = settings;
        this.store = store;
    }

    private static String syntaxProblem(AutomationScript.Locator l) {
        return "xpath".equals(l.type) ? ScriptValidator.xpathProblem(l.value) : "css".equals(l.type) ? ScriptValidator.cssProblem(l.value)
                : ScriptValidator.plainValueProblem(l.type, l.value);
    }

    /** step is the step as it is in the editor, saved or not. Variables use data row 1. */
    public Result test(AutomationScript script, Step step, int actionIndex) {
        return test(script, step, actionIndex, null);
    }

    /** field: a locator field of the action (like Drag and Drop's "target"); null for the action's own locator. */
    public Result test(AutomationScript script, Step step, int actionIndex, String field) {
        if (actionIndex < 0 || actionIndex >= step.actions.size()) return new Result(null, "That action isn't in this step.", null);
        Action chosen = step.actions.get(actionIndex);
        AutomationScript.Locator target = field == null ? chosen.locator : com.tcm.automation.model.Locators.of(chosen.fields == null ? null : chosen.fields.get(field));
        if (target != null && "object_bank".equals(target.type)) {
            return new Result(null, target.bankId == null || target.bankId.isBlank() ? "Choose an item from the Object Bank first."
                    : "This Object Bank item isn't there any more. Choose another one.", null);
        }
        if (target == null || target.value == null || target.value.isBlank()) return new Result(null, "Enter the locator value first.", null);
        String bad = Variables.has(target.value) ? null : syntaxProblem(target);
        if (bad != null) return new Result(null, bad, null);
        boolean touch = step.actions.stream().anyMatch(x -> x.enabled && "tap".equals(x.type));
        return inBrowser(step.browser, touch, page -> run(script, step, actionIndex, field, page));
    }

    /** Test locator for an Object Bank item: opens the page and counts what the locator matches there. */
    public Result testOnPage(String url, AutomationScript.Locator target) {
        if (url == null || url.isBlank()) return new Result(null, "Enter the page address to test on.", null);
        if (target == null || target.value == null || target.value.isBlank()) return new Result(null, "Enter the locator value first.", null);
        if ("object_bank".equals(target.type)) return new Result(null, "Choose a locator type other than From Object Bank.", null);
        if (Variables.has(target.value)) return new Result(null, "This locator uses a variable. Test it from an action that uses it, where the value is known.", null);
        String bad = syntaxProblem(target);
        if (bad != null) return new Result(null, bad, null);
        String u = url.trim();
        if (!(u.startsWith("http://") || u.startsWith("https://") || u.startsWith("/practice"))) return new Result(null, "Start the address with http://, https:// or /practice.", null);
        Action a = new Action();
        a.type = "is_visible";
        a.locator = target;
        a.waitMs = LOOK_MS;
        return inBrowser(new AutomationScript.Browser(), false, page -> {
            page.navigate(new ActionPerformer(page, files, settings).url(u), new Page.NavigateOptions().setTimeout(30_000));
            return count(page, page.mainFrame(), a);
        });
    }

    /** Runs the work in a background headless browser, for at most 60 seconds, and always closes the browser. */
    private Result inBrowser(AutomationScript.Browser browser, boolean touch, java.util.function.Function<Page, Result> work) {
        AtomicReference<Browsers.Started> started = new AtomicReference<>();
        Future<Result> job = worker.submit(() -> {
            Browsers.Started s = Browsers.start();
            started.set(s);
            BrowserSession session = null;
            try {
                session = BrowserSession.open(s.playwright(), headless(browser), touch);
                Page page = session.page();
                page.onDialog(d -> d.dismiss());
                return work.apply(page);
            } catch (BrowserSession.BrowserMissing e) {
                return new Result(null, e.getMessage(), null);
            } finally {
                if (session != null) session.close();
                try {
                    s.playwright().close();
                } catch (RuntimeException e) {
                    s.kill();
                }
            }
        });
        try {
            return job.get(LIMIT_SECONDS, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            job.cancel(true);
            Browsers.Started s = started.get();
            if (s != null) s.kill();
            return new Result(null, "Test locator ran out of time (" + LIMIT_SECONDS + " seconds).", null);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Result(null, "Test locator was interrupted.", null);
        } catch (ExecutionException e) {
            return new Result(null, "Test locator failed: " + ErrorExplainer.firstLine(e.getCause().getMessage()), null);
        }
    }

    private Result run(AutomationScript script, Step step, int actionIndex, String field, Page page) {
        {
            Driver driver = new Driver(page.context(), page, files, settings, n -> com.tcm.automation.service.TestFiles.read(store, script.id, n),
                    (name, bytes) -> name, null);
            Variables vars = Variables.forRow(script.data, 1);
            if (!step.setup) {
                for (Step st : script.steps) {
                    if (!st.setup || !st.enabled || st.id.equals(step.id)) continue;
                    Result stop = runActions(driver, vars, st, st.actions.size(), "step " + st.name + ", ");
                    if (stop != null) return stop;
                }
            }
            Result stop = runActions(driver, vars, step, actionIndex, "");
            if (stop != null) return stop;
            Action target;
            try {
                target = vars.resolve(step.actions.get(actionIndex)).action();
            } catch (Variables.Missing m) {
                return new Result(null, m.getMessage(), null);
            }
            if (field != null) target.locator = com.tcm.automation.model.Locators.of(target.fields.get(field));
            if (target.locator == null) return new Result(null, "Enter the locator value first.", null);
            String bad = syntaxProblem(target.locator);
            if (bad != null) return new Result(null, bad, null);
            return count(driver.page(), driver.frame(), target);
        }
    }

    private static AutomationScript.Browser headless(AutomationScript.Browser b) {
        AutomationScript.Browser out = new AutomationScript.Browser();
        out.type = b.type;
        out.width = b.width;
        out.height = b.height;
        out.options = b.options;
        out.headless = true;
        return out;
    }

    /** Runs a step's enabled actions up to (not including) the given one. Returns a Result if one failed. */
    private static Result runActions(Driver driver, Variables vars, Step st, int upTo, String where) {
        driver.startStep(st);
        for (int i = 0; i < upTo; i++) {
            Action a = st.actions.get(i);
            if (!a.enabled) continue;
            ActionCatalog.ActionType t = ActionCatalog.type(a.type);
            if (t == null) return new Result(null, "Couldn't get to this point: " + where + "action " + (i + 1) + " isn't finished yet.", null);
            try {
                a = vars.resolve(a).action();
            } catch (Variables.Missing m) {
                return new Result(null, "Couldn't get to this point: " + where + "action " + (i + 1) + " (" + t.name() + ") – " + m.getMessage(), null);
            }
            driver.beginAction(st.actions, i, vars);
            try {
                String value = driver.perform(a);
                if (driver.openDialog() != null) throw new IllegalStateException("A dialog opened");
                Object saveAs = a.fields == null ? null : a.fields.get("saveAs");
                if (t.get() && saveAs != null && !saveAs.toString().isBlank()) vars.save(saveAs.toString().trim(), value);
            } catch (RuntimeException | AssertionError e) {
                Failure f = FailureReader.explain(a, e, driver.page(), driver.frame(), driver.openDialog());
                return new Result(null, "Couldn't get to this point: " + where + "action " + (i + 1) + " (" + t.name() + ") failed – " + f.reason, null);
            }
        }
        return null;
    }

    private static Result count(Page page, com.microsoft.playwright.Frame frame, Action a) {
        Locator loc = LocatorBuilder.build(frame, a.locator);
        try {
            loc.first().waitFor(new Locator.WaitForOptions().setState(WaitForSelectorState.ATTACHED).setTimeout(Math.min(a.waitMs, LOOK_MS)));
        } catch (PlaywrightException ignored) { } // nothing there is a fine answer
        int n = loc.count();
        String message = n == 1 ? "1 element matches" : n == 0 ? "0 elements match"
                : n + " elements match – choose first, last or nth";
        if (n == 0 && "about:blank".equals(page.url())) message += ". No page is open yet: add Open URL before this action.";
        loc.evaluateAll(DRAW_BOXES);
        byte[] png = page.screenshot(new Page.ScreenshotOptions().setFullPage(false).setTimeout(20_000));
        return new Result(n, message, Base64.getEncoder().encodeToString(png));
    }
}
