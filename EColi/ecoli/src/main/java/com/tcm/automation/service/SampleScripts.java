package com.tcm.automation.service;

import com.tcm.automation.model.AutomationScript;
import com.tcm.automation.model.AutomationScript.Action;
import com.tcm.automation.model.AutomationScript.Locator;
import com.tcm.automation.model.AutomationScript.Step;
import com.tcm.model.Project;
import com.tcm.service.SuiteService;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The "StepCraft Demo" project: three scripts against the practice site, to see what StepCraft can do. */
@Service
public class SampleScripts {

    public static final String PROJECT = "StepCraft Demo";
    public static final String LOGIN = "Login – happy path";
    public static final String FORMS = "Forms and verify";
    public static final String FAILS = "Fails on purpose";
    public static final String VARIABLES = "Variables and permutations";
    public static final String OBJECT_BANK = "Object Bank";
    public static final String NOTE_FILE = "object-bank-note.txt";
    public static final String ALERTS = "Alerts";
    public static final String FRAMES = "Frames and tabs";
    public static final String DOWNLOADS = "Downloads";
    public static final String TABLES = "Tables";
    public static final String SOFT = "Soft assertions";
    public static final String WAITS = "Waits and network";
    public static final String MOUSE = "Mouse and keyboard";
    public static final List<String> NAMES = List.of(LOGIN, FORMS, FAILS, VARIABLES, OBJECT_BANK, ALERTS, FRAMES, DOWNLOADS, TABLES, SOFT, WAITS, MOUSE);

    private final ScriptService scripts;
    private final SuiteService suites;
    private final ObjectBankService bank;
    private final TestFiles testFiles;

    public SampleScripts(ScriptService scripts, SuiteService suites, ObjectBankService bank, TestFiles testFiles) {
        this.scripts = scripts;
        this.suites = suites;
        this.bank = bank;
        this.testFiles = testFiles;
    }

    /** Creates the project (or uses it if it's there) and any sample that isn't there yet. Returns the project id. */
    public String add(String ownerId, String by) {
        Project project = suites.projects(ownerId).stream().filter(p -> PROJECT.equals(p.getName())).findFirst()
                .orElseGet(() -> suites.createProject(ownerId, PROJECT));
        Map<String, List<Step>> samples = new LinkedHashMap<>();
        samples.put(LOGIN, login());
        samples.put(FORMS, forms());
        samples.put(FAILS, fails());
        samples.put(VARIABLES, variables());
        samples.put(OBJECT_BANK, null); // built below, once its Object Bank items exist
        samples.put(ALERTS, alerts());
        samples.put(FRAMES, framesAndTabs());
        samples.put(DOWNLOADS, downloads());
        samples.put(TABLES, tables());
        samples.put(SOFT, soft());
        samples.put(WAITS, waits());
        samples.put(MOUSE, mouse());
        String[] about = {"Logs in to the practice site and checks the welcome text", "Fields, dropdowns, checkboxes and many checks, including a NOT check on a hidden element",
                "Shows the Why it failed panel: a wrong text and a missing button, and the next step still runs",
                "Runs the leave form 3 times, once per data row, using request data, expected data and saved variables",
                "Logs in and uploads a Test File using only locators from the project's Object Bank",
                "Accepts an alert, cancels a confirm, types into a prompt, and auto-handles the rest",
                "Clicks inside a frame inside a frame, comes back out, then works in a new tab and closes it",
                "Downloads two files, checks their names, size and contents, and saves them with the results",
                "Reads cells by row text and header name, sorts by Salary, checks the order and clicks inside a row",
                "Two soft checks fail (amber) but the test carries on to the end, then ends as Failed",
                "Waits for a slow server call in several ways, checks the network, and retries a block until it passes",
                "Drag and drop, drag to a place, a hover menu, keys held down, copy and paste"};
        int i = 0;
        for (Map.Entry<String, List<Step>> e : samples.entrySet()) {
            String description = about[i++];
            boolean there = scripts.inProject(ownerId, project.getId()).stream().anyMatch(s -> e.getKey().equals(s.name));
            if (there) continue;
            List<Step> steps = OBJECT_BANK.equals(e.getKey()) ? objectBank(ownerId, by, project.getId()) : e.getValue();
            AutomationScript s = scripts.create(ownerId, by, project.getId(), e.getKey(), description);
            for (Step st : steps) scripts.addStep(ownerId, by, s.id, st);
            if (OBJECT_BANK.equals(e.getKey())) {
                byte[] note = "A small file kept in this script's Test Files.".getBytes(java.nio.charset.StandardCharsets.UTF_8);
                testFiles.upload(ownerId, by, s.id, NOTE_FILE, note, true);
            }
            if (VARIABLES.equals(e.getKey())) scripts.updateData(ownerId, by, s.id, variablesData());
        }
        return project.getId();
    }

