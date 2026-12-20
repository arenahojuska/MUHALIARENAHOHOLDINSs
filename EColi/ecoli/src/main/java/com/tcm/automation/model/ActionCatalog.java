package com.tcm.automation.model;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Every action type: its name, category, help text and fields. The action cards are built from this list and the
 * server checks against it, so the forms and the rules can't drift apart.
 */
public final class ActionCatalog {

    private ActionCatalog() {}

    public record Category(String id, String name) {}

    public record Option(String value, String label) {}

    /**
     * One field on an action card. kind is text, textarea, number, select, multi, switch, file, locator (a second
     * "How & where to find", saved as an object) or action (another action in the same step, saved as its id).
     * showWhen is a field and the values that show this one, like "selectBy=value|label"; empty means always shown.
     */
    public record Field(String key, String label, String kind, boolean required, List<Option> options, Object defaultValue,
                        String hint, Integer min, Integer max, String showWhen) {}

    /** locator is "none", "required" or "optional". */
    public record ActionType(String id, String name, String category, String help, String locator, List<Field> fields,
                             boolean get, boolean assertion, String warning) {}

    public static final List<Category> CATEGORIES = List.of(
            new Category("pages", "Pages & URLs"),
            new Category("mouse", "Clicks & Mouse"),
            new Category("keys", "Keyboard & Forms"),
            new Category("dialogs", "Alerts & Dialogs"),
            new Category("frames", "Frames, Windows & Tabs"),
            new Category("downloads", "Downloads"),
            new Category("tables", "Tables"),
            new Category("read", "Read from Page"),
            new Category("verify", "Verify"),
            new Category("waits", "Waits"));

    /** The roles offered for the Role locator. */
    public static final List<String> ROLES = List.of("button", "link", "textbox", "checkbox", "radio", "combobox", "heading",
            "row", "cell", "tab", "dialog", "img", "listitem", "menuitem", "option");

    /** In dropdown order. The card draws a divider before ID: the recommended types come first. */
    public static final List<Option> LOCATOR_TYPES = List.of(
            new Option("role", "Role"), new Option("label", "Label"), new Option("placeholder", "Placeholder"),
            new Option("text", "Text"), new Option("alt", "Alt text"), new Option("title", "Title"),
            new Option("testid", "Test ID"),
            new Option("id", "ID"), new Option("name", "Name"), new Option("css", "CSS"), new Option("xpath", "XPath"),
            new Option("object_bank", "From Object Bank"));

    public static final List<String> PICKS = List.of("all", "first", "last", "nth");

    /** The browsers a step can run in. */
    public static final List<String> BROWSERS = List.of("chromium", "chrome", "msedge");

    private static final Field TEXT_REQUIRED = text("text", "Text", true, "");

    public static final List<ActionType> TYPES = build();

    private static final Map<String, ActionType> BY_ID = index();

    public static ActionType type(String id) {
        return id == null ? null : BY_ID.get(id);
    }

    private static Map<String, ActionType> index() {
        Map<String, ActionType> m = new LinkedHashMap<>();
        for (ActionType t : TYPES) m.put(t.id(), t);
        return m;
    }

