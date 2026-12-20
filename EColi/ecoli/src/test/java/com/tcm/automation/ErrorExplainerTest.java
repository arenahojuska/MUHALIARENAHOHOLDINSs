package com.tcm.automation;

import com.tcm.automation.model.AutomationRun;
import com.tcm.automation.model.AutomationRun.ActionResult;
import com.tcm.automation.model.AutomationRun.ActionStatus;
import com.tcm.automation.model.AutomationScript;
import com.tcm.automation.runner.ErrorExplainer;
import com.tcm.automation.runner.ErrorExplainer.Facts;
import com.tcm.automation.runner.LocatorBuilder;
import com.tcm.automation.runner.RunEngine;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** The plain-English messages, the locator wording, and the run rules that need no browser. */
class ErrorExplainerTest {

    private static final String SAVE = "getByRole('button', { name: 'Save' })";

    private static Facts click(Integer count, Boolean visible, Boolean enabled, String message) {
        return new Facts("click", SAVE, count, true, visible, enabled, "button", 30000, false, null, null, null, message);
    }

    private static Facts check(String type, String expected, String actual) {
        return new Facts(type, type.startsWith("title") || type.startsWith("url") ? null : "locator('#m')", 1, true, null, null, null, 5000, false, expected, actual, null, "Assertion failed");
    }

    @Test
    void mapsCommonErrorsToTheWordsInTheSpec() {
        assertEquals("Element not found: no element matched " + SAVE + " within 30 seconds.",
                ErrorExplainer.reason(click(0, null, null, "Timeout 30000ms exceeded.")));
        assertEquals("Element found but not visible: the button exists but is hidden.",
                ErrorExplainer.reason(click(1, false, true, "Timeout 30000ms exceeded.")));
        assertEquals("Too many matches: the locator matched 3 elements. Use a more specific locator or choose first / last / nth.",
                ErrorExplainer.reason(click(3, true, true, "strict mode violation: resolved to 3 elements")));
        assertEquals("Element is disabled: the button could not be clicked because it is disabled.",
                ErrorExplainer.reason(click(1, true, false, "Timeout 30000ms exceeded.")));
        assertEquals("Text did not match: expected 'Order placed' but found 'Payment declined'.",
                ErrorExplainer.reason(check("text_equals", "Order placed", "Payment declined")));
        assertEquals("Timed out: the page did not finish loading within 30 seconds.", ErrorExplainer.reason(
                new Facts("open_url", null, null, false, null, null, null, 30000, false, null, null, null, "Timeout 30000ms exceeded.")));
        assertEquals("A dialog was open: 'Are you sure?'. Add Accept Dialog or Dismiss Dialog.", ErrorExplainer.reason(
                new Facts("click", SAVE, 1, true, true, true, "button", 30000, false, null, null, "Are you sure?", "A dialog opened")));
        assertEquals("Scroll did not move the page.", ErrorExplainer.reason(
                new Facts("scroll_page", null, null, false, null, null, null, 30000, false, null, null, null, "Scroll did not move the page.")));
        assertEquals("The action failed: net::ERR_CONNECTION_REFUSED at http://x", ErrorExplainer.reason(
                new Facts("open_url", null, null, false, null, null, null, 30000, false, null, null, null, "net::ERR_CONNECTION_REFUSED at http://x\nCall log:\n - navigating")));
    }

    @Test
    void assertionsSayWhatWasExpected() {
        assertEquals("Count did not match: expected 2 but found 3.", ErrorExplainer.reason(check("count_equals", "2", "3")));
        assertEquals("Title did not match: expected 'A' but found 'B'.", ErrorExplainer.reason(check("title_equals", "A", "B")));
        assertEquals("Check failed: expected the element to be visible but it is hidden.", ErrorExplainer.reason(check("is_visible", "visible", "hidden")));
        Facts not = new Facts("text_equals", "x", 1, true, null, null, null, 5000, true, "Hi", "Hi", null, "failed");
        assertEquals("Text did not match: expected not 'Hi' but found 'Hi'.", ErrorExplainer.reason(not));
    }

    @Test
    void anElementThatsGoneIsFineForAHiddenCheckButNotForAClick() {
        Facts hiddenCheck = new Facts("is_hidden", "x", 0, true, null, null, null, 5000, false, "hidden", "visible", null, "failed");
        assertTrue(ErrorExplainer.reason(hiddenCheck).startsWith("Check failed"));
        assertTrue(ErrorExplainer.reason(click(0, null, null, "x")).startsWith("Element not found"));
    }

