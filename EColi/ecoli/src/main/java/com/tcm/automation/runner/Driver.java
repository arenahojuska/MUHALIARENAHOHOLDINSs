package com.tcm.automation.runner;

import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.Dialog;
import com.microsoft.playwright.Download;
import com.microsoft.playwright.ElementHandle;
import com.microsoft.playwright.Frame;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.TimeoutError;
import com.microsoft.playwright.options.LoadState;
import com.tcm.automation.AutomationSettings;
import com.tcm.automation.model.AutomationScript.Action;
import com.tcm.automation.model.AutomationScript.Step;
import com.tcm.automation.service.PracticeFiles;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Where a test is and what it has seen: the tab and iFrame it works in, how dialogs are handled, new tabs and
 * downloads. Runs and Test locator both use it, so actions behave the same in both. Used by one thread only.
 */
public final class Driver {

    /** A dialog that opened, and what happened to it. */
    public record DialogSeen(String text, String type, String outcome) {}

    /** What to do with the next dialog. by is the id of the action that asked for it (null for Auto-handle). */
    private record Plan(boolean accept, String promptText, String by) {}

    private static final List<String> DIALOG_ACTIONS = List.of("accept_dialog", "dismiss_dialog", "get_dialog_text");

    private final BrowserContext context;
    private final PracticeFiles files;
    private final AutomationSettings settings;
    private final Function<String, Optional<byte[]>> testFiles;
    private final BiFunction<String, byte[], String> saveFile;
    private final Consumer<Page> watcher;

    private Page page;
    private Frame frame;
    // dialogs
    private Plan armed;
    private Plan lookahead;
    private Plan auto;
    private boolean closeQuietly;
    private String openDialog;
    private DialogSeen lastDialog;
    private String lastDialogBy;
    // new tabs and downloads, for the next action
    private Action armedTab;
    private Action armedDownload;
    private Download download;
    private final List<String> notes = new ArrayList<>();
    // the step's requests and answers, for the network waits and checks
    private record Net(String method, String url, int status) {}
    private final List<Net> requests = new java.util.concurrent.CopyOnWriteArrayList<>();
    private final List<Net> responses = new java.util.concurrent.CopyOnWriteArrayList<>();
    private int requestsBefore;
    private int responsesBefore;
    private int requestsNow;
    private int responsesNow;
    private String clipboard;
    private Variables vars = new Variables(null, null);
    private List<Action> stepActions = List.of();

    /**
     * saveFile keeps a downloaded file with the run (name, bytes) and returns how it's shown; watcher is told about
     * every tab, so console errors and failed requests can be collected from all of them.
     */
    public Driver(BrowserContext context, Page page, PracticeFiles files, AutomationSettings settings,
                  Function<String, Optional<byte[]>> testFiles, BiFunction<String, byte[], String> saveFile, Consumer<Page> watcher) {
        this.context = context;
        this.files = files;
        this.settings = settings;
        this.testFiles = testFiles;
        this.saveFile = saveFile;
        this.watcher = watcher;
        this.page = page;
        this.frame = page.mainFrame();
        hook(page);
        context.onPage(this::hook);
        context.onRequest(r -> requests.add(new Net(r.method(), r.url(), 0)));
        context.onResponse(r -> responses.add(new Net(r.request().method(), r.url(), r.status())));
        try {
            context.grantPermissions(List.of("clipboard-read", "clipboard-write"));
        } catch (RuntimeException ignored) { } // Copy and Paste still work through StepCraft's own clipboard
    }

    private void hook(Page p) {
        p.onDialog(this::onDialog);
        if (watcher != null) watcher.accept(p);
    }

    public Page page() {
        return page;
    }

    public Frame frame() {
        return frame;
    }

    /** Where the test is, for the results: null on the page itself. */
    public String frameName() {
        if (frame == null || frame == page.mainFrame()) return null;
        return frame.name() != null && !frame.name().isBlank() ? frame.name() : frame.url();
    }