    private static List<ActionType> build() {
        List<ActionType> t = new ArrayList<>();

        // ---- Pages & URLs
        t.add(action("open_url", "Open URL", "pages", "Opens a web page in the browser.", "none",
                text("url", "Page URL", true, "The web address to navigate to"),
                select("waitUntil", "Wait until", "load", "When the page counts as opened",
                        o("load", "Page fully loaded"), o("domcontentloaded", "Page content ready"),
                        o("networkidle", "Network quiet"), o("commit", "Page started loading"))));
        t.add(action("go_back", "Go Back", "pages", "Goes back one page, like the browser's Back button.", "none"));
        t.add(action("go_forward", "Go Forward", "pages", "Goes forward one page, like the browser's Forward button.", "none"));
        t.add(action("reload", "Reload", "pages", "Reloads the current page.", "none"));
        t.add(get("get_title", "Get Page Title", "pages", "Reads the title of the current page.", "none"));
        t.add(get("get_url", "Get Current URL", "pages", "Reads the address of the current page.", "none"));

        // ---- Clicks & Mouse
        t.add(action("click", "Click", "mouse", "Clicks an element.", "required",
                select("button", "Mouse button", "left", "", o("left", "Left"), o("right", "Right"), o("middle", "Middle")),
                number("clickCount", "Click count", false, 1, "", 1, 10),
                multi("modifiers", "Hold down keys", "", o("Control", "Ctrl"), o("Shift", "Shift"), o("Alt", "Alt"), o("Meta", "Meta")),
                number("positionX", "Position x (px)", false, null, "Optional: where in the element to click", 0, null),
                number("positionY", "Position y (px)", false, null, "Optional", 0, null),
                toggle("force", "Force", "Click even if the element isn't ready. Only use this if you must.")));
        t.add(action("double_click", "Double Click", "mouse", "Double-clicks an element.", "required"));
        t.add(action("right_click", "Right Click", "mouse", "Right-clicks an element.", "required"));
        t.add(action("hover", "Hover", "mouse", "Moves the mouse over an element.", "required"));
        t.add(action("focus", "Focus", "mouse", "Puts the keyboard focus on an element.", "required"));
        t.add(action("scroll_into_view", "Scroll Element into View", "mouse", "Scrolls until the element is on screen.", "required"));
        t.add(action("tap", "Tap", "mouse", "Taps an element, like a finger on a touch screen.", "required"));
        t.add(action("blur", "Blur", "mouse", "Takes the keyboard focus away from an element.", "required"));
        t.add(action("drag_drop", "Drag and Drop", "mouse", "Drags an element and drops it on another element or at a place on the page.", "required",
                select("to", "Drop", "element", "", o("element", "On an element"), o("xy", "At a place (x, y)")),
                new Field("target", "Drop on", "locator", true, List.of(), null, "The element to drop it on", null, null, "to=element"),
                new Field("x", "Drop at x (px)", "number", true, List.of(), null, "From the left of the page", 0, 20_000, "to=xy"),
                new Field("y", "Drop at y (px)", "number", true, List.of(), null, "From the top of the page", 0, 20_000, "to=xy")));
        t.add(action("mouse_move", "Mouse Move", "mouse", "Moves the mouse to a place on the page.", "none",
                number("x", "x (px)", true, null, "From the left of the page", 0, 20_000), number("y", "y (px)", true, null, "From the top of the page", 0, 20_000)));
        t.add(action("mouse_down", "Mouse Down", "mouse", "Presses a mouse button down (and keeps it down) where the mouse is.", "none",
                select("button", "Mouse button", "left", "", o("left", "Left"), o("right", "Right"), o("middle", "Middle"))));
        t.add(action("mouse_up", "Mouse Up", "mouse", "Lets go of a mouse button where the mouse is.", "none",
                select("button", "Mouse button", "left", "", o("left", "Left"), o("right", "Right"), o("middle", "Middle"))));
        t.add(action("mouse_wheel", "Mouse Wheel", "mouse", "Turns the mouse wheel, which usually scrolls what is under the mouse.", "none",
                number("deltaX", "Across (px)", true, 0, "Right is positive", -100_000, 100_000), number("deltaY", "Down (px)", true, 300, "Down is positive", -100_000, 100_000)));
        t.add(action("scroll_page", "Scroll Page", "mouse", "Scrolls the page, and fails if the page didn't move.", "none",
                select("direction", "Direction", "down", "", o("down", "Down"), o("up", "Up"), o("to_top", "To top"), o("to_bottom", "To bottom")),
                new Field("amount", "Amount (px)", "number", true, List.of(), 500, "", 1, 100_000, "direction=down|up")));

        // ---- Keyboard & Forms
        t.add(action("fill", "Fill", "keys", "Types text into a field, replacing what's there.", "required", TEXT_REQUIRED));
        t.add(action("type_slowly", "Type Slowly", "keys", "Types text one key at a time, like a person.", "required", TEXT_REQUIRED,
                number("delayMs", "Delay per key (ms)", true, 100, "", 0, 5000)));
        t.add(action("clear", "Clear", "keys", "Empties a field.", "required"));
        t.add(action("press_key", "Press Key", "keys", "Presses a key or shortcut. Leave the element empty to press it on the page.", "optional",
                text("key", "Key or shortcut", true, "For example Enter, Tab or Control+A")));
        t.add(action("check", "Check", "keys", "Ticks a checkbox or chooses a radio button.", "required"));
        t.add(action("uncheck", "Uncheck", "keys", "Unticks a checkbox.", "required"));
        t.add(action("select_option", "Select Option", "keys", "Chooses from a dropdown.", "required",
                select("selectBy", "Select by", "label", "", o("label", "Label"), o("value", "Value"), o("index", "Index")),
                new Field("values", "Value(s)", "textarea", true, List.of(), null, "One per line. Index counts from 0.", null, null, "")));
        t.add(action("key_down", "Key Down", "keys", "Presses a key down and keeps it down, for example Shift while clicking.", "none",
                text("key", "Key", true, "For example Shift, Control or a")));
        t.add(action("key_up", "Key Up", "keys", "Lets go of a key pressed with Key Down.", "none", text("key", "Key", true, "For example Shift")));
        t.add(action("insert_text", "Insert Text", "keys", "Puts text in at the cursor in one go, without key presses. Give an element to click into first, or leave it empty.", "optional",
                TEXT_REQUIRED));
        t.add(action("set_checked", "Set Checked", "keys", "Ticks or unticks a checkbox, whatever it was before.", "required",
                select("checked", "Make it", "true", "", o("true", "Ticked"), o("false", "Not ticked"))));
        t.add(action("clear_files", "Clear Uploaded Files", "keys", "Empties a file upload field.", "required"));
        t.add(get("copy", "Copy", "keys", "Copies the text of an element (or the value of a field), like Ctrl+C.", "required"));
        t.add(action("paste", "Paste", "keys", "Pastes what was copied into a field, like Ctrl+V.", "required"));
        t.add(action("upload_file", "Upload File", "keys", "Chooses a file in a file upload field.", "required",
                new Field("file", "File", "file", true, List.of(), null, "From this script's Test Files or the practice site's sample files", null, null, "")));

        // ---- Alerts & Dialogs
        t.add(action("accept_dialog", "Accept Dialog", "dialogs",
                "Presses OK on an alert, confirm or prompt. Put it right after the action that opens the dialog (or just before it). For a prompt, the text is typed first.", "none",
                text("promptText", "Prompt text", false, "Optional: typed into a prompt before OK is pressed")));
        t.add(action("dismiss_dialog", "Dismiss Dialog", "dialogs",
                "Presses Cancel on a confirm or prompt (or closes an alert). Put it right after the action that opens the dialog (or just before it).", "none"));
        t.add(get("get_dialog_text", "Get Dialog Text", "dialogs",
                "Reads the message of the dialog opened by the action before. Add Accept Dialog or Dismiss Dialog after it to choose what happens to the dialog.", "none"));
        t.add(action("auto_dialogs", "Auto-handle Dialogs", "dialogs",
                "From here to the end of this step, accepts or dismisses every dialog that no other action handles.", "none",
                select("mode", "Dialogs", "accept", "", o("accept", "Accept them"), o("dismiss", "Dismiss them"), o("off", "Stop handling them")),
                new Field("promptText", "Prompt text", "text", false, List.of(), null, "Optional: typed into prompts before OK is pressed", null, null, "mode=accept")));

        // ---- Frames, Windows & Tabs
        t.add(action("switch_frame", "Switch to iFrame", "frames",
                "Goes inside an iFrame, so the next actions find elements in it. Find the iFrame with a locator, its name or its address.", "optional",
                select("by", "Find the iFrame by", "locator", "", o("locator", "Locator"), o("name", "Name"), o("url", "Address (URL)")),
                new Field("frameName", "iFrame name", "text", true, List.of(), null, "The iFrame's name or id attribute", null, null, "by=name"),
                new Field("frameUrl", "Part of the iFrame's address", "text", true, List.of(), null, "For example frame-inner.html", null, null, "by=url")));
        t.add(action("switch_parent_frame", "Switch to Parent Frame", "frames", "Goes out of the current iFrame, one level up.", "none"));
        t.add(action("switch_main_frame", "Switch to Main Page", "frames", "Goes back to the page itself, out of every iFrame.", "none"));
        t.add(action("wait_new_tab", "Wait for New Tab", "frames",
                "Waits for the NEXT action to open a new tab or popup, then switches to it. It waits the 1-minute default plus its Extra wait for the new tab.", "none"));
        t.add(action("switch_tab", "Switch to Tab", "frames", "Switches to another open tab.", "none",
                select("by", "Find the tab by", "index", "", o("index", "Number (1 = first tab)"), o("title", "Title"), o("url", "Address (URL)")),
                new Field("index", "Tab number", "number", true, List.of(), 1, "1 is the first tab", 1, 50, "by=index"),
                new Field("title", "Part of the title", "text", true, List.of(), null, "", null, null, "by=title"),
                new Field("url", "Part of the address", "text", true, List.of(), null, "", null, null, "by=url")));
        t.add(action("close_tab", "Close Tab", "frames", "Closes the current tab and goes back to the tab before it.", "none"));
        t.add(action("open_new_tab", "Open New Tab", "frames", "Opens a new tab, switches to it and, if you give one, opens an address in it.", "none",
                text("url", "Page URL", false, "Optional: the web address to open in the new tab")));

        // ---- Downloads
        t.add(action("wait_download", "Wait for Download", "downloads",
                "Waits for the NEXT action to start a download, and keeps the file for Save Download and Verify Download.", "none"));
        t.add(action("save_download", "Save Download", "downloads",
                "Saves the downloaded file with this run's results, so you can open it from there.", "none",
                text("name", "Save as", false, "Optional: a file name; empty keeps the downloaded file's name")));
        t.add(new ActionType("verify_download", "Verify Download", "downloads", "Checks the downloaded file: its name, size or what is in it.", "none",
                List.of(select("check", "Check", "name_equals", "", o("name_equals", "File name equals"), o("name_contains", "File name contains"),
                                o("size_greater", "Size is more than (bytes)"), o("contains_text", "File contains text")),
                        text("expected", "Expected", true, "The name, the text, or the number of bytes"),
                        toggle("not", "NOT", "Pass when this check is false"),
                        text("customMessage", "Custom failure message", false, "Optional"),
                        toggle("soft", "Soft assertion", "If it fails, mark it amber and carry on; the test still ends as Failed")), false, true, null));

        // ---- Read from Page
        t.add(get("get_text", "Get Text", "read", "Reads the text of an element.", "required"));
        t.add(get("get_input_value", "Get Input Value", "read", "Reads the value in a field.", "required"));
        t.add(get("get_attribute", "Get Attribute", "read", "Reads an attribute of an element.", "required",
                text("attribute", "Attribute name", true, "For example href or title")));
        t.add(get("get_css", "Get CSS Property", "read", "Reads a style of an element.", "required",
                text("property", "Property name", true, "For example color or font-size")));
        t.add(get("get_count", "Get Element Count", "read", "Counts the elements that match.", "required"));
        t.add(get("get_text_content", "Get Text Content", "read", "Reads all the text in an element, including hidden text.", "required"));
        t.add(get("get_all_texts", "Get All Texts", "read", "Reads the text of every element that matches, as a list.", "required"));
        t.add(get("get_bounding_box", "Get Bounding Box", "read", "Reads where an element is on the page and its size (x, y, width, height in px).", "required"));
        t.add(get("get_page_html", "Get Page HTML", "read", "Reads the whole HTML of the current page.", "none"));

        // ---- Tables
        t.add(get("table_headers", "Get Headers", "tables", "Reads the table's column headers, as a list (sort arrows left out).", "required"));
        t.add(get("table_row_count", "Get Row Count", "tables", "Counts the rows the table shows (not the header row).", "required"));
        t.add(get("table_column_count", "Get Column Count", "tables", "Counts the table's columns.", "required"));
        t.add(get("table_row_data", "Get Row Data", "tables", "Reads one row, as header = value pairs.", "required", rowFields()));
        t.add(get("table_column_data", "Get Column Data", "tables", "Reads one column, as a list.", "required", columnFields()));
        t.add(get("table_cell", "Get Cell Data", "tables", "Reads one cell: choose the row (by number or by text in it) and the column (by number or header name).", "required",
                concat(rowFields(), columnFields())));
        t.add(action("table_click_cell", "Click Element in Cell", "tables", "Clicks a cell, or an element inside it like a View button or a checkbox.", "required",
                concat(concat(rowFields(), columnFields()), new Field[]{
                        new Field("inside", "Element inside the cell", "locator", false, List.of(), null, "Optional: for example the View button. Empty clicks the cell itself.", null, null, "")})));
        t.add(get("table_find_row", "Find Row by Text", "tables", "Finds the first row with this text in it, and gives its number.", "required",
                text("rowText", "Text in the row", true, "For example Priya Naidoo")));
        t.add(checkIn("tables", "table_verify_sort", "Verify Sort Order", "Checks a column is sorted.", "required",
                concat(columnFields(), new Field[]{
                        select("order", "Order", "asc", "", o("asc", "Ascending (A to Z, small to big)"), o("desc", "Descending (Z to A, big to small)")),
                        select("compareAs", "Compare as", "text", "", o("text", "Text"), o("number", "Numbers"), o("date", "Dates"))})));

        // ---- Verify
        t.add(check("is_visible", "Is Visible", "Checks the element is visible.", "required"));
        t.add(check("is_hidden", "Is Hidden", "Checks the element is hidden or not on the page.", "required"));
        t.add(check("is_enabled", "Is Enabled", "Checks the element is enabled.", "required"));
        t.add(check("is_disabled", "Is Disabled", "Checks the element is disabled.", "required"));
        t.add(check("is_checked", "Is Checked", "Checks a checkbox or radio button is ticked.", "required"));
        t.add(check("is_empty", "Is Empty", "Checks a field or element has nothing in it.", "required"));
        t.add(check("text_equals", "Text Equals", "Checks the element's whole text.", "required",
                text("expected", "Expected text", true, ""),
                select("mode", "Compare", "exact", "", o("exact", "Exact"), o("ignore_case", "Ignore case"),
                        o("normalise", "Normalise spaces"), o("regex", "Regex"))));
        t.add(check("text_contains", "Text Contains", "Checks the element's text includes this text.", "required",
                text("expected", "Expected text", true, "")));
        t.add(check("value_equals", "Value Equals", "Checks the value in a field.", "required",
                text("expected", "Expected value", true, "")));
        t.add(check("count_equals", "Count Equals", "Checks how many elements match.", "required",
                number("expected", "Expected count", true, null, "", 0, null)));
        t.add(check("has_attribute", "Has Attribute", "Checks the element has an attribute.", "required",
                text("name", "Attribute name", true, ""),
                text("value", "Value", false, "Optional: leave empty to only check the attribute is there")));
        t.add(check("title_equals", "Title Equals", "Checks the page title.", "none",
                text("expected", "Expected title", true, ""),
                select("mode", "Compare", "text", "", o("text", "Text"), o("regex", "Regex"))));
        t.add(check("url_equals", "URL Equals", "Checks the address of the page.", "none",
                text("expected", "Expected URL", true, ""),
                select("mode", "Compare", "text", "", o("text", "Text"), o("regex", "Regex"))));

        t.add(check("is_editable", "Is Editable", "Checks the element can be typed in or changed.", "required"));
        t.add(check("is_focused", "Is Focused", "Checks the element has the keyboard focus.", "required"));
        t.add(check("is_attached", "Is Attached", "Checks the element is on the page (visible or not).", "required"));
        t.add(check("is_in_viewport", "Is In Viewport", "Checks the element is on screen.", "required",
                text("ratio", "How much of it", false, "Optional: 0 to 1, like 0.5 for half. Empty means any part.")));
        t.add(check("is_unchecked", "Is Unchecked", "Checks a checkbox or radio button is not ticked.", "required"));
        t.add(check("texts_equal", "List of Texts Equals", "Checks the texts of all matching elements, in order.", "required",
                new Field("expected", "Expected texts", "textarea", true, List.of(), null, "One per line, in order", null, null, "")));
        t.add(check("selected_values_equal", "Selected Values Equal", "Checks the values chosen in a dropdown or list.", "required",
                new Field("expected", "Expected values", "textarea", true, List.of(), null, "One per line", null, null, "")));
        t.add(check("has_class", "Has Class", "Checks the element's whole class attribute.", "required", text("expected", "Expected class", true, "For example btn primary")));
        t.add(check("contains_class", "Contains Class", "Checks the element has this class (among others).", "required", text("expected", "Class", true, "For example active")));
        t.add(check("has_css", "Has CSS Property", "Checks a style of the element.", "required",
                text("property", "Property name", true, "For example color"), text("expected", "Expected value", true, "For example rgb(148, 4, 195)")));
        t.add(check("has_id", "Has ID", "Checks the element's id.", "required", text("expected", "Expected id", true, "")));
        t.add(check("has_js_property", "Has JavaScript Property", "Checks a JavaScript property of the element, like checked or value.", "required",
                text("property", "Property name", true, "For example checked"), text("expected", "Expected value", true, "Text, a number, true or false")));
        t.add(check("has_accessible_name", "Has Accessible Name", "Checks the name screen readers read for the element.", "required", text("expected", "Expected name", true, "")));
        t.add(check("has_accessible_description", "Has Accessible Description", "Checks the description screen readers read for the element.", "required",
                text("expected", "Expected description", true, "")));
        t.add(check("has_role", "Has Role", "Checks the element's role, like button or link.", "required",
                select("role", "Expected role", "button", "", ROLES.stream().map(r -> o(r, r)).toArray(Option[]::new))));
        t.add(check("variable_equals", "Variable Equals", "Checks a value, usually a variable, equals the expected text.", "none", value(), text("expected", "Expected", false, "")));
        t.add(check("variable_not_equals", "Variable Not Equals", "Checks a value, usually a variable, is different from this text.", "none", value(), text("expected", "Must not be", false, "")));
        t.add(check("variable_contains", "Variable Contains", "Checks a value, usually a variable, contains this text.", "none", value(), text("expected", "Expected text", true, "")));
        t.add(check("variable_matches", "Variable Matches Regex", "Checks a value, usually a variable, matches a regular expression.", "none", value(), text("expected", "Regex", true, "")));
        t.add(check("variable_is_empty", "Variable Is Empty", "Checks a value, usually a variable, is empty.", "none",
                new Field("value", "Value to check", "text", false, List.of(), null, "Usually a variable, like {{var.error}}", null, null, "")));
        t.add(check("number_greater", "Number Greater Than", "Checks a number is bigger than the expected number.", "none", value(), text("expected", "Greater than", true, "")));
        t.add(check("number_less", "Number Less Than", "Checks a number is smaller than the expected number.", "none", value(), text("expected", "Less than", true, "")));
        t.add(check("number_between", "Number Between", "Checks a number is between two numbers (both included).", "none", value(),
                text("min", "From", true, ""), text("max", "To", true, "")));
        t.add(check("number_equals", "Number Equals", "Checks a number equals the expected number, with an optional tolerance.", "none", value(),
                text("expected", "Expected number", true, ""), text("tolerance", "Tolerance", false, "Optional: how far off it may be, like 0.01")));
        t.add(check("list_contains", "List Contains", "Checks a list (like one from Get All Texts) has this item.", "none", list(), text("expected", "Item", true, "")));
        t.add(check("list_length", "List Length Equals", "Checks how many items a list has.", "none", list(), number("expected", "Expected length", true, null, "", 0, null)));
        t.add(check("list_sorted", "List Is Sorted", "Checks a list is in order.", "none", list(),
                select("order", "Order", "asc", "", o("asc", "Ascending"), o("desc", "Descending")),
                select("compareAs", "Compare as", "text", "", o("text", "Text"), o("number", "Numbers"), o("date", "Dates"))));
        t.add(check("download_name_equals", "Download File Name Equals", "Checks the name of the last downloaded file.", "none", text("expected", "Expected name", true, "")));
        t.add(check("download_name_contains", "Download File Name Contains", "Checks the last downloaded file's name contains this text.", "none", text("expected", "Expected text", true, "")));
        t.add(check("dialog_text_equals", "Dialog Text Equals", "Checks the message of the last dialog.", "none", text("expected", "Expected message", true, "")));
        t.add(check("dialog_text_contains", "Dialog Text Contains", "Checks the last dialog's message contains this text.", "none", text("expected", "Expected text", true, "")));
        t.add(check("request_made", "Request Was Made", "Checks the page sent a request whose address matches (in this step).", "none",
                text("url", "Address contains", true, "Part of the address, or a pattern with *"),
                select("method", "Method", "ANY", "", o("ANY", "Any"), o("GET", "GET"), o("POST", "POST"), o("PUT", "PUT"), o("PATCH", "PATCH"), o("DELETE", "DELETE")),
                number("count", "How many times", false, null, "Optional: exactly this many. Empty means at least once.", 0, null)));
        t.add(check("response_status_equals", "Response Status Equals", "Checks the status of the last answer whose address matches (in this step).", "none",
                text("url", "Address contains", true, "Part of the address, or a pattern with *"), number("expected", "Expected status", true, 200, "", 100, 599)));

        // ---- Waits
        t.add(action("wait_element", "Wait for Element", "waits", "Waits until an element reaches a state.", "required",
                select("state", "State", "visible", "", o("visible", "Visible"), o("hidden", "Hidden"), o("attached", "Attached"), o("detached", "Detached"))));
        t.add(action("wait_url", "Wait for URL", "waits", "Waits until the page's address matches.", "none",
                text("url", "URL or pattern", true, "Use * as a wildcard, for example **/welcome.html")));
        t.add(action("wait_load_state", "Wait for Load State", "waits", "Waits until the page reaches a loading state.", "none",
                select("state", "State", "load", "", o("load", "Page fully loaded"), o("domcontentloaded", "Page content ready"), o("networkidle", "Network quiet"))));
        t.add(action("wait_response", "Wait for Response", "waits",
                "Waits for an answer from the server whose address matches. Answers since the action before count too.", "none",
                text("url", "Address contains", true, "Part of the address, or a pattern with *, like **/api/slow*"),
                number("status", "Status", false, null, "Optional, for example 200", 100, 599)));
        t.add(action("wait_request", "Wait for Request", "waits",
                "Waits for the page to send a request whose address matches. Requests since the action before count too.", "none",
                text("url", "Address contains", true, "Part of the address, or a pattern with *")));
        t.add(action("wait_function", "Wait for Function", "waits", "Waits until a JavaScript condition is true on the page.", "none",
                new Field("script", "JavaScript condition", "textarea", true, List.of(), null,
                        "For example document.querySelector('#status').textContent === 'Done'", null, null, "")));
        t.add(get("wait_until_value", "Wait Until Value", "waits",
                "Runs a Get action of this step again and again until its value matches, for up to 1 minute plus its Extra wait.", "none",
                new Field("getAction", "Get action to repeat", "action", true, List.of(), null, "A Get action in this step", null, null, ""),
                select("condition", "Until the value", "equals", "", o("equals", "Equals"), o("contains", "Contains"), o("matches", "Matches regex"),
                        o("not_empty", "Is not empty"), o("greater", "Is a number greater than"), o("less", "Is a number less than")),
                new Field("expected", "Expected", "text", true, List.of(), null, "", null, null, "condition=equals|contains|matches|greater|less")));
        t.add(action("retry_block", "Retry Block Until Passes", "waits",
                "Repeats the next actions in this step as a block until they all pass, for up to 1 minute plus its Extra wait.", "none",
                number("count", "Actions in the block", true, 2, "How many actions after this one are repeated", 1, 20)));
        t.add(new ActionType("wait_time", "Wait", "waits", "Pauses for exactly the time you enter (Fixed Wait). It doesn't use the 1-minute default.", "none", List.of(), false, false,
                "Fixed waits slow tests down. Prefer Wait for Element."));
        return List.copyOf(t);
    }

