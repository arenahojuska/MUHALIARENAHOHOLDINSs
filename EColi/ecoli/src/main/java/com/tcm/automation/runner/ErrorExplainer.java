package com.tcm.automation.runner;

import java.util.Locale;
import java.util.Set;

/** Turns what went wrong into plain English for the "Why it failed" panel. No browser needed, so it's easy to test. */
public final class ErrorExplainer {

    private ErrorExplainer() {}

    public static final String SCROLL_FAILED = "Scroll did not move the page.";
    private static final Set<String> PAGE_LOADS = Set.of("open_url", "go_back", "go_forward", "reload");
    private static final Set<String> STATE_CHECKS = Set.of("is_visible", "is_hidden", "is_enabled", "is_disabled", "is_checked", "is_empty",
            "is_editable", "is_focused", "is_attached", "is_in_viewport", "is_unchecked");

    /**
     * What's known about a failure. Anything not known is null.
     * @param type       the action type id
     * @param locator    the locator in words; null for actions without an element
     * @param matchCount how many elements matched at the moment of failure
     * @param strict     true when the action needs exactly one element (pick "all", not a counting action)
     * @param visible    whether the first match is visible
     * @param enabled    whether the first match is enabled
     * @param kind       what the element is, like "button"
     * @param waitMs     the action's Wait up to
     * @param negated    the NOT switch of an assertion
     * @param expected   an assertion's expected value
     * @param actual     what was found instead
     * @param dialog     the text of a dialog that opened during the action
     * @param message    the error's own message
     */
    public record Facts(String type, String locator, Integer matchCount, boolean strict, Boolean visible, Boolean enabled, String kind,
                        int waitMs, boolean negated, String expected, String actual, String dialog, String message) {}

    public static String reason(Facts f) {
        String msg = f.message() == null ? "" : f.message();
        if (f.dialog() != null) return "A dialog was open: '" + f.dialog() + "'. Add Accept Dialog or Dismiss Dialog.";
        if (msg.startsWith(SCROLL_FAILED)) return SCROLL_FAILED;
        if (f.locator() != null) {
            if (msg.contains("strict mode violation") || (f.strict() && f.matchCount() != null && f.matchCount() > 1)) {
                return "Too many matches: the locator matched " + manyCount(f, msg) + " elements. Use a more specific locator or choose first / last / nth.";
            }
            if (f.matchCount() != null && f.matchCount() == 0 && !(f.type().equals("wait_element") || isCountCheck(f))) {
                return "Element not found: no element matched " + f.locator() + " within " + seconds(f.waitMs()) + ".";
            }
        }
        String check = assertionReason(f);
        if (check != null) return check;
        String kind = f.kind() == null ? "element" : f.kind();
        if (msg.contains("intercepts pointer events")) return "Element is covered: another element is on top of the " + kind + ", so it could not be clicked.";
        if (Boolean.FALSE.equals(f.visible()) && !f.type().equals("wait_element")) return "Element found but not visible: the " + kind + " exists but is hidden.";
        if (Boolean.FALSE.equals(f.enabled())) {
            return "Element is disabled: the " + kind + " could not be " + (f.type().contains("click") ? "clicked" : "used") + " because it is disabled.";
        }
        if (timedOut(msg)) {
            if (PAGE_LOADS.contains(f.type())) return "Timed out: the page did not finish loading within " + seconds(f.waitMs()) + ".";
            if (f.type().equals("wait_url")) return "Timed out: the page's address did not match within " + seconds(f.waitMs()) + ".";
            if (f.type().equals("wait_element")) return "Timed out: the element did not reach that state within " + seconds(f.waitMs()) + ".";
            return "Timed out: the action did not finish within " + seconds(f.waitMs()) + ".";
        }
        return "The action failed: " + firstLine(msg);
    }

    private static boolean isCountCheck(Facts f) {
        return f.type().equals("count_equals") || f.type().equals("is_hidden") || (f.negated() && f.type().startsWith("is_"));
    }

    private static String assertionReason(Facts f) {
        String t = f.type();
        String not = f.negated() ? "not " : "";
        return switch (t) {
            case "text_equals", "text_contains" -> "Text did not match: expected " + not + "'" + f.expected() + "' but found '" + f.actual() + "'.";
            case "value_equals" -> "Value did not match: expected " + not + "'" + f.expected() + "' but found '" + f.actual() + "'.";
            case "count_equals" -> "Count did not match: expected " + not + f.expected() + " but found " + f.actual() + ".";
            case "title_equals" -> "Title did not match: expected " + not + "'" + f.expected() + "' but found '" + f.actual() + "'.";
            case "url_equals" -> "URL did not match: expected " + not + "'" + f.expected() + "' but found '" + f.actual() + "'.";
            case "has_attribute" -> "Attribute did not match: expected " + not + f.expected() + " but found " + f.actual() + ".";
            default -> {
                if (STATE_CHECKS.contains(t)) yield "Check failed: expected the element to be " + f.expected() + " but it is " + f.actual() + ".";
                com.tcm.automation.model.ActionCatalog.ActionType type = com.tcm.automation.model.ActionCatalog.type(t);
                yield type != null && type.assertion() && f.expected() != null
                        ? "Check failed (" + type.name() + "): expected " + not + "'" + f.expected() + "' but found '" + f.actual() + "'." : null;
            }
        };
    }