    /** Each step starts on the page itself (in the current tab), with no dialog handling left over from the step before. */
    public void startStep(Step st) {
        if (page.isClosed()) {
            List<Page> open = context.pages();
            page = open.isEmpty() ? context.newPage() : open.get(open.size() - 1);
        }
        frame = page.mainFrame();
        armed = null;
        auto = null;
        armedTab = null;
        armedDownload = null;
        requests.clear();
        responses.clear();
        requestsBefore = responsesBefore = requestsNow = responsesNow = 0;
        closeQuietly = st.browser != null && st.browser.options != null && st.browser.options.disableDialogs;
    }

    /**
     * Before each action. following are the actions after it in the step (as saved), so a dialog that this action
     * opens can be handled by an Accept Dialog or Dismiss Dialog placed right after it.
     */
    public void beginAction(List<Action> stepActions, int index, Variables vars) {
        this.stepActions = stepActions;
        this.vars = vars;
        List<Action> following = stepActions.subList(Math.min(index + 1, stepActions.size()), stepActions.size());
        // what the network did since the action before this one started counts for the network waits
        requestsBefore = requestsNow;
        responsesBefore = responsesNow;
        requestsNow = requests.size();
        responsesNow = responses.size();
        notes.clear();
        openDialog = null;
        lookahead = null;
        boolean wantsText = false;
        for (Action next : following) {
            if (!next.enabled || !DIALOG_ACTIONS.contains(next.type)) break;
            if ("get_dialog_text".equals(next.type)) { wantsText = true; continue; }
            String prompt = null;
            if ("accept_dialog".equals(next.type)) {
                try {
                    prompt = blankToNull(vars.resolve(ActionPerformer.text(next, "promptText")));
                } catch (Variables.Missing m) {
                    break; // the Accept Dialog action will fail with the reason
                }
            }
            lookahead = new Plan("accept_dialog".equals(next.type), prompt, next.id);
            break;
        }
        if (lookahead == null && wantsText && auto == null && armed == null) lookahead = new Plan(false, null, null);
    }

    /** Notes for the current action's result, like what happened to a dialog. */
    public List<String> notes() {
        return notes;
    }

    /** The text of a dialog that opened and that nothing handled. */
    public String openDialog() {
        return openDialog;
    }

    private void onDialog(Dialog d) {
        String text = d.message();
        String type = d.type();
        Plan plan = armed != null ? armed : lookahead != null ? lookahead : auto;
        if (plan == armed) armed = null;
        else if (plan == lookahead) lookahead = null;
        try {
            if (plan != null) {
                String outcome;
                if (plan.accept()) {
                    if ("prompt".equals(type) && plan.promptText() != null) {
                        d.accept(plan.promptText());
                        outcome = "accepted with the text '" + plan.promptText() + "'";
                    } else {
                        d.accept();
                        outcome = "accepted";
                    }
                } else {
                    d.dismiss();
                    outcome = "dismissed";
                }
                lastDialog = new DialogSeen(text, type, outcome);
                lastDialogBy = plan.by();
                notes.add("A" + ("alert".equals(type) ? "n " : " ") + type + " dialog opened: '" + text + "'. It was " + outcome + ".");
            } else if (closeQuietly) {
                d.dismiss();
                lastDialog = new DialogSeen(text, type, "dismissed");
                lastDialogBy = null;
                notes.add("A dialog was closed automatically: '" + text + "'");
            } else {
                openDialog = text;
                lastDialog = new DialogSeen(text, type, "dismissed");
                lastDialogBy = null;
                d.dismiss(); // so the test can't hang; the action fails and says why
            }
        } catch (RuntimeException e) {
            notes.add("The dialog couldn't be handled: " + ErrorExplainer.firstLine(e.getMessage()));
        }
    }

    // ------------------------------------------------------------------ doing an action

