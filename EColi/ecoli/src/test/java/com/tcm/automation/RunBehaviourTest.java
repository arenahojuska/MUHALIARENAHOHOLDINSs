package com.tcm.automation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.tcm.automation.model.AutomationScript;
import com.tcm.automation.model.AutomationScript.Action;
import com.tcm.automation.model.AutomationScript.Locator;
import com.tcm.automation.model.AutomationScript.Step;
import com.tcm.automation.runner.ErrorExplainer;
import com.tcm.automation.service.LocalAutomationStore;
import com.tcm.automation.service.ObjectBankService;
import com.tcm.automation.service.ObjectBankStore;
import com.tcm.automation.service.PracticeFiles;
import com.tcm.automation.service.SampleScripts;
import com.tcm.automation.service.ScriptService;
import com.tcm.automation.service.ScriptValidator;
import com.tcm.automation.service.TestFiles;
import com.tcm.automation.service.ValidationException;
import com.tcm.service.SuiteService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** "Run behaviour": the 1-minute base wait + Extra wait, bringing old scripts up to date, and the Waited line. */
class RunBehaviourTest {

    private final ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule()).disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private final AutomationSettings settings = new AutomationSettings(1, 60_000, "", true, 50, 8080);
    private Path dir;
    private SuiteService suites;
    private LocalAutomationStore store;
    private String project;

    @BeforeEach
    void setUp() throws Exception {
        dir = Files.createTempDirectory("sc-rb");
        suites = new SuiteService(mapper, dir.toString(), "u1");
        project = suites.createProject("u1", "Claims").getId();
        store = new LocalAutomationStore(dir.toString());
    }

    private ScriptService service() {
        return new ScriptService(mapper, store, settings, suites, new ScriptValidator(new PracticeFiles()), new ObjectBankStore(mapper, store));
    }

    private static Action act(String type, Locator l, int waitMs, Object... kv) {
        Action a = new Action();
        a.type = type;
        a.locator = l;
        a.waitMs = waitMs;
        for (int i = 0; i < kv.length; i += 2) a.fields.put((String) kv[i], kv[i + 1]);
        return a;
    }

    private static Locator loc(String type, String value) {
        Locator l = new Locator();
        l.type = type;
        l.value = value;
        return l;
    }

    private static Action extra(Action a, int extraMs) {
        a.extraWaitMs = extraMs;
        return a;
    }

    @Test
    void everyActionWaitsTheOneMinuteBasePlusItsExtraWait_andFixedWaitKeepsItsOwnTime() {
        ScriptService scripts = service();
        assertEquals(60_000, scripts.baseWaitMs());
        AutomationScript s = scripts.create("u1", "T", project, "New", null);
        assertEquals(3, s.version);
        s = scripts.addStep("u1", "T", s.id, null);
        assertFalse(s.steps.get(0).stopOnFailure, "a normal step doesn't stop the run");
        String stepId = s.steps.get(0).id;
        s = scripts.addAction("u1", "T", s.id, stepId, act("click", loc("text", "Save"), 5_000));
        s = scripts.addAction("u1", "T", s.id, stepId, extra(act("is_visible", loc("text", "Saved"), 0), 20_000));
        s = scripts.addAction("u1", "T", s.id, stepId, act("wait_time", null, 2_000));
        List<Action> a = s.steps.get(0).actions;
        assertEquals(List.of(60_000, 80_000, 2_000), a.stream().map(x -> x.waitMs).toList(),
                "a sent Wait up to is ignored: 1 min, 1 min + 20 s extra, and Fixed Wait's own 2 s");
        assertEquals(List.of(0, 20_000, 0), a.stream().map(x -> x.extraWaitMs).toList());

        String sid = s.id;
        ValidationException tooMuch = assertThrows(ValidationException.class,
                () -> scripts.addAction("u1", "T", sid, stepId, extra(act("click", loc("text", "Save"), 0), 300_001)));
        assertEquals("extraWaitMs", tooMuch.problems().get(0).field());
        assertTrue(tooMuch.problems().get(0).message().contains("0 and 300,000"), tooMuch.problems().get(0).message());
        assertThrows(ValidationException.class, () -> scripts.addAction("u1", "T", sid, stepId, extra(act("click", loc("text", "Save"), 0), -1)));
        assertDoesNotThrow(() -> scripts.addAction("u1", "T", sid, stepId, extra(act("click", loc("text", "Save"), 0), 300_000)));
    }

    @Test
    void aDifferentBaseInTheSettingsIsUsedForEveryScript_atLoadAndAtRunTime() {
        AutomationScript s = service().create("u1", "T", project, "New", null);
        ScriptService before = service();
        s = before.addStep("u1", "T", s.id, null);
        s = before.addAction("u1", "T", s.id, s.steps.get(0).id, extra(act("click", loc("text", "Save"), 0), 1_000));
        ScriptService shorter = new ScriptService(mapper, store, new AutomationSettings(1, 3_000, "", true, 50, 8080), suites,
                new ScriptValidator(new PracticeFiles()), new ObjectBankStore(mapper, store));
        assertEquals(4_000, shorter.owned(s.id, "u1").steps.get(0).actions.get(0).waitMs);
        assertEquals(4_000, shorter.snapshot(s.id, "u1").steps.get(0).actions.get(0).waitMs);
    }

    @Test
    void oldScriptsAreBroughtUpToDate_longWaitsBecomeExtra_andSetupStopsAreKept() throws Exception {
        Map<String, Object> legacy = new LinkedHashMap<>();
        legacy.put("id", "scOld");
        legacy.put("ownerId", "u1");
        legacy.put("projectId", project);
        legacy.put("name", "Old script");
        legacy.put("settings", Map.of("defaultWaitMs", 30_000));
        legacy.put("steps", List.of(
                Map.of("id", "st1", "name", "Login", "setup", true, "stopOnFailure", true, "actions", List.of(
                        Map.of("id", "a1", "type", "open_url", "waitMs", 30_000, "fields", Map.of("url", "/practice/login.html")),
                        Map.of("id", "a2", "type", "click", "waitMs", 120_000, "locator", Map.of("type", "text", "value", "Log in")))),
                Map.of("id", "st2", "name", "Check", "setup", false, "stopOnFailure", true, "actions", List.of(
                        Map.of("id", "a3", "type", "wait_time", "waitMs", 30_000),
                        Map.of("id", "a4", "type", "is_visible", "waitMs", 60_000, "locator", Map.of("type", "text", "value", "Hi")))),
                Map.of("id", "st3", "name", "Other", "setup", false, "stopOnFailure", false, "actions", List.of())));
        store.save("scripts/scOld.json", mapper.writeValueAsBytes(legacy));

        // a version 2 script: its waits followed the project default (here 90 s) or were typed
        Map<String, Object> v2 = new LinkedHashMap<>(legacy);
        v2.put("id", "scV2");
        v2.put("version", 2);
        v2.put("steps", List.of(Map.of("id", "st1", "name", "Main", "setup", false, "stopOnFailure", true, "actions", List.of(
                Map.of("id", "b1", "type", "click", "waitMs", 90_000, "ownWait", false, "locator", Map.of("type", "text", "value", "A")),
                Map.of("id", "b2", "type", "click", "waitMs", 10_000, "ownWait", true, "locator", Map.of("type", "text", "value", "B"))))));
        store.save("scripts/scV2.json", mapper.writeValueAsBytes(v2));

        ScriptService scripts = service();
        AutomationScript s = scripts.owned("scOld", "u1");
        assertEquals(new ScriptService.Migration(1, 1, 1), scripts.migrated().get("scOld"), "30 s became 1 min; 2 min keeps 1 min as Extra wait");
        assertEquals(List.of(0, 60_000), s.steps.get(0).actions.stream().map(x -> x.extraWaitMs).toList());
        assertEquals(List.of(60_000, 120_000), s.steps.get(0).actions.stream().map(x -> x.waitMs).toList());
        assertEquals(List.of(30_000, 60_000), s.steps.get(1).actions.stream().map(x -> x.waitMs).toList(), "Fixed Wait is not affected");
        assertTrue(s.steps.get(0).stopOnFailure, "a setup step keeps stopping the run");
        assertFalse(s.steps.get(1).stopOnFailure, "a normal step no longer stops the run");
        assertTrue(new String(store.read("scripts/scOld.json").orElseThrow(), StandardCharsets.UTF_8).contains("\"version\" : 3"), "saved, so it happens once");

        AutomationScript two = scripts.owned("scV2", "u1");
        assertEquals(new ScriptService.Migration(1, 1, 0), scripts.migrated().get("scV2"), "a version 2 script keeps its Stop the run switches");
        assertEquals(List.of(30_000, 0), two.steps.get(0).actions.stream().map(x -> x.extraWaitMs).toList());
        assertEquals(List.of(90_000, 60_000), two.steps.get(0).actions.stream().map(x -> x.waitMs).toList());
        assertTrue(two.steps.get(0).stopOnFailure);
        assertTrue(service().migrated().isEmpty(), "nothing to do the second time");
    }

    @Test
    void samplesUseTheOneMinuteBase_andOnlySetupStepsStopTheRun() {
        ObjectBankStore bankStore = new ObjectBankStore(mapper, store);
        ScriptService scripts = new ScriptService(mapper, store, settings, suites, new ScriptValidator(new PracticeFiles()), bankStore);
        TestFiles files = new TestFiles(store, scripts, mapper);
        SampleScripts samples = new SampleScripts(scripts, suites, new ObjectBankService(bankStore, scripts, suites), files);
        String pid = samples.add("u1", "T");
        for (AutomationScript s : scripts.inProject("u1", pid)) {
            s.steps.forEach(st -> assertEquals(st.setup, st.stopOnFailure, s.name + " / " + st.name));
            s.steps.stream().flatMap(st -> st.actions.stream()).filter(x -> !"wait_time".equals(x.type))
                    .forEach(x -> assertEquals(60_000 + x.extraWaitMs, x.waitMs, s.name + " / " + x.description));
        }
    }

    @Test
    void whyItFailedSaysHowLongItWaited() {
        Action click = act("click", loc("xpath", "//button[.='Save']"), 60_000);
        assertEquals("Waited 1 min (the default) for //button[.='Save'] to be visible and enabled", ErrorExplainer.waited(click, 60_010L, "Timeout 60000ms exceeded."));
        Action visible = extra(act("is_visible", loc("xpath", "//button[.='Save']"), 80_000), 20_000);
        assertEquals("Waited 1 min 20 s (1 min default + 20 s extra) for //button[.='Save'] to be visible", ErrorExplainer.waited(visible, 80_002L, "Locator expected to be visible"));
        Action not = act("is_visible", loc("testid", "spinner"), 1_500, "not", true);
        assertEquals("Waited 1.5 s (the default) for getByTestId('spinner') to be hidden", ErrorExplainer.waited(not, 1_600L, ""));
        assertEquals("Waited 1 min (the default) for the page to load", ErrorExplainer.waited(act("open_url", null, 60_000, "url", "/x"), 60_000L, "Timeout"));
        assertNull(ErrorExplainer.waited(click, 300L, "Element is not an <input>"), "it failed quickly for another reason");
        assertNull(ErrorExplainer.waited(act("wait_time", null, 2_000), 2_000L, "Timeout"), "Fixed Wait never says it");
        assertEquals("2 min 30 s", com.tcm.automation.WaitPolicy.time(150_000));
        assertEquals("6 min", com.tcm.automation.WaitPolicy.time(360_000));
    }
}
