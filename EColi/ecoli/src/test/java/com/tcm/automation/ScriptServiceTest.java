package com.tcm.automation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.tcm.automation.model.ActionCatalog;
import com.tcm.automation.model.AutomationScript;
import com.tcm.automation.model.AutomationScript.Action;
import com.tcm.automation.model.AutomationScript.Locator;
import com.tcm.automation.model.AutomationScript.Step;
import com.tcm.automation.service.*;
import com.tcm.model.Project;
import com.tcm.service.SuiteService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;

import static org.junit.jupiter.api.Assertions.*;

/** Scripts, steps and actions, and the rules for saving them. */
class ScriptServiceTest {

    private final ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private final AutomationSettings settings = new AutomationSettings(1, 30000, "", true, 50, 8080);
    private Path dir;
    private SuiteService suites;
    private ScriptService scripts;
    private String project;

    @BeforeEach
    void setUp() throws Exception {
        dir = Files.createTempDirectory("sc");
        suites = new SuiteService(mapper, dir.toString(), "u1");
        Project p = suites.createProject("u1", "Claims");
        project = p.getId();
        scripts = service();
    }

    private ScriptService service() {
        LocalAutomationStore store = new LocalAutomationStore(dir.toString());
        return new ScriptService(mapper, store, settings, suites, new ScriptValidator(new PracticeFiles()),
                new com.tcm.automation.service.ObjectBankStore(mapper, store));
    }

    static Locator loc(String type, String value) {
        Locator l = new Locator();
        l.type = type;
        l.value = value;
        return l;
    }

    static Action action(String type, Locator locator, Map<String, Object> fields) {
        Action a = new Action();
        a.type = type;
        a.locator = locator;
        a.fields.putAll(fields);
        return a;
    }

    private static List<String> messages(Runnable r) {
        ValidationException e = assertThrows(ValidationException.class, r::run);
        return e.problems().stream().map(ValidationException.Problem::message).toList();
    }

    private AutomationScript withStep() {
        AutomationScript s = scripts.create("u1", "Arenaho", project, "Login", "Logs in");
        return scripts.addStep("u1", "Arenaho", s.id, null);
    }

    @Test
    void theCatalogHasEveryPhase1Type() {
        assertTrue(ActionCatalog.TYPES.size() >= 56, "Phase 1 (42) plus the 2C dialogs, frames, tabs and downloads");
        assertEquals(ActionCatalog.TYPES.size(), ActionCatalog.TYPES.stream().map(ActionCatalog.ActionType::id).distinct().count(), "ids are unique");
        assertTrue(ActionCatalog.TYPES.stream().filter(ActionCatalog.ActionType::assertion).count() >= 14, "the 13 Phase 1 assertions and Verify Download");
        for (ActionCatalog.ActionType t : ActionCatalog.TYPES) {
            assertTrue(ActionCatalog.CATEGORIES.stream().anyMatch(c -> c.id().equals(t.category())), t.id());
            assertFalse(t.help().isBlank(), t.id());
            if (t.get()) assertTrue(t.fields().stream().anyMatch(f -> f.key().equals("saveAs")), t.id() + " has Save as variable");
            if (t.assertion()) {
                assertTrue(t.fields().stream().anyMatch(f -> f.key().equals("not")), t.id() + " has NOT");
                assertTrue(t.fields().stream().anyMatch(f -> f.key().equals("customMessage")), t.id() + " has a failure message");
            }
        }
        assertTrue(ActionCatalog.type("wait_time").warning().contains("Prefer Wait for Element"));
    }

