package com.tcm.automation.runner;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.assertions.LocatorAssertions;
import com.microsoft.playwright.assertions.PageAssertions;
import com.microsoft.playwright.assertions.PlaywrightAssertions;
import com.microsoft.playwright.options.FilePayload;
import com.microsoft.playwright.options.KeyboardModifier;
import com.microsoft.playwright.options.LoadState;
import com.microsoft.playwright.options.MouseButton;
import com.microsoft.playwright.options.Position;
import com.microsoft.playwright.options.SelectOption;
import com.microsoft.playwright.options.WaitForSelectorState;
import com.microsoft.playwright.options.WaitUntilState;
import com.tcm.automation.AutomationSettings;
import com.tcm.automation.model.AutomationScript.Action;
import com.tcm.automation.service.PracticeFiles;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Does what one action says, on one page. Returns what a Get action read, otherwise null. */
public final class ActionPerformer {

    private final Page page;
    /** The frame the test has switched to; the page's main frame unless Switch to iFrame was used. */
    private final com.microsoft.playwright.Frame frame;
    private final PracticeFiles files;
    private final AutomationSettings settings;
    /** Reads one of the script's Test Files by name. */
    private final java.util.function.Function<String, java.util.Optional<byte[]>> testFiles;

    public ActionPerformer(Page page, PracticeFiles files, AutomationSettings settings) {
        this(page, files, settings, name -> java.util.Optional.empty());
    }

    public ActionPerformer(Page page, PracticeFiles files, AutomationSettings settings, java.util.function.Function<String, java.util.Optional<byte[]>> testFiles) {
        this(page, page.mainFrame(), files, settings, testFiles);
    }

    public ActionPerformer(Page page, com.microsoft.playwright.Frame frame, PracticeFiles files, AutomationSettings settings,
                           java.util.function.Function<String, java.util.Optional<byte[]>> testFiles) {
        this.page = page;
        this.frame = frame;
        this.files = files;
        this.settings = settings;
        this.testFiles = testFiles;
    }

    /** /practice addresses go to this app (or the configured address), so samples work on any machine. */
    public String url(String value) {
        String v = value.trim();
        return v.startsWith("/practice") ? settings.practiceOrigin() + v : v;
    }

