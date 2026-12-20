package com.tcm.automation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.microsoft.playwright.Browser;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.assertions.LocatorAssertions;
import com.microsoft.playwright.options.AriaRole;
import com.microsoft.playwright.options.FilePayload;
import com.microsoft.playwright.options.FormData;
import com.microsoft.playwright.options.RequestOptions;
import com.tcm.automation.importer.ReportImportService;
import com.tcm.automation.runner.Browsers;
import com.tcm.gen.AiClient;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Live run results, Overview, Object Bank, Data, Test files, Settings and the report import.
 * Skipped when the front end isn't built or Chromium is missing. Pictures go to target/r1-shots when -Dr1.shots=true.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class StepCraftPagesUiTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static int port;

    @DynamicPropertySource
    static void app(DynamicPropertyRegistry r) throws IOException {
        String dir = Files.createTempDirectory("sc-pages").toString();
        try (ServerSocket s = new ServerSocket(0)) {
            port = s.getLocalPort();
        }
        r.add("tcm.data-dir", () -> dir);
        r.add("server.port", () -> port);
    }

    @Autowired Browsers browsers;
    @Autowired ReportImportService imports;

    private Browsers.Started started;
    private Browser browser;
    private String password = "Welcome@TestFlow1";
    private Page page;
    private String project;
    private final List<String> errors = new ArrayList<>();

    @BeforeAll
    void open() {
        Assumptions.assumeTrue(getClass().getResource("/static/index.html") != null, "The front end isn't built");
        Assumptions.assumeTrue(browsers.chromium().installed(), "Chromium isn't installed");
        started = Browsers.start();
        browser = started.playwright().chromium().launch();
    }

    @AfterAll
    void close() {
        if (started != null) {
            started.playwright().close();
            started.kill();
        }
    }

    @BeforeEach
    void signIn() throws IOException {
        errors.clear();
        imports.useAi((m, s, u, i, t, w) -> { throw new AiClient.AiException("Groq error 503: busy"); });
        page = browser.newContext(new Browser.NewContextOptions().setViewportSize(1440, 900)).newPage();
        page.setDefaultTimeout(15_000);
        page.onPageError(errors::add);
        page.onConsoleMessage(m -> { if ("error".equals(m.type()) && !m.text().contains("400")) errors.add(m.text()); });
        JsonNode me = post("/api/auth/login", "{\"email\":\"arenaho.muhali@testflow.local\",\"password\":\"" + password + "\"}");
        if (me.path("mustChangePassword").asBoolean()) {
            post("/api/auth/password", "{\"currentPassword\":\"" + password + "\",\"newPassword\":\"Pages-Pass-42!\"}");
            password = "Pages-Pass-42!";
        }
        project = post("/api/projects", "{\"name\":\"Pages " + System.nanoTime() + "\"}").path("id").asText();
        String key = "stepcraft.project." + read("/api/auth/me").path("id").asText() + "";
        page.addInitScript("if (!localStorage.getItem('" + key + "')) localStorage.setItem('" + key + "', '" + project + "')"); // this test's project is the chosen one
    }

    @AfterEach
    void noErrors(org.junit.jupiter.api.TestInfo info) {
        if (Boolean.getBoolean("r1.shots")) page.screenshot(new Page.ScreenshotOptions().setPath(Path.of("target/r1-shots/end-" + info.getTestMethod().orElseThrow().getName().substring(0, 8) + ".png")));
        page.context().close();
        assertEquals(List.of(), errors, "errors in the browser");
    }

    // ---------------------------------------------------------------- helpers

    private static String url(String path) {
        return "http://localhost:" + port + path;
    }

    private JsonNode post(String path, String body) throws IOException {
        var res = page.request().post(url(path), RequestOptions.create().setHeader("Content-Type", "application/json").setData(body));
        assertTrue(res.ok(), path + " → " + res.status() + " " + res.text());
        return JSON.readTree(res.text());
    }

    private JsonNode read(String path) throws IOException {
        var res = page.request().get(url(path));
        assertTrue(res.ok(), path + " → " + res.status());
        return JSON.readTree(res.text());
    }

    private Locator button(String name) {
        return page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName(name).setExact(true));
    }

    private static Locator button(Locator in, String name) {
        return in.getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName(name).setExact(true));
    }

    private Locator region(String name) {
        return page.getByRole(AriaRole.REGION, new Page.GetByRoleOptions().setName(name).setExact(true));
    }

    private Locator article(String name) {
        return page.getByRole(AriaRole.ARTICLE, new Page.GetByRoleOptions().setName(name).setExact(true));
    }

    private Locator menuItem(String name) {
        return page.getByRole(AriaRole.MENUITEM, new Page.GetByRoleOptions().setName(name));
    }

    private Locator headline() {
        return page.locator("h1 [role=status]");
    }

    private void headlineBecomes(String words) {
        assertThat(headline()).hasText(words, new LocatorAssertions.HasTextOptions().setTimeout(120_000));
    }

    private Locator heading(String name) {
        return page.getByRole(AriaRole.HEADING, new Page.GetByRoleOptions().setName(name));
    }

    private void fits(String where) {
        try { // the side menu slides away first when the window gets narrow
            page.waitForFunction("document.documentElement.scrollWidth <= innerWidth", null, new Page.WaitForFunctionOptions().setTimeout(3000));
        } catch (com.microsoft.playwright.TimeoutError e) {
            fail(where + " scrolls sideways");
        }
    }

    private void shot(String name) {
        com.tcm.Looks.check(page, name);
        if (Boolean.getBoolean("r1.shots")) page.screenshot(new Page.ScreenshotOptions().setPath(Path.of("target/r1-shots/" + name + ".png")).setFullPage(true));
    }

    /** Leave request with 2 data rows; the second one expects the wrong message. */
    private String leaveScript() throws IOException {
        String id = post("/api/automation/projects/" + project + "/scripts", "{\"name\":\"Request leave\"}").path("id").asText();
        post("/api/automation/scripts/" + id + "/steps", """
                {"name":"Ask for leave","enabled":true,"actions":[
                 {"type":"open_url","enabled":true,"fields":{"url":"/practice/leave.html"}},
                 {"type":"fill","enabled":true,"locator":{"type":"label","value":"Days"},"fields":{"text":"{{request_data.days}}"}},
                 {"type":"click","enabled":true,"locator":{"type":"role","role":"button","value":"Submit"},"fields":{"button":"left"}},
                 {"type":"get_input_value","enabled":true,"locator":{"type":"label","value":"Days"},"fields":{"saveAs":"asked"}},
                 {"type":"text_equals","enabled":true,"locator":{"type":"testid","value":"message"},"fields":{"expected":"{{expected_data.message}}","mode":"exact"}},
                 {"type":"reload","enabled":true}]}""");
        post("/api/automation/scripts/" + id + "/steps", "{\"name\":\"Afterwards\",\"enabled\":true,\"actions\":[{\"type\":\"get_title\",\"enabled\":true,\"fields\":{\"saveAs\":\"title\"}}]}");
        var res = page.request().put(url("/api/automation/scripts/" + id + "/data"), RequestOptions.create().setHeader("Content-Type", "application/json")
                .setData("{\"request\":{\"columns\":[\"days\"],\"rows\":[[\"5\"],[\"6\"]]},\"expected\":{\"columns\":[\"message\"],\"rows\":[[\"Request saved\"],[\"Request sent\"]]}}"));
        assertTrue(res.ok(), res.text());
        return id;
    }

    /** A small report made on the practice site: log in, then answer a prompt. */
    private static String practiceReport(int port) {
        String base = "http://localhost:" + port + "/practice/";
        return """
                {"format":"testflow-report-steps","version":1,
                 "session":{"name":"Practice log in and prompt","browser":"Chrome 143","os":"Windows 11","window":"1280x800","stepCount":10},
                 "pages":[{"id":"p1","title":"Log in – Practice site","url":"BASElogin.html"},
                          {"id":"p2","title":"Welcome – Practice site","url":"BASEwelcome.html?user=tester&remember=yes"},
                          {"id":"p3","title":"Dialogs – Practice site","url":"BASEdialogs.html"}],
                 "steps":[
                  {"number":1,"pageId":"p1","actionType":"open","action":"Open URL","description":"Opened the log in page","xpath":null,"value":"BASElogin.html","note":null,"time":"10:00:01"},
                  {"number":2,"pageId":"p1","actionType":"type","action":"Type","description":"Typed into the Username field","xpath":"//input[@id='username']","value":"tester","note":null,"time":"10:00:03"},
                  {"number":3,"pageId":"p1","actionType":"type","action":"Type","description":"Typed into the Password field","xpath":"//input[@id='password']","value":"Password1","note":null,"time":"10:00:05"},
                  {"number":4,"pageId":"p1","actionType":"check","action":"Tick checkbox","description":"Ticked “Remember me”","xpath":"//input[@id='remember']","value":"checked","note":null,"time":"10:00:06"},
                  {"number":5,"pageId":"p1","actionType":"click","action":"Click","description":"Clicked the “Log in” button","xpath":"//button[@id='loginButton']","value":null,"note":null,"time":"10:00:07"},
                  {"number":6,"pageId":"p2","actionType":"navigate","action":"Page changed","description":"Page changed to Welcome","xpath":null,"value":"BASEwelcome.html?user=tester&remember=yes","note":null,"time":"10:00:08"},
                  {"number":7,"pageId":"p3","actionType":"open","action":"Open URL","description":"Opened the dialogs page","xpath":null,"value":"BASEdialogs.html","note":null,"time":"10:00:12"},
                  {"number":8,"pageId":"p3","actionType":"note","action":"Note","description":"The next button asks for a name","xpath":null,"value":null,"note":null,"time":"10:00:13"},
                  {"number":9,"pageId":"p3","actionType":"click","action":"Click","description":"Clicked “Show prompt”","xpath":"//button[@id='showPrompt']","value":null,"note":null,"time":"10:00:14"},
                  {"number":10,"pageId":"p3","actionType":"alert","action":"Browser dialog","description":"A prompt was answered","xpath":null,"value":"“What is your name?” → OK: “Thandi”","note":null,"time":"10:00:16"}]}
                """.replace("BASE", base);
    }

    // ---------------------------------------------------------------- tests

    @Test
    void runResults_live_whyItFailed_rows_rerun_andRunFromHere() throws Exception {
        String id = leaveScript();
        page.navigate(url("/scripts/" + id));
        button("Run").click();
        assertThat(headline()).hasText(Pattern.compile("^(Waiting for its turn|Running – action \\d+ of 14)$")); // it moves by itself
        headlineBecomes("Failed – 1 of 2 data rows");
        assertThat(page.getByText("Run 1 · Request leave")).isVisible();

        // the row that failed is open, with its data
        assertThat(region("Data rows").getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName(Pattern.compile("^Row 2: Failed")))).hasAttribute("aria-pressed", "true");
        assertThat(region("Data rows")).containsText("days = 6");
        assertThat(region("Summary").getByRole(AriaRole.IMG)).hasAttribute("aria-label", "12 passed, 1 failed, 1 skipped");
        Locator why = region("Why action 5 failed");
        assertThat(why).containsText("Request sent"); // expected
        assertThat(why).containsText("Request saved"); // actual
        assertThat(why).containsText("Waited ");
        assertThat(why).containsText("getByTestId");
        assertThat(region("Step 1: Ask for leave").getByRole(AriaRole.LISTITEM).nth(1)).containsText("6from {{request_data.days}}".replace("6from", "6 from"));
        assertThat(region("Step 1: Ask for leave").getByRole(AriaRole.LISTITEM, new Locator.GetByRoleOptions().setName("Action 6: Reload, skipped"))).isVisible();
        assertThat(region("Step 2: Afterwards")).containsText("Ran anyway – step 1 failed");
        shot("r3-run");

        // pictures: the one of the failure, then through the list with the keyboard
        why.getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName(Pattern.compile("^Open the picture: When it failed"))).click();
        Locator dialog = page.getByRole(AriaRole.DIALOG);
        assertThat(dialog.locator("img")).isVisible();
        page.keyboard().press("Escape");
        assertThat(dialog).hasCount(0);
        region("Step 1: Ask for leave").getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Open the picture of action 1").setExact(true)).click();
        assertThat(dialog).containsText("Row 2 · Step 1: Ask for leave · Action 1: Open URL");
        page.keyboard().press("ArrowRight");
        assertThat(dialog).containsText("Action 2: Fill");
        page.keyboard().press("Escape");
        assertThat(dialog).hasCount(0);

        // failures only, and the row that passed
        page.getByLabel("Failures only").click();
        assertThat(page.getByRole(AriaRole.LISTITEM, new Page.GetByRoleOptions().setName(Pattern.compile("^Action ")))).hasCount(1);
        region("Data rows").getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName(Pattern.compile("^Row 1: Passed"))).click();
        assertThat(page.getByText("Nothing failed in this row.")).isVisible();
        page.getByLabel("Failures only").click();
        assertThat(region("Step 1: Ask for leave")).containsText("asked = 5");

        // only the row that failed runs again
        button("Re-run failed").click();
        assertThat(page.getByText("Run 2 · Request leave")).isVisible();
        headlineBecomes("Failed – 1 of 1 data row");
        assertThat(page.getByText("the rows that failed in run 1")).isVisible();
        assertThat(region("Data rows").getByRole(AriaRole.BUTTON)).hasCount(1);

        // run from here: just step 2
        button(region("Step 2: Afterwards"), "More for action 1").click();
        menuItem("Run from here").click();
        assertThat(page.getByText("Run 3 · Request leave")).isVisible();
        headlineBecomes("Passed");

        // open in editor goes to the action
        page.goBack();
        assertThat(page.getByText("Run 2 · Request leave")).isVisible();
        region("Why action 5 failed").getByText("Open in editor").click();
        assertThat(page.locator(".sc-action.sc-selected input[aria-label='Action 5 type']")).hasValue("Text Equals");

        // stop a long run
        String slow = post("/api/automation/projects/" + project + "/scripts", "{\"name\":\"Slow one\"}").path("id").asText();
        post("/api/automation/scripts/" + slow + "/steps", "{\"name\":\"Wait\",\"enabled\":true,\"actions\":[{\"type\":\"wait_time\",\"waitMs\":60000,\"enabled\":true},{\"type\":\"fill\",\"enabled\":true,\"locator\":{\"type\":\"id\",\"value\":\"x\"},\"fields\":{\"text\":\"{{var.nothing}}\"}}]}");
        // a dry run finds the variable nobody saves, and leads to it
        page.navigate(url("/scripts/" + slow));
        page.getByLabel("Dry run", new Page.GetByLabelOptions().setExact(true)).click();
        button("Run").click();
        headlineBecomes("1 thing to fix");
        page.getByText(Pattern.compile("^Step 1 \\(Wait\\) · Action 2 \\(Fill\\)")).click();
        assertThat(page.locator(".sc-action.sc-selected input[aria-label='Action 2 type']")).hasValue("Fill");
        button("Run from here").or(page.getByLabel("More for action 1")).first().click();
        menuItem("Run from here").click(); // the server says the same before a real run, on the action itself
        assertThat(page.getByRole(AriaRole.ALERT, new Page.GetByRoleOptions().setName("Things to fix"))).containsText("Action 2 (Fill)");
        page.locator(".sc-action.sc-selected input[aria-label='Text']").fill("hello");
        button("Run").click();
        assertThat(headline()).hasText("Running – action 1 of 2", new LocatorAssertions.HasTextOptions().setTimeout(60_000));
        button("Stop").click();
        headlineBecomes("Stopped");

        page.setViewportSize(390, 844);
        page.navigate(url("/scripts/" + id + "/runs/" + read("/api/automation/scripts/" + id + "/runs").path("runs").get(1).path("id").asText()));
        region("Why action 5 failed").waitFor();
        fits("results");
        shot("r3-phone-run");
    }

    @Test
    void overview_objectBank_data_files_andSettings() throws Exception {
        String id = leaveScript();
        post("/api/automation/scripts/" + id + "/runs", "{}");
        page.navigate(url("/overview"));
        assertThat(region("Scripts")).containsText("Request leave");
        assertThat(page.getByText("failed last time")).isVisible();
        assertThat(region("Latest runs").getByText("Failed", new Locator.GetByTextOptions().setExact(true))).isVisible(new LocatorAssertions.IsVisibleOptions().setTimeout(120_000));
        shot("r3-overview");
        region("Latest runs").getByRole(AriaRole.LINK).first().click();
        headlineBecomes("Failed – 1 of 2 data rows");

        // ---- Object Bank: add with a test on a page, use it, change it, and a used item can't be deleted
        page.navigate(url("/object-bank"));
        assertThat(page.getByText("The Object Bank is empty")).isVisible();
        button("New item").click();
        button("Save item").click();
        assertThat(page.getByText("Give the item a name.")).isVisible();
        assertThat(page.getByText("Enter what to look for.")).isVisible();
        page.getByLabel("Item name").fill("Username box");
        page.locator("input[aria-label='How & where to find: find it by']").click();
        assertThat(page.getByRole(AriaRole.OPTION, new Page.GetByRoleOptions().setName("From Object Bank"))).hasCount(0);
        page.getByRole(AriaRole.OPTION, new Page.GetByRoleOptions().setName("CSS").setExact(true)).click();
        page.locator("input[aria-label='How & where to find: value']").fill("#username");
        button("Test locator").click();
        assertThat(page.getByText("Type the page to test on first")).isVisible();
        page.getByLabel("Page to test on").fill("/practice/login.html");
        button("Test locator").click();
        assertThat(page.getByText("1 element matches")).isVisible(new LocatorAssertions.IsVisibleOptions().setTimeout(60_000));
        page.getByRole(AriaRole.LINK, new Page.GetByRoleOptions().setName("Overview")).click(); // not saved yet
        assertThat(page.getByRole(AriaRole.DIALOG)).containsText("You have changes that aren't saved");
        button("Stay here").click();
        button("Save item").click();
        assertThat(article("Username box")).containsText("Not used yet");
        String item = read("/api/automation/projects/" + project + "/object-bank").get(0).path("id").asText();
        String login = post("/api/automation/projects/" + project + "/scripts", "{\"name\":\"Log in\"}").path("id").asText();
        post("/api/automation/scripts/" + login + "/steps", "{\"name\":\"Sign in\",\"enabled\":true,\"actions\":[{\"type\":\"open_url\",\"enabled\":true,\"fields\":{\"url\":\"/practice/login.html\"}},"
                + "{\"type\":\"fill\",\"enabled\":true,\"locator\":{\"type\":\"object_bank\",\"bankId\":\"" + item + "\"},\"fields\":{\"text\":\"tester\"}}]}");
        page.reload();
        assertThat(article("Username box")).containsText("Used in 1 action");
        button("Edit Username box").click();
        assertThat(article("Edit Username box")).containsText("Changing this item changes the 1 action that uses it.");
        page.getByLabel("Item description").fill("On the log in page");
        button("Save item").click();
        assertThat(article("Username box")).containsText("On the log in page");
        button("Delete Username box").click();
        button("Delete item").click();
        assertThat(page.getByRole(AriaRole.DIALOG).getByRole(AriaRole.ALERT)).containsText("is used in 1 action, so it can't be deleted"); // the server refuses; "Where it is used" lists the places
        page.keyboard().press("Escape");
        assertThat(page.getByRole(AriaRole.DIALOG)).hasCount(0);
        shot("r3-object-bank");
        page.getByText("Where it is used").click();
        page.getByText("Log in › Step 1 (Sign in) › Action 2 (Fill)").click();
        assertThat(page.locator(".sc-action.sc-selected input[aria-label='Action 2 type']")).hasValue("Fill");

        // ---- Data, Test files and Settings: choose the script, then work in place
        page.navigate(url("/data?script=" + id));
        page.getByLabel("Row 2, days").fill("7");
        button("Save data").click();
        assertThat(page.getByText("All changes saved")).isVisible();
        assertEquals("7", read("/api/automation/scripts/" + id).path("data").path("request").path("rows").get(1).get(0).asText());
        shot("r3-data");

        page.navigate(url("/files?script=" + id));
        page.locator("input[type=file]").setInputFiles(new FilePayload("note.txt", "text/plain", "hello".getBytes(StandardCharsets.UTF_8)));
        assertThat(region("Test files")).containsText("not used yet");
        page.locator("input[type=file]").setInputFiles(new FilePayload("note.txt", "text/plain", "hello again".getBytes(StandardCharsets.UTF_8)));
        button("Replace").click();
        assertThat(region("Test files")).containsText("11 B");
        button("Delete note.txt").click();
        button("Delete file").click();
        assertThat(region("Test files")).containsText("No test files yet.");
        Path huge = Files.createTempFile("huge", ".bin"); // from the disk: sending 21 MB through the test driver is too much for a small PC
        try (java.io.RandomAccessFile f = new java.io.RandomAccessFile(huge.toFile(), "rw")) { f.setLength(21L * 1024 * 1024); }
        page.locator("input[type=file]").setInputFiles(huge);
        assertThat(page.getByRole(AriaRole.ALERT)).containsText("is bigger than 20 MB.");
        assertEquals(0, read("/api/automation/scripts/" + id + "/files").path("files").size());
        Files.delete(huge);

        page.navigate(url("/settings"));
        page.locator("input[role=combobox], input[aria-haspopup=listbox]").first().click();
        page.getByRole(AriaRole.OPTION, new Page.GetByRoleOptions().setName("Log in").setExact(true)).click();
        assertThat(page.getByLabel("Script name")).hasValue("Log in");
        page.getByLabel("Script name").fill("Log in again");
        button("Save settings").click();
        assertThat(button("Save settings")).isDisabled();
        assertEquals("Log in again", read("/api/automation/scripts/" + login).path("name").asText());

        page.setViewportSize(390, 844);
        for (String p : List.of("overview", "object-bank", "data", "files", "settings")) {
            page.navigate(url("/" + p));
            page.getByRole(AriaRole.HEADING, new Page.GetByRoleOptions().setLevel(1)).waitFor();
            assertThat(page.locator(".mantine-Skeleton-root")).hasCount(0);
            fits(p);
            shot("r3-phone-" + p);
        }
    }

    @Test
    void importAReport_review_create_run_addToAScript_andCancel() throws Exception {
        FilePayload report = new FilePayload("practice-report.json", "application/json", practiceReport(port).getBytes(StandardCharsets.UTF_8));
        page.navigate(url("/new"));
        page.getByText("Choose other options").click();
        button("Read the report").click();
        assertThat(page.getByRole(AriaRole.ALERT)).hasText("Choose the report file first.");
        page.locator("input[type=file]").setInputFiles(report);
        page.getByLabel("Turn typed values into Request Data").click();
        button("Read the report").click();
        heading("Review before saving").waitFor(new Locator.WaitForOptions().setTimeout(60_000));
        assertThat(region("Review")).containsText("10 report steps → 9 actions · 1 skipped · 0 need review · 9 ticked");
        assertThat(page.getByText(ReportImportService.AI_UNAVAILABLE)).isVisible();
        assertThat(page.getByLabel("Script name")).hasValue("Practice log in and prompt");

        // an action is changed with the editor's own card
        button("Edit report step 2").click();
        page.getByLabel("Action 1 description").fill("Type the user name");
        button("Edit report step 2").click();
        // an empty name is stopped
        page.getByLabel("Script name").fill("");
        button("Create script").click();
        assertThat(page.getByRole(AriaRole.ALERT)).containsText("Give the script a name.");
        page.getByLabel("Script name").fill("From the report");
        shot("r3-import");
        button("Create script").click();
        heading("From the report").waitFor(new Locator.WaitForOptions().setTimeout(30_000));
        String id = page.url().substring(page.url().lastIndexOf('/') + 1);
        JsonNode s = read("/api/automation/scripts/" + id);
        assertEquals("Type the user name", s.path("steps").get(0).path("actions").get(1).path("description").asText());
        assertEquals("tester", s.path("data").path("request").path("rows").get(0).get(0).asText());
        assertThat(page.getByText(Pattern.compile("^practice-report.json ·"))).isVisible();
        button("Run").click();
        headlineBecomes("Passed");

        // a report only CREATES scripts: the editor has no "from a report" way in
        int steps = s.path("steps").size();
        page.navigate(url("/scripts/" + id));
        page.getByLabel("Add step").click();
        assertThat(menuItem("Web UI step")).isVisible();
        assertThat(page.getByRole(AriaRole.MENUITEM).filter(new Locator.FilterOptions().setHasText(Pattern.compile("report", Pattern.CASE_INSENSITIVE)))).hasCount(0);
        // a review that was started for an existing script (older versions could) still adds its steps
        var more = page.request().post(url("/api/automation/projects/" + project + "/imports"), RequestOptions.create().setMultipart(FormData.create().set("file", report).set("scriptId", id)));
        assertTrue(more.ok(), more.text());
        page.navigate(url("/import/" + JSON.readTree(more.text()).path("id").asText()));
        assertThat(region("Review")).containsText("These steps go at the end of “From the report”.", new LocatorAssertions.ContainsTextOptions().setTimeout(60_000));
        button("Add the steps").click();
        heading("From the report").waitFor();
        assertThat(page.getByRole(AriaRole.LIST, new Page.GetByRoleOptions().setName("Steps")).getByRole(AriaRole.LISTITEM)).hasCount(steps * 2);

        // the long sample PDF on a phone; cancelling saves nothing
        page.setViewportSize(390, 844);
        var res = page.request().post(url("/api/automation/projects/" + project + "/imports"), RequestOptions.create().setMultipart(FormData.create()
                .set("file", new FilePayload("TestFlow_Report_Steps_Sample.pdf", "application/pdf", Files.readAllBytes(Path.of("docs", "samples", "TestFlow_Report_Steps_Sample.pdf"))))));
        assertTrue(res.ok(), res.text());
        page.navigate(url("/import/" + JSON.readTree(res.text()).path("id").asText()));
        assertThat(region("Review")).containsText(Pattern.compile("^43 report steps → "), new LocatorAssertions.ContainsTextOptions().setTimeout(60_000));
        button("Edit report step 34").click();
        page.getByLabel("Action 1 description").waitFor();
        fits("the import review");
        shot("r3-phone-import");
        button("Cancel").click();
        button("Cancel import").click();
        page.waitForURL("**/new");
        assertEquals(1, read("/api/automation/projects/" + project + "/scripts").size(), "nothing more was saved");
    }

    /** What blocked, soft and stopped mean in the results, how long an action waited, and opening a saved download. */
    @Test
    void blocked_stopped_softFailures_andDownloads() throws Exception {
        String id = post("/api/automation/projects/" + project + "/scripts", "{\"name\":\"Blocked\"}").path("id").asText();
        for (String step : List.of(
                "{\"name\":\"Read the id\",\"actions\":[{\"type\":\"get_text\",\"locator\":{\"type\":\"testid\",\"value\":\"no-such-id\"},\"fields\":{\"saveAs\":\"employeeId\"}}]}",
                "{\"name\":\"Use the id\",\"actions\":[{\"type\":\"fill\",\"locator\":{\"type\":\"label\",\"value\":\"Days\"},\"fields\":{\"text\":\"{{var.employeeId}}\"}}]}",
                "{\"name\":\"Gate\",\"stopOnFailure\":true,\"actions\":[{\"type\":\"click\",\"locator\":{\"type\":\"text\",\"value\":\"No such button\"}}]}",
                "{\"name\":\"After\",\"actions\":[{\"type\":\"reload\"}]}")) post("/api/automation/scripts/" + id + "/steps", step);
        page.navigate(url("/scripts/" + id));
        button("Run").click();
        headlineBecomes("Failed at step 1, action 1");
        Locator blocked = region("Step 2: Use the id").getByRole(AriaRole.LISTITEM, new Locator.GetByRoleOptions().setName("Action 1: Fill, blocked"));
        assertThat(blocked).containsText("Needs {{var.employeeId}}, which Step 1 · Action 1 (Get Text) should have saved, but it failed.");
        // the tests run with a 5-second base wait (src/test/resources/config); the app's is 1 minute
        assertThat(region("Step 3: Gate")).containsText("Waited 5 s (the default) for getByText('No such button') to be visible and enabled");
        assertThat(region("Step 4: After")).containsText("Stopped: step Gate failed");
        shot("r5-blocked");
        var res = page.request().put(url("/api/automation/projects/" + project + "/settings"), RequestOptions.create().setHeader("Content-Type", "application/json").setData("{\"defaultWaitMs\":1000}"));
        assertFalse(res.ok(), "the old wait setting of a project is gone");

        // the samples: two soft failures that don't stop the run, and a download that opens
        JsonNode samples = read("/api/automation/projects/" + post("/api/automation/samples", "{}").path("projectId").asText() + "/scripts");
        String soft = null, downloads = null;
        for (JsonNode x : samples) {
            if ("Soft assertions".equals(x.path("name").asText())) soft = x.path("id").asText();
            if ("Downloads".equals(x.path("name").asText())) downloads = x.path("id").asText();
        }
        page.navigate(url("/scripts/" + soft));
        button("Run").click();
        assertThat(button("Run again")).isVisible(new LocatorAssertions.IsVisibleOptions().setTimeout(90_000));
        assertThat(headline()).hasText(Pattern.compile("^Failed"));
        assertThat(region("Summary").getByRole(AriaRole.IMG)).hasAttribute("aria-label", Pattern.compile("2 soft-failed$"));
        page.getByLabel("Failures only").click();
        assertThat(page.getByRole(AriaRole.LISTITEM, new Page.GetByRoleOptions().setName(Pattern.compile("soft-failed$")))).hasCount(2);
        assertThat(page.getByRole(AriaRole.REGION, new Page.GetByRoleOptions().setName(Pattern.compile("^Why action \\d+ failed$")))).hasCount(2);
        shot("r5-soft");

        page.navigate(url("/scripts/" + downloads));
        button("Run").click();
        headlineBecomes("Passed");
        Locator link = page.getByRole(AriaRole.LINK, new Page.GetByRoleOptions().setName("report.csv")).first();
        assertTrue(page.request().get(url(link.getAttribute("href"))).text().contains("Priya Naidoo"), "the saved download opens from the results");
        page.setViewportSize(390, 844);
        fits("the results with a download");
    }
}