    /** The suggestion for the panel, or null. similar describes a near match on the page, like: a button called 'Save request'. */
    public static String suggestion(Facts f, String similar) {
        String msg = f.message() == null ? "" : f.message();
        if (f.dialog() != null) return "Put Accept Dialog or Dismiss Dialog right after the action that opens the dialog, or use Auto-handle Dialogs earlier in this step.";
        if (msg.startsWith(SCROLL_FAILED)) return "The page may already be at its end. Check the direction, or remove this action.";
        if (f.locator() != null) {
            if (msg.contains("strict mode violation") || (f.strict() && f.matchCount() != null && f.matchCount() > 1)) {
                return "The locator matched several elements – choose first, last or nth.";
            }
            if (f.matchCount() != null && f.matchCount() == 0) {
                if (similar != null) return "A similar element was found: " + similar + ". Turn off Exact match or change the name.";
                return "The element appears after loading – add 'Wait for Element' before this action, or raise its Extra wait.";
            }
        }
        if (Boolean.FALSE.equals(f.visible())) return "The element appears after loading – add 'Wait for Element' before this action, or raise its Extra wait.";
        if (Boolean.FALSE.equals(f.enabled())) return "Something has to happen first to enable it. Add that action before this one, or raise its Extra wait.";
        if (timedOut(msg) && PAGE_LOADS.contains(f.type())) return "Check the address opens in a browser, or raise the action's Extra wait.";
        return null;
    }

    private static int manyCount(Facts f, String msg) {
        if (f.matchCount() != null && f.matchCount() > 1) return f.matchCount();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("resolved to (\\d+) elements").matcher(msg);
        return m.find() ? Integer.parseInt(m.group(1)) : 2;
    }

    private static boolean timedOut(String msg) {
        return msg.toLowerCase(Locale.ROOT).contains("timeout");
    }

    /**
     * How long an action waited before failing, like: Waited 1 min 20 s (1 min default + 20 s extra) for
     * //button[.='Save'] to be visible. Null
     * when it didn't use up its Wait up to (it failed for another reason, quickly) or Fixed Wait.
     */
    public static String waited(com.tcm.automation.model.AutomationScript.Action a, Long durationMs, String message) {
        if (a == null || "wait_time".equals(a.type)) return null;
        boolean full = durationMs != null && durationMs >= a.waitMs - 250;
        if (!full && !timedOut(message == null ? "" : message)) return null;
        String time = "Waited " + com.tcm.automation.WaitPolicy.describe(a.waitMs, a.extraWaitMs) + " for ";
        boolean not = a.fields != null && Boolean.TRUE.equals(a.fields.get("not"));
        String expected = a.fields == null || a.fields.get("expected") == null ? "" : a.fields.get("expected").toString();
        if (a.locator == null) {
            return time + switch (a.type) {
                case "open_url", "go_back", "go_forward", "reload", "wait_load_state" -> "the page to load";
                case "wait_url" -> "the address to match " + com.tcm.automation.runner.ActionPerformer.text(a, "url");
                case "title_equals" -> "the title " + (not ? "not " : "") + "to be '" + expected + "'";
                case "url_equals" -> "the address " + (not ? "not " : "") + "to be '" + expected + "'";
                default -> "the action to finish";
            };
        }
        // XPath and CSS read best as typed: Waited 60 s for //button[.='Save'] to be visible
        String where = ("xpath".equals(a.locator.type) || "css".equals(a.locator.type)) && a.locator.value != null
                ? a.locator.value : LocatorBuilder.describe(a.locator);
        String state = switch (a.type) {
            case "is_visible" -> not ? "hidden" : "visible";
            case "is_hidden" -> not ? "visible" : "hidden";
            case "is_enabled", "is_disabled", "is_checked", "is_unchecked", "is_editable", "is_focused", "is_empty", "is_attached", "is_in_viewport" ->
                    (not ? "not " : "") + a.type.substring(3).replace("_", " ");
            case "wait_element" -> com.tcm.automation.runner.ActionPerformer.text(a, "state");
            case "text_equals" -> (not ? "not " : "") + "to have the text '" + expected + "'";
            case "text_contains" -> (not ? "not " : "") + "to contain '" + expected + "'";
            case "value_equals" -> (not ? "not " : "") + "to have the value '" + expected + "'";
            case "count_equals" -> (not ? "not " : "") + "to match " + expected + " element(s)";
            case "click", "double_click", "right_click", "tap", "check", "uncheck", "set_checked", "hover", "select_option", "drag_drop", "focus" -> "visible and enabled";
            case "fill", "type_slowly", "clear", "press_key", "insert_text" -> "visible and editable";
            default -> {
                com.tcm.automation.model.ActionCatalog.ActionType t = com.tcm.automation.model.ActionCatalog.type(a.type);
                yield t != null && t.assertion() ? (not ? "not " : "") + "to pass the check" : t != null && t.get() ? "there" : "ready";
            }
        };
        return time + where + (state.startsWith("to ") || state.startsWith("not to ") ? " " : " to be ") + state;
    }

    /** "60 s", "1.5 s". */
    public static String shortSeconds(int ms) {
        return ms % 1000 == 0 ? ms / 1000 + " s" : String.format(Locale.ROOT, "%.1f s", ms / 1000.0);
    }

    /** "30 seconds", "1 second", "1.5 seconds". */
    public static String seconds(int ms) {
        if (ms == 1000) return "1 second";
        if (ms % 1000 == 0) return ms / 1000 + " seconds";
        return String.format(Locale.ROOT, "%.1f seconds", ms / 1000.0);
    }

    public static String firstLine(String s) {
        if (s == null || s.isBlank()) return "no details were given";
        String t = s.trim();
        int n = t.indexOf('\n');
        return (n < 0 ? t : t.substring(0, n)).trim();
    }
}