    @Test
    void createsScriptsWithStepsAndActions_andKeepsThemAfterARestart() {
        AutomationScript s = scripts.create("u1", "Arenaho", project, "  Login   happy path ", "Logs in");
        assertEquals("Login happy path", s.name);
        assertEquals(AutomationScript.ACTIVE, s.status);
        assertEquals(1, s.steps.size() + 1);

        s = scripts.addStep("u1", "Arenaho", s.id, null);
        Step st = s.steps.get(0);
        assertEquals("Step 1", st.name);
        assertFalse(st.stopOnFailure, "off by default: a failed step doesn't stop the next one");
        assertEquals("chromium", st.browser.type);
        assertTrue(st.browser.headless, "takes the script's default");

        s = scripts.addAction("u1", "Arenaho", s.id, st.id, action("open_url", null, Map.of("url", "/practice/login.html")));
        s = scripts.addAction("u1", "Arenaho", s.id, st.id, action("fill", loc("label", "Username"), Map.of("text", "tester")));
        Action open = s.steps.get(0).actions.get(0);
        assertEquals("load", open.fields.get("waitUntil"), "defaults are filled in");
        assertEquals(1, open.order);
        assertEquals(2, s.steps.get(0).actions.get(1).order);

        AutomationScript again = service().owned(s.id, "u1");
        assertEquals(2, again.steps.get(0).actions.size());
        assertEquals("Username", again.steps.get(0).actions.get(1).locator.value);
        assertTrue(Files.exists(dir.resolve("automation/scripts/" + s.id + ".json")));
    }

    @Test
    void requiredFieldsLimitsAndTypesAreChecked() {
        AutomationScript s = withStep();
        String st = s.steps.get(0).id;

        assertEquals(List.of("Give the script a name."), messages(() -> scripts.create("u1", "A", project, " ", null)));
        assertEquals(List.of("Choose an action type."), messages(() -> scripts.addAction("u1", "A", s.id, st, action("teleport", null, Map.of()))));
        assertEquals(List.of("Enter page url."), messages(() -> scripts.addAction("u1", "A", s.id, st, action("open_url", null, Map.of()))));
        assertEquals(List.of("Enter text."), messages(() -> scripts.addAction("u1", "A", s.id, st, action("fill", loc("label", "Name"), Map.of()))));
        assertEquals(List.of("Enter key or shortcut."), messages(() -> scripts.addAction("u1", "A", s.id, st, action("press_key", null, Map.of()))));
        assertEquals(List.of("Say how to find the element."), messages(() -> scripts.addAction("u1", "A", s.id, st, action("click", null, Map.of()))));
        assertEquals(List.of("Enter the locator value."), messages(() -> scripts.addAction("u1", "A", s.id, st, action("click", loc("css", " "), Map.of()))));
        assertEquals(List.of("Start the address with http://, https:// or /practice."),
                messages(() -> scripts.addAction("u1", "A", s.id, st, action("open_url", null, Map.of("url", "localhost:8080")))));
        assertEquals(List.of("Choose one of the sample files."),
                messages(() -> scripts.addAction("u1", "A", s.id, st, action("upload_file", loc("label", "File"), Map.of("file", "../secret.txt")))));

        for (int wait : List.of(-1, 300_001)) {
            Action a = action("reload", null, Map.of());
            a.extraWaitMs = wait;
            assertEquals(List.of("It must be between 0 and 300,000 ms. It's added to the 1-minute default."), messages(() -> scripts.addAction("u1", "A", s.id, st, a)));
        }
        for (int wait : List.of(0, 300_000)) {
            Action a = action("reload", null, Map.of());
            a.extraWaitMs = wait;
            a.waitMs = 5; // ignored: the server works out the total
            scripts.addAction("u1", "A", s.id, st, a); // the limits themselves are allowed
        }
        assertEquals(2, scripts.owned(s.id, "u1").steps.get(0).actions.size(), "only the two valid actions were saved");

        ValidationException e = assertThrows(ValidationException.class, () -> scripts.addAction("u1", "A", s.id, st, action("fill", loc("label", "Name"), Map.of())));
        ValidationException.Problem p = e.problems().get(0);
        assertEquals(st, p.stepId());
        assertEquals(3, p.actionNumber());
        assertEquals("text", p.field());
        assertEquals("Fill", p.actionName());
    }