    public String perform(Action a) {
        double wait = a.waitMs;
        Locator loc = a.locator == null ? null : LocatorBuilder.build(frame, a.locator);
        switch (a.type) {
            // ---- Pages & URLs
            case "open_url" -> page.navigate(url(text(a, "url")), new Page.NavigateOptions().setTimeout(wait).setWaitUntil(waitUntil(text(a, "waitUntil"))));
            case "go_back" -> {
                if (page.goBack(new Page.GoBackOptions().setTimeout(wait)) == null) throw new IllegalStateException("There's no earlier page to go back to.");
            }
            case "go_forward" -> {
                if (page.goForward(new Page.GoForwardOptions().setTimeout(wait)) == null) throw new IllegalStateException("There's no later page to go forward to.");
            }
            case "reload" -> page.reload(new Page.ReloadOptions().setTimeout(wait));
            case "get_title" -> { return page.title(); }
            case "get_url" -> { return page.url(); }

            // ---- Clicks & Mouse
            case "click" -> loc.click(clickOptions(a).setTimeout(wait));
            case "double_click" -> loc.dblclick(new Locator.DblclickOptions().setTimeout(wait));
            case "right_click" -> loc.click(new Locator.ClickOptions().setButton(MouseButton.RIGHT).setTimeout(wait));
            case "hover" -> loc.hover(new Locator.HoverOptions().setTimeout(wait));
            case "focus" -> loc.focus(new Locator.FocusOptions().setTimeout(wait));
            case "scroll_into_view" -> loc.scrollIntoViewIfNeeded(new Locator.ScrollIntoViewIfNeededOptions().setTimeout(wait));
            case "scroll_page" -> scrollPage(a);
            case "tap" -> loc.tap(new Locator.TapOptions().setTimeout(wait));
            case "blur" -> loc.blur(new Locator.BlurOptions().setTimeout(wait));
            case "drag_drop" -> dragDrop(a, loc);
            case "mouse_move" -> page.mouse().move(number(a, "x", 0), number(a, "y", 0), new com.microsoft.playwright.Mouse.MoveOptions().setSteps(5));
            case "mouse_down" -> page.mouse().down(new com.microsoft.playwright.Mouse.DownOptions().setButton(button(a)));
            case "mouse_up" -> page.mouse().up(new com.microsoft.playwright.Mouse.UpOptions().setButton(button(a)));
            case "mouse_wheel" -> page.mouse().wheel(number(a, "deltaX", 0), number(a, "deltaY", 0));

            // ---- Keyboard & Forms
            case "fill" -> loc.fill(text(a, "text"), new Locator.FillOptions().setTimeout(wait));
            case "type_slowly" -> loc.pressSequentially(text(a, "text"), new Locator.PressSequentiallyOptions().setDelay(number(a, "delayMs", 100)).setTimeout(wait));
            case "clear" -> loc.clear(new Locator.ClearOptions().setTimeout(wait));
            case "press_key" -> {
                if (loc == null) page.keyboard().press(text(a, "key"));
                else loc.press(text(a, "key"), new Locator.PressOptions().setTimeout(wait));
            }
            case "check" -> loc.check(new Locator.CheckOptions().setTimeout(wait));
            case "uncheck" -> loc.uncheck(new Locator.UncheckOptions().setTimeout(wait));
            case "select_option" -> loc.selectOption(selections(a), new Locator.SelectOptionOptions().setTimeout(wait));
            case "key_down" -> page.keyboard().down(text(a, "key"));
            case "key_up" -> page.keyboard().up(text(a, "key"));
            case "insert_text" -> {
                if (loc != null) loc.click(new Locator.ClickOptions().setTimeout(wait));
                page.keyboard().insertText(text(a, "text"));
            }
            case "set_checked" -> loc.setChecked("true".equals(text(a, "checked")), new Locator.SetCheckedOptions().setTimeout(wait));
            case "clear_files" -> loc.setInputFiles(new java.nio.file.Path[0], new Locator.SetInputFilesOptions().setTimeout(wait));
            case "upload_file" -> {
                String value = text(a, "file");
                String name;
                byte[] bytes;
                if (value.startsWith(com.tcm.automation.service.TestFiles.PREFIX)) {
                    name = value.substring(com.tcm.automation.service.TestFiles.PREFIX.length());
                    bytes = testFiles.apply(name).orElseThrow(() -> new IllegalStateException("The test file " + name + " isn't in Test Files any more. Upload it again."));
                } else {
                    name = value;
                    bytes = files.read(name).orElseThrow(() -> new IllegalStateException("The sample file " + name + " isn't there any more."));
                }
                loc.setInputFiles(new FilePayload(name, mimeType(name), bytes), new Locator.SetInputFilesOptions().setTimeout(wait));
            }

            // ---- Read from Page
            case "get_text" -> { return loc.innerText(new Locator.InnerTextOptions().setTimeout(wait)); }
            case "get_input_value" -> { return loc.inputValue(new Locator.InputValueOptions().setTimeout(wait)); }
            case "get_attribute" -> { return loc.getAttribute(text(a, "attribute"), new Locator.GetAttributeOptions().setTimeout(wait)); }
            case "get_css" -> {
                Object v = loc.evaluate("(e, p) => getComputedStyle(e).getPropertyValue(p)", text(a, "property"), new Locator.EvaluateOptions().setTimeout(wait));
                return v == null ? null : v.toString();
            }
            case "get_count" -> { return String.valueOf(LocatorBuilder.base(frame, a.locator).count()); }
            case "get_text_content" -> { return loc.textContent(new Locator.TextContentOptions().setTimeout(wait)); }
            case "get_all_texts" -> {
                Locator all = LocatorBuilder.base(frame, a.locator);
                try {
                    all.first().waitFor(new Locator.WaitForOptions().setState(WaitForSelectorState.ATTACHED).setTimeout(Math.min(wait, 5000)));
                } catch (com.microsoft.playwright.TimeoutError e) {
                    return "[]"; // nothing matches: an empty list
                }
                return TableActions.json(all.allInnerTexts().stream().map(t -> t.replaceAll("\\s+", " ").trim()).toList());
            }
            case "get_bounding_box" -> {
                loc.waitFor(new Locator.WaitForOptions().setState(WaitForSelectorState.VISIBLE).setTimeout(wait));
                com.microsoft.playwright.options.BoundingBox b = loc.boundingBox(new Locator.BoundingBoxOptions().setTimeout(wait));
                if (b == null) throw new CheckFailed("The element isn't shown, so it has no box.");
                return String.format(Locale.ROOT, "{\"x\":%d,\"y\":%d,\"width\":%d,\"height\":%d}", Math.round(b.x), Math.round(b.y), Math.round(b.width), Math.round(b.height));
            }
            case "get_page_html" -> { return frame.content(); }

            // ---- Tables
            case "table_headers", "table_row_count", "table_column_count", "table_row_data", "table_column_data", "table_cell",
                 "table_click_cell", "table_find_row", "table_verify_sort" -> { return new TableActions(frame).perform(a, loc); }

            // ---- Waits
            case "wait_element" -> loc.waitFor(new Locator.WaitForOptions().setState(state(text(a, "state"))).setTimeout(wait));
            case "wait_url" -> page.waitForURL(url(text(a, "url")), new Page.WaitForURLOptions().setTimeout(wait));
            case "wait_time" -> page.waitForTimeout(wait);
            case "wait_load_state" -> frame.waitForLoadState(switch (text(a, "state")) {
                case "domcontentloaded" -> LoadState.DOMCONTENTLOADED;
                case "networkidle" -> LoadState.NETWORKIDLE;
                default -> LoadState.LOAD;
            }, new com.microsoft.playwright.Frame.WaitForLoadStateOptions().setTimeout(wait));
            case "wait_function" -> frame.waitForFunction("() => { return (" + text(a, "script") + "); }", null,
                    new com.microsoft.playwright.Frame.WaitForFunctionOptions().setTimeout(wait).setPollingInterval(100));

            // ---- Verify
            default -> verify(a, loc);
        }
        return null;
    }