    private static List<Step> login() {
        return List.of(step("Login", false,
                open("/practice/login.html", "Open the login page"),
                act("is_visible", role("heading", "Log in"), "Check the page opened"),
                act("fill", loc("label", "Username"), "Type the username", "text", "tester"),
                act("fill", loc("label", "Password"), "Type the password", "text", "Password1"),
                act("check", loc("label", "Remember me"), "Tick Remember me"),
                act("click", role("button", "Log in"), "Log in", "button", "left"),
                act("text_equals", loc("testid", "welcome"), "Check the welcome text", "expected", "Welcome, tester", "mode", "exact"),
                act("url_equals", null, "Check the address", "expected", "welcome\\.html", "mode", "regex")));
    }

    private static List<Step> forms() {
        Step details = step("Your details", true,
                open("/practice/forms.html", "Open the forms page"),
                act("get_title", null, "Read the page title", "saveAs", "pageTitle"),
                act("value_equals", loc("label", "Full name"), "Check the name already there", "expected", "Thandi Mokoena"),
                act("get_input_value", loc("label", "Full name"), "Read the name", "saveAs", "fullName"),
                act("fill", loc("id", "fullName"), "Change the name", "text", "Sipho Dlamini"),
                act("select_option", loc("name", "country"), "Choose a country", "selectBy", "label", "values", "Botswana"),
                act("value_equals", loc("name", "country"), "Check the country", "expected", "bw"));
        Step choices = step("Choices", false,
                act("check", loc("testid", "news-product"), "Tick Product news"),
                act("is_checked", loc("testid", "news-offers"), "Offers is already ticked"),
                act("uncheck", loc("testid", "news-offers"), "Untick Offers"),
                act("is_checked", loc("testid", "news-offers"), "NOT ticked any more", "not", true),
                act("check", loc("testid", "contact-phone"), "Choose Phone"),
                act("click", role("button", "Save choices"), "Save the choices", "button", "left"),
                act("text_contains", loc("testid", "choices"), "Check the summary", "expected", "Contact: Phone"),
                act("get_text", loc("testid", "choices"), "Read the summary", "saveAs", "summary"));
        Step elements = step("Late, hidden and disabled", false,
                act("wait_element", loc("testid", "late-message"), "Wait for the late message", "state", "visible"),
                act("is_visible", loc("text", "This message appeared after 2 seconds"), "Check it's visible"),
                act("is_visible", loc("testid", "never-shown"), "NOT visible: this element stays hidden", "not", true),
                act("is_hidden", loc("testid", "never-shown"), "Check it's hidden"),
                act("is_disabled", loc("testid", "always-disabled"), "This button is always disabled"),
                act("is_disabled", loc("testid", "apply-code"), "Apply code starts disabled"),
                act("fill", loc("placeholder", "Type a code"), "Type a code", "text", "SAVE10"),
                act("is_enabled", loc("testid", "apply-code"), "Now it's enabled"),
                act("click", role("button", "Apply code"), "Apply the code", "button", "left"),
                act("text_equals", loc("testid", "code-result"), "Check the result", "expected", "code applied: save10", "mode", "ignore_case"),
                act("upload_file", loc("testid", "upload"), "Choose a file", "file", "sample-note.txt"),
                act("text_equals", loc("testid", "upload-result"), "Check the file name", "expected", "Chosen: sample-note.txt", "mode", "exact"),
                act("count_equals", loc("css", "input[name=news]"), "Two newsletters", "expected", 2),
                act("has_attribute", loc("alt", "Purple practice logo"), "The logo has a title", "name", "title", "value", "Practice logo"),
                act("get_attribute", loc("alt", "Purple practice logo"), "Read the logo width", "attribute", "width", "saveAs", "logoWidth"));
        Step pages = step("Pages and scrolling", false,
                act("click", role("link", "Go to the second page"), "Follow the link", "button", "left"),
                act("wait_url", null, "Wait for the second page", "url", "**/second.html"),
                act("title_equals", null, "Check the title", "expected", "Second page – Practice site", "mode", "text"),
                act("go_back", null, "Go back"),
                open("/practice/long.html", "Open the long page"),
                act("scroll_page", null, "Scroll down", "direction", "down", "amount", 600),
                act("scroll_into_view", loc("testid", "end-of-page"), "Scroll to the end"),
                act("is_visible", loc("testid", "end-of-page"), "Check the end is there"));
        return List.of(details, choices, elements, pages);
    }

