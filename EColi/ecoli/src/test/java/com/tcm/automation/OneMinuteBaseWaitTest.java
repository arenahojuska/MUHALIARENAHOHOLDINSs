package com.tcm.automation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tcm.automation.model.AutomationRun;
import com.tcm.automation.model.AutomationRun.ActionResult;
import com.tcm.automation.model.AutomationRun.ActionStatus;
import com.tcm.automation.model.AutomationScript;
import com.tcm.automation.model.AutomationScript.Action;
import com.tcm.automation.model.AutomationScript.Locator;
import com.tcm.automation.model.AutomationScript.Step;
import com.tcm.automation.runner.Browsers;
import com.tcm.automation.service.RunService;
import com.tcm.automation.service.ScriptService;
import com.tcm.service.SuiteService;
import org.junit.jupiter.api.Assumptions;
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

/**
 * The real 1-minute base wait, in real time (about 2.5 minutes), on the practice page late.html, where one button
 * appears after 20 s and one after 70 s. The other tests use a 5-second base (src/test/resources/config).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT)
class OneMinuteBaseWaitTest {

    @DynamicPropertySource
    static void app(DynamicPropertyRegistry r) throws IOException {
        String dir = Files.createTempDirectory("sc-wait").toString();
        int port;
        try (ServerSocket s = new ServerSocket(0)) {
            port = s.getLocalPort();
        }
        int chosen = port;
        r.add("tcm.data-dir", () -> dir);
        r.add("server.port", () -> chosen);
        r.add("stepcraft.wait.base-ms", () -> 60_000);
    }

    @Autowired ScriptService scripts;
    @Autowired RunService runs;
    @Autowired SuiteService suites;
    @Autowired Browsers browsers;
    @Autowired ObjectMapper mapper;

    private static Action open() {
        Action a = new Action();
        a.type = "open_url";
        a.fields.put("url", "/practice/late.html");
        return a;
    }

    private static Action click(String testId, int extraMs) {
        Action a = new Action();
        a.type = "click";
        Locator l = new Locator();
        l.type = "testid";
        l.value = testId;
        a.locator = l;
        a.fields.put("button", "left");
        a.extraWaitMs = extraMs;
        a.waitMs = 1_000; // ignored: the server sets 1 min + extra
        return a;
    }

    private static Step step(String name, Action... actions) {
        Step s = new Step();
        s.name = name;
        s.actions = new ArrayList<>(List.of(actions));
        return s;
    }

    @Test
    void aButtonAfter70sNeedsExtraWait_oneAfter20sDoesnt_andAFailedStepDoesntStopTheNext() throws Exception {
        Assumptions.assumeTrue(browsers.chromium().installed(), "Chromium isn't installed");
        String project = suites.createProject("u1", "Waits " + System.nanoTime()).getId();
        AutomationScript s = scripts.create("u1", "Tester", project, "Late buttons", null);
        s = scripts.addStep("u1", "Tester", s.id, step("70 s without extra", open(), click("after-70", 0)));
        s = scripts.addStep("u1", "Tester", s.id, step("20 s without extra", open(), click("after-20", 0)));
        s = scripts.addStep("u1", "Tester", s.id, step("70 s with 20 s extra", open(), click("after-70", 20_000)));
        assertEquals(List.of(60_000, 60_000, 80_000), s.steps.stream().map(st -> st.actions.get(1).waitMs).toList());

        String id = runs.start("u1", "Tester", s.id).id;
        AutomationRun r = null;
        for (int i = 0; i < 4000; i++) {
            r = mapper.readValue(runs.json(id, "u1"), AutomationRun.class);
            if (r.status.finished() && !runs.isRunning(r.scriptId)) break;
            Thread.sleep(100);
        }
        assertTrue(r.status.finished(), "the run ended");
        List<ActionResult> clicks = r.results.stream().filter(x -> "click".equals(x.type)).toList();
        assertEquals(3, clicks.size(), "every step ran, although the first one failed");

        ActionResult failed = clicks.get(0);
        assertEquals(ActionStatus.FAILED, failed.status);
        assertEquals("Waited 1 min (the default) for getByTestId('after-70') to be visible and enabled", failed.failure.waited);
        assertTrue(failed.durationMs >= 59_000 && failed.durationMs < 75_000, "it waited the full minute: " + failed.durationMs);

        ActionResult early = clicks.get(1);
        assertEquals(ActionStatus.PASSED, early.status, "a button after 20 s passes with no extra wait");
        assertTrue(early.durationMs < 40_000, "it went on as soon as the button was there, not after a minute: " + early.durationMs);

        ActionResult late = clicks.get(2);
        assertEquals(ActionStatus.PASSED, late.status, "a button after 70 s passes with 20,000 ms extra");
        assertTrue(late.durationMs >= 60_000 && late.durationMs < 80_000, "it went on when the button came: " + late.durationMs);
    }
}
