package com.tcm.automation.importer;

import com.tcm.automation.model.AutomationScript.Action;
import com.tcm.automation.model.AutomationScript.Locator;
import com.tcm.automation.importer.ImportDraft.DraftStep;
import com.tcm.automation.importer.ImportDraft.Item;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns a report into StepCraft actions, by fixed rules (no AI). Every report step becomes exactly one item: an
 * action, a skipped item with its reason, or a "Needs review" item with the report's own text. XPaths and values are
 * copied exactly; anything that isn't exactly in the report is marked Needs review. Names are plain here
 * ("Element 12", "field_3", the page title); the AI may suggest better ones afterwards.
 */
public class ReportMapper {

    /**
     * @param baseWaitMs the server's base wait (1 minute); imported actions get no Extra wait
     * @param testFiles     the names in the script's Test Files (empty for a new script)
     * @param practiceFiles the practice site's sample files
     * @param oneStep       everything in one step instead of one step per page group
     */
    public record Context(int baseWaitMs, Set<String> testFiles, Set<String> practiceFiles, boolean oneStep) {}

    private static final Pattern FILE_SIZE = Pattern.compile("^(.*?)\\s*\\(\\s*[\\d.,]+\\s*(B|KB|MB|GB|bytes?)\\s*\\)\\s*$", Pattern.CASE_INSENSITIVE);
    private static final Pattern SCROLL = Pattern.compile("^(Down|Up|Left|Right)\\s+(\\d+)\\s*px\\b.*$", Pattern.CASE_INSENSITIVE);
    private static final String ARROW = " → ";

    private final Report report;
    private final Context ctx;
    /** Every item, in order, with the page group it belongs to. */
    private final List<Item> items = new ArrayList<>();
    private final Map<Item, Integer> groupOf = new LinkedHashMap<>();
    private String pendingNote;
    private Item pendingNoteItem;
    private int frameDepth;

    private ReportMapper(Report report, Context ctx) {
        this.report = report;
        this.ctx = ctx;
    }

    public static ImportDraft map(Report report, Context ctx) {
        return new ReportMapper(report, ctx).run();
    }

    private ImportDraft run() {
        for (int i = 0; i < report.steps.size(); i++) mapStep(report.steps.get(i), i);
        if (pendingNoteItem != null) pendingNoteItem.reason = "Note – there was no action after it to add it to.";
        plainNames();
        ImportDraft d = new ImportDraft();
        d.scriptName = scriptName();
        d.window = report.window;
        if (ctx.oneStep()) {
            DraftStep st = newStep(1, d.scriptName, report.groups.isEmpty() ? null : report.groups.get(0).url);
            st.items.addAll(items);
            d.steps.add(st);
        } else {
            DraftStep current = null;
            int currentGroup = -1;
            for (Item it : items) {
                int g = groupOf.get(it);
                if (current == null || g != currentGroup) {
                    Report.Group group = report.groups.get(g - 1);
                    current = newStep(d.steps.size() + 1, group.title, group.url);
                    current.group = g;
                    d.steps.add(current);
                    currentGroup = g;
                }
                current.items.add(it);
            }
        }
        return d;
    }

    private String scriptName() {
        String n = report.sessionName == null || report.sessionName.isBlank() ? "Imported script" : report.sessionName.trim();
        return n.length() > 120 ? n.substring(0, 120).trim() : n;
    }

    private static DraftStep newStep(int n, String name, String url) {
        DraftStep s = new DraftStep();
        s.key = "d" + n;
        s.name = name == null || name.isBlank() ? "Step " + n : (name.length() > 120 ? name.substring(0, 120).trim() : name.trim());
        s.pageUrl = url;
        return s;
    }

    // ------------------------------------------------------------------ one report step

