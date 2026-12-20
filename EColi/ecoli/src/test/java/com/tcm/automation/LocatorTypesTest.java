package com.tcm.automation;

import com.tcm.automation.model.ActionCatalog;
import com.tcm.automation.model.ActionCatalog.ActionType;
import com.tcm.automation.model.ActionCatalog.Option;
import com.tcm.automation.model.AutomationScript;
import com.tcm.automation.model.AutomationScript.Action;
import com.tcm.automation.model.AutomationScript.Locator;
import com.tcm.automation.model.AutomationScript.Step;
import com.tcm.automation.runner.LocatorBuilder;
import com.tcm.automation.service.PracticeFiles;
import com.tcm.automation.service.ScriptValidator;
import com.tcm.automation.service.ValidationException.Problem;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** The locator types: the order, the Name type, and the ID and Name value rules. No browser needed. */
class LocatorTypesTest {

    private static final List<String> ORDER = List.of("Role", "Label", "Placeholder", "Text", "Alt text", "Title", "Test ID",
            "ID", "Name", "CSS", "XPath", "From Object Bank");

    /** A value that's valid for each type. */
    private static final Map<String, String> VALID = Map.ofEntries(Map.entry("role", "Save"), Map.entry("label", "Full name"),
            Map.entry("placeholder", "Type a code"), Map.entry("text", "Hello"), Map.entry("alt", "Logo"), Map.entry("title", "Practice logo"),
            Map.entry("testid", "username"), Map.entry("id", "username"), Map.entry("name", "username"), Map.entry("css", "#username"),
            Map.entry("xpath", "//input[@name='username']"), Map.entry("object_bank", "ob123"));

    private final ScriptValidator validator = new ScriptValidator(new PracticeFiles());

    private static Locator loc(String type, String value) {
        Locator l = new Locator();
        l.type = type;
        l.value = value;
        if ("role".equals(type)) l.role = "button";
        if ("object_bank".equals(type)) { l.bankId = value; l.value = null; } // the item has the locator
        return l;
    }

    private static Step stepWith(String actionType, Locator l) {
        Action a = new Action();
        a.type = actionType;
        a.locator = l;
        Step s = new Step();
        s.name = "Step";
        s.actions.add(a);
        return s;
    }

    /** Only the locator problems: the action's other fields are left empty on purpose. */
    private List<String> locatorProblems(List<Problem> problems) {
        return problems.stream().filter(p -> p.field() != null && p.field().startsWith("locator")).map(Problem::message).toList();
    }

    private List<String> onSave(String actionType, Locator l) {
        return locatorProblems(validator.step(stepWith(actionType, l), 1, List.of()));
    }

    private List<String> onRun(String actionType, Locator l) {
        AutomationScript s = new AutomationScript();
        s.name = "Script";
        s.steps.add(stepWith(actionType, l));
        return locatorProblems(validator.whole(s));
    }

    @Test
    void theDropdownOrderIsRecommendedFirstThenIdNameCssXpath() {
        assertEquals(ORDER, ActionCatalog.LOCATOR_TYPES.stream().map(Option::label).toList());
        assertEquals(VALID.keySet(), ActionCatalog.LOCATOR_TYPES.stream().map(Option::value).collect(java.util.stream.Collectors.toSet()));
    }

    @Test
    void everyElementActionAcceptsEveryLocatorType() {
        List<ActionType> elementActions = ActionCatalog.TYPES.stream().filter(t -> !"none".equals(t.locator())).toList();
        assertEquals(67, elementActions.size(), "clicks, mouse, keyboard, forms, Switch to iFrame, read, tables, waits and every element assertion");
        for (ActionType t : elementActions) {
            for (Option o : ActionCatalog.LOCATOR_TYPES) {
                Locator l = loc(o.value(), VALID.get(o.value()));
                assertEquals(List.of(), onSave(t.id(), l), t.id() + " by " + o.label());
                assertEquals(List.of(), onRun(t.id(), l), t.id() + " by " + o.label() + " (Run and Dry run)");
            }
        }
    }

    @Test
    void theActionsWithoutAnElementAreOnlyPageLevelOnes() {
        assertEquals(List.of("open_url", "go_back", "go_forward", "reload", "get_title", "get_url",
                "mouse_move", "mouse_down", "mouse_up", "mouse_wheel", "scroll_page", "key_down", "key_up",
                "accept_dialog", "dismiss_dialog", "get_dialog_text", "auto_dialogs", "switch_parent_frame", "switch_main_frame", "wait_new_tab",
                "switch_tab", "close_tab", "open_new_tab", "wait_download", "save_download", "verify_download", "get_page_html",
                "title_equals", "url_equals", "variable_equals", "variable_not_equals", "variable_contains", "variable_matches", "variable_is_empty",
                "number_greater", "number_less", "number_between", "number_equals", "list_contains", "list_length", "list_sorted",
                "download_name_equals", "download_name_contains", "dialog_text_equals", "dialog_text_contains", "request_made", "response_status_equals",
                "wait_url", "wait_load_state", "wait_response", "wait_request", "wait_function", "wait_until_value", "retry_block", "wait_time"), ActionCatalog.TYPES.stream().filter(t -> "none".equals(t.locator())).map(ActionType::id).toList());
    }

    @Test
    void nameBuildsAnEscapedAttributeSelector_andReadsWellInResults() {
        assertEquals("Name \"username\"", LocatorBuilder.describe(loc("name", "username")));
        assertEquals("Name \"say \\\"hi\\\"\"", LocatorBuilder.describe(loc("name", "say \"hi\"")));
        Locator refined = loc("name", "news");
        refined.pick = "nth";
        refined.nth = 1;
        refined.hasText = "Offers";
        assertEquals("Name \"news\".filter({ hasText: 'Offers' }).nth(1)", LocatorBuilder.describe(refined));
        assertEquals("locator('#username')", LocatorBuilder.describe(loc("id", "username")), "ID is unchanged");
    }

    @Test
    void anEmptyNameIsRejected_everywhere() {
        for (String empty : new String[]{null, "", "   "}) {
            assertEquals(List.of("Enter the locator value."), onSave("fill", loc("name", empty)));
            assertEquals(List.of("Enter the locator value."), onRun("fill", loc("name", empty)));
        }
    }

    @Test
    void idAndNameTakeOnlyTheBareValue() {
        assertEquals(List.of("For ID, type only the id, without #."), onSave("click", loc("id", "#username")));
        assertEquals(List.of("For ID, type only the id, without spaces."), onSave("click", loc("id", "user name")));
        assertEquals(List.of("For Name, type only the name, without #."), onSave("click", loc("name", "#username")));
        assertEquals(List.of("For Name, type only the name, without spaces."), onSave("click", loc("name", "user\tname")));
        assertEquals(List.of("For Name, type only the name, without spaces."), onRun("click", loc("name", "user name")), "Dry run knows Name");
        for (String odd : new String[]{"o'brien", "say\"hi\"", "user[first.name]", "back\\slash", "a>>b", "ünïcode", "a#b"}) {
            assertEquals(List.of(), onSave("fill", loc("name", odd)), odd);
        }
    }

    @Test
    void anOlderSavedIdStillRuns() {
        // "#main button" has always run (an id, then a button inside it). Run and Dry run must still accept it.
        assertEquals(List.of(), onRun("click", loc("id", "main button")));
        assertEquals("locator('#main button')", LocatorBuilder.describe(loc("id", "main button")));
    }
}
