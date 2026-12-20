package com.tcm.automation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tcm.automation.model.AutomationRun;
import com.tcm.automation.model.AutomationRun.ActionResult;
import com.tcm.automation.model.AutomationRun.ActionStatus;
import com.tcm.automation.model.AutomationRun.Status;
import com.tcm.automation.model.AutomationScript;
import com.tcm.automation.model.AutomationScript.Action;
import com.tcm.automation.model.AutomationScript.Locator;
import com.tcm.automation.model.AutomationScript.Step;
import com.tcm.automation.runner.Browsers;
import com.tcm.automation.service.RunService;
import com.tcm.automation.service.ScriptService;
import com.tcm.automation.service.ValidationException;
import com.tcm.service.SuiteService;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Real runs in a real browser against the practice site. Skipped automatically when Chromium isn't installed. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT)
class RunEngineIntegrationTest {

    private static final int WAIT = 30000;

    @DynamicPropertySource
    static void app(DynamicPropertyRegistry r) throws IOException {
        String dir = Files.createTempDirectory("sc-run").toString();
        int port;
        try (ServerSocket s = new ServerSocket(0)) {
            port = s.getLocalPort();
        }
        int chosen = port;
        r.add("tcm.data-dir", () -> dir);
        r.add("server.port", () -> chosen);
        r.add("tcm.automation.keep-runs", () -> 3);
    }

    @Autowired ScriptService scripts;
    @Autowired RunService runs;
    @Autowired SuiteService suites;
    @Autowired Browsers browsers;
    @Autowired ObjectMapper mapper;

    private String project;

    @BeforeEach
    void needsTheBrowser() {
        Assumptions.assumeTrue(browsers.chromium().installed(), "Chromium isn't installed");
        project = suites.createProject("u1", "Run tests " + System.nanoTime()).getId();
    }

    // ---- building scripts

    private static Locator loc(String type, String value) {
        Locator l = new Locator();
        l.type = type;
        l.value = value;
        return l;
    }

    private static Locator role(String role, String name) {
        Locator l = loc("role", name);
        l.role = role;
        return l;
    }

    private static Action a(String type, Locator l, Object... kv) {
        Action x = new Action();
        x.type = type;
        x.locator = l;
        x.waitMs = WAIT;
        for (int i = 0; i < kv.length; i += 2) x.fields.put((String) kv[i], kv[i + 1]);
        return x;
    }

    private static Action open(String page) {
        return a("open_url", null, "url", "/practice/" + page);
    }

    private static Action quick(Action x, int ms) {
        x.waitMs = ms;
        return x;
    }

    private static Action cont(Action x) {
        x.continueOnFailure = true;
        return x;
    }

    private static Step step(String name, Action... actions) {
        Step s = new Step();
        s.name = name;
        s.actions = new ArrayList<>(Arrays.asList(actions));
        return s;
    }

    private AutomationScript script(Step... steps) {
        AutomationScript s = scripts.create("u1", "Tester", project, "Script", null);
        for (Step st : steps) s = scripts.addStep("u1", "Tester", s.id, st);
        return s;
    }

    private AutomationRun finished(String id) throws Exception {
        for (int i = 0; i < 1800; i++) {
            AutomationRun r = read(id);
            if (r.status.finished() && !runs.isRunning(r.scriptId)) return r;
            Thread.sleep(100);
        }
        throw new AssertionError("the run never ended");
    }

    private AutomationRun read(String id) throws IOException {
        return mapper.readValue(runs.json(id, "u1"), AutomationRun.class);
    }

    private AutomationRun run(Step... steps) throws Exception {
        return finished(runs.start("u1", "Tester", script(steps).id).id);
    }

    private static List<ActionStatus> statuses(AutomationRun r) {
        return r.results.stream().map(x -> x.status).toList();
    }

    private static String problems(AutomationRun r) {
        StringBuilder b = new StringBuilder(String.valueOf(r.error));
        for (ActionResult x : r.results) if (x.failure != null) b.append("\n").append(x.stepNumber).append('.').append(x.actionNumber).append(' ').append(x.actionName).append(": ").append(x.failure.reason);
        return b.toString();
    }

    // ---- the tests