    private void mapStep(Report.Step s, int index) {
        String t = s.actionType == null ? "unknown" : s.actionType;
        switch (t) {
            case "open" -> {
                String url = s.value != null ? s.value : groupUrl(s);
                if (url == null) review(s, "There is no address to open in the report.");
                else action(s, "open_url", null, Map.of("url", url, "waitUntil", "load"), url);
            }
            case "navigate" -> {
                String url = s.value != null ? s.value : groupUrl(s);
                if (url == null) action(s, "wait_load_state", null, Map.of("state", "load"), null);
                else action(s, "wait_url", null, Map.of("url", url), url);
            }
            case "click" -> element(s, "click", Map.of());
            case "dblclick" -> element(s, "double_click", Map.of());
            case "rclick" -> element(s, "right_click", Map.of());
            case "hover" -> element(s, "hover", Map.of());
            case "clear" -> element(s, "clear", Map.of());
            case "type", "paste", "date", "slider" -> {
                if (s.value == null) review(s, "The report has no value to type.");
                else element(s, "fill", Map.of("text", s.value));
            }
            case "key" -> {
                if (s.value == null || s.value.isBlank()) review(s, "The report doesn't say which key was pressed.");
                else if (s.xpath == null) action(s, "press_key", null, Map.of("key", s.value), s.value);
                else element(s, "press_key", Map.of("key", s.value));
            }
            case "select" -> {
                if (s.value == null) review(s, "The report doesn't say which option was chosen.");
                else element(s, "select_option", Map.of("selectBy", "label", "values", s.value));
            }
            case "check" -> element(s, "set_checked", Map.of("checked", "true"));
            case "uncheck" -> element(s, "set_checked", Map.of("checked", "false"));
            case "radio" -> element(s, "check", Map.of());
            case "toggle" -> {
                Item it = element(s, "click", Map.of());
                if (it.action != null && s.value != null) it.action.description = withStepNumber(baseDescription(s) + " – switch " + s.value, s);
            }
            case "upload" -> upload(s);
            case "scroll" -> scroll(s);
            case "drag" -> drag(s);
            case "frame" -> {
                Item it = element(s, "switch_frame", Map.of("by", "locator"));
                if (ImportDraft.ACTION.equals(it.kind)) frameDepth++;
            }
            case "frameout" -> {
                action(s, frameDepth <= 1 ? "switch_main_frame" : "switch_parent_frame", null, Map.of(), null);
                frameDepth = Math.max(0, frameDepth - 1);
            }
            case "tab" -> newTab(s);
            case "tabswitch" -> {
                String url = s.value != null ? s.value : groupUrl(s);
                if (url == null) review(s, "The report doesn't say which tab was chosen.");
                else action(s, "switch_tab", null, Map.of("by", "url", "url", url), url);
            }
            case "tabclose" -> action(s, "close_tab", null, Map.of(), null);
            case "alert" -> dialog(s);
            case "back" -> action(s, "go_back", null, Map.of(), null);
            case "forward" -> action(s, "go_forward", null, Map.of(), null);
            case "reload" -> action(s, "reload", null, Map.of(), null);
            case "copy" -> copy(s, index);
            case "note", "info" -> note(s);
            default -> review(s, "StepCraft has no action for “" + (s.label == null ? t : s.label) + "”. Add it by hand if it matters.");
        }
    }

    private void upload(Report.Step s) {
        if (s.value == null || s.value.isBlank()) {
            review(s, "The report doesn't say which file was uploaded.");
            return;
        }
        Matcher m = FILE_SIZE.matcher(s.value);
        String name = (m.matches() ? m.group(1) : s.value).trim();
        if (ctx.testFiles().contains(name)) {
            element(s, "upload_file", Map.of("file", "test:" + name));
        } else if (ctx.practiceFiles().contains(name)) {
            element(s, "upload_file", Map.of("file", name));
        } else {
            Item it = element(s, "upload_file", Map.of("file", "test:" + name));
            if (ImportDraft.ACTION.equals(it.kind)) toReview(it, "Needs review – upload " + name + " to Test Files.");
        }
    }

    private void scroll(Report.Step s) {
        if (s.xpath != null) {
            element(s, "scroll_into_view", Map.of());
            return;
        }
        Matcher m = s.value == null ? null : SCROLL.matcher(s.value.trim());
        if (m == null || !m.matches()) {
            review(s, "The report doesn't say how far the page was scrolled.");
            return;
        }
        int px = Integer.parseInt(m.group(2));
        String dir = m.group(1).toLowerCase(Locale.ROOT);
        int dx = dir.equals("left") ? -px : dir.equals("right") ? px : 0;
        int dy = dir.equals("up") ? -px : dir.equals("down") ? px : 0;
        action(s, "mouse_wheel", null, Map.of("deltaX", dx, "deltaY", dy), s.value);
    }

    private void drag(Report.Step s) {
        int at = s.xpath == null ? -1 : s.xpath.indexOf(ARROW);
        if (at < 0) {
            review(s, "The report doesn't give both the element to drag and where it was dropped.");
            return;
        }
        String from = s.xpath.substring(0, at), to = s.xpath.substring(at + ARROW.length());
        Map<String, Object> target = new LinkedHashMap<>();
        target.put("type", "xpath");
        target.put("value", to);
        target.put("exact", false);
        target.put("pick", "all");
        Item it = action(s, "drag_drop", xpath(from), Map.of("to", "element", "target", target), null);
        checkExact(it, s, s.xpath, "locator");
    }

