package com.tcm.automation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.AriaRole;
import com.microsoft.playwright.options.FilePayload;
import com.microsoft.playwright.options.RequestOptions;
import com.tcm.automation.runner.Browsers;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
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
 * The front end on real data: sign in, switch projects, see the last 10 runs, run a script, and
 * create an empty script that opens. Skipped when the front end isn't built (mvn package builds it) or Chromium is missing.
 * Pictures go to target/r1-shots when -Dr1.shots=true.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class FrontEndUiTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String TEMPORARY = "Welcome@TestFlow1", OWN = "Front-End-Pass-42!";
    private static int port;

    @DynamicPropertySource
    static void app(DynamicPropertyRegistry r) throws IOException {
        String dir = Files.createTempDirectory("sc-react").toString();
        try (ServerSocket s = new ServerSocket(0)) {
            port = s.getLocalPort();
        }
        r.add("tcm.data-dir", () -> dir);
        r.add("server.port", () -> port);
    }

    @Autowired Browsers browsers;

    private Browsers.Started started;
    private Browser browser;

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

    private static String url(String path) {
        return "http://localhost:" + port + path;
    }

    private JsonNode post(Page page, String path, String body) throws IOException {
        var res = page.request().post(url(path), RequestOptions.create().setHeader("Content-Type", "application/json").setData(body));
        assertTrue(res.ok(), path + " → " + res.status() + " " + res.text());
        return JSON.readTree(res.text());
    }

    private static Locator button(Page page, String name) {
        return page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName(name).setExact(true));
    }

    private static void shot(Page page, String name) {
        com.tcm.Looks.check(page, name);
        if (Boolean.getBoolean("r1.shots")) page.screenshot(new Page.ScreenshotOptions().setPath(Path.of("target/r1-shots/" + name + ".png")).setFullPage(true));
    }

    private static void noSidewaysScroll(Page page, String where) {
        assertEquals(true, page.evaluate("document.documentElement.scrollWidth <= innerWidth"), where + " scrolls sideways");
    }

    /** One action that opens a page: passes for /practice/, fails for an address nothing answers on. */
    private String script(Page page, String project, String name, String address) throws IOException {
        String id = post(page, "/api/automation/projects/" + project + "/scripts", "{\"name\":\"" + name + "\"}").path("id").asText();
        post(page, "/api/automation/scripts/" + id + "/steps", "{\"name\":\"Open the page\",\"enabled\":true,\"actions\":["
                + "{\"type\":\"open_url\",\"fields\":{\"url\":\"" + address + "\"},\"enabled\":true}]}");
        return id;
    }

    private void runToTheEnd(Page page, String script) throws Exception {
        post(page, "/api/automation/scripts/" + script + "/runs", "{}");
        for (int i = 0; i < 120; i++) {
            if (!JSON.readTree(page.request().get(url("/api/automation/scripts/" + script + "/runs")).text()).path("running").asBoolean()) return;
            Thread.sleep(250);
        }
        fail("the run didn't finish");
    }

    @Test
    void signIn_switchProjects_seeRuns_run_andCreateAnEmptyScript() throws Exception {
        BrowserContext context = browser.newContext(new Browser.NewContextOptions().setViewportSize(1440, 900));
        Page page = context.newPage();
        page.setDefaultTimeout(20_000);
        List<String> errors = new ArrayList<>();
        page.onPageError(errors::add);
        page.onConsoleMessage(m -> { if ("error".equals(m.type()) && !m.text().contains("401") && !m.text().contains("400")) errors.add(m.text()); });

        // ---- sign in, with the first-time password change
        page.navigate(url("/"));
        page.getByRole(AriaRole.HEADING, new Page.GetByRoleOptions().setName("Sign in")).waitFor();
        assertThat(page.getByRole(AriaRole.IMG, new Page.GetByRoleOptions().setName("StepCraft"))).isVisible();
        shot(page, "login");
        button(page, "Sign in").click();
        assertThat(page.getByRole(AriaRole.ALERT)).hasText("Enter your email and password.");
        page.getByLabel("Email").fill("arenaho.muhali@testflow.local");
        page.getByLabel("Password", new Page.GetByLabelOptions().setExact(true)).fill("wrong");
        button(page, "Sign in").click();
        assertThat(page.getByRole(AriaRole.ALERT)).hasText("Wrong email or password.");
        page.getByLabel("Password", new Page.GetByLabelOptions().setExact(true)).fill(TEMPORARY);
        button(page, "Sign in").click();
        page.getByLabel("Temporary password").fill(TEMPORARY);
        page.getByLabel("New password", new Page.GetByLabelOptions().setExact(true)).fill(OWN);
        page.getByLabel("New password again").fill(OWN);
        button(page, "Save and carry on").click();
        button(page, "New project").first().waitFor();

        // ---- two projects with runs: a passes, then fails twice; a dry run must not count
        String first = post(page, "/api/projects", "{\"name\":\"Leave portal\"}").path("id").asText();
        String second = post(page, "/api/projects", "{\"name\":\"Payroll\"}").path("id").asText();
        String opens = script(page, first, "Open the practice site", "/practice/");
        for (int i = 0; i < 11; i++) runToTheEnd(page, opens);
        post(page, "/api/automation/scripts/" + opens + "/runs", "{\"dryRun\":true}");
        String broken = script(page, first, "Broken address", "http://localhost:1/");
        runToTheEnd(page, broken);
        script(page, second, "Payslip opens", "/practice/");
        page.reload();

        Locator card = page.getByRole(AriaRole.ARTICLE, new Page.GetByRoleOptions().setName("Open the practice site"));
        card.waitFor();
        if (page.getByText("Project · Leave portal").count() == 0) fail("the first project is chosen");
        assertThat(card.getByText("10/10 passed")).isVisible(); // 11 runs: only the last 10 show
        assertThat(card.locator("[role=img][aria-label^='Last']")).hasAttribute("aria-label", "Last 10 runs: " + "passed, ".repeat(9) + "passed");
        assertThat(card.getByText("1 step · 1 action · no data rows")).isVisible();
        assertThat(card.getByText("Manual")).isVisible();
        Locator failing = page.getByRole(AriaRole.ARTICLE, new Page.GetByRoleOptions().setName("Broken address"));
        assertThat(failing.getByText("0/1 passed")).isVisible();
        assertThat(failing.getByText("Failed", new Locator.GetByTextOptions().setExact(true))).isVisible();

        // ---- run one from its card: it goes to Running, then to Passed by itself
        failing.getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Run Broken address").setExact(true)).click();
        assertThat(failing.getByText("0/2 passed")).isVisible();
        assertThat(failing.getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Run Broken address").setExact(true))).isEnabled(
                new com.microsoft.playwright.assertions.LocatorAssertions.IsEnabledOptions().setTimeout(60_000));
        shot(page, "scripts");

        // ---- switch project; the choice survives a reload
        page.getByLabel("Project: Leave portal. Change project").click();
        page.getByRole(AriaRole.MENUITEM, new Page.GetByRoleOptions().setName("Payroll")).click();
        page.getByRole(AriaRole.ARTICLE, new Page.GetByRoleOptions().setName("Payslip opens")).waitFor();
        assertEquals(0, card.count(), "the other project's scripts are gone");
        page.reload();
        Locator payslip = page.getByRole(AriaRole.ARTICLE, new Page.GetByRoleOptions().setName("Payslip opens"));
        payslip.waitFor();
        assertThat(payslip.getByText("No runs yet")).isVisible();

        // ---- Run all
        button(page, "Run all").click();
        assertThat(payslip.getByText("1/1 passed")).isVisible(new com.microsoft.playwright.assertions.LocatorAssertions.IsVisibleOptions().setTimeout(60_000));

        // ---- create an empty script: it opens, empty, with the way to add the first action
        button(page, "New script").first().click();
        page.getByRole(AriaRole.MENUITEM).filter(new Locator.FilterOptions().setHasText("Write it myself")).click();
        button(page, "Create script").click();
        assertThat(page.getByText("Type a name first.")).isVisible();
        page.getByLabel("Script name").fill("Request leave");
        button(page, "Create script").click();
        page.getByRole(AriaRole.HEADING, new Page.GetByRoleOptions().setName("Request leave")).waitFor();
        assertTrue(page.url().matches(".*/scripts/sc\\w+$"), page.url());
        assertThat(page.getByText("Your script is ready")).isVisible();
        assertThat(button(page, "Run")).isDisabled();
        shot(page, "new-script");
        page.reload(); // the address opens the same script again
        page.getByText("Your script is ready").waitFor();

        // ---- a script with steps shows what it really does, and runs from its page
        page.navigate(url("/scripts/" + opens));
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Open action 1").setExact(true)).click();
        assertThat(page.locator("input[aria-label='Page URL']")).hasValue("/practice/");
        assertThat(page.getByLabel("Project: Leave portal. Change project")).isVisible(); // the script's own project
        shot(page, "script");
        button(page, "Run").click();
        assertThat(page.getByText("Run 13")).isVisible(); // 11 runs and 1 dry run before it
        assertThat(button(page, "Run again")).isVisible(new com.microsoft.playwright.assertions.LocatorAssertions.IsVisibleOptions().setTimeout(60_000));
        shot(page, "results");

        // ---- duplicate and delete, with a question first
        page.navigate(url("/scripts"));
        page.getByLabel("More for Broken address").click();
        page.getByRole(AriaRole.MENUITEM, new Page.GetByRoleOptions().setName("Duplicate")).click();
        page.getByRole(AriaRole.ARTICLE, new Page.GetByRoleOptions().setName("Broken address (copy)")).waitFor();
        assertThat(page.getByRole(AriaRole.MENU)).hasCount(0); // the first menu has finished closing
        page.getByLabel("More for Broken address (copy)").click();
        page.getByRole(AriaRole.MENUITEM, new Page.GetByRoleOptions().setName("Delete")).click();
        button(page, "Delete script").click();
        assertThat(page.getByRole(AriaRole.ARTICLE, new Page.GetByRoleOptions().setName("Broken address (copy)"))).hasCount(0);

        // ---- the report card opens the import review; a wrong file is refused; the API file isn't there yet
        page.navigate(url("/new"));
        page.getByText("COMING SOON").waitFor();
        shot(page, "create");
        Locator report = page.locator("input[type=file]").first();
        report.setInputFiles(new FilePayload("notes.txt", "text/plain", "hello".getBytes(StandardCharsets.UTF_8)));
        assertThat(page.getByRole(AriaRole.ALERT)).containsText("notes.txt isn't a report");
        report.setInputFiles(new FilePayload("report.json", "application/json", "{}".getBytes(StandardCharsets.UTF_8)));
        page.waitForURL(u -> u.contains("/import/"));

        // ---- the keyboard alone: Tab shows where it is on every page, and a form can be opened, filled and left with it
        for (String path : List.of("/scripts", "/new", "/scripts/" + opens, "/overview", "/object-bank", "/data", "/settings", "/test-management", "/generation")) {
            page.navigate(url(path));
            page.getByRole(AriaRole.HEADING, new Page.GetByRoleOptions().setLevel(1)).waitFor();
            assertThat(page.locator(".mantine-Skeleton-root")).hasCount(0);
            com.tcm.Looks.check(page, path);
            com.tcm.Looks.keyboard(page, path, 30);
        }
        page.navigate(url("/scripts"));
        Locator more = page.getByLabel("More for Broken address");
        more.focus();
        page.keyboard().press("Enter");
        page.getByRole(AriaRole.MENUITEM).first().waitFor();
        page.keyboard().press("Escape");
        assertThat(page.getByRole(AriaRole.MENU)).hasCount(0);
        assertThat(more).isFocused(); // back where it was

        // ---- phone width
        page.setViewportSize(390, 844);
        for (String path : List.of("/scripts", "/new", "/scripts/" + opens, "/overview")) {
            page.navigate(url(path));
            page.getByRole(AriaRole.HEADING, new Page.GetByRoleOptions().setLevel(1)).waitFor();
            noSidewaysScroll(page, path);
            shot(page, "phone" + path.replaceAll("/sc\\w+$", "").replace('/', '-'));
        }

        // ---- sign out
        page.setViewportSize(1440, 900);
        page.getByLabel("Your account").click();
        page.getByRole(AriaRole.MENUITEM, new Page.GetByRoleOptions().setName("Sign out")).click();
        assertThat(page.getByText("You've signed out.")).isVisible();
        assertEquals(401, page.request().get(url("/api/auth/me")).status());
        page.setViewportSize(390, 844);
        noSidewaysScroll(page, "sign in");
        assertThat(page.getByText("You've signed out.")).isVisible(); // a late answer didn't replace it
        shot(page, "phone-login");
        assertEquals(List.of(), errors, "errors in the browser");
        context.close();
    }

    /** A missing file is a 404, the app's addresses open the page, files are kept by the browser, and the old /app addresses still work. */
    @Test
    void addressesAndFiles() throws Exception {
        Page page = browser.newContext().newPage();
        for (String gone : List.of("/assets/nothere.js", "/scripts/nothere.js", "/app.js", "/stepcraft.js", "/vendor/nothere", "/practice/nothere", "/%2e%2e/application.properties")) {
            assertEquals(404, page.request().get(url(gone)).status(), gone + " is 404, not the page");
        }
        assertEquals(401, page.request().get(url("/api/nothere")).status());
        for (String address : List.of("/", "/scripts/anything", "/test-management", "/generation/x")) {
            var res = page.request().get(url(address));
            assertEquals(200, res.status(), address);
            assertTrue(res.text().contains("<div id=\"root\">"), address + " opens the app");
            assertEquals("no-cache", res.headers().get("cache-control"), address + ": a new version is picked up straight away");
        }
        var icon = page.request().get(url("/favicon.svg"));
        assertTrue(icon.text().contains("M9 36H16.5V28.5H24V21H28.5L32.5 25L40 15"), "the StepCraft logo");
        java.util.regex.Matcher script = Pattern.compile("/assets/[\\w.-]+\\.js").matcher(page.request().get(url("/")).text());
        assertTrue(script.find());
        var js = page.request().get(url(script.group()));
        assertTrue(js.headers().get("cache-control").contains("immutable"), "its name changes when it changes, so the browser may keep it");
        assertEquals("gzip", js.headers().get("content-encoding"), "sent compressed");
        // addresses from when the front end lived under /app
        var moved = page.request().get(url("/app/scripts/abc?tab=DATA"), RequestOptions.create().setMaxRedirects(0));
        assertEquals(302, moved.status());
        assertTrue(moved.headers().get("location").endsWith("/scripts/abc?tab=DATA"), moved.headers().get("location"));
        String away = page.request().get(url("/app//example.com"), RequestOptions.create().setMaxRedirects(0)).headers().getOrDefault("location", "");
        assertFalse(away.contains("//example.com"), "never to another site: " + away);
        page.context().close();
    }
}