    @Test
    void everyActionAndAssertionWorksOnThePracticeSite() throws Exception {
        Locator name = loc("label", "Full name");
        Locator notes = loc("placeholder", "Anything else?");
        Locator offers = loc("testid", "news-offers");
        Locator product = loc("testid", "news-product");
        Locator country = loc("testid", "country");
        Locator hiddenOne = loc("testid", "never-shown");
        Locator logo = loc("alt", "Purple practice logo");
        Locator scroller = loc("testid", "end-of-page");
        Step forms = step("Forms",
                open("forms.html"),
                a("get_title", null, "saveAs", "pageTitle"),
                a("get_url", null),
                a("title_equals", null, "expected", "Forms – Practice site", "mode", "text"),
                a("title_equals", null, "expected", "^Forms", "mode", "regex"),
                a("url_equals", null, "expected", "/practice/forms.html", "mode", "text"),
                a("url_equals", null, "expected", "forms\\.html$", "mode", "regex"),
                a("get_input_value", name, "saveAs", "fullName"),
                a("value_equals", name, "expected", "Thandi Mokoena"),
                a("fill", name, "text", "Sipho Dlamini"),
                a("value_equals", name, "expected", "Sipho Dlamini"),
                a("clear", name),
                a("is_empty", name),
                a("type_slowly", name, "text", "Lindi", "delayMs", 10),
                a("press_key", name, "key", "Tab"),
                a("press_key", null, "key", "Shift+Tab"),
                a("focus", notes),
                a("hover", loc("testid", "save-choices")),
                a("is_checked", offers),
                a("uncheck", offers),
                a("is_checked", offers, "not", true),
                a("check", product),
                a("is_checked", product),
                a("select_option", country, "selectBy", "label", "values", "Botswana"),
                a("value_equals", country, "expected", "bw"),
                a("select_option", country, "selectBy", "value", "values", "za"),
                a("select_option", country, "selectBy", "index", "values", "3"),
                a("value_equals", country, "expected", "na"),
                a("is_hidden", hiddenOne),
                a("is_visible", hiddenOne, "not", true),
                a("wait_element", loc("testid", "late-message"), "state", "visible"),
                a("is_visible", loc("text", "This message appeared after 2 seconds")),
                a("is_disabled", loc("testid", "always-disabled")),
                a("is_disabled", loc("testid", "apply-code")),
                a("fill", loc("testid", "code"), "text", "SAVE10"),
                a("is_enabled", loc("testid", "apply-code")),
                a("click", role("button", "Apply code"), "button", "left", "clickCount", 1),
                a("text_equals", loc("testid", "code-result"), "expected", "Code applied: SAVE10", "mode", "exact"),
                a("text_equals", loc("testid", "code-result"), "expected", "code applied: save10", "mode", "ignore_case"),
                a("text_equals", loc("testid", "code-result"), "expected", "Code  applied:   SAVE10", "mode", "normalise"),
                a("text_equals", loc("testid", "code-result"), "expected", "SAVE\\d+$", "mode", "regex"),
                a("text_contains", loc("testid", "code-result"), "expected", "applied"),
                a("get_text", loc("testid", "code-result"), "saveAs", "result"),
                a("get_attribute", logo, "attribute", "width"),
                a("get_css", loc("testid", "code-result"), "property", "display"),
                a("get_count", loc("css", "input[name=news]")),
                a("count_equals", loc("css", "input[name=news]"), "expected", 2),
                a("has_attribute", logo, "name", "title"),
                a("has_attribute", logo, "name", "width", "value", "64"),
                a("upload_file", loc("testid", "upload"), "file", "sample-note.txt"),
                a("text_equals", loc("testid", "upload-result"), "expected", "Chosen: sample-note.txt", "mode", "exact"),
                a("double_click", role("heading", "Forms")),
                a("right_click", role("heading", "Forms")),
                a("click", role("link", "Go to the second page")),
                a("wait_url", null, "url", "**/second.html"),
                a("go_back", null),
                a("go_forward", null),
                a("reload", null));
        Step scroll = step("Scrolling",
                open("long.html"),
                a("scroll_page", null, "direction", "down", "amount", 400),
                a("scroll_page", null, "direction", "up", "amount", 100),
                a("scroll_page", null, "direction", "to_bottom"),
                a("scroll_page", null, "direction", "to_top"),
                a("scroll_into_view", scroller),
                quick(a("wait_time", null), 150));
        AutomationRun r = run(forms, scroll);
        assertEquals(Status.PASSED, r.status, problems(r));
        assertEquals(100, r.totals().passRate());
        Map<String, ActionResult> byVar = new java.util.HashMap<>();
        for (ActionResult x : r.results) if (x.variable != null) byVar.put(x.variable, x);
        assertEquals("Forms – Practice site", byVar.get("pageTitle").value);
        assertEquals("Thandi Mokoena", byVar.get("fullName").value);
        assertEquals("Code applied: SAVE10", byVar.get("result").value);
        assertTrue(r.results.stream().allMatch(x -> x.screenshots.size() == 1), "every action has a screenshot");
        byte[] png = runs.screenshot(r.id, "u1", r.results.get(0).screenshots.get(0).file).orElseThrow();
        assertEquals((byte) 0x89, png[0]);
        assertThrows(java.util.NoSuchElementException.class, () -> runs.screenshot(r.id, "u2", r.results.get(0).screenshots.get(0).file), "owner only");
        assertTrue(runs.screenshot(r.id, "u1", "../../secret.png").isEmpty());
        // Is Hidden on a hidden element has nothing on screen to box
        assertTrue(r.results.stream().filter(x -> "is_hidden".equals(x.type)).findFirst().orElseThrow().notes.contains("element not on screen"));
    }