    /** New tab: Wait for New Tab goes before the click that opened it. Anything else is replayed as Open New Tab. */
    private void newTab(Report.Step s) {
        Item opener = lastAction();
        boolean normalClick = opener != null && opener.action != null && "click".equals(opener.action.type)
                && !"right".equals(String.valueOf(opener.action.fields.getOrDefault("button", "left")))
                && reportStep(opener) != null && "click".equals(reportStep(opener).actionType);
        if (normalClick) {
            Item it = action(s, "wait_new_tab", null, Map.of(), null);
            moveBefore(it, opener);
            return;
        }
        String url = s.value != null ? s.value : groupUrl(s);
        Map<String, Object> f = url == null ? Map.of() : Map.of("url", url);
        Item it = action(s, "open_new_tab", null, f, url);
        boolean rightClick = opener != null && reportStep(opener) != null && "rclick".equals(reportStep(opener).actionType);
        String w = rightClick ? "Recorded as a right-click → new tab; replayed as Open New Tab"
                : "Recorded as a new tab without a normal click before it; replayed as Open New Tab";
        it.warning = it.warning == null ? w : it.warning + " · " + w;
    }

    /** “msg” → OK: “typed” (a prompt was answered), “msg” → OK (accepted) or “msg” → Cancel (dismissed). Placed before the action that opened it. */
    private void dialog(Report.Step s) {
        String v = s.value == null ? "" : s.value.trim();
        Item it;
        int ok = v.indexOf("→ OK: “");
        if (ok >= 0 && v.endsWith("”")) {
            String typed = v.substring(ok + "→ OK: “".length(), v.length() - 1);
            it = action(s, "accept_dialog", null, Map.of("promptText", typed), typed);
        } else if (v.endsWith("→ OK")) {
            it = action(s, "accept_dialog", null, Map.of(), null);
        } else if (v.endsWith("→ Cancel")) {
            it = action(s, "dismiss_dialog", null, Map.of(), null);
        } else {
            review(s, "The report doesn't say whether the dialog was accepted or dismissed.");
            return;
        }
        Item opener = lastActionBefore(it);
        if (opener != null) moveBefore(it, opener);
    }

    /** Copy text with no XPath: if the step just before is on the same page and has the copied text, use its XPath. */
    private void copy(Report.Step s, int index) {
        if (s.xpath != null) {
            element(s, "copy", Map.of());
            return;
        }
        Report.Step before = index > 0 ? report.steps.get(index - 1) : null;
        boolean same = before != null && before.group == s.group && before.xpath != null && !before.xpath.contains(ARROW) && s.value != null && !s.value.isBlank()
                && ((before.value != null && before.value.contains(s.value)) || (before.description != null && before.description.contains(s.value)));
        if (!same) {
            review(s, "The report has no XPath for the copied text, and the step before doesn't show where it came from.");
            return;
        }
        Item it = action(s, "copy", xpath(before.xpath), Map.of(), null);
        checkExact(it, s, before.xpath, "locator");
        String w = "Locator taken from step " + before.number;
        it.warning = it.warning == null ? w : w + " · " + it.warning;
    }

    private void note(Report.Step s) {
        Item it = item(s, ImportDraft.SKIPPED);
        it.reason = "Note – added to the description of the next action.";
        String text = ReportParser.normaliseDescription(firstNonBlank(s.description, s.note, s.value));
        if (text != null) pendingNote = pendingNote == null ? text : pendingNote + " · " + text;
        pendingNoteItem = it;
    }

    // ------------------------------------------------------------------ building items

    /** An action on an element: the report's XPath, exactly. No XPath: Needs review. */
    private Item element(Report.Step s, String type, Map<String, Object> fields) {
        if (s.xpath == null || s.xpath.isBlank()) return review(s, "The report has no XPath for this element.");
        Item it = action(s, type, xpath(s.xpath), fields, null);
        checkExact(it, s, s.xpath, "locator");
        return it;
    }