    private void verify(Action a, Locator loc) {
        double wait = a.waitMs;
        boolean not = Boolean.TRUE.equals(a.fields.get("not"));
        if (loc == null) {
            PageAssertions check = PlaywrightAssertions.assertThat(page);
            if (not) check = check.not();
            String expected = text(a, "expected");
            boolean regex = "regex".equals(text(a, "mode"));
            switch (a.type) {
                case "title_equals" -> {
                    PageAssertions.HasTitleOptions o = new PageAssertions.HasTitleOptions().setTimeout(wait);
                    if (regex) check.hasTitle(Pattern.compile(expected), o); else check.hasTitle(expected, o);
                }
                case "url_equals" -> {
                    PageAssertions.HasURLOptions o = new PageAssertions.HasURLOptions().setTimeout(wait);
                    if (regex) check.hasURL(Pattern.compile(expected), o); else check.hasURL(url(expected), o);
                }
                default -> throw new IllegalArgumentException("Unknown action type: " + a.type);
            }
            return;
        }
        LocatorAssertions check = PlaywrightAssertions.assertThat(a.type.equals("count_equals") || a.type.equals("texts_equal") ? LocatorBuilder.base(frame, a.locator) : loc);
        if (not) check = check.not();
        switch (a.type) {
            case "is_visible" -> check.isVisible(new LocatorAssertions.IsVisibleOptions().setTimeout(wait));
            case "is_hidden" -> check.isHidden(new LocatorAssertions.IsHiddenOptions().setTimeout(wait));
            case "is_enabled" -> check.isEnabled(new LocatorAssertions.IsEnabledOptions().setTimeout(wait));
            case "is_disabled" -> check.isDisabled(new LocatorAssertions.IsDisabledOptions().setTimeout(wait));
            case "is_checked" -> check.isChecked(new LocatorAssertions.IsCheckedOptions().setTimeout(wait));
            case "is_empty" -> check.isEmpty(new LocatorAssertions.IsEmptyOptions().setTimeout(wait));
            case "text_equals" -> {
                String expected = text(a, "expected");
                LocatorAssertions.HasTextOptions o = new LocatorAssertions.HasTextOptions().setTimeout(wait);
                switch (text(a, "mode")) {
                    case "regex" -> check.hasText(Pattern.compile(expected), o);
                    case "ignore_case" -> check.hasText(expected, o.setIgnoreCase(true));
                    case "normalise" -> check.hasText(expected, o);
                    // Playwright's text check always squeezes spaces, so exact uses a pattern: only the very ends may differ
                    default -> check.hasText(Pattern.compile("^\\s*" + regexEscape(expected) + "\\s*$"), o);
                }
            }
            case "text_contains" -> check.containsText(text(a, "expected"), new LocatorAssertions.ContainsTextOptions().setTimeout(wait));
            case "value_equals" -> check.hasValue(text(a, "expected"), new LocatorAssertions.HasValueOptions().setTimeout(wait));
            case "count_equals" -> check.hasCount(number(a, "expected", 0), new LocatorAssertions.HasCountOptions().setTimeout(wait));
            case "has_attribute" -> {
                LocatorAssertions.HasAttributeOptions o = new LocatorAssertions.HasAttributeOptions().setTimeout(wait);
                String value = text(a, "value");
                if (value.isEmpty()) check.hasAttribute(text(a, "name"), Pattern.compile(".*", Pattern.DOTALL), o);
                else check.hasAttribute(text(a, "name"), value, o);
            }
            case "is_editable" -> check.isEditable(new LocatorAssertions.IsEditableOptions().setTimeout(wait));
            case "is_focused" -> check.isFocused(new LocatorAssertions.IsFocusedOptions().setTimeout(wait));
            case "is_attached" -> check.isAttached(new LocatorAssertions.IsAttachedOptions().setTimeout(wait));
            case "is_in_viewport" -> {
                LocatorAssertions.IsInViewportOptions o = new LocatorAssertions.IsInViewportOptions().setTimeout(wait);
                String ratio = text(a, "ratio").trim();
                if (!ratio.isEmpty()) {
                    double r;
                    try {
                        r = Double.parseDouble(ratio);
                    } catch (NumberFormatException e) {
                        throw new CheckFailed("How much of it ('" + ratio + "') must be a number from 0 to 1, like 0.5.");
                    }
                    if (r < 0 || r > 1) throw new CheckFailed("How much of it must be from 0 to 1, like 0.5.");
                    o.setRatio(r);
                }
                check.isInViewport(o);
            }
            case "is_unchecked" -> check.isChecked(new LocatorAssertions.IsCheckedOptions().setChecked(false).setTimeout(wait));
            case "texts_equal" -> check.hasText(lines(a), new LocatorAssertions.HasTextOptions().setTimeout(wait));
            case "selected_values_equal" -> check.hasValues(lines(a), new LocatorAssertions.HasValuesOptions().setTimeout(wait));
            case "has_class" -> check.hasClass(text(a, "expected").trim(), new LocatorAssertions.HasClassOptions().setTimeout(wait));
            case "contains_class" -> check.containsClass(text(a, "expected").trim(), new LocatorAssertions.ContainsClassOptions().setTimeout(wait));
            case "has_css" -> check.hasCSS(text(a, "property").trim(), text(a, "expected"), new LocatorAssertions.HasCSSOptions().setTimeout(wait));
            case "has_id" -> check.hasId(text(a, "expected").trim(), new LocatorAssertions.HasIdOptions().setTimeout(wait));
            case "has_js_property" -> check.hasJSProperty(text(a, "property").trim(), jsValue(text(a, "expected")), new LocatorAssertions.HasJSPropertyOptions().setTimeout(wait));
            case "has_accessible_name" -> check.hasAccessibleName(text(a, "expected"), new LocatorAssertions.HasAccessibleNameOptions().setTimeout(wait));
            case "has_accessible_description" -> check.hasAccessibleDescription(text(a, "expected"), new LocatorAssertions.HasAccessibleDescriptionOptions().setTimeout(wait));
            case "has_role" -> check.hasRole(com.microsoft.playwright.options.AriaRole.valueOf(text(a, "role").toUpperCase(Locale.ROOT)),
                    new LocatorAssertions.HasRoleOptions().setTimeout(wait));
            default -> throw new IllegalArgumentException("Unknown action type: " + a.type);
        }
    }