    @Test
    void aFailureExplainsItself_skipsTheRest_andCollectsConsoleAndNetworkErrors() throws Exception {
        Step form = step("Leave form",
                open("leave.html"),
                a("fill", loc("label", "Days"), "text", "21"),
                a("click", role("button", "Submit")));
        Action text = cont(quick(a("text_equals", loc("testid", "message"), "expected", "You only have 15 days of annual leave left.", "mode", "exact",
                "customMessage", "The refusal message changed"), 3000));
        Locator save = role("button", "Save");
        save.exact = true;
        Step verify = step("Verify message", text, quick(a("click", save), 1500), a("reload", null));
        Step after = step("After", a("reload", null));
        AutomationRun r = run(form, verify, after);

        assertEquals(Status.FAILED, r.status);
        // the failed step skips the rest of itself, but the next step still runs (its Stop the run switch is off)
        assertEquals(List.of(ActionStatus.PASSED, ActionStatus.PASSED, ActionStatus.PASSED, ActionStatus.FAILED, ActionStatus.FAILED, ActionStatus.SKIPPED, ActionStatus.PASSED), statuses(r));
        assertEquals("Skipped – previous action failed", r.results.get(5).detail);
        assertEquals(67, r.totals().passRate());

        AutomationRun.Failure f = r.results.get(3).failure;
        assertEquals("Text did not match: expected 'You only have 15 days of annual leave left.' but found 'You only have 15 days of leave left.'.", f.reason);
        assertEquals("You only have 15 days of annual leave left.", f.expected);
        assertEquals("You only have 15 days of leave left.", f.actual);
        assertEquals("The refusal message changed", f.customMessage);
        assertEquals("getByTestId('message')", f.locator);
        assertEquals(1, f.matchCount);
        assertTrue(f.url.endsWith("/practice/leave.html"));
        assertEquals("Leave request – Practice site", f.title);
        assertNotNull(f.screenshot);
        assertEquals(r.results.get(2).screenshots.get(0).file, f.lastPassedScreenshot, "the last action that passed");
        assertTrue(f.technical.contains("Assertion") || f.technical.contains("expect"), f.technical);
        assertTrue(r.results.get(3).consoleErrors.stream().anyMatch(c -> c.contains("Leave request refused")), r.results.get(3).consoleErrors.toString());
        assertTrue(r.results.get(3).networkErrors.stream().anyMatch(c -> c.contains("/practice/api/leave") && c.contains("422")), r.results.get(3).networkErrors.toString());

        AutomationRun.Failure missing = r.results.get(4).failure;
        assertEquals("Element not found: no element matched getByRole('button', { name: 'Save', exact: true }) within 5 seconds.", missing.reason);
        assertEquals(0, missing.matchCount);
        assertEquals("A similar element was found: a button called 'Save request'. Turn off Exact match or change the name.", missing.suggestion);
        assertTrue(r.results.get(4).notes.contains("element not on screen"));
    }

