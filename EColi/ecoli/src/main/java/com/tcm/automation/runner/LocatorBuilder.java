package com.tcm.automation.runner;

import com.microsoft.playwright.Frame;
import com.microsoft.playwright.FrameLocator;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.AriaRole;
import com.tcm.automation.model.AutomationScript;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Turns a "How & where to find" form into a Playwright locator, and into words for the results. */
public final class LocatorBuilder {

    private LocatorBuilder() {}

    /** Where elements are looked for: a frame (the page itself is its main frame) or an iFrame inside it. */
    private interface Scope {
        Locator role(AriaRole role, String name, boolean exact);
        Locator text(String text, boolean exact);
        Locator label(String text);
        Locator placeholder(String text);
        Locator alt(String text);
        Locator title(String text);
        Locator testId(String id);
        Locator css(String selector);
        Scope frame(String selector);
    }

    private static Scope of(Frame f) {
        return new Scope() {
            public Locator role(AriaRole r, String n, boolean e) { return f.getByRole(r, new Frame.GetByRoleOptions().setName(n).setExact(e)); }
            public Locator text(String t, boolean e) { return f.getByText(t, new Frame.GetByTextOptions().setExact(e)); }
            public Locator label(String t) { return f.getByLabel(t); }
            public Locator placeholder(String t) { return f.getByPlaceholder(t); }
            public Locator alt(String t) { return f.getByAltText(t); }
            public Locator title(String t) { return f.getByTitle(t); }
            public Locator testId(String t) { return f.getByTestId(t); }
            public Locator css(String sel) { return f.locator(sel); }
            public Scope frame(String sel) { return of(f.frameLocator(sel)); }
        };
    }

    private static Scope of(FrameLocator f) {
        return new Scope() {
            public Locator role(AriaRole r, String n, boolean e) { return f.getByRole(r, new FrameLocator.GetByRoleOptions().setName(n).setExact(e)); }
            public Locator text(String t, boolean e) { return f.getByText(t, new FrameLocator.GetByTextOptions().setExact(e)); }
            public Locator label(String t) { return f.getByLabel(t); }
            public Locator placeholder(String t) { return f.getByPlaceholder(t); }
            public Locator alt(String t) { return f.getByAltText(t); }
            public Locator title(String t) { return f.getByTitle(t); }
            public Locator testId(String t) { return f.getByTestId(t); }
            public Locator css(String sel) { return f.locator(sel); }
            public Scope frame(String sel) { return of(f.frameLocator(sel)); }
        };
    }

    private static Scope of(Locator f) {
        return new Scope() {
            public Locator role(AriaRole r, String n, boolean e) { return f.getByRole(r, new Locator.GetByRoleOptions().setName(n).setExact(e)); }
            public Locator text(String t, boolean e) { return f.getByText(t, new Locator.GetByTextOptions().setExact(e)); }
            public Locator label(String t) { return f.getByLabel(t); }
            public Locator placeholder(String t) { return f.getByPlaceholder(t); }
            public Locator alt(String t) { return f.getByAltText(t); }
            public Locator title(String t) { return f.getByTitle(t); }
            public Locator testId(String t) { return f.getByTestId(t); }
            public Locator css(String sel) { return f.locator(sel); }
            public Scope frame(String sel) { return of(f.frameLocator(sel)); }
        };
    }

    /** An element inside another one (like a button inside a table cell), with first / last / nth applied. */
    public static Locator within(Locator parent, AutomationScript.Locator l) {
        Locator loc = filtered(of(parent), l);
        return switch (l.pick == null ? "all" : l.pick) {
            case "first" -> loc.first();
            case "last" -> loc.last();
            case "nth" -> loc.nth(l.nth == null ? 0 : l.nth);
            default -> loc;
        };
    }

    /** "Inside iFrame" in Refine: the iFrame's CSS selector; a frame inside a frame is written #outer >> #inner. */
    public static List<String> framePath(String inFrame) {
        List<String> out = new ArrayList<>();
        if (inFrame == null) return out;
        for (String part : inFrame.split(">>")) if (!part.isBlank()) out.add(part.trim());
        return out;
    }

    /** The locator with its filters, before first / last / nth: what "how many match?" counts. */
    public static Locator base(Page page, AutomationScript.Locator l) {
        return base(page.mainFrame(), l);
    }