    private static List<Step> fails() {
        Step form = step("Leave form", true,
                open("/practice/leave.html", "Open the leave form"),
                act("text_equals", loc("testid", "leave-balance"), "Check the balance", "expected", "15 days", "mode", "exact"),
                act("fill", loc("label", "Days"), "Ask for too many days", "text", "21"),
                act("click", role("button", "Submit"), "Submit", "button", "left"));
        Action text = act("text_equals", loc("testid", "message"), "Fails: the page says leave, not annual leave",
                "expected", "You only have 15 days of annual leave left.", "mode", "exact");
        text.continueOnFailure = true;
        Locator save = role("button", "Save");
        save.exact = true;
        Action click = act("click", save, "Fails: the button is called Save request", "button", "left");
        Step verify = step("Verify message", false, text, click,
                act("is_visible", loc("testid", "message"), "Skipped, because the action before failed"));
        Step after = step("After the failure", false, act("reload", null, "Still runs: a failed step doesn't stop the next one"));
        return List.of(form, verify, after);
    }

    private static List<Step> variables() {
        return List.of(step("Leave request", false,
                open("/practice/leave.html", "Open the leave form"),
                act("get_text", loc("testid", "leave-balance"), "Remember the balance", "saveAs", "balance"),
                act("select_option", loc("label", "Leave type"), "Choose the leave type from the data", "selectBy", "label", "values", "{{request_data.leaveType}}"),
                act("fill", loc("label", "Days"), "Type the days from the data", "text", "{{request_data.days}}"),
                act("click", role("button", "Submit"), "Submit", "button", "left"),
                act("text_equals", loc("testid", "message"), "Check the message from Expected Data", "expected", "{{expected_data.message}}", "mode", "exact"),
                act("get_input_value", loc("label", "Days"), "Read the days back", "saveAs", "askedDays"),
                act("text_equals", loc("testid", "leave-summary"), "Check the summary uses the saved value",
                        "expected", "You asked for {{var.askedDays}} days of {{request_data.leaveType}} leave.", "mode", "exact"),
                act("text_equals", loc("testid", "leave-balance"), "The balance hasn't changed", "expected", "{{var.balance}}", "mode", "exact")));
    }