    /** Does one action (its variables already filled in). Returns what a Get action read, otherwise null. */
    public String perform(Action a) {
        switch (a.type) {
            case "accept_dialog", "dismiss_dialog" -> {
                boolean accept = "accept_dialog".equals(a.type);
                if (lastDialog != null && a.id != null && a.id.equals(lastDialogBy)) {
                    lastDialogBy = null;
                    return lastDialog.text();
                }
                armed = new Plan(accept, accept ? blankToNull(ActionPerformer.text(a, "promptText")) : null, a.id);
                notes.add("No dialog was open, so the next dialog will be " + (accept ? "accepted." : "dismissed."));
                return null;
            }
            case "get_dialog_text" -> {
                if (lastDialog == null) {
                    throw new CheckFailed("No dialog has opened yet, so there is no text to read.", null, null,
                            "Put Get Dialog Text right after the action that opens the dialog.");
                }
                return lastDialog.text();
            }
            case "auto_dialogs" -> {
                String mode = ActionPerformer.text(a, "mode");
                auto = "off".equals(mode) ? null : new Plan("accept".equals(mode), blankToNull(ActionPerformer.text(a, "promptText")), null);
                notes.add("off".equals(mode) ? "Dialogs are no longer handled automatically." : "From here, dialogs are " + ("accept".equals(mode) ? "accepted." : "dismissed."));
                return null;
            }
            case "switch_frame" -> { switchFrame(a); return null; }
            case "switch_parent_frame" -> {
                Frame parent = frame.parentFrame();
                if (parent == null) throw new CheckFailed("The test is already on the main page, not inside an iFrame.", null, null, "Remove this action, or add Switch to iFrame before it.");
                frame = parent;
                return null;
            }
            case "switch_main_frame" -> { frame = page.mainFrame(); return null; }
            case "wait_new_tab" -> {
                armedTab = a;
                notes.add("Waiting for the next action to open a new tab.");
                return null;
            }
            case "switch_tab" -> { switchTab(a); return null; }
            case "close_tab" -> { closeTab(); return null; }
            case "open_new_tab" -> {
                Page p = context.newPage();
                String url = ActionPerformer.text(a, "url").trim();
                if (!url.isEmpty()) p.navigate(new ActionPerformer(p, files, settings).url(url), new Page.NavigateOptions().setTimeout(a.waitMs));
                use(p);
                return null;
            }
            case "wait_download" -> {
                armedDownload = a;
                notes.add("Waiting for the next action to start a download.");
                return null;
            }
            case "save_download" -> {
                Download d = needDownload();
                String name = ActionPerformer.text(a, "name").trim();
                if (name.isEmpty()) name = d.suggestedFilename();
                return saveFile.apply(name, bytes(d));
            }
            case "verify_download" -> { verifyDownload(a); return null; }
            case "copy" -> {
                Locator loc = LocatorBuilder.build(frame, a.locator);
                Object v = loc.evaluate("e => ('value' in e && typeof e.value === 'string' && e.tagName !== 'BUTTON') ? e.value : (e.innerText || e.textContent || '')",
                        null, new Locator.EvaluateOptions().setTimeout(a.waitMs));
                clipboard = v == null ? "" : v.toString();
                try {
                    page.evaluate("t => navigator.clipboard.writeText(t)", clipboard);
                } catch (RuntimeException ignored) { } // the browser's clipboard isn't needed for Paste
                return clipboard;
            }
            case "paste" -> {
                String text = clipboard;
                if (text == null) {
                    try {
                        Object v = page.evaluate("() => navigator.clipboard.readText()");
                        text = v == null ? null : v.toString();
                    } catch (RuntimeException ignored) { }
                }
                if (text == null) throw new CheckFailed("Nothing has been copied yet.", null, null, "Add Copy before Paste.");
                LocatorBuilder.build(frame, a.locator).click(new Locator.ClickOptions().setTimeout(a.waitMs));
                page.keyboard().insertText(text);
                return null;
            }
            case "wait_response" -> { waitNetwork(a, true); return null; }
            case "wait_request" -> { waitNetwork(a, false); return null; }
            case "wait_until_value" -> { return waitUntilValue(a); }
            case "retry_block" -> { return null; } // the run engine repeats the block; on its own it does nothing
            case "variable_equals", "variable_not_equals", "variable_contains", "variable_matches", "variable_is_empty",
                 "number_greater", "number_less", "number_between", "number_equals", "list_contains", "list_length", "list_sorted",
                 "download_name_equals", "download_name_contains", "dialog_text_equals", "dialog_text_contains", "request_made", "response_status_equals" -> {
                check(a);
                return null;
            }
            default -> {
                Supplier<String> run = () -> new ActionPerformer(page, frame, files, settings, testFiles).perform(a);
                if (armedDownload != null) {
                    Action w = armedDownload;
                    armedDownload = null;
                    run = withDownload(run, w);
                }
                if (armedTab != null) {
                    Action w = armedTab;
                    armedTab = null;
                    run = withNewTab(run, w);
                }
                return run.get();
            }
        }
    }