    private void dragDrop(Action a, Locator loc) {
        double wait = a.waitMs;
        if ("xy".equals(text(a, "to"))) {
            loc.hover(new Locator.HoverOptions().setTimeout(wait));
            page.mouse().down();
            page.mouse().move(number(a, "x", 0), number(a, "y", 0), new com.microsoft.playwright.Mouse.MoveOptions().setSteps(10));
            page.mouse().up();
            return;
        }
        com.tcm.automation.model.AutomationScript.Locator target = com.tcm.automation.model.Locators.of(a.fields.get("target"));
        if (target == null) throw new CheckFailed("Say where to drop it: the Drop on element is empty.");
        loc.dragTo(LocatorBuilder.build(frame, target), new Locator.DragToOptions().setTimeout(wait));
    }

    private static com.microsoft.playwright.options.MouseButton button(Action a) {
        return switch (text(a, "button")) {
            case "right" -> MouseButton.RIGHT;
            case "middle" -> MouseButton.MIDDLE;
            default -> MouseButton.LEFT;
        };
    }

    private static String[] lines(Action a) {
        return text(a, "expected").lines().map(String::trim).filter(s -> !s.isEmpty()).toArray(String[]::new);
    }

    /** true / false and numbers as such; anything else as text. */
    private static Object jsValue(String s) {
        String v = s.trim();
        if ("true".equals(v) || "false".equals(v)) return Boolean.parseBoolean(v);
        if (v.matches("-?\\d+")) return Integer.parseInt(v);
        if (v.matches("-?\\d*\\.\\d+")) return Double.parseDouble(v);
        return s;
    }

