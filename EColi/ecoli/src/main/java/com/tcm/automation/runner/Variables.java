package com.tcm.automation.runner;

import com.tcm.automation.model.ActionCatalog;
import com.tcm.automation.model.ActionCatalog.ActionType;
import com.tcm.automation.model.ActionCatalog.Field;
import com.tcm.automation.model.AutomationRun.UsedValue;
import com.tcm.automation.model.AutomationScript.Action;
import com.tcm.automation.model.AutomationScript.DataTables;
import com.tcm.automation.model.AutomationScript.Locator;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Variables in text fields: {{request_data.Name}}, {{expected_data.Name}} and {{var.Name}} (a value saved with
 * "Save as variable" earlier in the same run and permutation). Anything else in {{ }} stays plain text, so scripts
 * saved before variables existed run unchanged.
 */
public final class Variables {

    public static final String REQUEST = "request_data";
    public static final String EXPECTED = "expected_data";
    public static final String VAR = "var";
    private static final Pattern REF = Pattern.compile("\\{\\{\\s*(request_data|expected_data|var)\\.([A-Za-z0-9_]+)\\s*}}");

    /** One {{source.name}} in a text. */
    public record Ref(String source, String name) {
        public String text() {
            return "{{" + source + "." + name + "}}";
        }
    }

    /** Where an action uses a variable: the field key (like "text" or "locator.value") and its label. */
    public record Use(String field, String label, Ref ref) {}

    /** An action with its variables filled in, and what each field became. */
    public record Resolved(Action action, List<UsedValue> used) {}

    /** A variable with no value at run time, for example one saved by an action that failed. */
    public static class Missing extends RuntimeException {
        /** The variable with no value; null when not known. */
        public final transient Ref ref;

        public Missing(String message) {
            this(message, null);
        }

        public Missing(String message, Ref ref) {
            super(message);
            this.ref = ref;
        }
    }

    private final Map<String, String> request;
    private final Map<String, String> expected;
    private final Map<String, String> saved = new LinkedHashMap<>();

    public Variables(Map<String, String> request, Map<String, String> expected) {
        this.request = request == null ? Map.of() : request;
        this.expected = expected == null ? Map.of() : expected;
    }

    /** The values of data row n (from 1); n = 0 means no data. */
    public static Variables forRow(DataTables d, int n) {
        if (d == null || n < 1) return new Variables(Map.of(), Map.of());
        return new Variables(d.request.row(n), d.expected.row(n));
    }

    // ------------------------------------------------------------------ finding

    public static List<Ref> find(String text) {
        List<Ref> out = new ArrayList<>();
        if (text == null) return out;
        Matcher m = REF.matcher(text);
        while (m.find()) out.add(new Ref(m.group(1), m.group(2)));
        return out;
    }

    public static boolean has(String text) {
        return text != null && REF.matcher(text).find();
    }

    /** Every variable an action uses, the locator first, then the fields in card order. */
    public static List<Use> uses(Action a) {
        List<Use> out = new ArrayList<>();
        if (a.locator != null) {
            add(out, "locator.value", "How & where to find", a.locator.value);
            add(out, "locator.hasText", "Has text", a.locator.hasText);
            add(out, "locator.hasNotText", "Has not text", a.locator.hasNotText);
            add(out, "locator.inFrame", "Inside iFrame", a.locator.inFrame);
        }
        if (a.fields == null) return out;
        ActionType t = ActionCatalog.type(a.type);
        if (t != null) {
            for (Field f : t.fields()) {
                if (!"saveAs".equals(f.key()) && a.fields.get(f.key()) instanceof String s) add(out, f.key(), f.label(), s);
                if ("locator".equals(f.kind())) {
                    com.tcm.automation.model.AutomationScript.Locator n = com.tcm.automation.model.Locators.of(a.fields.get(f.key()));
                    if (n != null) {
                        add(out, f.key() + ".value", f.label(), n.value);
                        add(out, f.key() + ".hasText", f.label() + " – Has text", n.hasText);
                        add(out, f.key() + ".hasNotText", f.label() + " – Has not text", n.hasNotText);
                        add(out, f.key() + ".inFrame", f.label() + " – Inside iFrame", n.inFrame);
                    }
                }
            }
        } else {
            for (Map.Entry<String, Object> e : a.fields.entrySet()) if (e.getValue() instanceof String s) add(out, e.getKey(), e.getKey(), s);
        }
        return out;
    }