    /** checkValue: a value copied from the report, checked to be exactly in it. */
    private Item action(Report.Step s, String type, Locator locator, Map<String, Object> fields, String checkValue) {
        Item it = item(s, ImportDraft.ACTION);
        it.include = true;
        Action a = new Action();
        a.id = "ac" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        a.type = type;
        a.locator = locator;
        a.fields = new LinkedHashMap<>(fields);
        a.waitMs = ctx.baseWaitMs();
        a.extraWaitMs = 0;
        a.ownWait = false;
        a.enabled = true;
        a.description = withStepNumber(baseDescription(s), s);
        it.id = a.id;
        it.action = a;
        if (checkValue != null) checkExact(it, s, checkValue, "value");
        if (fields.containsKey("text") || fields.containsKey("values")) checkExact(it, s, String.valueOf(fields.getOrDefault("text", fields.get("values"))), "value");
        if (pendingNote != null) {
            a.description = withStepNumber(baseDescription(s) + " – " + pendingNote, s);
            pendingNote = null;
            pendingNoteItem = null;
        }
        return it;
    }

    private Item review(Report.Step s, String reason) {
        Item it = item(s, ImportDraft.REVIEW);
        it.reason = reason;
        return it;
    }

    private Item item(Report.Step s, String kind) {
        Item it = new Item();
        it.id = "it" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        it.reportStep = s.number;
        it.kind = kind;
        it.reportText = s.reportText();
        items.add(it);
        groupOf.put(it, Math.max(1, s.group));
        return it;
    }

    /** A Needs review item keeps its action, but is left out until the tester ticks it. */
    private static void toReview(Item it, String reason) {
        it.kind = ImportDraft.REVIEW;
        it.include = false;
        it.reason = it.reason == null ? reason : it.reason + " " + reason;
    }

    /** For a PDF: the XPath or value must be in the report's text exactly, with no lost characters. */
    private void checkExact(Item it, Report.Step s, String text, String what) {
        if (text == null || report.sourceText == null) return;
        boolean lost = ReportParser.lostCharacters(text);
        boolean there = report.sourceText.replace("\n", "").contains(text) || report.sourceText.replace("\n", " ").contains(text);
        if (lost || !there) toReview(it, "Needs review – the " + what + " differs from the report" + (lost ? " (the PDF lost a character in it)." : "."));
    }

    private static Locator xpath(String value) {
        Locator l = new Locator();
        l.type = "xpath";
        l.value = value;
        l.exact = false;
        l.pick = "all";
        l.hasText = "";
        l.hasNotText = "";
        return l;
    }

    private String baseDescription(Report.Step s) {
        String d = ReportParser.normaliseDescription(s.description);
        if (d == null || d.isBlank()) d = s.label == null ? "Report step" : s.label;
        String note = ReportParser.normaliseDescription(s.note);
        if (note != null && !note.isBlank()) d += " – " + note;
        return d;
    }

    private static String withStepNumber(String d, Report.Step s) {
        return d + " (report step " + s.number + ")";
    }

    private String groupUrl(Report.Step s) {
        return s.group >= 1 && s.group <= report.groups.size() ? report.groups.get(s.group - 1).url : null;
    }

    private Report.Step reportStep(Item it) {
        if (it.reportStep == null) return null;
        for (Report.Step s : report.steps) if (s.number == it.reportStep) return s;
        return null;
    }

    private Item lastAction() {
        for (int i = items.size() - 1; i >= 0; i--) if (items.get(i).action != null) return items.get(i);
        return null;
    }

    private Item lastActionBefore(Item it) {
        for (int i = items.indexOf(it) - 1; i >= 0; i--) if (items.get(i).action != null) return items.get(i);
        return null;
    }

    /** Moves an item to just before another one, into that one's page group. */
    private void moveBefore(Item it, Item anchor) {
        items.remove(it);
        items.add(items.indexOf(anchor), it);
        groupOf.put(it, groupOf.get(anchor));
    }

    /** "Element 1", "field_1": names that work without the AI. */
    private void plainNames() {
        Map<String, String> objects = new LinkedHashMap<>();
        int fields = 0;
        for (Item it : items) {
            if (it.action == null) continue;
            if (it.action.locator != null && "xpath".equals(it.action.locator.type)) {
                it.objectName = objects.computeIfAbsent(it.action.locator.value, x -> "Element " + (objects.size() + 1));
            }
            Report.Step from = reportStep(it);
            String value = from != null && Set.of("type", "date", "slider", "select").contains(from.actionType) ? valueForData(it.action) : null;
            if (value != null) {
                it.column = "field_" + (++fields);
                it.columnValue = value;
            }
        }
    }

    /** The typed value of a Fill or the option of a Select Option. */
    static String valueForData(Action a) {
        if ("fill".equals(a.type)) return str(a.fields.get("text"));
        if ("select_option".equals(a.type)) return str(a.fields.get("values"));
        return null;
    }

    private static String str(Object o) {
        return o == null ? null : o.toString();
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) if (v != null && !v.isBlank()) return v;
        return null;
    }
}