    private Supplier<String> withNewTab(Supplier<String> inner, Action wait) {
        return () -> {
            String[] out = new String[1];
            boolean[] done = new boolean[1];
            Page p;
            try {
                p = context.waitForPage(new BrowserContext.WaitForPageOptions().setTimeout(wait.waitMs), () -> {
                    out[0] = inner.get();
                    done[0] = true;
                });
            } catch (TimeoutError e) {
                if (!done[0]) throw e;
                throw new CheckFailed("No new tab opened within " + ErrorExplainer.seconds(wait.waitMs) + " after this action (Wait for New Tab is waiting for it).",
                        null, null, "Check this action opens a new tab, or raise the Extra wait of Wait for New Tab.");
            }
            try {
                p.waitForLoadState(LoadState.DOMCONTENTLOADED, new Page.WaitForLoadStateOptions().setTimeout(wait.waitMs));
            } catch (TimeoutError ignored) { } // a slow tab is still the new tab
            use(p);
            notes.add("A new tab opened and the test switched to it: " + p.url());
            return out[0];
        };
    }

    private Supplier<String> withDownload(Supplier<String> inner, Action wait) {
        return () -> {
            String[] out = new String[1];
            boolean[] done = new boolean[1];
            try {
                download = page.waitForDownload(new Page.WaitForDownloadOptions().setTimeout(wait.waitMs), () -> {
                    out[0] = inner.get();
                    done[0] = true;
                });
            } catch (TimeoutError e) {
                if (!done[0]) throw e;
                throw new CheckFailed("No download started within " + ErrorExplainer.seconds(wait.waitMs) + " after this action (Wait for Download is waiting for it).",
                        null, null, "Check this action starts a download, or raise the Extra wait of Wait for Download.");
            }
            String failure = download.failure();
            if (failure != null) throw new CheckFailed("The download failed: " + failure);
            notes.add("Downloaded: " + download.suggestedFilename());
            return out[0];
        };
    }

    private void use(Page p) {
        page = p;
        frame = p.mainFrame();
        try {
            p.bringToFront();
        } catch (RuntimeException ignored) { }
    }

    private void switchFrame(Action a) {
        String by = ActionPerformer.text(a, "by");
        long until = System.currentTimeMillis() + a.waitMs;
        if (by.isEmpty() || "locator".equals(by)) {
            ElementHandle h = LocatorBuilder.build(frame, a.locator).first().elementHandle(new Locator.ElementHandleOptions().setTimeout(a.waitMs));
            Frame f = h.contentFrame();
            if (f == null) throw new CheckFailed("That element isn't an iFrame.", null, null, "Point the locator at the <iframe> element itself.");
            frame = f;
        } else {
            String want = ActionPerformer.text(a, "name".equals(by) ? "frameName" : "frameUrl").trim();
            while (true) {
                Frame f = findFrame(by, want);
                if (f != null) {
                    frame = f;
                    break;
                }
                if (System.currentTimeMillis() > until) {
                    throw new CheckFailed("No iFrame " + ("name".equals(by) ? "called '" + want + "'" : "with '" + want + "' in its address")
                            + " was found within " + ErrorExplainer.seconds(a.waitMs) + ".", null, null,
                            "Check the iFrame's name or address, or switch to the frame that contains it first.");
                }
                page.waitForTimeout(100);
            }
        }
        try {
            frame.waitForLoadState(LoadState.DOMCONTENTLOADED, new Frame.WaitForLoadStateOptions().setTimeout(a.waitMs));
        } catch (TimeoutError ignored) { }
        notes.add("Now inside the iFrame " + frameName() + ".");
    }