    /** The same, looking inside the given frame (the one the test has switched to). */
    public static Locator base(Frame frame, AutomationScript.Locator l) {
        return filtered(of(frame), l);
    }

    private static Locator filtered(Scope start, AutomationScript.Locator l) {
        Scope scope = start;
        for (String part : framePath(l.inFrame)) scope = scope.frame(part);
        Locator loc = switch (l.type) {
            case "role" -> scope.role(role(l.role), l.value, l.exact);
            case "text" -> scope.text(l.value, l.exact);
            case "label" -> scope.label(l.value);
            case "placeholder" -> scope.placeholder(l.value);
            case "alt" -> scope.alt(l.value);
            case "title" -> scope.title(l.value);
            case "testid" -> scope.testId(l.value);
            case "css" -> scope.css("css=" + l.value);
            case "xpath" -> scope.css("xpath=" + l.value);
            case "id" -> scope.css("#" + l.value);
            case "name" -> scope.css(nameSelector(l.value));
            case "object_bank" -> throw new IllegalStateException("The Object Bank item for this action wasn't looked up. Run the test again.");
            default -> throw new IllegalArgumentException("Unknown locator type: " + l.type);
        };
        Locator.FilterOptions filter = new Locator.FilterOptions();
        boolean filtered = false;
        if (notBlank(l.hasText)) { filter.setHasText(l.hasText); filtered = true; }
        if (notBlank(l.hasNotText)) { filter.setHasNotText(l.hasNotText); filtered = true; }
        return filtered ? loc.filter(filter) : loc;
    }

    /** The locator an action uses. */
    public static Locator build(Page page, AutomationScript.Locator l) {
        return build(page.mainFrame(), l);
    }

    public static Locator build(Frame frame, AutomationScript.Locator l) {
        Locator loc = base(frame, l);
        return switch (l.pick == null ? "all" : l.pick) {
            case "first" -> loc.first();
            case "last" -> loc.last();
            case "nth" -> loc.nth(l.nth == null ? 0 : l.nth);
            default -> loc;
        };
    }

    /** The Playwright-style text shown in results, like getByRole('button', { name: 'Save' }). */
    public static String describe(AutomationScript.Locator l) {
        String v = quote(l.value);
        String text = switch (l.type) {
            case "role" -> "getByRole('" + l.role + "', { name: " + v + (l.exact ? ", exact: true" : "") + " })";
            case "text" -> "getByText(" + v + (l.exact ? ", { exact: true }" : "") + ")";
            case "label" -> "getByLabel(" + v + ")";
            case "placeholder" -> "getByPlaceholder(" + v + ")";
            case "alt" -> "getByAltText(" + v + ")";
            case "title" -> "getByTitle(" + v + ")";
            case "testid" -> "getByTestId(" + v + ")";
            case "css" -> "locator(" + v + ")";
            case "xpath" -> "locator(" + quote("xpath=" + l.value) + ")";
            case "id" -> "locator(" + quote("#" + l.value) + ")";
            case "name" -> "Name \"" + escaped(l.value) + "\"";
            case "object_bank" -> "From Object Bank";
            default -> String.valueOf(l.value);
        };
        StringBuilder frames = new StringBuilder();
        for (String part : framePath(l.inFrame)) frames.append("frameLocator(").append(quote(part)).append(").");
        text = frames + text;
        if (notBlank(l.hasText)) text += ".filter({ hasText: " + quote(l.hasText) + " })";
        if (notBlank(l.hasNotText)) text += ".filter({ hasNotText: " + quote(l.hasNotText) + " })";
        text = switch (l.pick == null ? "all" : l.pick) {
            case "first" -> text + ".first()";
            case "last" -> text + ".last()";
            case "nth" -> text + ".nth(" + (l.nth == null ? 0 : l.nth) + ")";
            default -> text;
        };
        return notBlank(l.bankName) ? "Object Bank \"" + l.bankName + "\": " + text : text;
    }

    /** A selector for the name attribute. The value is escaped, so quotes and special characters are safe. */
    static String nameSelector(String name) {
        return "css=[name=\"" + escaped(name) + "\"]";
    }

    private static String escaped(String s) {
        return s == null ? "" : s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static AriaRole role(String role) {
        return AriaRole.valueOf(role.toUpperCase(Locale.ROOT));
    }

    private static String quote(String s) {
        return "'" + (s == null ? "" : s.replace("\\", "\\\\").replace("'", "\\'")) + "'";
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }
}
