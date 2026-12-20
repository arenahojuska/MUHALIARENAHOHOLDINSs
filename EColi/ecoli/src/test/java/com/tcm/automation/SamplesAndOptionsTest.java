package com.tcm.automation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.microsoft.playwright.Page;
import com.tcm.automation.model.AutomationRun;
import com.tcm.automation.model.AutomationRun.ActionResult;
import com.tcm.automation.model.AutomationRun.ActionStatus;
import com.tcm.automation.model.AutomationRun.Status;
import com.tcm.automation.model.AutomationScript;
import com.tcm.automation.model.AutomationScript.Action;
import com.tcm.automation.model.AutomationScript.Locator;
import com.tcm.automation.model.AutomationScript.Step;
import com.tcm.automation.runner.BrowserSession;
import com.tcm.automation.runner.Browsers;
import com.tcm.automation.runner.LocatorTester;
import com.tcm.automation.service.RunService;
import com.tcm.automation.service.SampleScripts;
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
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** The sample scripts, Dry run, Test locator and the browser options, with a real browser. Skipped without Chromium. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT)
class SamplesAndOptionsTest {

    @DynamicPropertySource
    static void app(DynamicPropertyRegistry r) throws IOException {
        String dir = Files.createTempDirectory("sc-samples").toString();
        int port;
        try (ServerSocket s = new ServerSocket(0)) {
            port = s.getLocalPort();
        }
        int chosen = port;
        r.add("tcm.data-dir", () -> dir);
        r.add("server.port", () -> chosen);
    }

    @Autowired ScriptService scripts;
    @Autowired RunService runs;
    @Autowired SuiteService suites;
    @Autowired SampleScripts samples;
    @Autowired LocatorTester tester;
    @Autowired Browsers browsers;
    @Autowired ObjectMapper mapper;

    @BeforeEach
    void needsTheBrowser() {
        Assumptions.assumeTrue(browsers.chromium().installed(), "Chromium isn't installed");
    }

    private AutomationRun finished(String id) throws Exception {
        for (int i = 0; i < 1800; i++) {
            AutomationRun r = mapper.readValue(runs.json(id, "u1"), AutomationRun.class);
            if (r.status.finished() && !runs.isRunning(r.scriptId)) return r;
            Thread.sleep(100);
        }
        throw new AssertionError("the run never ended");
    }

    private static String failures(AutomationRun r) {
        StringBuilder b = new StringBuilder(String.valueOf(r.error));
        for (ActionResult x : r.results) if (x.failure != null) b.append('\n').append(x.actionName).append(": ").append(x.failure.reason);
        return b.toString();
    }

    private AutomationScript sample(String project, String name) {
        return scripts.inProject("u1", project).stream().filter(s -> name.equals(s.name)).findFirst().orElseThrow();
    }

    @Test
    void theSamplesBehaveAsDescribed() throws Exception {
        String project = samples.add("u1", "Tester");
        assertEquals(project, samples.add("u1", "Tester"), "the project is reused");
        assertEquals(SampleScripts.NAMES.size(), scripts.inProject("u1", project).size(), "and nothing is added twice");

        AutomationRun bankRun = finished(runs.start("u1", "Tester", sample(project, SampleScripts.OBJECT_BANK).id).id);
        assertEquals(Status.PASSED, bankRun.status, failures(bankRun));
        assertTrue(bankRun.results.stream().filter(x -> x.summary != null && x.summary.startsWith("Object Bank \"")).count() >= 6, "uses the Object Bank");

        AutomationRun vars = finished(runs.start("u1", "Tester", sample(project, SampleScripts.VARIABLES).id).id);
        assertEquals(Status.PASSED, vars.status, failures(vars));
        assertEquals(3, vars.permutations.size(), "once per Request Data row");
        assertTrue(vars.results.stream().anyMatch(x -> x.used.stream().anyMatch(u -> u.template().contains("{{var.askedDays}}") && u.value().contains("21 days of Sick"))),
                "a saved variable is used later");

        AutomationRun login = finished(runs.start("u1", "Tester", sample(project, SampleScripts.LOGIN).id).id);
        assertEquals(Status.PASSED, login.status, failures(login));

        AutomationRun forms = finished(runs.start("u1", "Tester", sample(project, SampleScripts.FORMS).id).id);
        assertEquals(Status.PASSED, forms.status, failures(forms));
        assertTrue(forms.results.size() > 30, "uses many actions");
        assertTrue(forms.results.stream().anyMatch(x -> "is_visible".equals(x.type) && x.summary.contains("never-shown") && x.status == ActionStatus.PASSED), "NOT on a hidden element");

        AutomationRun fails = finished(runs.start("u1", "Tester", sample(project, SampleScripts.FAILS).id).id);
        assertEquals(Status.FAILED, fails.status);
        List<ActionStatus> st = fails.results.stream().map(x -> x.status).toList();
        assertEquals(List.of(ActionStatus.PASSED, ActionStatus.PASSED, ActionStatus.PASSED, ActionStatus.PASSED, ActionStatus.FAILED, ActionStatus.FAILED, ActionStatus.SKIPPED, ActionStatus.PASSED), st, "the step after the failed one still runs");
        ActionResult text = fails.results.get(4);
        assertTrue(text.failure.reason.startsWith("Text did not match"), text.failure.reason);
        assertFalse(text.consoleErrors.isEmpty(), "console errors are captured");
        assertFalse(text.networkErrors.isEmpty(), "failed requests are captured");
        assertEquals("You only have 15 days of leave left.", text.failure.actual);
        assertTrue(fails.results.get(5).failure.reason.startsWith("Element not found"));
        assertTrue(fails.results.get(5).failure.suggestion.contains("Save request"), fails.results.get(5).failure.suggestion);
        assertEquals(fails.results.get(3).screenshots.get(0).file, text.failure.lastPassedScreenshot);
    }

