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
import com.tcm.automation.service.SampleScripts;
import com.tcm.automation.service.ScriptService;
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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/** Part 2C against the practice site: dialogs, frames, tabs and downloads. Skipped when Chromium isn't installed. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT)
class DialogsFramesDownloadsTest {

    @DynamicPropertySource
    static void app(DynamicPropertyRegistry r) throws IOException {
        String dir = Files.createTempDirectory("sc-2c").toString();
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
    @Autowired Browsers browsers;
    @Autowired ObjectMapper mapper;

    @BeforeEach
    void needsTheBrowser() {
        Assumptions.assumeTrue(browsers.chromium().installed(), "Chromium isn't installed");
    }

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
        x.waitMs = 5000;
        for (int i = 0; i < kv.length; i += 2) x.fields.put((String) kv[i], kv[i + 1]);
        return x;
    }

    private AutomationRun run(Action... actions) throws Exception {
        String project = suites.createProject("u1", "2C " + System.nanoTime()).getId();
        Step st = new Step();
        st.name = "Main";
        st.actions = new ArrayList<>(List.of(actions));
        AutomationScript s = scripts.create("u1", "Tester", project, "Script", null);
        s = scripts.addStep("u1", "Tester", s.id, st);
        return finished(runs.start("u1", "Tester", s.id).id);
    }

    private AutomationRun finished(String id) throws Exception {
        for (int i = 0; i < 1800; i++) {
            AutomationRun r = mapper.readValue(runs.json(id, "u1"), AutomationRun.class);
            if (r.status.finished() && !runs.isRunning(r.scriptId)) return r;
            Thread.sleep(100);
        }
        throw new AssertionError("the run never ended");
    }

    private static String why(AutomationRun r) {
        return r.results.stream().filter(x -> x.failure != null).map(x -> x.actionNumber + " " + x.actionName + ": " + x.failure.reason).collect(Collectors.joining("\n"));
    }

    private AutomationRun sample(String project, String name) throws Exception {
        AutomationScript s = scripts.inProject("u1", project).stream().filter(x -> name.equals(x.name)).findFirst().orElseThrow();
        return finished(runs.start("u1", "Tester", s.id).id);
    }

    @Test
    void theThreeSamplesPass_promptTypedAndSubmitted_nestedFrames_newTab_andDownloadsSaved() throws Exception {
        String project = samples.add("u1", "Tester");

        AutomationRun alerts = sample(project, SampleScripts.ALERTS);
        assertEquals(Status.PASSED, alerts.status, why(alerts));
        ActionResult typed = alerts.results.stream().filter(x -> "You typed: Thandi".equals(String.valueOf(x.summary).replaceAll(".* = ", ""))).findFirst().orElseThrow();
        assertEquals(ActionStatus.PASSED, typed.status, "the page shows the text typed into the prompt");
        assertEquals("What is your name?", alerts.results.get(8).value, "Get Dialog Text read the question");
        assertTrue(alerts.results.get(9).notes.stream().anyMatch(n -> n.contains("accepted with the text 'Thandi'")) || alerts.results.get(7).notes.stream().anyMatch(n -> n.contains("accepted with the text 'Thandi'")),
                "the result says what was typed");

        AutomationRun frames = sample(project, SampleScripts.FRAMES);
        assertEquals(Status.PASSED, frames.status, why(frames));
        assertTrue(frames.results.get(4).notes.stream().anyMatch(n -> n.startsWith("Inside the iFrame inner")), frames.results.get(4).notes.toString());
        assertTrue(frames.results.stream().anyMatch(x -> "close_tab".equals(x.type) && x.status == ActionStatus.PASSED));

        AutomationRun downloads = sample(project, SampleScripts.DOWNLOADS);
        assertEquals(Status.PASSED, downloads.status, why(downloads));
        List<AutomationRun.RunFile> saved = downloads.results.stream().flatMap(x -> x.files.stream()).toList();
        assertEquals(List.of("report.csv", "notes-from-the-practice-site.txt"), saved.stream().map(AutomationRun.RunFile::name).toList());
        String csv = new String(runs.runFile(downloads.id, "u1", saved.get(0).file()).orElseThrow(), StandardCharsets.UTF_8);
        assertTrue(csv.contains("Priya Naidoo"), "the saved file can be opened from the results");
        assertTrue(runs.runFile(downloads.id, "u1", "../" + saved.get(0).file()).isEmpty());
        assertThrows(java.util.NoSuchElementException.class, () -> runs.runFile(downloads.id, "someone-else", saved.get(0).file()));
    }

    @Test
    void anUnhandledDialogFailsWithTheClearMessage() throws Exception {
        Action click = a("click", role("button", "Show confirm"), "button", "left");
        AutomationRun r = run(a("open_url", null, "url", "/practice/dialogs.html"), click);
        assertEquals(ActionStatus.FAILED, r.results.get(1).status);
        assertEquals("A dialog was open: 'Do you want to continue?'. Add Accept Dialog or Dismiss Dialog.", r.results.get(1).failure.reason);
    }

    @Test
    void acceptDialogBeforeTheClickAlsoWorks_andAWrongDownloadNameFailsWithExpectedAndActual() throws Exception {
        AutomationRun r = run(a("open_url", null, "url", "/practice/dialogs.html"),
                a("accept_dialog", null, "promptText", "Lindi"),
                a("click", role("button", "Show prompt"), "button", "left"),
                a("text_equals", loc("testid", "dialog-result"), "expected", "You typed: Lindi", "mode", "exact"),
                a("open_url", null, "url", "/practice/downloads.html"),
                a("wait_download", null),
                a("click", role("link", "Download the report"), "button", "left"),
                a("verify_download", null, "check", "name_equals", "expected", "other.csv"));
        assertEquals(List.of(ActionStatus.PASSED, ActionStatus.PASSED, ActionStatus.PASSED, ActionStatus.PASSED, ActionStatus.PASSED, ActionStatus.PASSED,
                ActionStatus.PASSED, ActionStatus.FAILED), r.results.stream().map(x -> x.status).toList(), why(r));
        AutomationRun.Failure f = r.results.get(7).failure;
        assertEquals("other.csv", f.expected);
        assertEquals("report.csv", f.actual);
    }

    @Test
    void anElementInsideAnIFrameGetsTheSwitchToIFrameSuggestion() throws Exception {
        Action click = a("click", role("button", "Inner button"), "button", "left");
        click.waitMs = 1500;
        AutomationRun r = run(a("open_url", null, "url", "/practice/frames.html"), a("wait_element", loc("css", "#outerFrame"), "state", "visible"), click);
        assertEquals(ActionStatus.FAILED, r.results.get(2).status);
        assertEquals("The element is inside an iFrame – add 'Switch to iFrame' first.", r.results.get(2).failure.suggestion);
    }
}