    @Test
    void locatorsAreSyntaxChecked() {
        AutomationScript s = withStep();
        String st = s.steps.get(0).id;
        assertEquals(List.of("This XPath isn't valid: a quote is missing. Check the ' and \" marks."),
                messages(() -> scripts.addAction("u1", "A", s.id, st, action("click", loc("xpath", "//button[@id='save]"), Map.of()))));
        assertEquals(List.of("This XPath isn't valid: a ] is missing."),
                messages(() -> scripts.addAction("u1", "A", s.id, st, action("click", loc("xpath", "//button[@id='save'"), Map.of()))));
        assertTrue(messages(() -> scripts.addAction("u1", "A", s.id, st, action("click", loc("xpath", "//button[[]"), Map.of()))).get(0).startsWith("This XPath isn't valid"));
        assertTrue(messages(() -> scripts.addAction("u1", "A", s.id, st, action("click", loc("xpath", "///"), Map.of()))).get(0).startsWith("This XPath isn't valid"));
        assertEquals(List.of("This CSS selector isn't valid: a ] is missing."),
                messages(() -> scripts.addAction("u1", "A", s.id, st, action("click", loc("css", "a[href"), Map.of()))));
        assertEquals(List.of("This CSS selector isn't valid: it ends with >."),
                messages(() -> scripts.addAction("u1", "A", s.id, st, action("click", loc("css", "div >"), Map.of()))));

        Locator noRole = loc("role", "Save");
        assertEquals(List.of("Choose a role."), messages(() -> scripts.addAction("u1", "A", s.id, st, action("click", noRole, Map.of()))));
        Locator nth = loc("text", "Save");
        nth.pick = "nth";
        assertEquals(List.of("Enter which one, counting from 0."), messages(() -> scripts.addAction("u1", "A", s.id, st, action("click", nth, Map.of()))));

        scripts.addAction("u1", "A", s.id, st, action("click", loc("xpath", "//a[@href='/practice/leave.html']"), Map.of()));
        scripts.addAction("u1", "A", s.id, st, action("click", loc("xpath", "(//button)[2]"), Map.of()));
        scripts.addAction("u1", "A", s.id, st, action("click", loc("css", "form > button[type='submit']:not(.plain)"), Map.of()));
        Locator good = loc("role", "Save");
        good.role = "button";
        scripts.addAction("u1", "A", s.id, st, action("click", good, Map.of()));
    }

    @Test
    void savedVariableNamesAreCheckedAndUniqueInTheScript() {
        AutomationScript s = withStep();
        String st = s.steps.get(0).id;
        assertEquals(List.of("Use only letters, numbers and underscores."),
                messages(() -> scripts.addAction("u1", "A", s.id, st, action("get_title", null, Map.of("saveAs", "page title")))));
        scripts.addAction("u1", "A", s.id, st, action("get_title", null, Map.of("saveAs", "title_1")));
        scripts.addAction("u1", "A", s.id, st, action("get_url", null, Map.of())); // optional

        assertEquals(List.of("The name title_1 is already used in this script."),
                messages(() -> scripts.addAction("u1", "A", s.id, st, action("get_url", null, Map.of("saveAs", "title_1")))));
        String other = scripts.addStep("u1", "A", s.id, null).steps.get(1).id;
        assertEquals(List.of("The name title_1 is already used in this script."),
                messages(() -> scripts.addAction("u1", "A", s.id, other, action("get_url", null, Map.of("saveAs", "title_1")))));

        AutomationScript copy = scripts.duplicateAction("u1", "A", s.id, st, scripts.owned(s.id, "u1").steps.get(0).actions.get(0).id);
        assertEquals("title_1_copy", copy.steps.get(0).actions.get(1).fields.get("saveAs"), "a copy gets its own name");
        AutomationScript copyStep = scripts.duplicateStep("u1", "A", s.id, st);
        assertEquals(List.of("title_1_copy2", "title_1_copy_copy"), copyStep.steps.get(1).actions.stream()
                .map(a -> a.fields.get("saveAs")).filter(x -> x != null).toList());
    }