    /** Inside the current frame first, then anywhere on the page. */
    private Frame findFrame(String by, String want) {
        List<Frame> order = new ArrayList<>();
        collect(frame, order);
        for (Frame f : page.frames()) if (!order.contains(f)) order.add(f);
        for (Frame f : order) {
            if (f == page.mainFrame()) continue;
            String name = f.name() == null ? "" : f.name();
            boolean hit = "name".equals(by) ? name.equals(want) || idOf(f).equals(want) : f.url().contains(want);
            if (hit) return f;
        }
        return null;
    }

    private static String idOf(Frame f) {
        try {
            ElementHandle e = f.frameElement();
            String id = e.getAttribute("id");
            return id == null ? "" : id;
        } catch (RuntimeException e) {
            return "";
        }
    }

    private static void collect(Frame f, List<Frame> out) {
        for (Frame c : f.childFrames()) {
            out.add(c);
            collect(c, out);
        }
    }

    private void switchTab(Action a) {
        String by = ActionPerformer.text(a, "by");
        long until = System.currentTimeMillis() + a.waitMs;
        while (true) {
            List<Page> tabs = context.pages();
            Page hit = null;
            switch (by) {
                case "title" -> {
                    String want = ActionPerformer.text(a, "title").toLowerCase(Locale.ROOT);
                    for (Page p : tabs) if (p.title().toLowerCase(Locale.ROOT).contains(want)) { hit = p; break; }
                }
                case "url" -> {
                    String want = ActionPerformer.text(a, "url");
                    for (Page p : tabs) if (p.url().contains(want)) { hit = p; break; }
                }
                default -> {
                    int n = parseInt(ActionPerformer.text(a, "index"), 1);
                    if (n >= 1 && n <= tabs.size()) hit = tabs.get(n - 1);
                }
            }
            if (hit != null) {
                use(hit);
                return;
            }
            if (System.currentTimeMillis() > until) {
                throw new CheckFailed("No matching tab was found within " + ErrorExplainer.seconds(a.waitMs) + ". There " + (tabs.size() == 1 ? "is 1 tab" : "are " + tabs.size() + " tabs") + " open.",
                        null, null, "Check the tab number, title or address. Tabs are counted from 1, in the order they opened.");
            }
            page.waitForTimeout(100);
        }
    }

    private void closeTab() {
        List<Page> tabs = context.pages();
        if (tabs.size() <= 1) throw new CheckFailed("This is the only tab, so it can't be closed.", null, null, "Remove this action, or open a new tab first.");
        int at = tabs.indexOf(page);
        page.close();
        List<Page> left = context.pages();
        use(left.get(Math.max(0, Math.min(left.size() - 1, at - 1))));
        notes.add("Closed the tab and went back to: " + page.url());
    }

    private Download needDownload() {
        if (download == null) {
            throw new CheckFailed("No file has been downloaded yet.", null, null, "Add Wait for Download just before the action that starts the download.");
        }
        return download;
    }

    private static byte[] bytes(Download d) {
        try {
            return Files.readAllBytes(d.path());
        } catch (IOException | RuntimeException e) {
            throw new CheckFailed("The downloaded file couldn't be read: " + ErrorExplainer.firstLine(e.getMessage()));
        }
    }

    private void verifyDownload(Action a) {
        Download d = needDownload();
        String check = ActionPerformer.text(a, "check");
        String expected = ActionPerformer.text(a, "expected");
        boolean not = Boolean.TRUE.equals(a.fields.get("not"));
        String name = d.suggestedFilename();
        byte[] b = "size_greater".equals(check) || "contains_text".equals(check) ? bytes(d) : null;
        boolean ok;
        String what, actual;
        switch (check) {
            case "name_contains" -> { ok = name.contains(expected); what = "the file name to contain '" + expected + "'"; actual = name; }
            case "size_greater" -> {
                long min = parseLong(expected);
                ok = b.length > min;
                what = "the file to be bigger than " + min + " bytes";
                actual = b.length + " bytes";
            }
            case "contains_text" -> {
                String text = new String(b, StandardCharsets.UTF_8);
                ok = text.contains(expected);
                what = "the file to contain '" + expected + "'";
                actual = text.length() > 300 ? text.substring(0, 300) + "…" : text;
            }
            default -> { ok = name.equals(expected); what = "the file name to be '" + expected + "'"; actual = name; }
        }
        if (ok == not) {
            throw new CheckFailed("Download check failed: expected " + (not ? "NOT " : "") + what + ", but it " + ("contains_text".equals(check) ? "doesn't." : "is " + actual + "."),
                    (not ? "not " : "") + expected, actual, null);
        }
    }