    private static Locator loc(String type, String value) {
        Locator l = new Locator();
        l.type = type;
        l.value = value;
        return l;
    }

    private static Action act(String type, Locator l, Object... kv) {
        Action a = new Action();
        a.type = type;
        a.locator = l;
        for (int i = 0; i < kv.length; i += 2) a.fields.put((String) kv[i], kv[i + 1]);
        return a;
    }

    private AutomationScript script(String project, Action... actions) {
        AutomationScript s = scripts.create("u1", "Tester", project, "Check", null);
        Step st = new Step();
        st.name = "Main";
        st.actions = new ArrayList<>(List.of(actions));
        return scripts.addStep("u1", "Tester", s.id, st);
    }

    @Test
    void aDryRunListsProblemsWithoutOpeningABrowser() throws Exception {
        String project = suites.createProject("u1", "Dry " + System.nanoTime()).getId();
        AutomationScript good = script(project, act("open_url", null, "url", "/practice/login.html"));
        AutomationRun ok = runs.dryRun("u1", "Tester", good.id);
        assertTrue(ok.dryRun);
        assertEquals(Status.PASSED, ok.status);
        assertEquals(List.of(), ok.results, "nothing ran");
        assertNotNull(runs.summaries("u1", good.id).get(0));
        assertTrue(runs.lastRun(good.id).isEmpty(), "a dry run doesn't colour the dot");

        AutomationScript bad = scripts.create("u1", "Tester", project, "Empty", null);
        AutomationRun none = runs.dryRun("u1", "Tester", bad.id);
        assertEquals(Status.FAILED, none.status);
        assertEquals("Add at least one action", none.problems.get(0).message());

        // A script that was fine when saved, then broken behind the app's back, is reported with step, action and field
        AutomationScript broken = script(project, act("click", loc("label", "Name")), act("reload", null));
        scripts.owned(broken.id, "u1").steps.get(0).actions.get(0).locator.value = " ";
        scripts.owned(broken.id, "u1").steps.get(0).actions.get(1).extraWaitMs = -1;
        AutomationRun r = runs.dryRun("u1", "Tester", broken.id);
        assertEquals(Status.FAILED, r.status);
        assertEquals(2, r.problems.size());
        ValidationException.Problem p = r.problems.get(0);
        assertEquals(1, p.stepNumber());
        assertEquals(1, p.actionNumber());
        assertEquals("locator.value", p.field());
        assertEquals("extraWaitMs", r.problems.get(1).field());
    }

