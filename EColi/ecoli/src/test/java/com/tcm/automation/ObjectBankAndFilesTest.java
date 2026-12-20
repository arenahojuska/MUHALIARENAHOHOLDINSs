package com.tcm.automation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tcm.automation.model.AutomationRun;
import com.tcm.automation.model.AutomationRun.Status;
import com.tcm.automation.model.AutomationScript;
import com.tcm.automation.model.AutomationScript.Action;
import com.tcm.automation.model.AutomationScript.Locator;
import com.tcm.automation.model.AutomationScript.Step;
import com.tcm.automation.runner.Browsers;
import com.tcm.automation.service.ObjectBankService;
import com.tcm.automation.service.RunService;
import com.tcm.automation.service.ScriptService;
import com.tcm.automation.service.TestFiles;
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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;

import static org.junit.jupiter.api.Assertions.*;

/** The Object Bank and Test Files, with real runs against the practice site (skipped when Chromium isn't installed). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT)
class ObjectBankAndFilesTest {

    @DynamicPropertySource
    static void app(DynamicPropertyRegistry r) throws IOException {
        String dir = Files.createTempDirectory("sc-bank").toString();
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
    @Autowired ObjectBankService bank;
    @Autowired TestFiles files;
    @Autowired Browsers browsers;
    @Autowired ObjectMapper mapper;

    private String project;

    @BeforeEach
    void setUp() {
        project = suites.createProject("u1", "Bank " + System.nanoTime()).getId();
    }

    private static Locator loc(String type, String value) {
        Locator l = new Locator();
        l.type = type;
        l.value = value;
        return l;
    }

    private static Locator fromBank(String id) {
        Locator l = new Locator();
        l.type = "object_bank";
        l.bankId = id;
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

    private AutomationScript script(String name, Action... actions) {
        Step st = new Step();
        st.name = "Main";
        st.actions = new ArrayList<>(List.of(actions));
        AutomationScript s = scripts.create("u1", "Tester", project, name, null);
        return scripts.addStep("u1", "Tester", s.id, st);
    }

    private AutomationRun finished(String id) throws Exception {
        for (int i = 0; i < 1800; i++) {
            AutomationRun r = mapper.readValue(runs.json(id, "u1"), AutomationRun.class);
            if (r.status.finished() && !runs.isRunning(r.scriptId)) return r;
            Thread.sleep(100);
        }
        throw new AssertionError("the run never ended");
    }

    @Test
    void changingAnItemChangesEveryActionThatUsesIt_andAnItemInUseCantBeDeleted() throws Exception {
        Assumptions.assumeTrue(browsers.chromium().installed(), "Chromium isn't installed");
        var item = bank.create("u1", "Tester", project, new ObjectBankService.Change("Leave balance", "The days left", loc("testid", "leave-balance")));
        AutomationScript one = script("One", a("open_url", null, "url", "/practice/leave.html"),
                a("text_equals", fromBank(item.id()), "expected", "15 days", "mode", "exact"));
        AutomationScript two = script("Two", a("open_url", null, "url", "/practice/leave.html"), a("is_visible", fromBank(item.id())));
        assertEquals(2, bank.get("u1", project, item.id()).usages().size(), "Used in 2 actions");

        AutomationRun before = finished(runs.start("u1", "Tester", one.id).id);
        assertEquals(Status.PASSED, before.status);
        assertTrue(before.results.get(1).summary.startsWith("Object Bank \"Leave balance\": getByTestId('leave-balance')"), before.results.get(1).summary);

        // change the item: both scripts now use the new locator, without being edited
        bank.update("u1", "Tester", project, item.id(), new ObjectBankService.Change("Leave balance", null, loc("css", "[data-testid=leave-balance]")));
        AutomationRun after = finished(runs.start("u1", "Tester", one.id).id);
        assertEquals(Status.PASSED, after.status);
        assertTrue(after.results.get(1).summary.contains("locator('[data-testid=leave-balance]')"), after.results.get(1).summary);
        AutomationRun other = finished(runs.start("u1", "Tester", two.id).id);
        assertTrue(other.results.get(1).summary.contains("[data-testid=leave-balance]"), other.results.get(1).summary);
        assertEquals("object_bank", scripts.owned(two.id, "u1").steps.get(0).actions.get(1).locator.type, "the script still points to the item");

        // in use: can't be deleted, and the message says where
        ValidationException e = assertThrows(ValidationException.class, () -> bank.delete("u1", project, item.id()));
        assertTrue(e.getMessage().contains("\"Leave balance\" is used in 2 actions, so it can't be deleted"), e.getMessage());
        assertTrue(e.problems().stream().anyMatch(p -> p.message().equals("One › Step 1 (Main) › Action 2 (Text Equals)")), e.problems().toString());
        assertTrue(e.problems().stream().anyMatch(p -> p.message().equals("Two › Step 1 (Main) › Action 2 (Is Visible)")), e.problems().toString());
        scripts.delete("u1", one.id);
        scripts.delete("u1", two.id);
        bank.delete("u1", project, item.id());
        assertTrue(bank.list("u1", project).isEmpty());
    }

    @Test
    void itemsAreCheckedAndPrivate() {
        var item = bank.create("u1", "Tester", project, new ObjectBankService.Change("Save", null, loc("testid", "save")));
        ValidationException same = assertThrows(ValidationException.class,
                () -> bank.create("u1", "Tester", project, new ObjectBankService.Change("save", null, loc("testid", "x"))));
        assertTrue(same.getMessage().contains("already an item called save"), same.getMessage());
        ValidationException badXpath = assertThrows(ValidationException.class,
                () -> bank.create("u1", "Tester", project, new ObjectBankService.Change("Bad", null, loc("xpath", "//button[@id='x'"))));
        assertEquals("locator.value", badXpath.problems().get(0).field());
        assertThrows(ValidationException.class, () -> bank.create("u1", "Tester", project, new ObjectBankService.Change("Loop", null, fromBank(item.id()))));
        assertThrows(NoSuchElementException.class, () -> bank.list("someone-else", project), "another user sees nothing");
        assertThrows(NoSuchElementException.class, () -> bank.delete("someone-else", project, item.id()));
        // an action can't point to an item that isn't there
        ValidationException missing = assertThrows(ValidationException.class, () -> script("Broken", a("click", fromBank("ob-nope"), "button", "left")));
        assertEquals("locator.bankId", missing.problems().get(0).field());
        // or forget to choose one
        ValidationException none = assertThrows(ValidationException.class, () -> script("Empty", a("click", fromBank(null), "button", "left")));
        assertTrue(none.problems().get(0).message().contains("Choose an item from the Object Bank"));
    }

    @Test
    void testFilesUploadAndRun_tooBigIsRefused_missingStopsTheRun_andTheyArePrivate() throws Exception {
        Assumptions.assumeTrue(browsers.chromium().installed(), "Chromium isn't installed");
        AutomationScript s = script("Upload", a("open_url", null, "url", "/practice/forms.html"),
                a("upload_file", loc("testid", "upload"), "file", "test:my notes.txt"),
                a("text_equals", loc("testid", "upload-result"), "expected", "Chosen: my notes.txt", "mode", "exact"));
        // not uploaded yet: the run doesn't start
        ValidationException notThere = assertThrows(ValidationException.class, () -> runs.start("u1", "Tester", s.id));
        assertTrue(notThere.problems().stream().anyMatch(p -> p.message().contains("my notes.txt isn't in Test Files")), notThere.problems().toString());

        files.upload("u1", "Tester", s.id, "C:\\Users\\me\\my notes.txt", "hello".getBytes(StandardCharsets.UTF_8), false);
        assertEquals(List.of("my notes.txt"), files.list("u1", s.id).stream().map(TestFiles.Info::name).toList(), "only the file name is kept");
        AutomationRun r = finished(runs.start("u1", "Tester", s.id).id);
        assertEquals(Status.PASSED, r.status, String.valueOf(r.results.stream().filter(x -> x.failure != null).map(x -> x.failure.reason).toList()));

        ValidationException twice = assertThrows(ValidationException.class, () -> files.upload("u1", "Tester", s.id, "my notes.txt", new byte[]{1}, false));
        assertTrue(twice.getMessage().contains("already in Test Files"));
        files.upload("u1", "Tester", s.id, "my notes.txt", new byte[]{1, 2}, true);
        assertEquals(2, files.list("u1", s.id).get(0).size(), "replaced");

        ValidationException big = assertThrows(ValidationException.class,
                () -> files.upload("u1", "Tester", s.id, "big.bin", new byte[(int) TestFiles.MAX_BYTES + 1], false));
        assertEquals("big.bin is 20.0 MB. Test files can be 20 MB at most.", big.getMessage());

        assertThrows(NoSuchElementException.class, () -> files.list("someone-else", s.id));
        assertThrows(NoSuchElementException.class, () -> files.read("someone-else", s.id, "my notes.txt"));

        // a copy of the script takes its test files along
        AutomationScript copy = scripts.duplicate("u1", "Tester", s.id);
        assertEquals(1, files.list("u1", copy.id).size());
        files.delete("u1", s.id, "my notes.txt");
        assertTrue(files.list("u1", s.id).isEmpty());
        assertTrue(files.read("u1", copy.id, "my notes.txt").isPresent(), "the copy keeps its own file");
    }
}
