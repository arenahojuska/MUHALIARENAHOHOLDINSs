package com.tcm.automation;

import com.tcm.automation.model.AutomationRun.UsedValue;
import com.tcm.automation.model.AutomationScript;
import com.tcm.automation.model.AutomationScript.Action;
import com.tcm.automation.model.AutomationScript.DataTables;
import com.tcm.automation.model.AutomationScript.Locator;
import com.tcm.automation.model.AutomationScript.Step;
import com.tcm.automation.runner.Variables;
import com.tcm.automation.service.PracticeFiles;
import com.tcm.automation.service.ScriptValidator;
import com.tcm.automation.service.ValidationException.Problem;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Variables in fields, the check before a run, and the rules for the data tables. */
class VariablesTest {

    private static Action a(String type, Locator l, Object... kv) {
        Action x = new Action();
        x.id = "a" + System.nanoTime();
        x.type = type;
        x.locator = l;
        for (int i = 0; i < kv.length; i += 2) x.fields.put((String) kv[i], kv[i + 1]);
        return x;
    }

    private static Locator loc(String type, String value) {
        Locator l = new Locator();
        l.type = type;
        l.value = value;
        return l;
    }

    private static Step step(String name, boolean setup, Action... actions) {
        Step s = new Step();
        s.id = "st" + name;
        s.name = name;
        s.setup = setup;
        s.actions = new ArrayList<>(Arrays.asList(actions));
        return s;
    }

    private static AutomationScript script(Step... steps) {
        AutomationScript s = new AutomationScript();
        s.name = "Script";
        s.steps = new ArrayList<>(Arrays.asList(steps));
        return s;
    }

    private static DataTables data(List<String> request, List<List<String>> rows) {
        DataTables d = new DataTables();
        d.request.columns = new ArrayList<>(request);
        d.request.rows = new ArrayList<>(rows.stream().map(r -> (List<String>) new ArrayList<>(r)).toList());
        return d;
    }

    // ---- finding and filling in

    @Test
    void onlyTheThreeKindsAreVariables_anythingElseStaysPlainText() {
        assertEquals(List.of(new Variables.Ref("request_data", "days"), new Variables.Ref("var", "x")),
                Variables.find("Take {{request_data.days}} days, {{ var.x }} and {{env.URL}} and {{secret.p}} and {{days}}"));
        assertFalse(Variables.has("Price {{total}} and {{env.base}}"));
        Variables v = new Variables(Map.of(), Map.of());
        assertEquals("{{env.base}}/login", v.resolve("{{env.base}}/login"), "old text with {{ stays as it was");
    }

    @Test
    void valuesAreFilledIn_andAMissingOneSaysWhy() {
        Variables v = new Variables(Map.of("days", "21"), Map.of("message", "Saved"));
        v.save("balance", "15 days");
        assertEquals("21 / Saved / 15 days", v.resolve("{{request_data.days}} / {{expected_data.message}} / {{var.balance}}"));
        assertEquals("cost $5", new Variables(Map.of("p", "$5"), Map.of()).resolve("cost {{request_data.p}}"), "a $ in a value is kept");
        Variables.Missing m = assertThrows(Variables.Missing.class, () -> v.resolve("{{var.nothing}}"));
        assertTrue(m.getMessage().contains("{{var.nothing}}"), m.getMessage());
        assertThrows(Variables.Missing.class, () -> v.resolve("{{request_data.nope}}"));
    }

    @Test
    void anActionIsCopiedWithItsValuesFilledIn_andTheOriginalIsUnchanged() {
        Locator l = loc("label", "{{request_data.field}}");
        l.hasText = "{{var.saved}}";
        Action fill = a("fill", l, "text", "{{request_data.days}} days", "saveAs", "{{not.a.var}}");
        Variables v = new Variables(Map.of("days", "21", "field", "Days"), Map.of());
        v.save("saved", "yes");
        Variables.Resolved r = v.resolve(fill);
        assertEquals("21 days", r.action().fields.get("text"));
        assertEquals("Days", r.action().locator.value);
        assertEquals("yes", r.action().locator.hasText);
        assertEquals("{{request_data.days}} days", fill.fields.get("text"), "the saved script isn't changed");
        assertTrue(r.used().contains(new UsedValue("Text", "{{request_data.days}} days", "21 days")), r.used().toString());
        assertTrue(r.used().contains(new UsedValue("How & where to find", "{{request_data.field}}", "Days")), r.used().toString());
        assertEquals(3, r.used().size());
    }

    @Test
    void usesListsEveryPlaceInCardOrder() {
        Locator l = loc("css", "#{{var.id}}");
        Action check = a("text_equals", l, "expected", "{{expected_data.message}}", "mode", "exact", "customMessage", "Row {{request_data.n}}");
        List<Variables.Use> uses = Variables.uses(check);
        assertEquals(List.of("locator.value", "expected", "customMessage"), uses.stream().map(Variables.Use::field).toList());
        assertEquals("Expected text", uses.get(1).label());
    }