    @Test
    void testLocatorCountsWhatMatches_afterRunningTheEarlierActions() {
        String project = suites.createProject("u1", "Locators " + System.nanoTime()).getId();
        Locator many = loc("css", "input[name=news]");
        Locator one = loc("testid", "full-name");
        Locator none = loc("testid", "nope");
        AutomationScript s = script(project, act("open_url", null, "url", "/practice/forms.html"), act("click", one), act("click", many), act("click", none));
        Step st = s.steps.get(0);

        LocatorTester.Result r = tester.test(s, st, 1);
        assertEquals("1 element matches", r.message());
        assertNotNull(r.image());
        LocatorTester.Result two = tester.test(s, st, 2);
        assertEquals(2, two.count());
        assertEquals("2 elements match \u2013 choose first, last or nth", two.message());

        // An earlier action that can't work stops it, and says which one: clicking two elements at once can't work
        st.actions.get(3).waitMs = 300;
        String m = tester.test(s, st, 3).message();
        assertTrue(m.startsWith("Couldn't get to this point: action 3 (Click) failed \u2013 Too many matches"), m);

        // With that action switched off it gets there, and nothing matches
        st.actions.get(2).enabled = false;
        assertEquals("0 elements match", tester.test(s, st, 3).message());
    }

    @Test
    void testLocatorRunsSetupStepsFirst() {
        String project = suites.createProject("u1", "Setup " + System.nanoTime()).getId();
        AutomationScript s = script(project, act("open_url", null, "url", "/practice/login.html"));
        s.steps.get(0).setup = true;
        s = scripts.updateStep("u1", "Tester", s.id, s.steps.get(0).id, mapper.convertValue(s.steps.get(0), Step.class));
        Step second = new Step();
        second.name = "Second";
        second.actions = new ArrayList<>(List.of(act("click", loc("label", "Username"))));
        s = scripts.addStep("u1", "Tester", s.id, second);
        assertEquals("1 element matches", tester.test(s, s.steps.get(1), 0).message());
    }

    private String evaluateWith(AutomationScript.Browser b, String js) {
        Browsers.Started started = Browsers.start();
        BrowserSession session = null;
        try {
            session = BrowserSession.open(started.playwright(), b);
            Page page = session.page();
            page.navigate("http://localhost:" + port() + "/practice/index.html");
            return String.valueOf(page.evaluate(js));
        } finally {
            if (session != null) session.close();
            started.playwright().close();
        }
    }

    @org.springframework.beans.factory.annotation.Value("${server.port}")
    int serverPort;

    private int port() {
        return serverPort;
    }

    @Test
    void chromeAndEdgeRunWhenInstalled() throws Exception {
        String project = suites.createProject("u1", "Browsers " + System.nanoTime()).getId();
        for (String type : List.of("chrome", "msedge")) {
            Assumptions.assumeTrue(browsers.missing(type) == null, type + " isn't installed");
            AutomationScript s = script(project, act("open_url", null, "url", "/practice/login.html"), act("is_visible", loc("label", "Username")));
            Step st = mapper.convertValue(s.steps.get(0), Step.class);
            st.browser.type = type;
            scripts.updateStep("u1", "Tester", s.id, st.id, st);
            AutomationRun r = finished(runs.start("u1", "Tester", s.id).id);
            assertEquals(Status.PASSED, r.status, failures(r));
            assertEquals(type.equals("chrome") ? "Google Chrome" : "Microsoft Edge", r.browser);
        }
    }

    @Test
    void browserOptionsReallyApply() {
        AutomationScript.Browser plain = new AutomationScript.Browser();
        AutomationScript.Browser geo = new AutomationScript.Browser();
        geo.options.disableGeolocation = true;
        String query = "navigator.permissions.query({ name: 'geolocation' }).then(p => p.state)";
        assertNotEquals("granted", evaluateWith(plain, query));
        String code = "new Promise(r => navigator.geolocation.getCurrentPosition(() => r('got it'), e => r('error ' + e.code), { timeout: 3000 }))";
        assertEquals("error 1", evaluateWith(geo, code), "1 means permission denied");

        AutomationScript.Browser ads = new AutomationScript.Browser();
        ads.options.blockAds = true;
        String fetch = "fetch('https://stats.g.doubleclick.net/x', { mode: 'no-cors' }).then(() => 'loaded', e => 'blocked')";
        assertEquals("blocked", evaluateWith(ads, fetch));

        AutomationScript.Browser notes = new AutomationScript.Browser();
        notes.options.disableNotifications = true;
        notes.options.disableInfobars = true;
        notes.options.disablePasswordManager = true;
        assertNotEquals("granted", evaluateWith(notes, "navigator.permissions.query({ name: 'notifications' }).then(p => p.state)"));
    }
}
