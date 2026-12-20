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
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/** Part 2D against the practice site: tables, soft assertions, waits, network and mouse. Skipped when Chromium isn't installed. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT)
class TablesSoftWaitsTest {

    @DynamicPropertySource
    static void app(DynamicPropertyRegistry r) throws IOException {
        String dir = Files.createTempDirectory("sc-2d").toString();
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

    private String project;

    @BeforeEach
    void setUp() {
        Assumptions.assumeTrue(browsers.chromium().installed(), "Chromium isn't installed");
        project = samples.add("u1", "Tester");
    }

    private AutomationRun finished(String id) throws Exception {
        for (int i = 0; i < 2400; i++) {
            AutomationRun r = mapper.readValue(runs.json(id, "u1"), AutomationRun.class);
            if (r.status.finished() && !runs.isRunning(r.scriptId)) return r;
            Thread.sleep(100);
        }
        throw new AssertionError("the run never ended");
    }

    private AutomationRun sample(String name) throws Exception {
        AutomationScript s = scripts.inProject("u1", project).stream().filter(x -> name.equals(x.name)).findFirst().orElseThrow();
        return finished(runs.start("u1", "Tester", s.id).id);
    }

    private static String why(AutomationRun r) {
        return r.results.stream().filter(x -> x.failure != null).map(x -> x.stepNumber + "." + x.actionNumber + " " + x.actionName + ": " + x.failure.reason + " console=" + x.consoleErrors + " network=" + x.networkErrors + " notes=" + x.notes).collect(Collectors.joining("\n"));
    }

    private static ActionResult saved(AutomationRun r, String variable) {
        return r.results.stream().filter(x -> variable.equals(x.variable)).findFirst().orElseThrow();
    }

    @Test
    void tables_cellByRowTextAndHeader_stillWorksAfterSorting_andSortOrderIsVerified() throws Exception {
        AutomationRun r = sample(SampleScripts.TABLES);
        assertEquals(Status.PASSED, r.status, why(r));
        assertEquals("R 38,500", saved(r, "priyaSalary").value, "row text Priya Naidoo, column Salary");
        assertEquals("R 38,500", saved(r, "afterSort").value, "after sorting, by header name (with the ▲ in it)");
        assertEquals("[\"Select\",\"ID\",\"Name\",\"Department\",\"Salary\",\"Status\",\"Action\"]", saved(r, "headers").value, "arrows left out");
        assertEquals("3", saved(r, "priyaRow").value);
        assertEquals("5", saved(r, "rows").value);
    }

    @Test
    void softFailuresAreAmber_theTestCarriesOn_andEndsFailed() throws Exception {
        AutomationRun r = sample(SampleScripts.SOFT);
        assertEquals(Status.FAILED, r.status);
        assertEquals(List.of(ActionStatus.PASSED, ActionStatus.SOFT_FAILED, ActionStatus.PASSED, ActionStatus.PASSED, ActionStatus.SOFT_FAILED, ActionStatus.PASSED),
                r.results.stream().map(x -> x.status).toList(), why(r));
        assertEquals(2, r.totals().softFailed());
        assertEquals(0, r.totals().failed());
        assertNotNull(r.results.get(4).failure, "a soft failure has its Why it failed panel");
        assertEquals("Somebody else", r.results.get(4).failure.expected);
        assertEquals("Thandi Mokoena", r.results.get(4).failure.actual);
    }

    @Test
    void waitUntilValue_andRetryBlock_workAgainstTheSlowCall() throws Exception {
        AutomationRun r = sample(SampleScripts.WAITS);
        assertEquals(Status.PASSED, r.status, why(r));
        assertEquals("Loaded 42 records", saved(r, "finalStatus").value);
        ActionResult block = r.results.stream().filter(x -> "retry_block".equals(x.type)).findFirst().orElseThrow();
        String note = String.join(" ", block.notes);
        // Since every action waits the base wait, the check inside can pass on the first try (item 3)
        assertTrue(note.matches(".*passed on try [1-9].*"), note);
    }

    @Test
    void dragAndDrop_hover_keys_andClipboard() throws Exception {
        AutomationRun r = sample(SampleScripts.MOUSE);
        assertEquals(Status.PASSED, r.status, why(r));
        assertEquals("Copy me please", saved(r, "copied").value);
    }

    @Test
    void aMissingColumnSaysWhichColumnsThereAre() throws Exception {
        Locator table = new Locator();
        table.type = "testid";
        table.value = "employees";
        Action open = new Action();
        open.type = "open_url";
        open.fields.put("url", "/practice/tables.html");
        Action cell = new Action();
        cell.type = "table_cell";
        cell.locator = table;
        cell.waitMs = 5000;
        cell.fields.put("rowBy", "number");
        cell.fields.put("row", 1);
        cell.fields.put("colBy", "header");
        cell.fields.put("header", "Bonus");
        Step st = new Step();
        st.name = "Main";
        st.actions = new ArrayList<>(List.of(open, cell));
        AutomationScript s = scripts.create("u1", "Tester", project, "Bonus", null);
        s = scripts.addStep("u1", "Tester", s.id, st);
        AutomationRun r = finished(runs.start("u1", "Tester", s.id).id);
        assertEquals("No column called 'Bonus'. The columns are: Select, ID, Name, Department, Salary, Status, Action.", r.results.get(1).failure.reason);
    }
}