    // ------------------------------------------------------------------ network

    /** A plain address part (contained) or a pattern with * (the whole address must match it). */
    static boolean urlMatches(String url, String pattern) {
        String p = pattern.trim();
        if (!p.contains("*")) return url.contains(p);
        StringBuilder re = new StringBuilder();
        for (char c : p.toCharArray()) re.append(c == '*' ? ".*" : java.util.regex.Pattern.quote(String.valueOf(c)));
        return url.matches(re.toString());
    }

    private void waitNetwork(Action a, boolean answer) {
        String pattern = ActionPerformer.text(a, "url");
        String statusText = ActionPerformer.text(a, "status").trim();
        Integer status = statusText.isEmpty() ? null : parseInt(statusText, -1);
        long until = System.currentTimeMillis() + a.waitMs;
        while (true) {
            List<Net> log = answer ? responses : requests;
            int from = Math.min(answer ? responsesBefore : requestsBefore, log.size());
            Net seenOther = null;
            for (Net n : log.subList(from, log.size())) {
                if (!urlMatches(n.url(), pattern)) continue;
                if (status == null || n.status() == status) {
                    notes.add((answer ? "Answer: " : "Request: ") + n.method() + " " + n.url() + (answer ? " → " + n.status() : ""));
                    return;
                }
                seenOther = n;
            }
            if (System.currentTimeMillis() > until) {
                if (seenOther != null) {
                    throw new CheckFailed("An answer from " + seenOther.url() + " came back with status " + seenOther.status() + ", not " + status + ".",
                            String.valueOf(status), String.valueOf(seenOther.status()), null);
                }
                throw new CheckFailed("No " + (answer ? "answer from" : "request to") + " an address matching '" + pattern + "' within " + ErrorExplainer.seconds(a.waitMs) + ".",
                        null, null, "Put this right after the action that makes the page call the server, or raise its Extra wait.");
            }
            page.waitForTimeout(100);
        }
    }

    // ------------------------------------------------------------------ Wait Until Value

    private String waitUntilValue(Action a) {
        String id = ActionPerformer.text(a, "getAction");
        Action ref = stepActions.stream().filter(x -> id.equals(x.id)).findFirst()
                .orElseThrow(() -> new CheckFailed("The Get action to repeat isn't in this step any more."));
        String condition = ActionPerformer.text(a, "condition");
        String expected = ActionPerformer.text(a, "expected");
        long until = System.currentTimeMillis() + a.waitMs;
        String last = null;
        String lastError = null;
        int tries = 0;
        while (true) {
            tries++;
            Action once = vars.resolve(ref).action();
            once.waitMs = (int) Math.max(100, Math.min(once.waitMs, Math.min(5000, until - System.currentTimeMillis())));
            try {
                last = new ActionPerformer(page, frame, files, settings, testFiles).perform(once);
                lastError = null;
                if (valueMatches(last, condition, expected)) {
                    notes.add("The value matched after " + tries + " tr" + (tries == 1 ? "y" : "ies") + ".");
                    return last;
                }
            } catch (RuntimeException | AssertionError e) {
                lastError = ErrorExplainer.firstLine(e.getMessage());
            }
            if (System.currentTimeMillis() > until) {
                String want = switch (condition) {
                    case "contains" -> "contain '" + expected + "'";
                    case "matches" -> "match " + expected;
                    case "not_empty" -> "not be empty";
                    case "greater" -> "be more than " + expected;
                    case "less" -> "be less than " + expected;
                    default -> "be '" + expected + "'";
                };
                throw new CheckFailed("The value didn't " + want.replaceFirst("^be ", "become ") + " within " + ErrorExplainer.seconds(a.waitMs) + " (" + tries + " tries). "
                        + (lastError != null ? "The last try failed: " + lastError : "The last value was '" + last + "'."),
                        expected, last, "Raise the Extra wait, or check the Get action reads the right element.");
            }
            page.waitForTimeout(500);
        }
    }