    // ---- the check before a run

    @Test
    void aMissingColumnNamesTheStepActionFieldAndVariable() {
        AutomationScript s = script(step("Apply", false,
                a("open_url", null, "url", "/practice/leave.html"),
                a("fill", loc("label", "Days"), "text", "{{request_data.leaveDays}}")));
        s.data = data(List.of("days"), List.of(List.of("5")));
        List<Problem> p = ScriptValidator.variables(s);
        assertEquals(1, p.size(), p.toString());
        Problem x = p.get(0);
        assertEquals(1, x.stepNumber());
        assertEquals("Apply", x.stepName());
        assertEquals(2, x.actionNumber());
        assertEquals("Fill", x.actionName());
        assertEquals("text", x.field());
        assertEquals("Text", x.fieldLabel());
        assertTrue(x.message().startsWith("{{request_data.leaveDays}}"), x.message());
        assertTrue(x.message().contains("no Request Data column called leaveDays"), x.message());
    }

    @Test
    void aColumnWithNoRowsIsMissingToo() {
        AutomationScript s = script(step("One", false, a("fill", loc("label", "Days"), "text", "{{request_data.days}}")));
        s.data = data(List.of("days"), List.of());
        List<Problem> p = ScriptValidator.variables(s);
        assertEquals(1, p.size());
        assertTrue(p.get(0).message().contains("no rows"), p.get(0).message());
    }

    @Test
    void aSavedVariableMustBeSavedEarlier_bySomethingThatRuns() {
        Action read = a("get_text", loc("testid", "balance"), "saveAs", "balance");
        Action use = a("fill", loc("label", "Note"), "text", "{{var.balance}}");
        // saved before: fine
        assertTrue(ScriptValidator.variables(script(step("S", false, read, use))).isEmpty());
        // saved after: not fine
        List<Problem> later = ScriptValidator.variables(script(step("S", false, use, read)));
        assertEquals(1, later.size());
        assertTrue(later.get(0).message().contains("only saved later"), later.get(0).message());
        // saved by a disabled action
        read.enabled = false;
        List<Problem> off = ScriptValidator.variables(script(step("S", false, read, use)));
        assertTrue(off.get(0).message().contains("disabled"), off.get(0).message());
        read.enabled = true;
        // nobody saves it
        List<Problem> none = ScriptValidator.variables(script(step("S", false, use)));
        assertTrue(none.get(0).message().contains("no action saves a variable called balance"), none.get(0).message());
        // a disabled action that uses a missing variable isn't checked: it won't run
        use.enabled = false;
        assertTrue(ScriptValidator.variables(script(step("S", false, use))).isEmpty());
    }

    @Test
    void setupStepsRunFirst_soTheirSavedVariablesCountAsEarlier() {
        Step later = step("Later", false, a("fill", loc("label", "Note"), "text", "{{var.token}}"));
        Step setup = step("Setup", true, a("get_text", loc("testid", "token"), "saveAs", "token"));
        assertTrue(ScriptValidator.variables(script(later, setup)).isEmpty(), "the setup step is after it on the page, but runs first");
    }

    // ---- data tables

    @Test
    void dataTablesAreChecked() {
        ScriptValidator v = new ScriptValidator(new PracticeFiles());
        DataTables ok = data(List.of("leaveType", "days"), List.of(List.of("Annual", "5")));
        assertTrue(v.data(ok).isEmpty());
        assertEquals(1, ok.permutations());
        assertEquals(Map.of("leaveType", "Annual", "days", "5"), ok.request.row(1));
        assertEquals("", ok.request.row(2).get("days"), "a row the table doesn't have is empty");

        DataTables bad = data(List.of("leave type", "days", "Days", ""), List.of(List.of("a", "b")));
        List<String> m = v.data(bad).stream().map(Problem::message).toList();
        assertTrue(m.stream().anyMatch(x -> x.contains("'leave type'") && x.contains("letters, numbers and underscores")), m.toString());
        assertTrue(m.stream().anyMatch(x -> x.contains("two columns called Days")), m.toString());
        assertTrue(m.stream().anyMatch(x -> x.contains("column 4 has no name")), m.toString());
        assertTrue(m.stream().anyMatch(x -> x.contains("row 1 has 2 values, but there are 4 columns")), m.toString());
    }

    @Test
    void permutationsFollowTheLargerTable() {
        DataTables d = data(List.of("a"), List.of(List.of("1"), List.of("2"), List.of("3")));
        d.expected.columns = new ArrayList<>(List.of("b"));
        d.expected.rows = new ArrayList<>(List.of(new ArrayList<>(List.of("x"))));
        assertEquals(3, d.permutations());
        assertEquals("", d.expected.row(3).get("b"));
    }
}