    /** The demo project's Object Bank items (made if they aren't there), and the steps that use them. */
    private List<Step> objectBank(String ownerId, String by, String projectId) {
        String username = item(ownerId, by, projectId, "Username field", "The username box on the login page", loc("label", "Username"));
        String password = item(ownerId, by, projectId, "Password field", "The password box on the login page", loc("label", "Password"));
        String login = item(ownerId, by, projectId, "Log in button", "Sends the login form", role("button", "Log in"));
        String welcome = item(ownerId, by, projectId, "Welcome message", "The greeting after logging in", loc("testid", "welcome"));
        String upload = item(ownerId, by, projectId, "Upload field", "The file box on the forms page", loc("testid", "upload"));
        String chosen = item(ownerId, by, projectId, "Upload result", "Says which file was chosen", loc("testid", "upload-result"));
        Step loginStep = step("Log in with the Object Bank", false,
                open("/practice/login.html", "Open the login page"),
                act("fill", fromBank(username), "Type the username", "text", "tester"),
                act("fill", fromBank(password), "Type the password", "text", "Password1"),
                act("click", fromBank(login), "Log in", "button", "left"),
                act("text_equals", fromBank(welcome), "Check the welcome text", "expected", "Welcome, tester", "mode", "exact"));
        Step uploadStep = step("Upload a Test File", false,
                open("/practice/forms.html", "Open the forms page"),
                act("upload_file", fromBank(upload), "Choose the file from Test Files", "file", TestFiles.PREFIX + NOTE_FILE),
                act("text_equals", fromBank(chosen), "Check the file name", "expected", "Chosen: " + NOTE_FILE, "mode", "exact"));
        return List.of(loginStep, uploadStep);
    }

    private String item(String ownerId, String by, String projectId, String name, String description, Locator l) {
        return bank.list(ownerId, projectId).stream().filter(v -> v.name().equalsIgnoreCase(name)).findFirst()
                .map(ObjectBankService.View::id)
                .orElseGet(() -> bank.create(ownerId, by, projectId, new ObjectBankService.Change(name, description, l)).id());
    }

    private static Locator fromBank(String id) {
        Locator l = new Locator();
        l.type = "object_bank";
        l.bankId = id;
        return l;
    }

    private static List<Step> alerts() {
        Locator result = loc("testid", "dialog-result");
        return List.of(step("Alert, confirm and prompt", false,
                open("/practice/dialogs.html", "Open the dialogs page"),
                act("click", role("button", "Show alert"), "Open the alert", "button", "left"),
                act("accept_dialog", null, "Press OK on the alert"),
                act("text_equals", result, "The page saw the alert close", "expected", "The alert was closed", "mode", "exact"),
                act("click", role("button", "Show confirm"), "Open the confirm", "button", "left"),
                act("dismiss_dialog", null, "Press Cancel"),
                act("text_equals", result, "Cancel was chosen", "expected", "You chose Cancel", "mode", "exact"),
                act("click", role("button", "Show prompt"), "Open the prompt", "button", "left"),
                act("get_dialog_text", null, "Read the question", "saveAs", "promptQuestion"),
                act("accept_dialog", null, "Type a name and press OK", "promptText", "Thandi"),
                act("text_equals", result, "The page shows the typed name", "expected", "You typed: Thandi", "mode", "exact"),
                act("auto_dialogs", null, "From here, accept every dialog", "mode", "accept"),
                act("click", role("button", "Show confirm"), "Open the confirm again", "button", "left"),
                act("text_equals", result, "OK was chosen automatically", "expected", "You chose OK", "mode", "exact")));
    }

