package com.tcm.automation.runner;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.tcm.automation.model.ActionCatalog;
import com.tcm.automation.model.ActionCatalog.ActionType;
import com.tcm.automation.model.AutomationRun.Failure;
import com.tcm.automation.model.AutomationScript.Action;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.List;
import java.util.Set;

/** Looks at the page after a failure and fills in the "Why it failed" details. */
final class FailureReader {

    private FailureReader() {}

    private static final String KIND = """
            e => e.getAttribute('role') || ({ A: 'link', BUTTON: 'button', INPUT: 'field', TEXTAREA: 'field', SELECT: 'dropdown', IMG: 'image' })[e.tagName] || 'element'""";
    private static final String SIMILAR = """
            want => {
              const w = want.toLowerCase();
              for (const e of document.querySelectorAll('button, a, [role=button], [role=link], input[type=submit], input[type=button], label, h1, h2, h3')) {
                const t = (e.innerText || e.value || '').trim();
                if (!t || t.length > 80 || !e.getClientRects().length) continue;
                const l = t.toLowerCase();
                if (l.includes(w) || w.includes(l)) {
                  const kind = e.getAttribute('role') || ({ A: 'link', BUTTON: 'button', INPUT: 'button', LABEL: 'label' })[e.tagName] || 'heading';
                  return 'a ' + kind + " called '" + t + "'";
                }
              }
              return null;
            }""";
    private static final Set<String> COUNTING = Set.of("get_count", "count_equals");

    public static Failure explain(Action a, Throwable error, Page page, String openDialog) {
        return explain(a, error, page, page.mainFrame(), openDialog);
    }

    /** frame is where the test was looking: the page's main frame, or the iFrame it switched to. */
    public static Failure explain(Action a, Throwable error, Page page, com.microsoft.playwright.Frame frame, String openDialog) {
        if (error instanceof CheckFailed cf && openDialog == null) return checkFailed(a, cf, page);
        Failure f = new Failure();
        ActionType t = ActionCatalog.type(a.type);
        Integer count = null;
        Boolean visible = null, enabled = null;
        String kind = null, similar = null;
        if (a.locator != null) {
            f.locator = LocatorBuilder.describe(a.locator);
            Locator base = LocatorBuilder.base(frame, a.locator);
            count = quietly(base::count);
            f.matchCount = count;
            if (count != null && count > 0 && !t.assertion()) {
                Locator first = base.first();
                visible = quietly(first::isVisible);
                enabled = quietly(() -> first.isEnabled(new Locator.IsEnabledOptions().setTimeout(2000)));
                Object k = quietly(() -> first.evaluate(KIND, null, new Locator.EvaluateOptions().setTimeout(2000)));
                kind = k == null ? null : k.toString();
            }
            if (count != null && count == 0 && Set.of("role", "text", "label", "title", "placeholder").contains(a.locator.type)) {
                Object s = quietly(() -> frame.evaluate(SIMILAR, a.locator.value));
                similar = s == null ? null : s.toString();
            }
        }
        boolean not = Boolean.TRUE.equals(a.fields.get("not"));
        if (t.assertion()) {
            f.expected = expected(a, not);
            f.actual = actual(a, page, frame, count, not);
        }
        f.url = quietly(page::url);
        f.title = quietly(page::title);
        boolean strict = a.locator != null && !COUNTING.contains(a.type) && (a.locator.pick == null || "all".equals(a.locator.pick));
        ErrorExplainer.Facts facts = new ErrorExplainer.Facts(a.type, f.locator, count, strict, visible, enabled, kind, a.waitMs, not,
                f.expected, f.actual, openDialog, error.getMessage());
        f.reason = ErrorExplainer.reason(facts);
        f.suggestion = ErrorExplainer.suggestion(facts, similar);
        if (count != null && count == 0 && a.locator != null && insideAnotherFrame(a, page, frame)) {
            f.suggestion = "The element is inside an iFrame – add 'Switch to iFrame' first.";
        }
        Object custom = a.fields.get("customMessage");
        f.customMessage = custom == null || custom.toString().isBlank() ? null : custom.toString();
        StringWriter stack = new StringWriter();
        error.printStackTrace(new PrintWriter(stack));
        f.technical = stack.toString().length() > 6000 ? stack.toString().substring(0, 6000) + "…" : stack.toString();
        return f;
    }

    private static String expected(Action a, boolean not) {
        String[] words = states(a.type);
        if (words != null) return not ? words[1] : words[0];
        return switch (a.type) {
            case "count_equals" -> ActionPerformer.text(a, "expected");
            case "has_attribute" -> {
                String name = ActionPerformer.text(a, "name"), v = ActionPerformer.text(a, "value");
                yield v.isEmpty() ? "attribute " + name : name + "=\"" + v + "\"";
            }
            case "has_role" -> ActionPerformer.text(a, "role");
            case "has_css" -> ActionPerformer.text(a, "property") + ": " + ActionPerformer.text(a, "expected");
            default -> ActionPerformer.text(a, "expected");
        };
    }