    @Test
    void stepsAndActionsCanBeReorderedDuplicatedDisabledAndDeleted() {
        AutomationScript s = withStep();
        String first = s.steps.get(0).id;
        s = scripts.addAction("u1", "A", s.id, first, action("reload", null, Map.of()));
        s = scripts.addAction("u1", "A", s.id, first, action("go_back", null, Map.of()));
        s = scripts.addAction("u1", "A", s.id, first, action("go_forward", null, Map.of()));
        s = scripts.addStep("u1", "A", s.id, null);
        String second = s.steps.get(1).id;
        final String id = s.id;

        List<String> a = new ArrayList<>(s.steps.get(0).actions.stream().map(x -> x.id).toList());
        java.util.Collections.reverse(a);
        s = scripts.reorderActions("u1", "A", id, first, a);
        assertEquals(List.of("go_forward", "go_back", "reload"), s.steps.get(0).actions.stream().map(x -> x.type).toList());
        assertEquals(List.of(1, 2, 3), s.steps.get(0).actions.stream().map(x -> x.order).toList(), "orders follow");
        assertThrows(ValidationException.class, () -> scripts.reorderActions("u1", "A", id, first, List.of("nope")));

        s = scripts.reorderSteps("u1", "A", id, List.of(second, first));
        assertEquals(second, s.steps.get(0).id);
        assertEquals(1, s.steps.get(0).order);
        assertThrows(ValidationException.class, () -> scripts.reorderSteps("u1", "A", id, List.of(first)));

        s = scripts.duplicateStep("u1", "A", id, first);
        assertEquals(3, s.steps.size());
        Step copy = s.steps.get(2);
        assertEquals("Step 1 (copy)", copy.name);
        assertNotEquals(first, copy.id);
        assertEquals(3, new HashSet<>(copy.actions.stream().map(x -> x.id).toList()).size());
        assertTrue(s.steps.get(1).actions.stream().noneMatch(x -> copy.actions.stream().anyMatch(y -> y.id.equals(x.id))), "new action ids");

        Action off = s.steps.get(1).actions.get(0);
        off.enabled = false;
        off.continueOnFailure = true;
        s = scripts.updateAction("u1", "A", id, first, off.id, off);
        assertFalse(s.steps.get(1).actions.get(0).enabled);
        assertTrue(s.steps.get(1).actions.get(0).continueOnFailure);

        s = scripts.duplicateAction("u1", "A", id, first, off.id);
        assertEquals(4, s.steps.get(1).actions.size());
        assertEquals("go_forward", s.steps.get(1).actions.get(1).type, "the copy goes right after the original");
        s = scripts.deleteAction("u1", "A", id, first, off.id);
        assertEquals(3, s.steps.get(1).actions.size());
        s = scripts.deleteStep("u1", "A", id, copy.id);
        assertEquals(2, s.steps.size());

        AutomationScript dup = scripts.duplicate("u1", "B", id);
        assertEquals("Login (copy)", dup.name);
        assertEquals(2, dup.steps.size());
        assertNotEquals(s.steps.get(0).id, dup.steps.get(0).id);
        assertEquals(0, dup.runCount);
        assertEquals("B", dup.createdBy);
    }