    @Test
    void theOtherFailureReasonsComeOutRight() throws Exception {
        AutomationRun r = run(step("Forms", open("forms.html"),
                cont(quick(a("click", loc("testid", "always-disabled")), 1200)),
                cont(quick(a("click", loc("css", "input[name=news]")), 1200)),
                cont(quick(a("click", loc("testid", "never-shown")), 1200)),
                cont(quick(a("is_visible", loc("testid", "never-shown")), 500)),
                cont(quick(a("count_equals", loc("css", "input[name=news]"), "expected", 5), 500)),
                cont(quick(a("is_hidden", loc("testid", "full-name"), "customMessage", "Should be gone"), 500)),
                cont(quick(a("wait_element", loc("testid", "full-name"), "state", "hidden"), 500)),
                cont(quick(a("wait_url", null, "url", "**/never.html"), 500))));
        List<String> reasons = r.results.subList(1, r.results.size()).stream().map(x -> x.failure.reason).toList();
        assertEquals("Element is disabled: the button could not be clicked because it is disabled.", reasons.get(0));
        assertEquals("Too many matches: the locator matched 2 elements. Use a more specific locator or choose first / last / nth.", reasons.get(1));
        assertEquals("Element found but not visible: the element exists but is hidden.", reasons.get(2));
        assertEquals("Check failed: expected the element to be visible but it is hidden.", reasons.get(3));
        assertEquals("Count did not match: expected 5 but found 2.", reasons.get(4));
        assertEquals("Check failed: expected the element to be hidden but it is visible.", reasons.get(5));
        assertEquals("Timed out: the element did not reach that state within 5 seconds.", reasons.get(6));
        assertEquals("Timed out: the page's address did not match within 5 seconds.", reasons.get(7));
        assertEquals("Should be gone", r.results.get(6).failure.customMessage);
    }

    @Test
    void scrollingWhenThePageCantMoveFails() throws Exception {
        AutomationRun r = run(step("Scroll", open("long.html"),
                a("scroll_page", null, "direction", "to_bottom"),
                a("scroll_page", null, "direction", "down", "amount", 500)));
        assertEquals(Status.FAILED, r.status);
        assertEquals("Scroll did not move the page.", r.results.get(2).failure.reason);
    }

    @Test
    void aNotAssertionFailsWhenTheConditionIsTrue() throws Exception {
        AutomationRun r = run(step("Not", open("forms.html"), quick(a("is_visible", loc("testid", "full-name"), "not", true), 500)));
        assertEquals(Status.FAILED, r.status);
        assertEquals("Check failed: expected the element to be hidden but it is visible.", r.results.get(1).failure.reason);
    }

    @Test
    void stepRules_setupFirst_sharedBrowser_stopSwitch_disabled() throws Exception {
        Step setup = step("Login", open("login.html"), a("fill", loc("label", "Username"), "text", "tester"));
        setup.setup = true;
        Step keepsPage = step("Carries on", a("value_equals", loc("label", "Username"), "expected", "tester"));
        Step failing = step("Fails but carries on", quick(a("is_visible", loc("testid", "nope")), 300));
        failing.stopOnFailure = false;
        Step next = step("Still runs", a("reload", null));
        Action off = a("reload", null);
        off.enabled = false;
        next.actions.add(off);
        Step disabled = step("Disabled step", a("reload", null));
        disabled.enabled = false;
        AutomationRun r = run(keepsPage, setup, failing, next, disabled);
        assertEquals(List.of("Login", "Login", "Carries on", "Fails but carries on", "Still runs", "Still runs", "Disabled step"), r.results.stream().map(x -> x.stepName).toList());
        assertEquals(List.of(ActionStatus.PASSED, ActionStatus.PASSED, ActionStatus.PASSED, ActionStatus.FAILED, ActionStatus.PASSED, ActionStatus.SKIPPED, ActionStatus.SKIPPED), statuses(r), problems(r));
        assertEquals("Disabled", r.results.get(5).detail);
        assertEquals("Disabled", r.results.get(6).detail);
        assertEquals(List.of(), r.notes, "same settings, same browser");
        assertEquals("Chromium", r.browser);
    }

    @Test
    void differentBrowserSettingsOpenANewBrowserWithANote() throws Exception {
        Step one = step("Login", open("login.html"), a("fill", loc("label", "Username"), "text", "tester"));
        Step two = step("Wider", open("login.html"), a("is_empty", loc("label", "Username")));
        two.browser.width = 1000;
        AutomationRun r = run(one, two);
        assertEquals(Status.PASSED, r.status, problems(r));
        assertEquals(1, r.notes.size());
        assertTrue(r.notes.get(0).contains("Wider") && r.notes.get(0).contains("login/session was lost"), r.notes.get(0));
        assertTrue(r.results.get(2).notes.get(0).contains("login/session was lost"));
    }

    @Test
    void beforeAndAfterTakesTwoScreenshots() throws Exception {
        AutomationScript s = script(step("Shots", open("login.html")));
        scripts.update("u1", "Tester", s.id, new ScriptService.Details(null, null, null, null, AutomationScript.SHOTS_BEFORE_AND_AFTER, null));
        AutomationRun r = finished(runs.start("u1", "Tester", s.id).id);
        assertEquals(List.of("before", "after"), r.results.get(0).screenshots.stream().map(x -> x.when).toList());
    }