    private static boolean valueMatches(String value, String condition, String expected) {
        String v = value == null ? "" : value;
        return switch (condition) {
            case "contains" -> v.contains(expected);
            case "matches" -> java.util.regex.Pattern.compile(expected).matcher(v).find();
            case "not_empty" -> !v.isBlank() && !"(nothing)".equals(v);
            case "greater" -> isNumber(v) && TableActions.number(v) > TableActions.number(expected);
            case "less" -> isNumber(v) && TableActions.number(v) < TableActions.number(expected);
            default -> v.equals(expected);
        };
    }

    private static boolean isNumber(String s) {
        try {
            TableActions.number(s);
            return true;
        } catch (CheckFailed e) {
            return false;
        }
    }

    // ------------------------------------------------------------------ checks that don't look at an element

    private void check(Action a) {
        boolean not = Boolean.TRUE.equals(a.fields.get("not"));
        String value = ActionPerformer.text(a, "value");
        String expected = ActionPerformer.text(a, "expected");
        long until = System.currentTimeMillis() + a.waitMs;
        while (true) {
            String[] outcome = outcome(a, value, expected); // {passes "true"/"false", what was wanted, what was found}
            boolean ok = Boolean.parseBoolean(outcome[0]) != not;
            if (ok) return;
            boolean network = a.type.equals("request_made") || a.type.equals("response_status_equals");
            if (!network || System.currentTimeMillis() > until) {
                throw new CheckFailed("Check failed: expected " + (not ? "NOT " : "") + outcome[1] + ", but " + outcome[2] + ".",
                        (not ? "not " : "") + expectedText(a, expected), actualText(outcome[2]), null);
            }
            page.waitForTimeout(100);
        }
    }

    private static String expectedText(Action a, String expected) {
        return switch (a.type) {
            case "number_between" -> ActionPerformer.text(a, "min") + " to " + ActionPerformer.text(a, "max");
            case "variable_is_empty" -> "empty";
            case "list_sorted" -> ActionPerformer.text(a, "order").equals("desc") ? "descending" : "ascending";
            default -> expected;
        };
    }

    private static String actualText(String found) {
        return found.replaceFirst("^(it is|it has|it's) ", "").replaceAll("^'(.*)'$", "$1");
    }