    private static ActionType action(String id, String name, String category, String help, String locator, Field... fields) {
        return new ActionType(id, name, category, help, locator, List.of(fields), false, false, null);
    }

    /** A Get action: it also has Save as variable. */
    private static ActionType get(String id, String name, String category, String help, String locator, Field... fields) {
        List<Field> all = new ArrayList<>(Arrays.asList(fields));
        all.add(text("saveAs", "Save as variable", false, "Letters, numbers and underscores"));
        return new ActionType(id, name, category, help, locator, List.copyOf(all), true, false, null);
    }

    /** An assertion: it also has NOT and a custom failure message. */
    private static ActionType check(String id, String name, String help, String locator, Field... fields) {
        return checkIn("verify", id, name, help, locator, fields);
    }

    /** An assertion in any category: NOT, a custom failure message and the soft switch. */
    private static ActionType checkIn(String category, String id, String name, String help, String locator, Field... fields) {
        List<Field> all = new ArrayList<>(Arrays.asList(fields));
        all.add(toggle("not", "NOT", "Pass when this check is false"));
        all.add(text("customMessage", "Custom failure message", false, "Optional"));
        all.add(toggle("soft", "Soft assertion", "If it fails, mark it amber and carry on; the test still ends as Failed"));
        return new ActionType(id, name, category, help, locator, List.copyOf(all), false, true, null);
    }

