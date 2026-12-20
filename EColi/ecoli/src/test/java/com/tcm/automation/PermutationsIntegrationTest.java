package com.tcm.automation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tcm.automation.model.AutomationRun;
import com.tcm.automation.model.AutomationRun.ActionResult;
import com.tcm.automation.model.AutomationRun.ActionStatus;
import com.tcm.automation.model.AutomationRun.Status;
import com.tcm.automation.model.AutomationScript;
import com.tcm.automation.model.AutomationScript.Action;
import com.tcm.automation.model.AutomationScript.DataTables;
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

/** Data rows and variables in real runs against the practice site. Skipped automatically when Chromium isn't installed. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT)
class PermutationsIntegrationTest {

    @DynamicPropertySource
    static void app(DynamicPropertyRegistry r) throws IOException {
        String dir = Files.createTempDirectory("sc-perm").toString();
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

    private String project;

    @BeforeEach
    void needsTheBrowser() {
        Assumptions.assumeTrue(browsers.chromium().installed(), "Chromium isn't installed");
        project = suites.createProject("u1", "Permutations " + System.nanoTime()).getId();
    }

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

    private static List<List<String>> rows(String... cells) {
        List<List<String>> out = new ArrayList<>();
        for (String c : cells) out.add(new ArrayList<>(Arrays.asList(c.split("\\|", -1))));
        return out;
    }

    /** The leave form: row 2 expects the wrong message, so it fails on purpose. */
    private AutomationScript leaveScript() {
        Locator role = loc("role", "Submit");
        role.role = "button";
        Step st = new Step();
        st.name = "Leave";
        st.actions = new ArrayList<>(List.of(
                a("open_url", null, "url", "/practice/leave.html"),
                a("get_text", loc("testid", "leave-balance"), "saveAs", "balance"),
                a("select_option", loc("label", "Leave type"), "selectBy", "label", "values", "{{request_data.leaveType}}"),
                a("fill", loc("label", "Days"), "text", "{{request_data.days}}"),
                a("click", role, "button", "left"),
                a("text_equals", loc("testid", "message"), "expected", "{{expected_data.message}}", "mode", "exact"),
                a("text_equals", loc("testid", "leave-balance"), "expected", "{{var.balance}}", "mode", "exact")));
        AutomationScript s = scripts.create("u1", "Tester", project, "Leave rows", null);
        s = scripts.addStep("u1", "Tester", s.id, st);
        DataTables d = new DataTables();
        d.request.columns = new ArrayList<>(List.of("leaveType", "days"));
        d.request.rows = rows("Annual|5", "Sick|21", "Family|0");
        d.expected.columns = new ArrayList<>(List.of("message"));
        d.expected.rows = rows("Request saved", "This is wrong on purpose", "Enter the number of days");
        return scripts.updateData("u1", "Tester", s.id, d);
    }

    private AutomationRun finished(String id) throws Exception {
        for (int i = 0; i < 1800; i++) {
            AutomationRun r = mapper.readValue(runs.json(id, "u1"), AutomationRun.class);
            if (r.status.finished() && !runs.isRunning(r.scriptId)) return r;
            Thread.sleep(100);
        }
        throw new AssertionError("the run never ended");
    }

    private static List<ActionResult> of(AutomationRun r, int row) {
        return r.results.stream().filter(x -> x.permutation == row).toList();
    }

    @Test
    void threeRowsRunThreeTimes_selectedRowsRunOnlyThose_andReRunFailedRunsOnlyTheFailedOnes() throws Exception {
        AutomationScript s = leaveScript();

        AutomationRun all = finished(runs.start("u1", "Tester", s.id).id);
        assertEquals(Status.FAILED, all.status);
        assertEquals(List.of(1, 2, 3), all.permutations.stream().map(p -> p.row).toList());
        assertEquals(List.of(Status.PASSED, Status.FAILED, Status.PASSED), all.permutations.stream().map(p -> p.status).toList());
        assertEquals(21, all.results.size(), "7 actions × 3 rows");
        assertEquals("Sick", all.permutations.get(1).request.get("leaveType"));
        assertEquals("This is wrong on purpose", all.permutations.get(1).expected.get("message"));
        // the real values are shown
        ActionResult fill = of(all, 2).get(3);
        assertEquals(new AutomationRun.UsedValue("Text", "{{request_data.days}}", "21"), fill.used.get(0));
        assertTrue(fill.summary.endsWith("= 21"), fill.summary);
        // the saved variable is used later in the same permutation
        ActionResult balance = of(all, 1).get(6);
        assertEquals(ActionStatus.PASSED, balance.status);
        assertEquals("15 days", balance.used.get(0).value());
        // row 2 failed at the message; the other rows weren't affected
        ActionResult message = of(all, 2).get(5);
        assertEquals(ActionStatus.FAILED, message.status);
        assertEquals("This is wrong on purpose", message.failure.expected);
        assertTrue(of(all, 3).stream().allMatch(x -> x.status == ActionStatus.PASSED), "row 3 runs in its own browser and passes");

        AutomationRun some = finished(runs.start("u1", "Tester", s.id, new RunService.RunOptions(List.of(3, 1), "BEFORE_AND_AFTER", null)).id);
        assertEquals(List.of(1, 3), some.permutations.stream().map(p -> p.row).toList(), "only the chosen rows, in order");
        assertEquals(Status.PASSED, some.status);
        assertEquals(14, some.results.size());
        assertEquals("BEFORE_AND_AFTER", some.screenshotMode);
        assertEquals(2, some.results.get(0).screenshots.size(), "before and after, for this run only");

        AutomationRun again = finished(runs.rerunFailed("u1", "Tester", all.id).id);
        assertEquals(List.of(2), again.permutations.stream().map(p -> p.row).toList());
        assertEquals(Integer.valueOf(all.number), again.rerunOf);
        assertEquals(7, again.results.size());

        ValidationException none = assertThrows(ValidationException.class, () -> runs.rerunFailed("u1", "Tester", some.id));
        assertEquals("No permutation failed in this run.", none.getMessage());
        ValidationException gone = assertThrows(ValidationException.class, () -> runs.start("u1", "Tester", s.id, new RunService.RunOptions(List.of(4), null, null)));
        assertTrue(gone.getMessage().contains("Row 4 isn't in the data tables"), gone.getMessage());
        assertThrows(ValidationException.class, () -> runs.start("u1", "Tester", s.id, new RunService.RunOptions(List.of(), null, null)));
        assertThrows(java.util.NoSuchElementException.class, () -> runs.rerunFailed("someone-else", "X", all.id), "another user sees nothing");
    }

    @Test
    void aMissingVariableStopsTheRunBeforeItStarts_andDryRunSaysTheSame() {
        AutomationScript s = leaveScript();
        Step st = s.steps.get(0);
        st.actions.get(3).fields.put("text", "{{request_data.leaveDays}}");
        st.actions.add(a("fill", loc("label", "Days"), "text", "{{var.later}}"));
        st.actions.add(a("get_text", loc("testid", "message"), "saveAs", "later"));
        scripts.updateStep("u1", "Tester", s.id, st.id, st);
        int before = runs.summaries("u1", s.id).size();

        ValidationException e = assertThrows(ValidationException.class, () -> runs.start("u1", "Tester", s.id));
        assertEquals(before, runs.summaries("u1", s.id).size(), "no run was started");
        assertEquals(2, e.problems().size(), e.problems().toString());
        var p = e.problems().get(0);
        assertEquals("Leave", p.stepName());
        assertEquals(4, p.actionNumber());
        assertEquals("Text", p.fieldLabel());
        assertTrue(p.message().contains("{{request_data.leaveDays}}"), p.message());
        assertTrue(e.problems().get(1).message().contains("only saved later"), e.problems().get(1).message());

        AutomationRun dry = runs.dryRun("u1", "Tester", s.id);
        assertEquals(Status.FAILED, dry.status);
        assertTrue(dry.problems.stream().anyMatch(x -> x.message().contains("{{request_data.leaveDays}}")), dry.problems.toString());
    }
}