    private String[] outcome(Action a, String value, String expected) {
        String is = "it is '" + value + "'";
        return switch (a.type) {
            case "variable_equals" -> r(value.equals(expected), "the value to be '" + expected + "'", is);
            case "variable_not_equals" -> r(!value.equals(expected), "the value to be different from '" + expected + "'", is);
            case "variable_contains" -> r(value.contains(expected), "the value to contain '" + expected + "'", is);
            case "variable_matches" -> {
                try {
                    yield r(java.util.regex.Pattern.compile(expected).matcher(value).find(), "the value to match " + expected, is);
                } catch (java.util.regex.PatternSyntaxException e) {
                    throw new CheckFailed("This regex isn't valid: " + e.getDescription() + ".");
                }
            }
            case "variable_is_empty" -> r(value.isEmpty(), "the value to be empty", is);
            case "number_greater" -> r(TableActions.number(value) > TableActions.number(expected), "a number greater than " + expected, is);
            case "number_less" -> r(TableActions.number(value) < TableActions.number(expected), "a number less than " + expected, is);
            case "number_between" -> {
                double v = TableActions.number(value), lo = TableActions.number(ActionPerformer.text(a, "min")), hi = TableActions.number(ActionPerformer.text(a, "max"));
                yield r(v >= lo && v <= hi, "a number from " + ActionPerformer.text(a, "min") + " to " + ActionPerformer.text(a, "max"), is);
            }
            case "number_equals" -> {
                String tol = ActionPerformer.text(a, "tolerance").trim();
                double t = tol.isEmpty() ? 0 : Math.abs(TableActions.number(tol));
                yield r(Math.abs(TableActions.number(value) - TableActions.number(expected)) <= t + 1e-9,
                        "the number " + expected + (t > 0 ? " (give or take " + tol + ")" : ""), is);
            }
            case "list_contains" -> {
                List<String> l = TableActions.list(ActionPerformer.text(a, "list"));
                yield r(l.contains(expected), "the list to contain '" + expected + "'", "it has: " + String.join(", ", l));
            }
            case "list_length" -> {
                List<String> l = TableActions.list(ActionPerformer.text(a, "list"));
                yield r(String.valueOf(l.size()).equals(expected.trim()), expected + " items in the list", "it has " + l.size());
            }
            case "list_sorted" -> {
                List<String> l = TableActions.list(ActionPerformer.text(a, "list"));
                String broken = TableActions.sortProblem(l, "desc".equals(ActionPerformer.text(a, "order")), ActionPerformer.text(a, "compareAs"));
                yield r(broken == null, "the list to be in " + ("desc".equals(ActionPerformer.text(a, "order")) ? "descending" : "ascending") + " order",
                        broken == null ? "it is: " + String.join(", ", l) : broken.replaceFirst("^row", "item"));
            }
            case "download_name_equals", "download_name_contains" -> {
                String name = needDownload().suggestedFilename();
                boolean eq = a.type.endsWith("equals");
                yield r(eq ? name.equals(expected) : name.contains(expected), "the downloaded file's name to " + (eq ? "be '" : "contain '") + expected + "'", "it is '" + name + "'");
            }
            case "dialog_text_equals", "dialog_text_contains" -> {
                if (lastDialog == null) throw new CheckFailed("No dialog has opened yet, so there is no text to check.", null, null, "Put this after the action that opens the dialog.");
                boolean eq = a.type.endsWith("equals");
                String t = lastDialog.text();
                yield r(eq ? t.equals(expected) : t.contains(expected), "the dialog to say " + (eq ? "'" : "something with '") + expected + "'", "it said '" + t + "'");
            }
            case "request_made" -> {
                String method = ActionPerformer.text(a, "method");
                String countText = ActionPerformer.text(a, "count").trim();
                long n = requests.stream().filter(x -> urlMatches(x.url(), ActionPerformer.text(a, "url")) && ("ANY".equals(method) || method.isEmpty() || method.equalsIgnoreCase(x.method()))).count();
                String what = ("ANY".equals(method) || method.isEmpty() ? "a request" : "a " + method + " request") + " to an address matching '" + ActionPerformer.text(a, "url") + "'";
                yield countText.isEmpty() ? r(n >= 1, what, n == 0 ? "there was none in this step" : "there were " + n)
                        : r(String.valueOf(n).equals(countText), countText + " × " + what, "there " + (n == 1 ? "was 1" : "were " + n));
            }
            case "response_status_equals" -> {
                Net last = null;
                for (Net x : responses) if (urlMatches(x.url(), ActionPerformer.text(a, "url"))) last = x;
                yield last == null ? r(false, "an answer with status " + expected + " from an address matching '" + ActionPerformer.text(a, "url") + "'", "no answer from that address came in this step")
                        : r(String.valueOf(last.status()).equals(expected.trim()), "status " + expected, "it is " + last.status() + " (" + last.url() + ")");
            }
            default -> throw new IllegalArgumentException("Unknown check: " + a.type);
        };
    }

    private static String[] r(boolean passes, String wanted, String found) {
        return new String[]{String.valueOf(passes), wanted, found};
    }

    private static int parseInt(String s, int fallback) {
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static long parseLong(String s) {
        try {
            return Long.parseLong(s.trim());
        } catch (NumberFormatException e) {
            throw new CheckFailed("The size '" + s + "' isn't a whole number of bytes.");
        }
    }

    private static String blankToNull(String s) {
        return s == null || s.isEmpty() ? null : s;
    }
}