    private static Field value() {
        return text("value", "Value to check", true, "Usually a variable, like {{var.total}}");
    }

    private static Field list() {
        return new Field("list", "List", "textarea", true, List.of(), null,
                "Usually a list variable, like {{var.names}} from Get All Texts. Or one item per line.", null, null, "");
    }

    private static Field[] rowFields() {
        return new Field[]{
                select("rowBy", "Row", "number", "", o("number", "By number"), o("text", "Row with this text")),
                new Field("row", "Row number", "number", true, List.of(), 1, "1 is the first row under the headers", 1, 10_000, "rowBy=number"),
                new Field("rowText", "Text in the row", "text", true, List.of(), null, "For example Priya Naidoo", null, null, "rowBy=text")};
    }

    private static Field[] columnFields() {
        return new Field[]{
                select("colBy", "Column", "header", "", o("header", "By header name"), o("number", "By number")),
                new Field("header", "Header name", "text", true, List.of(), null, "Sort arrows like ▲ ▼ are ignored", null, null, "colBy=header"),
                new Field("column", "Column number", "number", true, List.of(), 1, "1 is the first column", 1, 500, "colBy=number")};
    }

    private static Field[] concat(Field[] a, Field[] b) {
        Field[] out = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }

    private static Field text(String key, String label, boolean required, String hint) {
        return new Field(key, label, "text", required, List.of(), null, hint, null, null, "");
    }

    private static Field number(String key, String label, boolean required, Integer defaultValue, String hint, Integer min, Integer max) {
        return new Field(key, label, "number", required, List.of(), defaultValue, hint, min, max, "");
    }

    private static Field select(String key, String label, String defaultValue, String hint, Option... options) {
        return new Field(key, label, "select", true, List.of(options), defaultValue, hint, null, null, "");
    }

    private static Field multi(String key, String label, String hint, Option... options) {
        return new Field(key, label, "multi", false, List.of(options), null, hint, null, null, "");
    }

    private static Field toggle(String key, String label, String hint) {
        return new Field(key, label, "switch", false, List.of(), false, hint, null, null, "");
    }

    private static Option o(String value, String label) {
        return new Option(value, label);
    }
}