    private static List<Step> framesAndTabs() {
        Locator inner = loc("testid", "inner-result");
        inner.inFrame = "#outerFrame >> #innerFrame";
        Step frames = step("Frames", false,
                open("/practice/frames.html", "Open the frames page"),
                act("switch_frame", loc("css", "#outerFrame"), "Go into the outer frame", "by", "locator"),
                act("click", role("button", "Outer button"), "Click in the outer frame", "button", "left"),
                act("switch_frame", null, "Go into the inner frame, by its name", "by", "name", "frameName", "inner"),
                act("fill", loc("label", "Name in the inner frame"), "Type in the inner frame", "text", "Sipho"),
                act("click", role("button", "Inner button"), "Click in the inner frame", "button", "left"),
                act("text_equals", loc("testid", "inner-result"), "Check the inner frame", "expected", "Inner button clicked by Sipho", "mode", "exact"),
                act("switch_parent_frame", null, "Back to the outer frame"),
                act("text_equals", loc("testid", "outer-result"), "Check the outer frame", "expected", "Outer button clicked", "mode", "exact"),
                act("switch_main_frame", null, "Back to the page itself"),
                act("is_visible", loc("testid", "frames-heading"), "The page's own heading is there"),
                act("text_equals", inner, "Read the inner frame without switching (Inside iFrame)", "expected", "Inner button clicked by Sipho", "mode", "exact"));
        Step tabs = step("New tab", false,
                open("/practice/tabs.html", "Open the tabs page"),
                act("wait_new_tab", null, "The next click opens a new tab"),
                act("click", role("link", "Open the new tab"), "Open the new tab", "button", "left"),
                act("is_visible", loc("testid", "new-tab-heading"), "The test is in the new tab"),
                act("click", role("button", "Say hello"), "Click in the new tab", "button", "left"),
                act("text_equals", loc("testid", "hello-result"), "Check it worked", "expected", "Hello from the new tab", "mode", "exact"),
                act("close_tab", null, "Close the new tab"),
                act("title_equals", null, "Back on the first tab", "expected", "Tabs – Practice site", "mode", "text"));
        return List.of(frames, tabs);
    }

    private static List<Step> downloads() {
        return List.of(step("Downloads", false,
                open("/practice/downloads.html", "Open the downloads page"),
                act("wait_download", null, "The next click downloads a file"),
                act("click", role("link", "Download the report"), "Download the report", "button", "left"),
                act("verify_download", null, "Check the file name", "check", "name_equals", "expected", "report.csv"),
                act("verify_download", null, "Check what is in it", "check", "contains_text", "expected", "Priya Naidoo"),
                act("verify_download", null, "Check it isn't empty", "check", "size_greater", "expected", "20"),
                act("save_download", null, "Keep it with the results"),
                act("wait_download", null, "The next click makes and downloads a file"),
                act("click", role("button", "Make a text file"), "Make the file", "button", "left"),
                act("verify_download", null, "Check the file name", "check", "name_contains", "expected", "notes"),
                act("save_download", null, "Keep it with the results", "name", "notes-from-the-practice-site.txt")));
    }

    private static AutomationScript.DataTables variablesData() {
        AutomationScript.DataTables d = new AutomationScript.DataTables();
        d.request.columns = new ArrayList<>(List.of("leaveType", "days"));
        d.request.rows = new ArrayList<>(List.of(new ArrayList<>(List.of("Annual", "5")), new ArrayList<>(List.of("Sick", "21")),
                new ArrayList<>(List.of("Family", "0"))));
        d.expected.columns = new ArrayList<>(List.of("message"));
        d.expected.rows = new ArrayList<>(List.of(new ArrayList<>(List.of("Request saved")),
                new ArrayList<>(List.of("You only have 15 days of leave left.")), new ArrayList<>(List.of("Enter the number of days"))));
        return d;
    }