    @Test
    void dialogsFailTheActionUnlessTheOptionIsOn() throws Exception {
        AutomationRun r = run(step("Dialog", open("leave.html"), a("click", role("button", "Cancel request"))));
        assertEquals(Status.FAILED, r.status);
        assertEquals("A dialog was open: 'Are you sure?'. Add Accept Dialog or Dismiss Dialog.", r.results.get(1).failure.reason);
        assertTrue(r.results.get(1).failure.suggestion.contains("Accept Dialog or Dismiss Dialog"));

        Step quiet = step("Dialog", open("leave.html"), a("click", role("button", "Cancel request")), a("text_equals", loc("testid", "message"), "expected", "Request kept", "mode", "exact"));
        quiet.browser.options.disableDialogs = true;
        AutomationRun ok = run(quiet);
        assertEquals(Status.PASSED, ok.status, problems(ok));
        assertTrue(ok.results.get(1).notes.contains("A dialog was closed automatically: 'Are you sure?'"), ok.results.get(1).notes.toString());
    }

    @Test
    void stopCancelsInTheMiddleOfALongWait() throws Exception {
        AutomationScript s = script(step("Stops", open("login.html"), quick(a("wait_time", null), 120_000), a("reload", null)));
        String id = runs.start("u1", "Tester", s.id).id;
        assertThrows(ValidationException.class, () -> runs.start("u1", "Tester", s.id), "This script is already running");
        for (int i = 0; i < 1200 && read(id).results.get(1).status != ActionStatus.RUNNING; i++) Thread.sleep(50);
        assertEquals(ActionStatus.RUNNING, read(id).results.get(1).status);
        long t0 = System.currentTimeMillis();
        runs.stop("u1", id);
        AutomationRun r = finished(id);
        long took = System.currentTimeMillis() - t0;
        assertTrue(took < 15_000, "stopped in " + took + " ms");
        assertEquals(Status.CANCELLED, r.status);
        assertEquals(List.of(ActionStatus.PASSED, ActionStatus.CANCELLED, ActionStatus.CANCELLED), statuses(r));
        assertFalse(runs.isRunning(s.id));
    }

    @Test
    void deletingARunningScriptStopsItFirst() throws Exception {
        AutomationScript s = script(step("Stops", open("login.html"), quick(a("wait_time", null), 120_000)));
        String id = runs.start("u1", "Tester", s.id).id;
        for (int i = 0; i < 1200 && read(id).results.get(1).status != ActionStatus.RUNNING; i++) Thread.sleep(50);
        scripts.delete("u1", s.id);
        assertFalse(runs.isRunning(s.id));
        assertThrows(java.util.NoSuchElementException.class, () -> runs.json(id, "u1"), "the run went with it");
    }

    @Test
    void onlyTheNewestRunsAreKept() throws Exception {
        AutomationScript s = script(step("Short", a("open_url", null, "url", "about:blank")));
        String firstId = null;
        for (int i = 0; i < 4; i++) {
            String id = runs.start("u1", "Tester", s.id).id;
            if (i == 0) firstId = id;
            finished(id);
            Thread.sleep(20);
        }
        Thread.sleep(300);
        assertEquals(3, runs.summaries("u1", s.id).size());
        String gone = firstId;
        assertThrows(java.util.NoSuchElementException.class, () -> runs.json(gone, "u1"));
        assertEquals(4, runs.summaries("u1", s.id).get(0).number(), "numbers keep counting");
    }

