package com.tcm.automation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tcm.automation.model.AutomationRun;
import com.tcm.automation.model.AutomationRun.ActionResult;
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

import static org.junit.jupiter.api.Assertions.*;

/** Part 2E: Run this step and Run from here (setup steps first), with data rows and Re-run failed. Skipped without Chromium. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT)
class RunPartTest {

    @DynamicPropertySource
    static void app(DynamicPropertyRegistry r) throws IOException {
        String dir = Files.createTempDirectory("sc-2e").toString();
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
    @Autowired Browsers browsers;
    @Autowired ObjectMapper mapper;

    private AutomationScript script;

    private static Locator loc(String type, String value) {
        Locator l = new Locator();
        l.type = type;
        l.value = value;
        return l;
    }

    private static Action a(String type, Locator l, Object... kv) {
        Action x = new Action();
        x.type = type;
        x.locator = l;
        x.waitMs = 5000;
        for (int i = 0; i < kv.length; i += 2) x.fields.put((String) kv[i], kv[i + 1]);
        return x;
    }

    private static Step step(String name, boolean setup, Action... actions) {
        Step s = new Step();
        s.name = name;
        s.setup = setup;
        s.actions = new ArrayList<>(Arrays.asList(actions));
        return s;
    }

    @BeforeEach
    void setUp() {
        Assumptions.assumeTrue(browsers.chromium().installed(), "Chromium isn't installed");
        String project = suites.createProject("u1", "Parts " + System.nanoTime()).getId();
        AutomationScript s = scripts.create("u1", "Tester", project, "Parts", null);
        // step 1 is a normal step that would fail; step 2 is the setup step; step 3 is the one we run on its own
        s = scripts.addStep("u1", "Tester", s.id, step("Would fail", false, a("open_url", null, "url", "/practice/nothing-here.html"),
                a("is_visible", loc("testid", "nothing"))));
        s = scripts.addStep("u1", "Tester", s.id, step("Open the leave form", true, a("open_url", null, "url", "/practice/leave.html")));
        s = scripts.addStep("u1", "Tester", s.id, step("Leave", false,
                a("fill", loc("label", "Days"), "text", "99"),
                a("fill", loc("label", "Days"), "text", "{{request_data.days}}"),
                a("click", loc("testid", "submit-leave"), "button", "left"),
                a("text_equals", loc("testid", "message"), "expected", "{{expected_data.message}}", "mode", "exact")));
        AutomationScript.DataTables d = new AutomationScript.DataTables();
        d.request.columns = new ArrayList<>(List.of("days"));
        d.request.rows = new ArrayList<>(List.of(new ArrayList<>(List.of("5")), new ArrayList<>(List.of("21"))));
        d.expected.columns = new ArrayList<>(List.of("message"));
        d.expected.rows = new ArrayList<>(List.of(new ArrayList<>(List.of("Request saved")), new ArrayList<>(List.of("Wrong on purpose"))));
        script = scripts.updateData("u1", "Tester", s.id, d);
    }

    private AutomationRun finished(String id) throws Exception {
        for (int i = 0; i < 1800; i++) {
            AutomationRun r = mapper.readValue(runs.json(id, "u1"), AutomationRun.class);
            if (r.status.finished() && !runs.isRunning(r.scriptId)) return r;
            Thread.sleep(100);
        }
        throw new AssertionError("the run never ended");
    }

    private static List<String> where(AutomationRun r) {
        return r.results.stream().filter(x -> x.permutation <= 1).map(x -> x.stepNumber + "." + x.actionNumber).toList();
    }

    @Test
    void runThisStep_runsOnlyThatStepAfterTheSetupSteps_withThePagesNumbers() throws Exception {
        String leave = script.steps.get(2).id;
        AutomationRun r = finished(runs.start("u1", "Tester", script.id, new RunService.RunOptions(List.of(1), null, null, leave, null)).id);
        assertEquals(Status.PASSED, r.status);
        assertEquals(List.of("2.1", "3.1", "3.2", "3.3", "3.4"), where(r), "setup step 2 first, then step 3; step 1 isn't run");
        assertEquals("step", r.scope);
        assertEquals("Only step 3 (Leave), after the setup steps", r.scopeLabel);
    }

    @Test
    void runFromHere_startsAtTheChosenAction_andReRunFailedKeepsThat() throws Exception {
        Step leave = script.steps.get(2);
        String from = leave.actions.get(1).id;
        AutomationRun r = finished(runs.start("u1", "Tester", script.id, new RunService.RunOptions(null, "BEFORE_AND_AFTER", null, leave.id, from)).id);
        assertEquals(List.of("2.1", "3.2", "3.3", "3.4"), where(r), "action 3.1 (the 99 days) isn't run");
        assertEquals(List.of(Status.PASSED, Status.FAILED), r.permutations.stream().map(p -> p.status).toList(), "row 2 expects the wrong message");
        assertEquals("From step 3 (Leave), action 2, after the setup steps", r.scopeLabel);
        assertEquals(2, r.results.get(0).screenshots.size(), "the run options still apply");

        AutomationRun again = finished(runs.rerunFailed("u1", "Tester", r.id).id);
        assertEquals(List.of(2), again.permutations.stream().map(p -> p.row).toList());
        assertEquals(from, again.fromActionId, "Re-run failed runs the same part");
        assertEquals(List.of("2.1", "3.2", "3.3", "3.4"), again.results.stream().map(x -> x.stepNumber + "." + x.actionNumber).toList());
        ActionResult message = again.results.get(3);
        assertEquals("Wrong on purpose", message.failure.expected);
    }

    @Test
    void problemsUseThePagesNumbers_andAnUnknownStepIsRefused() {
        Step leave = script.steps.get(2);
        leave.actions.get(3).fields.put("expected", "{{var.saved}}");
        leave.actions.add(0, a("get_text", loc("testid", "leave-balance"), "saveAs", "saved"));
        scripts.updateStep("u1", "Tester", script.id, leave.id, leave);
        AutomationScript now = scripts.owned(script.id, "u1");
        String fromThird = now.steps.get(2).actions.get(2).id;
        // starting after the action that saves the variable: the run can't start, and says where (as on the page)
        ValidationException e = assertThrows(ValidationException.class,
                () -> runs.start("u1", "Tester", script.id, new RunService.RunOptions(null, null, null, leave.id, fromThird)));
        var p = e.problems().get(0);
        assertEquals(3, p.stepNumber());
        assertEquals(5, p.actionNumber(), "action 5 on the page, though the run only has part of the step");
        assertTrue(p.message().contains("{{var.saved}}"), p.message());
        assertThrows(ValidationException.class, () -> runs.start("u1", "Tester", script.id, new RunService.RunOptions(null, null, null, "st-nope", null)));
    }
}
