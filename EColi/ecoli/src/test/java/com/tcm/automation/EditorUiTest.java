package com.tcm.automation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.microsoft.playwright.Browser;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Mouse;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.assertions.LocatorAssertions;
import com.microsoft.playwright.options.AriaRole;
import com.microsoft.playwright.options.BoundingBox;
import com.microsoft.playwright.options.FilePayload;
import com.microsoft.playwright.options.RequestOptions;
import com.tcm.automation.model.AutomationScript;
import com.tcm.automation.runner.Browsers;
import com.tcm.automation.runner.LocatorBuilder;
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
import java.io.UncheckedIOException;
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
 * The script editor of the front end (/scripts/…). Skipped when the front end isn't built or Chromium is
 * missing. Pictures go to target/r1-shots when -Dr1.shots=true.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class EditorUiTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static int port;

    @DynamicPropertySource
    static void app(DynamicPropertyRegistry r) throws IOException {
        String dir = Files.createTempDirectory("sc-editor").toString();
        try (ServerSocket s = new ServerSocket(0)) {
            port = s.getLocalPort();
        }
        r.add("tcm.data-dir", () -> dir);
        r.add("server.port", () -> port);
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
        page = browser.newContext(new Browser.NewContextOptions().setViewportSize(1440, 900)).newPage();
        page.setDefaultTimeout(15_000);
        page.onPageError(errors::add);
        page.onConsoleMessage(m -> { if ("error".equals(m.type()) && !m.text().contains("401") && !m.text().contains("400")) errors.add(m.text()); });
        JsonNode me = post("/api/auth/login", "{\"email\":\"arenaho.muhali@testflow.local\",\"password\":\"" + password + "\"}");
        if (me.path("mustChangePassword").asBoolean()) {
            post("/api/auth/password", "{\"currentPassword\":\"" + password + "\",\"newPassword\":\"Editor-Pass-42!\"}");
            password = "Editor-Pass-42!";
        }
        project = post("/api/projects", "{\"name\":\"Editor " + System.nanoTime() + "\"}").path("id").asText();
    }

    @AfterEach
    void noErrors() {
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

    private JsonNode read(String path) {
        try {
            return JSON.readTree(page.request().get(url(path)).text());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private JsonNode script(String id) {
        return read("/api/automation/scripts/" + id);
    }

    private String create(String name) throws IOException {
        return post("/api/automation/projects/" + project + "/scripts", "{\"name\":\"" + name + "\"}").path("id").asText();
    }

    /** A step whose actions are short fixed waits, described A, B, C … */
    private void waits(String script, String step, String... names) throws IOException {
        ArrayNode actions = JSON.createArrayNode();
        for (String n : names) actions.addObject().put("type", "wait_time").put("description", n).put("waitMs", 100).put("enabled", true);
        ObjectNode body = JSON.createObjectNode().put("name", step).put("enabled", true);
        body.set("actions", actions);
        post("/api/automation/scripts/" + script + "/steps", body.toString());
    }

    private void edit(String script) {
        page.navigate(url("/scripts/" + script));
        page.getByRole(AriaRole.TABLIST, new Page.GetByRoleOptions().setName("Script sections")).waitFor();
    }

    private Locator button(String name) {
        return page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName(name).setExact(true));
    }

    private static Locator button(Locator in, String name) {
        return in.getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName(name).setExact(true));
    }

    private Locator tab(String name) {
        return page.getByRole(AriaRole.TAB, new Page.GetByRoleOptions().setName(name).setExact(true));
    }

    private Locator menuItem(String name) {
        return page.getByRole(AriaRole.MENUITEM, new Page.GetByRoleOptions().setName(name));
    }

    private Locator toFix() {
        return page.getByRole(AriaRole.ALERT, new Page.GetByRoleOptions().setName("Things to fix"));
    }

    /** The input with exactly this label. The open list of a dropdown has the same label, so ask for the input itself. */
    private static Locator input(Locator in, String label) {
        return in.locator("input[aria-label=\"" + label + "\"], textarea[aria-label=\"" + label + "\"]");
    }

    private void choose(Locator select, String option) {
        select.click();
        page.getByRole(AriaRole.OPTION, new Page.GetByRoleOptions().setName(option).setExact(true)).click();
    }

    private void pickFromSearch(String type) {
        page.getByLabel("Search actions").fill(type);
        button(page.getByRole(AriaRole.GROUP, new Page.GetByRoleOptions().setName("Matching actions")), type).click();
    }

    /** Searches the palette and adds the action at the end; its card opens. */
    private Locator add(String type) {
        int n = cards().count() + 1;
        pickFromSearch(type);
        Locator card = page.locator(".sc-action.sc-selected");
        assertThat(input(card, "Action " + n + " type")).hasValue(type);
        return card;
    }

    private Locator cards() {
        return page.locator(".sc-action");
    }

    private void find(Locator card, String by, String value) {
        choose(input(card, "How & where to find: find it by"), by);
        input(card, "How & where to find: value").fill(value);
    }

    private void save() {
        button("Save").click();
        assertThat(page.getByText("UNSAVED CHANGES")).hasCount(0);
    }

    private List<String> descriptions(String script, int step) {
        List<String> out = new ArrayList<>();
        script(script).path("steps").get(step).path("actions").forEach(a -> out.add(a.path("description").asText("")));
        return out;
    }

    private List<String> stepNames(String script) {
        List<String> out = new ArrayList<>();
        script(script).path("steps").forEach(s -> out.add(s.path("name").asText()));
        return out;
    }

    private void stepsBecome(String script, String... names) {
        page.waitForCondition(() -> stepNames(script).equals(List.of(names)));
    }

    private static void shot(Page page, String name) {
        com.tcm.Looks.check(page, name);
        if (Boolean.getBoolean("r1.shots")) page.screenshot(new Page.ScreenshotOptions().setPath(Path.of("target/r1-shots/" + name + ".png")).setFullPage(true));
    }

    /** Waits on the live results until the run ends, goes back, and checks the newest run in the list. */
    private Locator lastRunIs(String status) {
        assertThat(button("Run again")).isVisible(new LocatorAssertions.IsVisibleOptions().setTimeout(90_000));
        button("Back").click();
        Locator run = page.locator("a.sc-soft-sm").first();
        assertThat(run.getByText(status, new Locator.GetByTextOptions().setExact(true))).isVisible();
        return run;
    }

    /** Lets go once the page says it is over the place to drop it. */
    private void drag(double x, double y, double toX, double toY, String overId) {
        page.mouse().move(x, y);
        page.mouse().down();
        page.mouse().move(x + Math.signum(toX - x) * 20, y + Math.signum(toY - y) * 20, new Mouse.MoveOptions().setSteps(4));
        page.mouse().move(toX, toY, new Mouse.MoveOptions().setSteps(15));
        try {
            page.getByText("was moved over droppable area " + overId).waitFor(new Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.ATTACHED));
        } catch (com.microsoft.playwright.TimeoutError e) {
            shot(page, "r2-drag-stuck");
            fail("Dragging from " + x + "," + y + " to " + toX + "," + toY + " over " + overId + ": the page said " + page.locator("[id^=DndLiveRegion]").allTextContents()
                    + ", items " + page.locator("[role=list][aria-label=Steps] [role=listitem]").evaluateAll("l => l.map(e => { const r = e.getBoundingClientRect(); return e.textContent + '@' + Math.round(r.x) + '+' + Math.round(r.width); })"), e);
        }
        page.mouse().up();
    }

    // ---------------------------------------------------------------- tests

    /** The "Leave request" sample with its three data rows, variables and checks: from an empty script to a green run. */
    @Test
    void leaveRequest_builtByHand_fromEmpty_runsGreen() throws Exception {
        String id = create("Leave request by hand");
        edit(id);
        assertThat(page.getByText("Your script is ready")).isVisible();
        assertThat(button("Run")).isDisabled();
        button("Add action").click();
        assertThat(page.getByLabel("Search actions")).isFocused(); // Step 1 is there, ready to type
        assertEquals(List.of("Step 1"), stepNames(id));

        // the data first, so the actions can use it
        tab("DATA").click();
        fillTable("REQUEST DATA", new String[]{"leaveType", "days"}, new String[][]{{"Annual", "5"}, {"Sick", "21"}, {"Family", "0"}});
        fillTable("EXPECTED DATA", new String[]{"message"}, new String[][]{{"Request saved"}, {"You only have 15 days of leave left."}, {"Enter the number of days"}});
        shot(page, "r2-data");
        button("Save data").click();
        assertThat(page.getByText("All changes saved")).isVisible();
        tab("SCRIPT").click();

        Locator card = add("Open URL");
        input(card, "Page URL").fill("/practice/leave.html");
        card = add("Get Text");
        find(card, "Test ID", "leave-balance");
        input(card, "Save result as variable").fill("balance");

        card = add("Select Option");
        find(card, "Label", "Leave type");
        // typing {{ lists the variables; Enter picks one
        input(card, "Value(s)").pressSequentially("{{leave");
        assertThat(page.getByRole(AriaRole.LISTBOX, new Page.GetByRoleOptions().setName("Variables you can use here")).getByRole(AriaRole.OPTION)).hasCount(1);
        input(card, "Value(s)").press("Enter");
        assertThat(input(card, "Value(s)")).hasValue("{{request_data.leaveType}}");

        card = add("Fill");
        find(card, "Label", "Days");
        input(card, "Text").fill("{{request_data.days}}");
        card = add("Click");
        find(card, "Role", "Submit");
        card = add("Text Equals");
        find(card, "Test ID", "message");
        input(card, "Expected text").fill("{{expected_data.message}}");
        card = add("Get Input Value");
        find(card, "Label", "Days");
        input(card, "Save result as variable").fill("askedDays");
        card = add("Text Equals");
        find(card, "Test ID", "leave-summary");
        input(card, "Expected text").fill("You asked for {{var.askedDays}} days of {{request_data.leaveType}} leave.");
        card = add("Text Equals");
        find(card, "Test ID", "leave-balance");
        input(card, "Expected text").fill("{{var.balance}}");
        assertEquals(1, page.locator(".sc-action.sc-selected").count(), "one action is open at a time");
        shot(page, "r2-editor");

        tab("VARIABLES").click();
        for (String v : List.of("{{request_data.leaveType}}", "{{expected_data.message}}", "{{var.balance}}", "{{var.askedDays}}")) {
            assertThat(page.getByText(v, new Page.GetByTextOptions().setExact(true))).isVisible();
        }
        tab("DETAILS").click();

        save();
        page.reload();
        assertThat(cards()).hasCount(9);
        assertThat(cards().nth(0)).containsText("Open /practice/leave.html");
        assertThat(cards().nth(3)).containsText("Type “{{request_data.days}}” into the “Days” field");

        button("Run").click();
        assertThat(lastRunIs("Passed")).containsText("3 data rows");
        shot(page, "r2-results");
    }

    private void fillTable(String tab, String[] columns, String[][] rows) {
        tab(tab).click();
        for (int c = 0; c < columns.length; c++) {
            button("Add column").click();
            page.getByLabel("Name of column " + (c + 1)).fill(columns[c]);
        }
        for (int r = 0; r < rows.length; r++) {
            button("Add row").click();
            for (int c = 0; c < columns.length; c++) page.getByLabel("Row " + (r + 1) + ", " + columns[c]).fill(rows[r][c]);
        }
    }

    /** Every type in the catalog opens in its card with all its fields, and saving changes only what was typed. */
    @Test
    void everyActionType_opensAndSaves() throws Exception {
        JsonNode catalog = read("/api/automation/catalog"), types = catalog.path("types");
        ArrayNode actions = JSON.createArrayNode();
        ObjectNode css = JSON.createObjectNode().put("type", "css").put("value", "#thing").put("pick", "first");
        // a Get action for "Wait Until Value" to repeat
        actions.addObject().put("id", "acfirstget01").put("type", "get_title").put("enabled", true).putObject("fields").put("saveAs", "first");
        // each type once, and once more for every choice that shows other fields (like "Drop on: a position")
        List<JsonNode> shown = new ArrayList<>();
        List<String[]> choices = new ArrayList<>();
        for (JsonNode t : types) {
            shown.add(t);
            choices.add(null);
            for (JsonNode f : t.path("fields")) {
                String key = f.path("key").asText();
                if (!"select".equals(f.path("kind").asText()) || !t.path("fields").toString().contains("\"showWhen\":\"" + key + "=")) continue;
                for (JsonNode o : f.path("options")) {
                    if (o.path("value").asText().equals(f.path("defaultValue").asText())) continue;
                    shown.add(t);
                    choices.add(new String[]{key, o.path("value").asText()});
                }
            }
        }
        assertTrue(shown.size() > types.size());
        for (int i = 0; i < shown.size(); i++) {
            JsonNode t = shown.get(i);
            ObjectNode a = actions.addObject().put("type", t.path("id").asText()).put("enabled", true).put("waitMs", 1500);
            if (!"wait_time".equals(t.path("id").asText())) a.put("extraWaitMs", 2000);
            if (!"none".equals(t.path("locator").asText())) a.set("locator", css);
            ObjectNode fields = a.putObject("fields");
            for (JsonNode f : t.path("fields")) {
                String key = f.path("key").asText();
                switch (f.path("kind").asText()) {
                    case "select" -> fields.put(key, f.path("defaultValue").isTextual() ? f.path("defaultValue").asText() : f.path("options").get(0).path("value").asText());
                    case "number" -> fields.put(key, f.path("defaultValue").isNumber() ? f.path("defaultValue").asInt() : Math.max(1, f.path("min").asInt(1)));
                    case "switch" -> fields.put(key, true);
                    case "file" -> fields.put(key, catalog.path("practiceFiles").get(0).asText());
                    case "locator" -> fields.set(key, css);
                    case "action" -> fields.put(key, "acfirstget01");
                    case "multi" -> { }
                    default -> fields.put(key, "saveAs".equals(key) ? "v" + actions.size() : "url".equals(key) ? "/practice/" : "1");
                }
            }
            if (choices.get(i) != null) fields.put(choices.get(i)[0], choices.get(i)[1]);
        }
        // Retry Block needs actions after it
        for (int i = 0; i < 5; i++) actions.addObject().put("type", "reload").put("enabled", true);
        String id = create("Every type");
        ObjectNode body = JSON.createObjectNode().put("name", "All of them").put("enabled", true);
        body.set("actions", actions);
        post("/api/automation/scripts/" + id + "/steps", body.toString());
        JsonNode before = script(id).path("steps").get(0).path("actions");

        edit(id);
        assertThat(cards()).hasCount(before.size());
        for (int i = 1; i <= shown.size(); i++) {
            JsonNode t = shown.get(i - 1);
            Locator card = cards().nth(i);
            String words = card.locator(".sc-action-head").textContent();
            assertFalse(words.contains("undefined") || words.contains("[object") || words.contains("null"), t.path("id") + ": " + words);
            button(card, "Open action " + (i + 1)).click();
            assertThat(input(card, "Action " + (i + 1) + " type")).hasValue(t.path("name").asText());
            for (JsonNode f : t.path("fields")) {
                String[] when = f.path("showWhen").asText("").split("=", 2);
                boolean counts = when.length < 2 || List.of(when[1].split("\\|")).contains(before.get(i).path("fields").path(when[0]).asText());
                String label = switch (f.path("key").asText()) {
                    case "saveAs" -> "Save result as variable";
                    case "customMessage" -> "Custom failure message";
                    case "not" -> "NOT (pass when this is false)";
                    case "soft" -> "Soft check (carry on if it fails)";
                    default -> f.path("label").asText() + ("locator".equals(f.path("kind").asText()) ? ": value" : "");
                };
                boolean hinted = "switch".equals(f.path("kind").asText()); // a switch's hint is part of its label
                assertTrue(card.getByLabel(label, new Locator.GetByLabelOptions().setExact(!hinted)).count() > 0 == counts, t.path("id") + (counts ? " shows " : " hides ") + label);
            }
            input(card, "Action " + (i + 1) + " description").fill("Looked at " + i);
        }
        assertEquals(1, page.locator(".sc-action.sc-selected").count(), "one action is open at a time");
        // the dropdown has every type
        page.locator(".sc-action.sc-selected input[aria-label$=' type']").click();
        assertThat(page.getByRole(AriaRole.OPTION)).hasCount(types.size());
        page.keyboard().press("Escape");
        save();

        JsonNode after = script(id).path("steps").get(0).path("actions");
        assertEquals(before.size(), after.size());
        for (int i = 0; i < before.size(); i++) {
            if (i > 0 && i <= shown.size()) {
                assertEquals("Looked at " + i, after.get(i).path("description").asText());
                ((ObjectNode) after.get(i)).set("description", before.get(i).path("description"));
            }
            assertEquals(before.get(i), after.get(i), "only the description changed");
        }
    }

    @Test
    void moveActionsAndSteps_byMouseAndKeyboard() throws Exception {
        String id = create("Moving things");
        waits(id, "One", "A", "B", "C");
        waits(id, "Two", "D");
        waits(id, "Three", "E");
        edit(id);
        assertThat(cards()).hasCount(3);

        // mouse: A below C
        cards().nth(2).scrollIntoViewIfNeeded();
        BoundingBox from = cards().nth(0).getByLabel(Pattern.compile("^Drag action")).boundingBox(), to = cards().nth(2).boundingBox();
        drag(from.x + 8, from.y + 8, from.x + 8, to.y + to.height - 8, script(id).path("steps").get(0).path("actions").get(2).path("id").asText());
        assertThat(cards().nth(2)).containsText("A");
        save();
        assertEquals(List.of("B", "C", "A"), descriptions(id, 0));

        // keyboard: space, arrow up, space
        page.reload();
        cards().nth(2).getByLabel(Pattern.compile("^Drag action")).focus();
        page.keyboard().press("Space");
        page.getByText(Pattern.compile("Draggable item \\w+ was moved over|Picked up draggable")).first().waitFor(new Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.ATTACHED));
        page.keyboard().press("ArrowUp");
        page.getByText("was moved over droppable area " + script(id).path("steps").get(0).path("actions").get(1).path("id").asText())
                .waitFor(new Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.ATTACHED));
        page.keyboard().press("Space");
        assertThat(cards().nth(1)).containsText("A");
        save();
        assertEquals(List.of("B", "A", "C"), descriptions(id, 0));

        // the buttons: duplicate, disable, delete and undo
        button("Duplicate action 1").click();
        assertThat(cards()).hasCount(4);
        button("Delete action 2").click();
        assertThat(cards()).hasCount(3);
        button("Undo").click();
        assertThat(cards()).hasCount(4);
        button("Disable action 4").click();
        assertThat(cards().nth(3)).containsText("disabled");
        // "Add an action below" puts the next one there
        button("More for action 1").click();
        menuItem("Add an action below").click();
        pickFromSearch("Reload");
        save();
        JsonNode list = script(id).path("steps").get(0).path("actions");
        assertEquals(List.of("B", "", "B", "A", "C"), descriptions(id, 0));
        assertEquals("reload", list.get(1).path("type").asText());
        assertFalse(list.get(4).path("enabled").asBoolean());

        // steps: the menu works without a mouse …
        button("More for this step").click();
        menuItem("Move later").click();
        assertThat(page.getByRole(AriaRole.HEADING, new Page.GetByRoleOptions().setName("Step 2: One"))).isVisible();
        assertThat(button("Save")).isDisabled(); // moving a step is saved straight away
        stepsBecome(id, "Two", "One", "Three");
        // … and dragging works with one
        Locator steps = page.getByRole(AriaRole.LIST, new Page.GetByRoleOptions().setName("Steps")).getByRole(AriaRole.LISTITEM);
        page.evaluate("scrollTo(0, 0)"); // out from under the top bar
        from = steps.nth(2).locator("button").boundingBox();
        to = steps.nth(0).locator("button").boundingBox();
        drag(from.x + from.width / 2, from.y + 20, to.x + to.width / 2 - 20, to.y + 20, script(id).path("steps").get(0).path("id").asText());
        stepsBecome(id, "Three", "Two", "One");

        button("More for this step").click();
        menuItem("Duplicate step").click();
        page.waitForCondition(() -> stepNames(id).size() == 4);
        assertThat(page.getByRole(AriaRole.MENU)).hasCount(0);
        button("More for this step").click();
        menuItem("Delete step").click();
        button("Delete step").click();
        page.waitForCondition(() -> stepNames(id).size() == 3);
    }

    @Test
    void mistakes_locators_objectBank_files_runs_andLeaving() throws Exception {
        String id = create("Checks");
        edit(id);
        button("Add action").click();
        Locator card = add("Open URL");
        button("Save").click();
        assertThat(toFix()).containsText("Action 1 (Open URL)");
        assertThat(card).containsText("Fill in page url.");
        input(card, "Page URL").fill("ftp://nothing"); // only the server knows this rule
        assertThat(card.getByText("Fill in page url.")).hasCount(0);
        button("Save").click();
        assertThat(card).containsText("Start the address with http://");
        shot(page, "r2-mistake");
        input(card, "Page URL").fill("/practice/login.html");

        // a locator: test it, refine it, put it in the Object Bank
        card = add("Fill");
        input(card, "Text").fill("tester");
        find(card, "CSS", "input[");
        button("Save").click();
        assertThat(card).containsText("This CSS selector isn't valid");
        input(card, "How & where to find: value").fill("#username");
        save();
        button(card, "Test locator").click();
        assertThat(card.getByAltText("The page, with the matches boxed")).isVisible(new LocatorAssertions.IsVisibleOptions().setTimeout(60_000));
        shot(page, "r2-test-locator");
        button(card, "Refine").click();
        assertThat(card.getByText("Inside an iFrame (CSS)")).isVisible();
        button(card, "Save to Object Bank").click();
        Locator dialog = page.getByRole(AriaRole.DIALOG);
        dialog.getByLabel("Name").fill("Username box");
        button(dialog, "Save item").click();
        assertThat(input(card, "How & where to find: Object Bank item")).hasValue("Username box");
        // the extra wait shows the total
        input(card, "Extra wait, in ms").fill("20000");
        assertThat(card).containsText("Total: 1 min 20 s");
        input(card, "Extra wait, in ms").fill("0");
        save();
        assertEquals("object_bank", script(id).path("steps").get(0).path("actions").get(1).path("locator").path("type").asText());

        // step details: a name is needed; window size and options
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName(Pattern.compile("Overview"))).click();
        page.getByLabel("Step name").fill("");
        button("Save").click();
        assertThat(toFix()).containsText("Give the step a name.");
        page.getByLabel("Step name").fill("Sign in");
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName(Pattern.compile("Browser ·"))).click();
        choose(input(page.locator("body"), "Window size"), "Phone – 390 × 844");
        page.getByLabel("Block ads").click();
        save();
        JsonNode step = script(id).path("steps").get(0);
        assertEquals("Sign in", step.path("name").asText());
        assertEquals(390, step.path("browser").path("width").asInt());
        assertTrue(step.path("browser").path("options").path("blockAds").asBoolean());

        // test files
        button("View files").click();
        dialog.locator("input[type=file]").setInputFiles(new FilePayload("note.txt", "text/plain", "hello".getBytes(StandardCharsets.UTF_8)));
        assertThat(dialog.getByText("note.txt")).isVisible();
        page.keyboard().press("Escape");
        assertThat(dialog).hasCount(0);

        // data: a bad CSV says which line; a good one (with semicolons, like Excel here writes it) comes in and goes out
        tab("DATA").click();
        Locator csv = page.locator("input[type=file]");
        csv.setInputFiles(new FilePayload("bad.csv", "text/csv", "name,days\nAnn\n".getBytes(StandardCharsets.UTF_8)));
        assertThat(page.getByText("Line 2 has 1 value, but the first line has 2 columns.")).isVisible();
        csv.setInputFiles(new FilePayload("good.csv", "text/csv", "name;days\r\nAnn;3\r\n\"B;o\"\"b\";4\r\n".getBytes(StandardCharsets.UTF_8)));
        assertThat(page.getByLabel("Row 2, name")).hasValue("B;o\"b");
        var download = page.waitForDownload(() -> button("Export CSV").click());
        assertEquals("\uFEFFname,days\r\nAnn,3\r\n\"B;o\"\"b\",4\r\n", Files.readString(download.path()));

        // Run saves first, then runs only the row asked for
        tab("SCRIPT").click();
        button("Run options").click();
        dialog.getByLabel("Only these rows").click();
        dialog.getByLabel(Pattern.compile("^Row 2 –")).click();
        button(dialog, "Run").click();
        assertThat(lastRunIs("Passed")).containsText("1 data row");
        assertEquals(2, script(id).path("data").path("request").path("rows").size(), "the data was saved before the run");
        Locator dry = page.getByLabel("Dry run", new Page.GetByLabelOptions().setExact(true));
        dry.click();
        tab("SCRIPT").click();
        button("Run this step").click();
        assertThat(lastRunIs("Passed")).containsText("Dry run"); // the switch is off again after a run
        tab("SCRIPT").click();
        button("More for action 2").click();
        menuItem("Run from here").click();
        page.waitForURL("**/runs/*");
        JsonNode newest = read("/api/automation/scripts/" + id + "/runs").path("runs").get(0);
        assertTrue(newest.path("scopeLabel").asText().toLowerCase().contains("action 2"), newest.toString());
        assertThat(lastRunIs("Failed")).not().containsText("Dry run"); // no page is open when it starts at action 2, so there is nothing to type into

        // settings
        tab("SETTINGS").click();
        page.getByLabel("Script name").fill("Checks, renamed");
        button("Save settings").click();
        assertThat(page.getByRole(AriaRole.HEADING, new Page.GetByRoleOptions().setName("Checks, renamed"))).isVisible();
        shot(page, "r2-settings");

        // leaving with changes asks first
        tab("SCRIPT").click();
        button("Disable action 2").click();
        assertThat(page.getByText("UNSAVED CHANGES")).isVisible();
        button("Back").click();
        assertThat(dialog).containsText("You have changes that aren't saved");
        page.keyboard().press("Escape");
        assertThat(dialog).hasCount(0);
        assertTrue(page.url().endsWith(id), "still here");
        button("Back").click();
        button("Save and leave").click();
        page.waitForURL("**/scripts");
        assertFalse(script(id).path("steps").get(0).path("actions").get(1).path("enabled").asBoolean(), "saved on the way out");

        // phone width: no sideways scrolling, in any tab
        page.setViewportSize(390, 844);
        edit(id);
        button("Open action 2").click();
        for (String t : List.of("SCRIPT", "DATA", "SETTINGS", "RESULTS")) {
            tab(t).click();
            assertEquals(true, page.evaluate("document.documentElement.scrollWidth <= innerWidth"), t + " scrolls sideways");
            shot(page, "r2-phone-" + t.toLowerCase());
        }
    }

    /** A second locator (like "Drop on"), Wait Until Value, Retry Block and the hints that help before anything is saved. */
    @Test
    void secondLocators_waitUntilValue_retryBlock_andHints() throws Exception {
        String id = create("Second locators");
        post("/api/automation/scripts/" + id + "/steps", "{\"name\":\"Mouse\",\"enabled\":true,\"actions\":[{\"type\":\"open_url\",\"enabled\":true,\"fields\":{\"url\":\"/practice/mouse.html\"}}]}");
        edit(id);

        // both locators of Drag and Drop have every type, Test locator, Refine and Save to Object Bank
        Locator drag = add("Drag and Drop");
        for (String label : List.of("How & where to find", "Drop on")) {
            input(drag, label + ": find it by").click();
            assertEquals(java.util.Set.of("Role", "Label", "Placeholder", "Text", "Alt text", "Title", "Test ID", "ID", "Name", "CSS", "XPath", "From Object Bank"),
                    java.util.Set.copyOf(page.getByRole(AriaRole.OPTION).allTextContents()), label);
            page.getByRole(AriaRole.OPTION, new Page.GetByRoleOptions().setName("Test ID").setExact(true)).click();
        }
        for (String each : List.of("Test locator", "Refine", "Save to Object Bank")) assertThat(button(drag, each)).hasCount(2);
        assertThat(button(drag, "Test locator").nth(1)).isDisabled(); // nothing to look for yet
        input(drag, "How & where to find: value").fill("apples");
        input(drag, "Drop on: value").fill("basket");
        button(drag, "Test locator").nth(1).click();
        assertThat(drag.getByText("1 element matches")).isVisible(new LocatorAssertions.IsVisibleOptions().setTimeout(60_000));

        // Wait Until Value can choose a Get action that isn't saved yet
        Locator get = add("Get Text");
        find(get, "Test ID", "basket-result");
        Locator until = add("Wait Until Value");
        choose(input(until, "Get action to repeat"), "Action 3 · Get Text");
        input(until, "Expected").fill("Basket: Apples");

        // Retry Block says what it repeats, and refuses to repeat nothing
        Locator block = add("Retry Block Until Passes");
        input(block, "Actions in the block").fill("1");
        assertThat(input(block, "Action 5 description")).hasAttribute("placeholder", "Repeat the next action until it passes");
        button("Save").click();
        assertThat(toFix()).containsText("Action 5 (Retry Block Until Passes)");
        Locator visible = add("Is Visible");
        find(visible, "Test ID", "basket");

        // Click Element in Cell: the second locator may stay empty
        Locator cell = add("Click Element in Cell");
        assertThat(cell).containsText("Optional: for example the View button.");
        assertThat(cell.getByLabel("Soft check", new Locator.GetByLabelOptions().setExact(false))).hasCount(0); // only checks have it
        button("Delete action 7").click();

        // hints: what a Name is, and not to use a real password
        Locator fill = add("Fill");
        choose(input(fill, "How & where to find: find it by"), "Name");
        assertThat(input(fill, "How & where to find: value")).hasAttribute("placeholder", "The element's name, like username");
        input(fill, "How & where to find: value").fill("password");
        assertThat(fill).containsText("Use a test account – this value is saved as plain text.");
        input(fill, "How & where to find: value").fill("days");
        assertThat(fill).not().containsText("Use a test account");
        input(fill, "Text").fill("{{var.nothing}}");
        // the extra wait stops at 5 minutes
        input(fill, "Extra wait, in ms").pressSequentially("300001");
        assertThat(input(fill, "Extra wait, in ms")).not().hasValue("300,001");
        input(fill, "Extra wait, in ms").fill("0");

        // what each action saves, in the VARIABLES tab
        tab("VARIABLES").click();
        assertThat(page.getByText("None yet – use “Save result as” on a Get action.")).isVisible();
        tab("DETAILS").click();
        save();
        page.reload();
        assertThat(cards()).hasCount(7);
        button("Open action 4").click();
        assertThat(input(cards().nth(3), "Get action to repeat")).hasValue("Action 3 · Get Text");

        // a variable nobody saves stops the run before it starts
        button("Run").click();
        assertThat(toFix()).containsText("{{var.nothing}}");
        button("Delete action 7").click();
        button("Run").click();
        lastRunIs("Passed");
        page.setViewportSize(390, 844);
        edit(id);
        button("Open action 2").click();
        assertEquals(true, page.evaluate("document.documentElement.scrollWidth <= innerWidth"), "two locators scroll sideways");
    }

    /** The "Name" locator with names that need escaping, straight against a page. */
    @Test
    void nameFindsFieldsWithQuotesAndSpecialCharacters() {
        Page fields = page.context().newPage();
        List<String> names = List.of("username", "o'brien", "say\"hi\"", "user[first.name]", "back\\slash", "a>>b", "ünïcode", "a#b", "x,y");
        StringBuilder html = new StringBuilder("<input name='usernameX'><input name='user'>");
        for (String n : names) html.append("<input name=\"").append(n.replace("&", "&amp;").replace("\"", "&quot;")).append("\">");
        fields.setContent(html.toString());
        for (String n : names) {
            AutomationScript.Locator l = new AutomationScript.Locator();
            l.type = "name";
            l.value = n;
            Locator found = LocatorBuilder.build(fields, l);
            assertEquals(1, found.count(), n);
            found.fill("value of " + n);
            assertEquals(n, fields.evaluate("v => [...document.querySelectorAll('input')].find(i => i.value === v).name", "value of " + n));
        }
        AutomationScript.Locator missing = new AutomationScript.Locator();
        missing.type = "name";
        missing.value = "nobody";
        assertEquals(0, LocatorBuilder.build(fields, missing).count());
    }
}