    @Test
    void suggestsWhatToDo() {
        assertEquals("The locator matched several elements – choose first, last or nth.", ErrorExplainer.suggestion(click(3, true, true, "strict mode violation"), null));
        assertEquals("The element appears after loading – add 'Wait for Element' before this action, or raise its Extra wait.", ErrorExplainer.suggestion(click(0, null, null, "x"), null));
        assertEquals("A similar element was found: a button called 'Save request'. Turn off Exact match or change the name.",
                ErrorExplainer.suggestion(click(0, null, null, "x"), "a button called 'Save request'"));
        assertTrue(ErrorExplainer.suggestion(new Facts("click", SAVE, 1, true, true, true, "button", 30000, false, null, null, "Sure?", "x"), null).contains("Accept Dialog or Dismiss Dialog"));
    }

    @Test
    void secondsReadNaturally() {
        assertEquals("30 seconds", ErrorExplainer.seconds(30000));
        assertEquals("1 second", ErrorExplainer.seconds(1000));
        assertEquals("1.5 seconds", ErrorExplainer.seconds(1500));
        assertEquals("0.1 seconds", ErrorExplainer.seconds(100));
    }

    private static AutomationScript.Locator loc(String type, String value) {
        AutomationScript.Locator l = new AutomationScript.Locator();
        l.type = type;
        l.value = value;
        return l;
    }

    @Test
    void locatorsAreDescribedInPlaywrightsWords() {
        AutomationScript.Locator r = loc("role", "Save");
        r.role = "button";
        assertEquals(SAVE, LocatorBuilder.describe(r));
        r.exact = true;
        assertEquals("getByRole('button', { name: 'Save', exact: true })", LocatorBuilder.describe(r));
        assertEquals("getByLabel('Days')", LocatorBuilder.describe(loc("label", "Days")));
        assertEquals("locator('xpath=//a')", LocatorBuilder.describe(loc("xpath", "//a")));
        assertEquals("locator('#save')", LocatorBuilder.describe(loc("id", "save")));
        assertEquals("getByText('it\\'s')", LocatorBuilder.describe(loc("text", "it's")));
        AutomationScript.Locator n = loc("css", "li");
        n.pick = "nth";
        n.nth = 2;
        n.hasText = "Row";
        assertEquals("locator('li').filter({ hasText: 'Row' }).nth(2)", LocatorBuilder.describe(n));
    }

    private static AutomationScript.Step step(String name, boolean setup, boolean enabled, String... types) {
        AutomationScript.Step st = new AutomationScript.Step();
        st.id = name;
        st.name = name;
        st.setup = setup;
        st.enabled = enabled;
        for (String t : types) {
            AutomationScript.Action a = new AutomationScript.Action();
            a.id = name + st.actions.size();
            a.type = t;
            st.actions.add(a);
        }
        return st;
    }

    @Test
    void setupStepsComeFirst_andDisabledThingsArePlannedAsDisabled() {
        AutomationScript s = new AutomationScript();
        s.steps = List.of(step("main", false, true, "reload", "go_back"), step("login", true, true, "reload"), step("off", false, false, "reload"));
        s.steps.get(0).actions.get(1).enabled = false;
        List<ActionResult> plan = RunEngine.plan(s);
        assertEquals(List.of("login", "main", "main", "off"), plan.stream().map(r -> r.stepName).toList());
        assertEquals(2, plan.get(0).stepNumber, "numbers stay as on the script page");
        assertEquals(ActionStatus.WAITING, plan.get(1).status);
        assertEquals(ActionStatus.SKIPPED, plan.get(2).status);
        assertEquals("Disabled", plan.get(2).detail);
        assertEquals("Disabled", plan.get(3).detail);
    }

    @Test
    void passRateCountsOnlyPassedAndFailed() {
        AutomationRun r = new AutomationRun();
        assertNull(r.totals().passRate());
        for (ActionStatus s : List.of(ActionStatus.PASSED, ActionStatus.PASSED, ActionStatus.FAILED, ActionStatus.SKIPPED, ActionStatus.CANCELLED)) {
            ActionResult a = new ActionResult();
            a.status = s;
            r.results.add(a);
        }
        AutomationRun.Totals t = r.totals();
        assertEquals(67, t.passRate());
        assertEquals(5, t.total());
        assertEquals(1, t.skipped());
        assertEquals(1, t.cancelled());
    }
}
