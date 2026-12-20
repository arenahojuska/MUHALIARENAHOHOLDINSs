package com.tcm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.microsoft.playwright.Browser;
import com.microsoft.playwright.Download;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.assertions.LocatorAssertions;
import com.microsoft.playwright.options.AriaRole;
import com.microsoft.playwright.options.FilePayload;
import com.microsoft.playwright.options.RequestOptions;
import com.tcm.automation.runner.Browsers;
import com.tcm.gen.AiClient;
import com.tcm.gen.AiSettings;
import com.tcm.gen.GenerationService;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.regex.Pattern;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Test management and Test case generation, in a real browser. A stand-in answers for Egoli
 * and stops where the test tells it to, so the live progress screen can be checked moment by moment.
 * Skipped when the front end isn't built or Chromium is missing. Pictures go to target/r1-shots when -Dr1.shots=true.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TestManagementUiTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static int port;
    private static final StandIn AI = new StandIn();

    /** Waits at three places (when told to): the free-plan limit, the first scenario and a retry. */
    static class StandIn extends GeneratorTest.FakeAi {
        volatile boolean stops;
        volatile boolean broken;
        volatile String failure;
        final Semaphore there = new Semaphore(0), go = new Semaphore(0);

        private void hold() {
            if (!stops) return;
            there.release();
            go.acquireUninterruptibly();
        }

        void arrived() throws InterruptedException {
            assertTrue(there.tryAcquire(30, TimeUnit.SECONDS), "Egoli didn't get that far");
        }

        @Override
        public String json(String model, String system, String user, List<String> images, int maxTokens, Consumer<String> waiting) {
            if (failure != null && user.contains("Write the manual test cases") && user.contains("Reject a large file")) throw new AiClient.AiException(failure);
            if (user.contains("Group the testing") && stops) {
                waiting.accept("Pausing 15s for Egoli's free-plan limit – it carries on by itself");
                hold();
            } else if (user.contains("Write the manual test cases") && user.contains("Reject a large file")) {
                hold();
                if (!broken && stops) {
                    broken = true;
                    throw new AiClient.JsonFailedException("Egoli returned an answer that wasn't complete.", "");
                }
            }
            return super.json(model, system, user, images, maxTokens, waiting);
        }
    }

    @TestConfiguration
    static class Egoli {
        @Bean
        @Primary
        GenerationService standIn(ObjectMapper mapper, AiSettings settings, @org.springframework.beans.factory.annotation.Value("${tcm.data-dir}") String dir) {
            return new GenerationService(mapper, dir, settings, AI);
        }
    }

    @DynamicPropertySource
    static void app(DynamicPropertyRegistry r) throws IOException {
        String dir = Files.createTempDirectory("tm-ui").toString();
        Files.writeString(Path.of(dir, "keys.properties"), "groq.api-key=gsk_test_key_that_is_long_enough_123456\n");
        try (ServerSocket s = new ServerSocket(0)) {
            port = s.getLocalPort();
        }
        r.add("tcm.data-dir", () -> dir);
        r.add("server.port", () -> port);
        r.add("tcm.keys-file", () -> Path.of(dir, "keys.properties").toString());
    }

    @Autowired Browsers browsers;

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
        AI.stops = AI.broken = false;
        AI.failure = null;
        AI.there.drainPermits();
        AI.go.drainPermits();
        page = browser.newContext(new Browser.NewContextOptions().setViewportSize(1440, 900)).newPage();
        page.setDefaultTimeout(15_000);
        page.onPageError(errors::add);
        // a project without a design answers 404 for it, which the browser notes by itself
        page.onConsoleMessage(m -> { if ("error".equals(m.type()) && !(m.text().contains("404") && m.location().contains("/design"))) errors.add(m.text() + " " + m.location()); });
        JsonNode me = post("/api/auth/login", "{\"email\":\"arenaho.muhali@testflow.local\",\"password\":\"" + password + "\"}");
        if (me.path("mustChangePassword").asBoolean()) {
            post("/api/auth/password", "{\"currentPassword\":\"" + password + "\",\"newPassword\":\"Pages-Pass-42!\"}");
            password = "Pages-Pass-42!";
        }
        project = post("/api/projects", "{\"name\":\"Leave portal " + System.nanoTime() + "\"}").path("id").asText();
        String key = "stepcraft.project." + read("/api/auth/me").path("id").asText();
        page.addInitScript("if (!localStorage.getItem('" + key + "')) localStorage.setItem('" + key + "', '" + project + "')");
    }

    @AfterEach
    void noErrors(org.junit.jupiter.api.TestInfo info) {
        AI.go.release(50);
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

    private Locator menuItem(String name) {
        return page.getByRole(AriaRole.MENUITEM, new Page.GetByRoleOptions().setName(name).setExact(true));
    }

    private Locator tab(String name) {
        return page.getByRole(AriaRole.TAB, new Page.GetByRoleOptions().setName(name));
    }

    private Locator dialog(String name) {
        return page.getByRole(AriaRole.DIALOG, new Page.GetByRoleOptions().setName(name));
    }

    private Locator heading(String name) {
        return page.getByRole(AriaRole.HEADING, new Page.GetByRoleOptions().setName(name));
    }

    private static LocatorAssertions.IsVisibleOptions slowly() {
        return new LocatorAssertions.IsVisibleOptions().setTimeout(30_000);
    }

    private void fits(String where) {
        // the side menu slides away first when the window gets narrow
        try {
            page.waitForFunction("document.documentElement.scrollWidth <= innerWidth", null, new Page.WaitForFunctionOptions().setTimeout(3000));
        } catch (com.microsoft.playwright.TimeoutError e) {
            fail(where + " scrolls sideways: " + page.evaluate("[...document.querySelectorAll('main *')].filter(e => e.getBoundingClientRect().right > innerWidth + 1 && !e.closest('.sc-scroll, .sc-tabs, .sc-flowbox')).slice(0, 4).map(e => e.outerHTML.slice(0, 120)).join(' | ')"));
        }
    }

    private void shot(String name) {
        Looks.check(page, name);
        if (Boolean.getBoolean("r1.shots")) page.screenshot(new Page.ScreenshotOptions().setPath(Path.of("target/r1-shots/" + name + ".png")).setFullPage(true));
    }

    private static byte[] excel() throws IOException {
        String[][] rows = {{"Test Case ID", "Title", "Scenario", "Priority", "Step", "Action", "Expected Result"},
                {"LV-1", "Ask for annual leave", "Ask for leave", "High", "1", "Open the leave page", "The form shows"},
                {"", "", "", "", "2", "Send 3 days", "Request sent"},
                {"LV-2", "Ask for too many days", "Ask for leave", "Low", "1", "Send 90 days", "Not enough leave"},
                {"LV-3", "Manager approves", "Approve leave", "Critical", "1", "Approve the request", "Approved"}};
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            var sheet = wb.createSheet("Leave");
            for (int r = 0; r < rows.length; r++) {
                var row = sheet.createRow(r);
                for (int c = 0; c < rows[r].length; c++) row.createCell(c).setCellValue(rows[r][c]);
            }
            wb.write(out);
            return out.toByteArray();
        }
    }

    private static byte[] picture() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(600, 400, java.awt.image.BufferedImage.TYPE_INT_RGB), "png", out);
        return out.toByteArray();
    }

    private void fillGeneration(String name) throws IOException {
        page.navigate(url("/generation"));
        page.getByRole(AriaRole.TEXTBOX, new Page.GetByRoleOptions().setName("Name").setExact(true)).fill(name);
        page.locator("input[type=file]").first().setInputFiles(new FilePayload[]{
                new FilePayload("Leave_BRS.txt", "text/plain", "1. Upload an onboarding sheet of up to 5 MB. 2. Files over 5 MB are rejected.".getBytes(StandardCharsets.UTF_8)),
                new FilePayload("login.png", "image/png", picture())});
        assertThat(page.getByText("Leave_BRS.txt")).isVisible();
    }

    // ---------------------------------------------------------------- tests

    @Test
    void upload_runTheSteps_addEvidence_edit_andReport() throws Exception {
        page.navigate(url("/test-management"));
        assertThat(heading("No test cases here yet")).isVisible();
        page.locator("input[type=file]").first().setInputFiles(new FilePayload("Leave tests.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", excel()));
        assertThat(heading("Test cases (3)")).isVisible();
        assertThat(page.getByLabel("You are here")).containsText("Leave tests");
        shot("r4-suite");

        // sub-suites, search and sorting
        button("Approve leave (1)").click();
        assertThat(heading("Test cases (1)")).isVisible();
        button("All (3)").click();
        page.getByLabel("Search test cases").fill("too many");
        assertThat(heading("Test cases (1 of 3)")).isVisible();
        page.getByLabel("Search test cases").fill("");
        button("Priority").click();
        assertThat(page.locator("tbody tr").first()).containsText("Manager approves"); // critical first
        button("Priority").click();
        button("Priority").click();
        assertThat(page.locator("tbody tr").first()).containsText("Ask for annual leave");

        // run: a failed step fails the test and asks for a comment; a picture goes on the step
        button("Run").click();
        Locator run = dialog("Run test cases");
        assertThat(run.getByText("1 of 3")).isVisible();
        button(run, "Step 1 passed").click();
        assertThat(button(run, "Step 1 passed")).hasAttribute("aria-pressed", "true");
        button(run, "Step 2 failed").click();
        run.getByLabel("Comment for step 2").fill("It says: try again later");
        assertThat(run.getByText(Pattern.compile("^Failed by .*Saved\\.$"))).isVisible();
        run.locator("li[aria-label='Step 2'] input[type=file]").setInputFiles(new FilePayload("evidence.png", "image/png", picture()));
        assertThat(button(run, "Screenshot 1 for step 2, view full size")).isVisible();
        run.getByLabel("Actual result").fill("An error page");
        shot("r4-runner");
        run.getByRole(AriaRole.HEADING, new Locator.GetByRoleOptions().setName("Ask for annual leave")).click();
        page.keyboard().press("j");
        assertThat(run.getByText("2 of 3")).isVisible();
        page.keyboard().press("p"); // passed, and on to the next one
        assertThat(run.getByText("3 of 3")).isVisible();
        page.keyboard().press("b");
        assertThat(run.getByText(Pattern.compile("^Blocked by .*Saved\\.$"))).isVisible();
        page.keyboard().press("Escape");
        assertThat(page.getByText("3 of 3 executed, 33% passed")).isVisible();
        JsonNode first = read("/api/suites/" + page.url().replaceAll(".*/suites/([^?]+).*", "$1")).path("testCases").get(0);
        assertEquals("FAIL", first.path("status").asText());
        assertEquals("It says: try again later", first.path("steps").get(1).path("comment").asText());
        assertEquals("An error page", first.path("actualResult").asText());
        assertEquals(1, first.path("steps").get(1).path("screenshots").size());

        // add a test case by hand, and edit one
        button("New test case").click();
        Locator edit = dialog("New test case");
        button(edit, "Add test case").click();
        assertThat(edit.getByRole(AriaRole.ALERT)).hasText("The test case needs a title.");
        edit.getByLabel("Title").fill("Cancel a request");
        edit.getByLabel("Step 1 action").fill("Choose Cancel");
        button(edit, "Add step").click();
        edit.getByLabel("Step 2 action").fill("Confirm");
        edit.getByLabel("Step 2 expected result").fill("Cancelled");
        button(edit, "Move step 2 up").click();
        assertThat(edit.getByLabel("Step 1 action")).hasValue("Confirm");
        shot("r4-editor");
        button(edit, "Add test case").click();
        assertThat(heading("Test cases (4)")).isVisible();
        button("Actions for test case 4").click();
        menuItem("Edit").click();
        dialog("Edit test case 4").getByLabel("Title").fill("Cancel a leave request");
        page.keyboard().press("Escape");
        button(dialog("Discard your changes?"), "Cancel").click();
        button(dialog("Edit test case 4"), "Save changes").click();
        assertThat(button("Cancel a leave request")).isVisible();

        // several at once
        page.getByLabel("Select test case 4").check();
        button("Mark outcome (1)").click();
        menuItem("Not applicable").click();
        assertThat(page.getByText("4 of 4 executed, 25% passed")).isVisible();

        // Excel, the chart, and back to the project
        button("More for this suite").click();
        Download excel = page.waitForDownload(() -> menuItem("Download Excel").click());
        assertTrue(excel.suggestedFilename().endsWith(".xlsx"), excel.suggestedFilename());
        tab("Chart").click();
        assertThat(region("Outcome summary")).containsText("Blocked");
        shot("r4-chart");
        page.getByRole(AriaRole.LINK, new Page.GetByRoleOptions().setName("All suites")).click();
        assertThat(region("Test suites").getByText("25%")).isVisible();
        shot("r4-project");
        tab("Requirements").click();
        assertThat(heading("This project has no requirements yet")).isVisible();

        // phone
        page.setViewportSize(390, 844);
        fits("The empty Requirements tab");
        tab("Test cases").click();
        assertThat(region("Test suites")).isVisible();
        fits("The project page");
        page.getByRole(AriaRole.LINK, new Page.GetByRoleOptions().setName("Leave tests").setExact(true)).click();
        assertThat(heading("Test cases (4)")).isVisible();
        fits("The suite page");
        button("Ask for annual leave").click();
        assertThat(dialog("Run test cases")).isVisible();
        fits("The runner");
        page.screenshot(new Page.ScreenshotOptions().setPath(Path.of("target/r4-runner-phone.png")));
        page.keyboard().press("Escape");
        assertThat(dialog("Run test cases")).isHidden();
        page.setViewportSize(1440, 900);

        // delete the suite
        button("More for this suite").click();
        menuItem("Delete suite").click();
        button(dialog("Delete “Leave tests”?"), "Delete suite").click();
        assertThat(heading("No test cases here yet")).isVisible();
    }

    @Test
    void generation_showsLiveProgress_makesTheProject_andItsTabs() throws Exception {
        AI.stops = true;
        fillGeneration("Policy upload");
        assertThat(page.getByRole(AriaRole.SWITCH)).isChecked();
        assertThat(page.getByLabel("New project", new Page.GetByLabelOptions().setExact(true))).isChecked();
        shot("r4-generate-form");
        button("Generate test cases").click();

        // waiting for the free plan: the countdown moves by itself
        AI.arrived();
        Locator progress = region("Progress");
        assertThat(progress).containsText("Live");
        Locator wait = progress.getByText(Pattern.compile("^Pausing \\d+s for Egoli's free-plan limit – it carries on by itself$"));
        assertThat(wait).isVisible();
        String at = wait.textContent();
        assertThat(wait).not().hasText(at);
        assertThat(progress.locator("li[aria-current=step]")).containsText("Traceability matrix");
        shot("r4-live-wait");
        AI.go.release();

        // writing the second scenario: the first one's test cases are there
        AI.arrived();
        assertThat(progress.getByRole(AriaRole.HEADING)).containsText("Writing test cases for “Reject a large file”");
        assertThat(region("Test cases so far").getByRole(AriaRole.LISTITEM).first()).containsText("A valid onboarding sheet uploads");
        assertThat(progress).containsText("1/");
        shot("r4-live-writing");
        AI.go.release();
        AI.arrived();
        assertThat(progress).containsText("(attempt 1 of 3)");

        // Pause keeps the work, Continue carries on
        button("Pause").click();
        assertThat(button("Pausing…")).isDisabled();
        AI.stops = false;
        AI.go.release(5);
        assertThat(progress).containsText("Paused – your work so far is kept", new LocatorAssertions.ContainsTextOptions().setTimeout(20_000));
        assertThat(button("Create the project from what's done so far")).isVisible();
        shot("r4-live-paused");
        page.setViewportSize(390, 844);
        fits("The progress screen");
        shot("r4-live-phone");
        page.setViewportSize(1440, 900);
        button("Continue generating").click();

        // done: the page and a notification say the same
        assertThat(button("Open in Test management")).isVisible(slowly());
        assertThat(page.getByText(Pattern.compile("^Project created in Test management – \\d+ test cases in \\d+ suites$"))).hasCount(2, new LocatorAssertions.HasCountOptions().setTimeout(20_000));
        shot("r4-result");
        tab("Process flow").click();
        assertThat(page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName(Pattern.compile("File under 5 MB")))).isVisible(slowly());
        tab("Questions").click();
        assertThat(region("Questions for the business analyst")).containsText("5 MB");
        tab("Test cases").click();
        button("Test 1: Automation. Change to Manual").click();
        assertThat(button("Test 1: Manual. Change to Automation")).isVisible();

        // a change by prompt, then undone
        page.getByLabel("What should Egoli add, change or remove?").fill("Add an empty-file test");
        button("Change test cases").click();
        assertThat(region("Change the test cases")).containsText("Renamed TC 2", new LocatorAssertions.ContainsTextOptions().setTimeout(20_000));
        assertThat(page.getByText("An empty file is rejected").first()).isVisible();
        button("Undo last change").click();
        assertThat(page.getByText("An empty file is rejected")).hasCount(0);
        assertThat(page.getByRole(AriaRole.STATUS).filter(new Locator.FilterOptions().setHasText("Project updated"))).isVisible();

        // the project and its tabs
        button("Open in Test management").click();
        page.waitForURL("**/test-management**");
        assertThat(heading("Policy upload")).isVisible();
        assertThat(tab("Chart")).isVisible(); // only Test management has it
        tab("Requirements").click();
        assertThat(region("Requirements")).containsText("REQ-002");
        shot("r4-tab-requirements");
        tab("Process flow").click();
        Locator step = page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName(Pattern.compile("File under 5 MB")));
        step.click(new Locator.ClickOptions().setTimeout(30_000));
        assertThat(region("Step S3")).containsText("Reject large files");
        shot("r4-tab-flow");
        button("Download").click();
        Download pdf = page.waitForDownload(() -> menuItem("PDF").click());
        assertTrue(new String(Files.readAllBytes(pdf.path()), 0, 5, StandardCharsets.ISO_8859_1).startsWith("%PDF"));
        tab("Traceability").click();
        Locator matrix = region("Traceability matrix");
        assertThat(matrix).containsText("covered:");
        assertThat(matrix).containsText("Not run");
        shot("r4-tab-matrix");
        Download sheet = page.waitForDownload(() -> button(matrix, "Excel").click());
        assertTrue(sheet.suggestedFilename().endsWith(".xlsx"), sheet.suggestedFilename());
        matrix.getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName(Pattern.compile("^TC \\d, Not run: .*6 MB"))).click();
        Locator run = dialog("Run test cases");
        assertThat(run.getByRole(AriaRole.HEADING, new Locator.GetByRoleOptions().setName(Pattern.compile("6 MB")))).isVisible();
        button(run, "Failed").click();
        assertThat(run.getByText(Pattern.compile("^Failed by .*Saved\\.$"))).isVisible();

        // a requirement can be linked by hand, and the matrix follows
        page.navigate(url("/test-management?tab=matrix"));
        assertThat(matrix).containsText("Failed");
        tab("Source").click();
        assertThat(button("Leave_BRS.txt")).isVisible();
        shot("r4-tab-source");
        page.setViewportSize(390, 844);
        for (String t : List.of("Source", "Traceability", "Process flow", "Requirements", "Chart")) {
            tab(t).click();
            page.waitForTimeout(300);
            fits("The " + t + " tab");
        }
    }

    @Test
    void generation_thatFails_saysWhy_andCanStillMakeTheProject() throws Exception {
        AI.failure = "Egoli can't be reached right now.";
        fillGeneration("Stops half way");
        button("Generate test cases").click();
        Locator progress = region("Progress");
        assertThat(progress.getByRole(AriaRole.ALERT)).containsText("Egoli can't be reached right now.", new LocatorAssertions.ContainsTextOptions().setTimeout(30_000));
        assertThat(progress).containsText("The generation stopped");
        assertThat(button("Continue generating")).isVisible();
        shot("r4-live-failed");
        button("Create the project from what's done so far").click();
        assertThat(page.getByText(Pattern.compile("^Project created in Test management"))).isVisible();

        // add to an existing project: no project chosen by mistake, and the form says what's missing
        page.navigate(url("/generation"));
        assertThat(region("Test designs")).containsText("Stopped");
        button("Generate test cases").click();
        assertThat(page.getByRole(AriaRole.ALERT)).hasText("Give the test design a name.");
        page.getByLabel("Add to an existing project").check();
        assertThat(page.locator("input[aria-label='Project to add to']")).hasValue(Pattern.compile("^Leave portal"));
        page.setViewportSize(390, 844);
        fits("The generation form");
    }
}