    @Test
    void savingAWholeStepKeepsItsOrderAndDropsFieldsOfAnotherType() {
        AutomationScript s = withStep();
        Step body = mapper.convertValue(s.steps.get(0), Step.class);
        body.name = " Log  in ";
        body.setup = true;
        body.stopOnFailure = false;
        body.browser.type = "msedge";
        body.browser.width = 1024;
        body.browser.options.blockAds = true;
        Action click = action("click", loc("text", "Save"), Map.of("text", "left over from Fill", "button", "right"));
        Action open = action("open_url", loc("text", "not needed"), Map.of("url", "https://example.com"));
        body.actions = new ArrayList<>(List.of(click, open));
        AutomationScript saved = scripts.updateStep("u1", "A", s.id, body.id, body);
        Step st = saved.steps.get(0);
        assertEquals("Log in", st.name);
        assertTrue(st.setup);
        assertFalse(st.stopOnFailure);
        assertEquals("msedge", st.browser.type);
        assertTrue(st.browser.options.blockAds);
        assertEquals(List.of("click", "open_url"), st.actions.stream().map(a -> a.type).toList());
        assertFalse(st.actions.get(0).fields.containsKey("text"), "a field the type doesn't have is dropped");
        assertEquals("right", st.actions.get(0).fields.get("button"));
        assertNull(st.actions.get(1).locator, "Open URL has no element");
        assertNotNull(st.actions.get(0).id);

        Step bad = mapper.convertValue(saved.steps.get(0), Step.class);
        bad.browser.type = "opera";
        assertEquals(List.of("Choose Chromium, Google Chrome or Microsoft Edge."), messages(() -> scripts.updateStep("u1", "A", s.id, bad.id, bad)));
        assertEquals("msedge", scripts.owned(s.id, "u1").steps.get(0).browser.type, "a refused save changes nothing");
    }

    @Test
    void aFullCheckBeforeARunListsEveryProblem() {
        ScriptValidator v = new ScriptValidator(new PracticeFiles());
        AutomationScript s = withStep();
        assertEquals(List.of("Add at least one action"), v.whole(s).stream().map(ValidationException.Problem::message).toList());

        AutomationScript filled = scripts.addAction("u1", "A", s.id, s.steps.get(0).id, action("reload", null, Map.of()));
        assertEquals(List.of(), v.whole(filled));
        filled.steps.get(0).actions.get(0).enabled = false;
        assertEquals(List.of("Add at least one action"), v.whole(filled).stream().map(ValidationException.Problem::message).toList(), "a disabled action doesn't count");
    }

    @Test
    void someoneElsesScriptLooksAsIfItDoesntExist() {
        AutomationScript s = withStep();
        assertTrue(scripts.get(s.id, "u2").isEmpty());
        assertThrows(NoSuchElementException.class, () -> scripts.owned(s.id, "u2"));
        assertThrows(NoSuchElementException.class, () -> scripts.delete("u2", s.id));
        assertThrows(NoSuchElementException.class, () -> scripts.addStep("u2", "B", s.id, null));
        assertThrows(NoSuchElementException.class, () -> scripts.create("u2", "B", project, "Mine now", null), "not their project");
        assertEquals(List.of(), scripts.inProject("u2", project));
        assertEquals(1, scripts.inProject("u1", project).size());
    }

    @Test
    void deletingTellsListenersAndRemovesTheFile_andAProjectTakesItsScripts() {
        List<String> told = new ArrayList<>();
        scripts.onDelete(s -> told.add(s.id));
        AutomationScript one = scripts.create("u1", "A", project, "One", null);
        AutomationScript two = scripts.create("u1", "A", project, "Two", null);
        String other = suites.createProject("u1", "Other").getId();
        AutomationScript three = scripts.create("u1", "A", other, "Three", null);

        scripts.delete("u1", one.id);
        assertEquals(List.of(one.id), told);
        assertFalse(Files.exists(dir.resolve("automation/scripts/" + one.id + ".json")));

        scripts.deleteProject("u1", project);
        assertEquals(List.of(one.id, two.id), told);
        assertEquals(List.of(three.id), scripts.all("u1").stream().map(x -> x.id).toList(), "other projects are left alone");
    }

    @Test
    void runNumbersCountUpAndSurviveARestart() {
        AutomationScript s = withStep();
        assertEquals(1, scripts.nextRunNumber("u1", s.id));
        assertEquals(2, scripts.nextRunNumber("u1", s.id));
        assertEquals(3, service().nextRunNumber("u1", s.id));
    }
}