    /** A failure StepCraft found itself: its own words, expected and actual. */
    private static Failure checkFailed(Action a, CheckFailed cf, Page page) {
        Failure f = new Failure();
        f.reason = cf.getMessage();
        f.expected = cf.expected();
        f.actual = cf.actual();
        f.suggestion = cf.suggestion();
        if (a.locator != null) f.locator = LocatorBuilder.describe(a.locator);
        f.url = quietly(page::url);
        f.title = quietly(page::title);
        Object custom = a.fields == null ? null : a.fields.get("customMessage");
        f.customMessage = custom == null || custom.toString().isBlank() ? null : custom.toString();
        StringWriter stack = new StringWriter();
        cf.printStackTrace(new PrintWriter(stack));
        f.technical = stack.toString().length() > 6000 ? stack.toString().substring(0, 6000) + "…" : stack.toString();
        return f;
    }

    /** Nothing matched where the test looked: does it match inside one of the page's iFrames? */
    private static boolean insideAnotherFrame(Action a, Page page, com.microsoft.playwright.Frame frame) {
        if (a.locator.inFrame != null && !a.locator.inFrame.isBlank()) return false;
        Boolean hit = quietly(() -> {
            for (com.microsoft.playwright.Frame other : page.frames()) {
                if (other != frame && LocatorBuilder.base(other, a.locator).count() > 0) return true;
            }
            return false;
        });
        return Boolean.TRUE.equals(hit);
    }

    private static String actual(Action a, Page page, com.microsoft.playwright.Frame frame, Integer count, boolean not) {
        String[] words = states(a.type);
        if (words != null) return count != null && count == 0 ? "not on the page" : not ? words[0] : words[1];
        Locator first = a.locator == null ? null : LocatorBuilder.build(frame, a.locator).first();
        String value = switch (a.type) {
            case "text_equals", "text_contains" -> quietly(() -> first.innerText(new Locator.InnerTextOptions().setTimeout(2000)));
            case "value_equals" -> quietly(() -> first.inputValue(new Locator.InputValueOptions().setTimeout(2000)));
            case "count_equals" -> count == null ? null : count.toString();
            case "title_equals" -> quietly(page::title);
            case "url_equals" -> quietly(page::url);
            case "has_attribute" -> {
                String name = ActionPerformer.text(a, "name");
                String v = quietly(() -> first.getAttribute(name, new Locator.GetAttributeOptions().setTimeout(2000)));
                yield v == null ? "no such attribute" : name + "=\"" + v + "\"";
            }
            case "has_class", "contains_class" -> quietly(() -> first.getAttribute("class", new Locator.GetAttributeOptions().setTimeout(2000)));
            case "has_id" -> quietly(() -> first.getAttribute("id", new Locator.GetAttributeOptions().setTimeout(2000)));
            case "has_css" -> {
                Object v = quietly(() -> first.evaluate("(e, p) => getComputedStyle(e).getPropertyValue(p)", ActionPerformer.text(a, "property"), new Locator.EvaluateOptions().setTimeout(2000)));
                yield v == null ? null : v.toString();
            }
            case "has_js_property" -> {
                Object v = quietly(() -> first.evaluate("(e, p) => String(e[p])", ActionPerformer.text(a, "property"), new Locator.EvaluateOptions().setTimeout(2000)));
                yield v == null ? null : v.toString();
            }
            case "texts_equal" -> {
                List<String> v = quietly(() -> LocatorBuilder.base(frame, a.locator).allInnerTexts());
                yield v == null ? null : String.join("\n", v);
            }
            case "selected_values_equal" -> {
                Object v = quietly(() -> first.evaluate("e => [...(e.selectedOptions || [])].map(o => o.value).join('\\n')", null, new Locator.EvaluateOptions().setTimeout(2000)));
                yield v == null ? null : v.toString();
            }
            case "has_role" -> quietly(() -> first.getAttribute("role", new Locator.GetAttributeOptions().setTimeout(2000)));
            default -> null;
        };
        return value == null ? "nothing" : value;
    }

    private static String[] states(String type) {
        return switch (type) {
            case "is_visible" -> new String[]{"visible", "hidden"};
            case "is_hidden" -> new String[]{"hidden", "visible"};
            case "is_enabled" -> new String[]{"enabled", "disabled"};
            case "is_disabled" -> new String[]{"disabled", "enabled"};
            case "is_checked" -> new String[]{"checked", "unchecked"};
            case "is_empty" -> new String[]{"empty", "not empty"};
            case "is_editable" -> new String[]{"editable", "not editable"};
            case "is_focused" -> new String[]{"focused", "not focused"};
            case "is_attached" -> new String[]{"on the page", "not on the page"};
            case "is_in_viewport" -> new String[]{"on screen", "not on screen"};
            case "is_unchecked" -> new String[]{"unchecked", "checked"};
            default -> null;
        };
    }

    private interface Query<T> { T get(); }

    /** Asks the page something for the failure panel; a page that can't answer is no reason to fail twice. */
    private static <T> T quietly(Query<T> q) {
        try {
            return q.get();
        } catch (RuntimeException e) {
            return null;
        }
    }
}