    @Test
    void theSameFieldIsFoundById_Name_Css_andXpath_andFilledEachWay() throws Exception {
        AutomationRun r = run(step("Four ways",
                open("forms.html"),
                a("fill", loc("id", "fullName"), "text", "By ID"),
                a("value_equals", loc("name", "fullName"), "expected", "By ID"),
                a("fill", loc("name", "fullName"), "text", "By Name"),
                a("value_equals", loc("css", "#fullName"), "expected", "By Name"),
                a("fill", loc("css", "input[name=fullName]"), "text", "By CSS"),
                a("value_equals", loc("xpath", "//input[@id='fullName']"), "expected", "By CSS"),
                a("fill", loc("xpath", "//input[@name='fullName']"), "text", "By XPath"),
                a("value_equals", loc("id", "fullName"), "expected", "By XPath"),
                a("select_option", loc("name", "country"), "selectBy", "label", "values", "Botswana"),
                a("value_equals", loc("name", "country"), "expected", "bw"),
                quick(a("check", loc("name", "contact")), 1000)));
        // the last action has two radios named contact: Name behaves like every other type and reports too many matches
        List<ActionStatus> s = statuses(r);
        assertEquals(List.of(ActionStatus.PASSED), s.subList(0, s.size() - 1).stream().distinct().toList(), problems(r));
        ActionResult last = r.results.get(r.results.size() - 1);
        assertEquals(ActionStatus.FAILED, last.status);
        assertTrue(last.failure.reason.startsWith("Too many matches"), last.failure.reason);
        assertEquals("Name \"contact\"", last.failure.locator);
    }

    @Test
    void aNameThatIsntOnThePageExplainsItself() throws Exception {
        AutomationRun r = run(step("Missing", open("login.html"),
                a("fill", loc("name", "username"), "text", "tester"),
                a("is_checked", loc("name", "remember"), "not", true),
                quick(a("fill", loc("name", "nickname"), "text", "x"), 1000)));
        assertEquals(List.of(ActionStatus.PASSED, ActionStatus.PASSED, ActionStatus.PASSED, ActionStatus.FAILED), statuses(r), problems(r));
        AutomationRun.Failure f = r.results.get(3).failure;
        assertEquals("Element not found: no element matched Name \"nickname\" within 5 seconds.", f.reason);
        assertEquals(Integer.valueOf(0), f.matchCount);
    }

    @Test
    void aScriptWithProblemsDoesntStart() {
        AutomationScript s = script(step("Empty"));
        ValidationException e = assertThrows(ValidationException.class, () -> runs.start("u1", "Tester", s.id));
        assertEquals("Add at least one action", e.getMessage());
    }

    @Test
    void aFailedStepDoesNotStopTheNext_blockedActionsSayWhy_andAStopStepStopsTheRest() throws Exception {
        Step read = step("Read the id", open("leave.html"), quick(a("get_text", loc("testid", "no-such-id"), "saveAs", "employeeId"), 1500));
        Step use = step("Use the id", a("fill", loc("label", "Days"), "text", "{{var.employeeId}}"), a("reload", null));
        Step next = step("Carry on", a("reload", null));
        Step gate = step("Gate", quick(a("click", role("button", "No such button")), 1200));
        gate.stopOnFailure = true;
        Step after = step("After the gate", a("reload", null));
        AutomationRun r = run(read, use, next, gate, after);

        assertEquals(Status.FAILED, r.status);
        assertEquals(List.of(ActionStatus.PASSED, ActionStatus.FAILED, ActionStatus.BLOCKED, ActionStatus.BLOCKED, ActionStatus.PASSED, ActionStatus.FAILED,
                ActionStatus.SKIPPED), statuses(r));
        String why = "Needs {{var.employeeId}}, which Step 1 · Action 2 (Get Text) should have saved, but it failed.";
        assertEquals(why, r.results.get(2).detail);
        assertEquals(why, r.results.get(3).detail, "the rest of the step is blocked too");
        assertEquals("Stopped: step Gate failed", r.results.get(6).detail);
        assertEquals(2, r.totals().blocked());
        assertEquals("Waited 5 s (the default) for getByRole('button', { name: 'No such button' }) to be visible and enabled", r.results.get(5).failure.waited);
        assertEquals("Waited 5 s (the default) for getByTestId('no-such-id') to be there", r.results.get(1).failure.waited);
    }

    @Test
    void checksGoOnAsSoonAsTheyPass_evenWithAOneMinuteWait() throws Exception {
        Step st = step("Quick checks", open("forms.html"),
                quick(a("is_visible", loc("testid", "never-shown"), "not", true), 60_000),
                quick(a("is_hidden", loc("testid", "never-shown")), 60_000),
                quick(a("is_visible", loc("testid", "late-message")), 60_000));
        AutomationRun r = run(st);
        assertEquals(Status.PASSED, r.status, problems(r));
        assertTrue(r.results.get(1).durationMs < 5_000, "NOT passes at once: " + r.results.get(1).durationMs);
        assertTrue(r.results.get(2).durationMs < 5_000, "Is Hidden passes at once: " + r.results.get(2).durationMs);
        assertTrue(r.results.get(3).durationMs < 10_000, "waits only until the late message shows: " + r.results.get(3).durationMs);
    }
}