    private static void add(List<Use> out, String field, String label, String text) {
        for (Ref r : find(text)) out.add(new Use(field, label, r));
    }

    // ------------------------------------------------------------------ filling in

    public void save(String name, String value) {
        saved.put(name, value == null ? "" : value);
    }

    public Map<String, String> saved() {
        return saved;
    }

    /** The text with every variable replaced by its value. */
    public String resolve(String text) {
        if (text == null || !has(text)) return text;
        Matcher m = REF.matcher(text);
        StringBuilder b = new StringBuilder();
        while (m.find()) m.appendReplacement(b, Matcher.quoteReplacement(value(new Ref(m.group(1), m.group(2)))));
        m.appendTail(b);
        return b.toString();
    }

    private String value(Ref r) {
        String v = switch (r.source()) {
            case REQUEST -> request.get(r.name());
            case EXPECTED -> expected.get(r.name());
            default -> saved.get(r.name());
        };
        if (v != null) return v;
        throw new Missing(switch (r.source()) {
            case REQUEST -> r.text() + " has no value: there is no Request Data column called " + r.name() + ".";
            case EXPECTED -> r.text() + " has no value: there is no Expected Data column called " + r.name() + ".";
            default -> r.text() + " has no value: the action that saves it didn't pass in this run.";
        }, r);
    }

    /** A copy of the action with its variables filled in. The action itself isn't changed. */
    public Resolved resolve(Action a) {
        List<UsedValue> used = new ArrayList<>();
        Action out = new Action();
        out.id = a.id;
        out.order = a.order;
        out.type = a.type;
        out.description = a.description;
        out.waitMs = a.waitMs;
        out.ownWait = a.ownWait;
        out.extraWaitMs = a.extraWaitMs;
        out.enabled = a.enabled;
        out.continueOnFailure = a.continueOnFailure;
        ActionType t = ActionCatalog.type(a.type);
        out.fields = new LinkedHashMap<>();
        if (a.fields != null) {
            for (Map.Entry<String, Object> e : a.fields.entrySet()) {
                Object v = e.getValue();
                if (v instanceof String s && !"saveAs".equals(e.getKey()) && has(s)) {
                    String r = resolve(s);
                    used.add(new UsedValue(label(t, e.getKey()), s, r));
                    v = r;
                } else if (v instanceof Map<?, ?> && com.tcm.automation.model.Locators.fieldKeys(a.type).contains(e.getKey())) {
                    Locator n = com.tcm.automation.model.Locators.of(v);
                    if (n != null) {
                        String label = label(t, e.getKey());
                        n.value = filled(n.value, label, used);
                        n.hasText = filled(n.hasText, label + " – Has text", used);
                        n.hasNotText = filled(n.hasNotText, label + " – Has not text", used);
                        n.inFrame = filled(n.inFrame, label + " – Inside iFrame", used);
                        v = com.tcm.automation.model.Locators.toField(n);
                    }
                }
                out.fields.put(e.getKey(), v);
            }
        }
        if (a.locator != null) {
            Locator l = a.locator, c = new Locator();
            c.type = l.type;
            c.role = l.role;
            c.exact = l.exact;
            c.pick = l.pick;
            c.nth = l.nth;
            c.value = filled(l.value, "How & where to find", used);
            c.hasText = filled(l.hasText, "Has text", used);
            c.hasNotText = filled(l.hasNotText, "Has not text", used);
            c.inFrame = filled(l.inFrame, "Inside iFrame", used);
            out.locator = c;
        }
        return new Resolved(out, used);
    }

    private String filled(String text, String label, List<UsedValue> used) {
        if (!has(text)) return text;
        String r = resolve(text);
        used.add(new UsedValue(label, text, r));
        return r;
    }

    private static String label(ActionType t, String key) {
        if (t != null) for (Field f : t.fields()) if (f.key().equals(key)) return f.label();
        return key;
    }
}