    /** Scrolls and checks the page really moved. */
    private void scrollPage(Action a) {
        String direction = text(a, "direction");
        int amount = number(a, "amount", 500);
        Object before = page.evaluate("[window.scrollX, window.scrollY]");
        String js = switch (direction) {
            case "up" -> "n => window.scrollBy({ top: -n, behavior: 'instant' })";
            case "to_top" -> "() => window.scrollTo({ top: 0, behavior: 'instant' })";
            case "to_bottom" -> "() => window.scrollTo({ top: document.documentElement.scrollHeight, behavior: 'instant' })";
            default -> "n => window.scrollBy({ top: n, behavior: 'instant' })";
        };
        page.evaluate(js, amount);
        Object after = page.evaluate("[window.scrollX, window.scrollY]");
        if (String.valueOf(before).equals(String.valueOf(after))) throw new IllegalStateException(ErrorExplainer.SCROLL_FAILED);
    }

    private Locator.ClickOptions clickOptions(Action a) {
        Locator.ClickOptions o = new Locator.ClickOptions();
        o.setButton(switch (text(a, "button")) {
            case "right" -> MouseButton.RIGHT;
            case "middle" -> MouseButton.MIDDLE;
            default -> MouseButton.LEFT;
        });
        o.setClickCount(number(a, "clickCount", 1));
        if (a.fields.get("modifiers") instanceof Collection<?> c && !c.isEmpty()) {
            List<KeyboardModifier> keys = new ArrayList<>();
            for (Object k : c) {
                keys.add(switch (k.toString()) {
                    case "Control" -> KeyboardModifier.CONTROL;
                    case "Shift" -> KeyboardModifier.SHIFT;
                    case "Alt" -> KeyboardModifier.ALT;
                    default -> KeyboardModifier.META;
                });
            }
            o.setModifiers(keys);
        }
        if (a.fields.get("positionX") != null || a.fields.get("positionY") != null) {
            o.setPosition(new Position(number(a, "positionX", 0), number(a, "positionY", 0)));
        }
        if (Boolean.TRUE.equals(a.fields.get("force"))) o.setForce(true);
        return o;
    }

    private SelectOption[] selections(Action a) {
        String by = text(a, "selectBy");
        return text(a, "values").lines().map(String::trim).filter(s -> !s.isEmpty()).map(v -> switch (by) {
            case "value" -> new SelectOption().setValue(v);
            case "index" -> new SelectOption().setIndex(Integer.parseInt(v));
            default -> new SelectOption().setLabel(v);
        }).toArray(SelectOption[]::new);
    }

    private static WaitUntilState waitUntil(String s) {
        return switch (s) {
            case "domcontentloaded" -> WaitUntilState.DOMCONTENTLOADED;
            case "networkidle" -> WaitUntilState.NETWORKIDLE;
            case "commit" -> WaitUntilState.COMMIT;
            default -> WaitUntilState.LOAD;
        };
    }

    private static WaitForSelectorState state(String s) {
        return WaitForSelectorState.valueOf(s.toUpperCase(Locale.ROOT));
    }

    private static String mimeType(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        if (n.endsWith(".png")) return "image/png";
        if (n.endsWith(".csv")) return "text/csv";
        if (n.endsWith(".txt")) return "text/plain";
        String guess = java.net.URLConnection.guessContentTypeFromName(name);
        return guess == null ? "application/octet-stream" : guess;
    }

    /** Escapes text for a pattern that runs in the browser (so not Pattern.quote, which browsers don't understand). */
    static String regexEscape(String s) {
        return s.replaceAll("[.*+?^${}()|\\[\\]\\\\/]", "\\\\$0");
    }

    static String text(Action a, String key) {
        Object v = a.fields == null ? null : a.fields.get(key);
        return v == null ? "" : v.toString();
    }

    private static int number(Action a, String key, int fallback) {
        Object v = a.fields == null ? null : a.fields.get(key);
        if (v instanceof Number n) return n.intValue();
        try {
            return v == null ? fallback : Integer.parseInt(v.toString().trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