    private static List<Step> tables() {
        Locator table = loc("testid", "employees");
        Locator view = role("button", "View");
        Locator box = loc("css", "input[type=checkbox]");
        Step read = step("Read the table", false,
                open("/practice/tables.html", "Open the employees page"),
                act("table_headers", table, "Read the headers", "saveAs", "headers"),
                act("list_contains", null, "Salary is one of them", "list", "{{var.headers}}", "expected", "Salary"),
                act("table_row_count", table, "Count the rows on this page", "saveAs", "rows"),
                act("number_equals", null, "5 rows per page", "value", "{{var.rows}}", "expected", "5"),
                act("table_cell", loc("text", "Priya Naidoo"), "Priya's salary (the locator points at her name: only the asked-for cell counts)",
                        "rowBy", "text", "rowText", "Priya Naidoo", "colBy", "header", "header", "Salary", "saveAs", "priyaSalary"),
                act("variable_equals", null, "It is R 38,500", "value", "{{var.priyaSalary}}", "expected", "R 38,500"),
                act("table_find_row", table, "Which row is Priya on?", "rowText", "Priya Naidoo", "saveAs", "priyaRow"),
                act("table_column_data", table, "All names on this page", "colBy", "header", "header", "Name", "saveAs", "names"),
                act("list_length", null, "5 names", "list", "{{var.names}}", "expected", "5"));
        Step sort = step("Sort by salary", false,
                act("click", role("button", "Salary"), "Sort by salary", "button", "left"),
                act("text_contains", loc("css", "th[aria-sort=ascending]"), "The header now shows ▲", "expected", "▲"),
                act("table_verify_sort", table, "Salaries go up", "colBy", "header", "header", "Salary", "order", "asc", "compareAs", "number"),
                act("table_cell", table, "Priya's salary, by header name, after sorting", "rowBy", "text", "rowText", "Priya Naidoo",
                        "colBy", "header", "header", "Salary ▲", "saveAs", "afterSort"),
                act("variable_equals", null, "Still R 38,500", "value", "{{var.afterSort}}", "expected", "R 38,500"),
                act("table_click_cell", table, "Click View in Priya's row", "rowBy", "text", "rowText", "Priya Naidoo",
                        "colBy", "header", "header", "Action", "inside", com.tcm.automation.model.Locators.toField(view)),
                act("text_equals", loc("testid", "viewing"), "Priya is being viewed", "expected", "Viewing: Priya Naidoo (HR)", "mode", "exact"),
                act("table_click_cell", table, "Tick Priya's checkbox", "rowBy", "text", "rowText", "Priya Naidoo",
                        "colBy", "header", "header", "Select", "inside", com.tcm.automation.model.Locators.toField(box)),
                act("text_equals", loc("testid", "selected"), "One is selected", "expected", "Selected: 1", "mode", "exact"),
                act("click", role("button", "Salary"), "Sort the other way", "button", "left"),
                act("table_verify_sort", table, "Salaries go down", "colBy", "header", "header", "Salary", "order", "desc", "compareAs", "number"));
        return List.of(read, sort);
    }

    private static List<Step> soft() {
        Action wrongTitle = act("text_equals", loc("css", "h1"), "Soft: the heading is checked against a wrong text", "expected", "Not the real heading", "mode", "exact", "soft", true);
        return List.of(step("Soft checks", false,
                open("/practice/forms.html", "Open the forms page"),
                wrongTitle,
                act("is_visible", loc("label", "Full name"), "This still runs after the soft failure"),
                act("get_input_value", loc("label", "Full name"), "Read the name", "saveAs", "name"),
                act("variable_equals", null, "Soft: a wrong name on purpose", "value", "{{var.name}}", "expected", "Somebody else", "soft", true),
                act("value_equals", loc("label", "Full name"), "The last check passes", "expected", "Thandi Mokoena")));
    }

    private static List<Step> waits() {
        Action read = act("get_text", loc("testid", "slow-status"), "Read the status", "saveAs", "status");
        Action quick = act("text_equals", loc("testid", "slow-status"), "Loaded yet?", "expected", "Loaded 42 records", "mode", "exact");
        Action block = act("retry_block", null, "Repeat the next 2 actions until they pass", "count", 2);
        Action until = act("wait_until_value", null, "Read the status again and again until it says Loaded", "getAction", read.id,
                "condition", "equals", "expected", "Loaded 42 records", "saveAs", "finalStatus");
        Step one = step("Wait for the slow call", false,
                open("/practice/slow.html", "Open the slow page"),
                act("wait_load_state", null, "Wait until the network is quiet", "state", "networkidle"),
                act("click", role("button", "Load data"), "Start loading", "button", "left"),
                act("wait_request", null, "The page asked the server", "url", "**/api/slow*"),
                read,
                until,
                act("wait_response", null, "The server answered with 200", "url", "/api/slow", "status", 200),
                act("request_made", null, "Exactly one GET to /api/slow", "url", "/api/slow", "method", "GET", "count", 1),
                act("response_status_equals", null, "Its status was 200", "url", "/api/slow", "expected", 200));
        Step two = step("Retry a block", false,
                open("/practice/slow.html", "Open the slow page again"),
                act("click", role("button", "Load data"), "Start loading", "button", "left"),
                block,
                quick,
                act("is_enabled", role("button", "Load data"), "The button can be used again"),
                act("wait_function", null, "A JavaScript condition is true", "script", "document.querySelector('[data-testid=slow-status]').textContent.startsWith('Loaded')"));
        return List.of(one, two);
    }

    private static List<Step> mouse() {
        Locator basket = loc("testid", "basket");
        return List.of(step("Mouse and keyboard", false,
                open("/practice/mouse.html", "Open the mouse page"),
                act("drag_drop", loc("testid", "apples"), "Drag the apples into the basket", "to", "element", "target", com.tcm.automation.model.Locators.toField(basket)),
                act("text_equals", loc("testid", "basket-result"), "The apples are in the basket", "expected", "Basket: Apples", "mode", "exact"),
                act("scroll_into_view", loc("testid", "drag-area"), "Show the drag area"),
                act("get_bounding_box", loc("testid", "drag-area"), "Where is the area?", "saveAs", "area"),
                act("drag_drop", loc("testid", "drag-box"), "Drag the box to a place", "to", "xy", "x", 300, "y", 120),
                act("text_contains", loc("testid", "box-result"), "The box moved", "expected", "Box moved to"),
                act("hover", role("button", "Account menu"), "Open the hover menu"),
                act("click", role("link", "Settings"), "Choose Settings", "button", "left"),
                act("text_equals", loc("testid", "menu-result"), "Settings was chosen", "expected", "You chose Settings", "mode", "exact"),
                act("key_down", null, "Hold Shift down", "key", "Shift"),
                act("text_equals", loc("testid", "keys"), "Shift is down", "expected", "Shift is down", "mode", "exact"),
                act("key_up", null, "Let go of Shift", "key", "Shift"),
                act("copy", loc("testid", "source"), "Copy the text", "saveAs", "copied"),
                act("paste", loc("testid", "target"), "Paste it"),
                act("value_equals", loc("testid", "target"), "It was pasted", "expected", "Copy me please"),
                act("insert_text", loc("testid", "target"), "Insert more text at the end", "text", "!"),
                act("value_equals", loc("testid", "target"), "Both are there", "expected", "Copy me please!"),
                act("get_all_texts", loc("css", ".fruit"), "Read all the fruit", "saveAs", "fruit"),
                act("list_sorted", null, "The fruit is in A to Z order", "list", "{{var.fruit}}", "order", "asc", "compareAs", "text")));
    }

    private static Step step(String name, boolean setup, Action... actions) {
        Step s = new Step();
        s.name = name;
        s.setup = setup;
        s.stopOnFailure = setup; // a failed setup step stops the run; any other failed step doesn't
        s.actions = new ArrayList<>(Arrays.asList(actions));
        return s;
    }

    private static Action open(String url, String description) {
        return act("open_url", null, description, "url", url);
    }

    private static Action act(String type, Locator locator, String description, Object... fields) {
        Action a = new Action();
        a.id = "ac" + java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 12); // so Wait Until Value can point to an action
        a.type = type;
        a.locator = locator;
        a.description = description;
        for (int i = 0; i < fields.length; i += 2) a.fields.put((String) fields[i], fields[i + 1]);
        return a;
    }

    private static Locator loc(String type, String value) {
        Locator l = new Locator();
        l.type = type;
        l.value = value;
        return l;
    }

    private static Locator role(String role, String name) {
        Locator l = loc("role", name);
        l.role = role;
        return l;
    }
}
