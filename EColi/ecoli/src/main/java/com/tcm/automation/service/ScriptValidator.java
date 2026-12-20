package com.tcm.automation.service;

import com.tcm.automation.AutomationSettings;
import com.tcm.automation.model.ActionCatalog;
import com.tcm.automation.model.ActionCatalog.ActionType;
import com.tcm.automation.model.ActionCatalog.Field;
import com.tcm.automation.model.AutomationScript;
import com.tcm.automation.model.AutomationScript.Action;
import com.tcm.automation.model.AutomationScript.DataTable;
import com.tcm.automation.model.AutomationScript.DataTables;
import com.tcm.automation.model.AutomationScript.Locator;
import com.tcm.automation.model.AutomationScript.Step;
import com.tcm.automation.runner.RunEngine;
import com.tcm.automation.runner.Variables;
import com.tcm.automation.service.ValidationException.Problem;
import org.springframework.stereotype.Component;

import javax.xml.xpath.XPathExpressionException;
import javax.xml.xpath.XPathFactory;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/** The rules for what can be saved and run. The server always checks, whatever the page has checked. */
@Component
public class ScriptValidator {

    private static final Pattern VARIABLE = Pattern.compile("[A-Za-z0-9_]+");
    private static final int MAX_NAME = 120;
    public static final int MAX_COLUMNS = 50;
    public static final int MAX_ROWS = 1000;
    public static final int MAX_CELL = 10_000;

    private final PracticeFiles files;

    public ScriptValidator(PracticeFiles files) {
        this.files = files;
    }

    /** The script's own details (not its steps). */
    public List<Problem> details(AutomationScript s) {
        List<Problem> out = new ArrayList<>();
        if (blank(s.name)) out.add(general("name", "Name", "Give the script a name."));
        else if (s.name.trim().length() > MAX_NAME) out.add(general("name", "Name", "The name is too long (120 characters at most)."));
        if (!AutomationScript.ACTIVE.equals(s.status) && !AutomationScript.INACTIVE.equals(s.status)) {
            out.add(general("status", "Status", "Choose Active or Inactive."));
        }
        if (s.settings == null) {
            out.add(general("settings", "Settings", "The settings are missing."));
            return out;
        }
        if (!AutomationScript.SHOTS_AFTER.equals(s.settings.screenshotMode) && !AutomationScript.SHOTS_BEFORE_AND_AFTER.equals(s.settings.screenshotMode)) {
            out.add(general("screenshotMode", "Screenshots", "Choose when to take screenshots."));
        }
        return out;
    }

    /** One step and its actions. takenVariables are the Save as variable names used by the script's other steps. */
    public List<Problem> step(Step step, int stepNumber, Collection<String> takenVariables) {
        return step(step, stepNumber, takenVariables, true);
    }

    /** checkIdFormat is off for Run and Dry run: a saved ID like "main button" has always run, and still must. */
    private List<Problem> step(Step step, int stepNumber, Collection<String> takenVariables, boolean checkIdFormat) {
        List<Problem> out = new ArrayList<>();
        if (blank(step.name)) out.add(stepProblem(step, stepNumber, "name", "Name", "Give the step a name."));
        else if (step.name.trim().length() > MAX_NAME) out.add(stepProblem(step, stepNumber, "name", "Name", "The name is too long (120 characters at most)."));
        if (step.browser == null) {
            out.add(stepProblem(step, stepNumber, "browser", "Browser", "The browser settings are missing."));
        } else {
            if (step.browser.type == null || !ActionCatalog.BROWSERS.contains(step.browser.type)) {
                out.add(stepProblem(step, stepNumber, "browser.type", "Browser type", "Choose Chromium, Google Chrome or Microsoft Edge."));
            }
            if (step.browser.width < 200 || step.browser.width > 7680) {
                out.add(stepProblem(step, stepNumber, "browser.width", "Window width", "The window width must be between 200 and 7,680 px."));
            }
            if (step.browser.height < 200 || step.browser.height > 4320) {
                out.add(stepProblem(step, stepNumber, "browser.height", "Window height", "The window height must be between 200 and 4,320 px."));
            }
        }
        Set<String> seen = new HashSet<>(takenVariables);
        for (int i = 0; i < step.actions.size(); i++) {
            out.addAll(action(step, stepNumber, step.actions.get(i), i + 1, seen, checkIdFormat));
        }
        return out;
    }

    /** Every problem in a script, for Run and Dry run. */
    public List<Problem> whole(AutomationScript s) {
        List<Problem> out = new ArrayList<>(details(s));
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < s.steps.size(); i++) {
            out.addAll(step(s.steps.get(i), i + 1, seen, false));
            for (Action a : s.steps.get(i).actions) {
                String v = str(a.fields == null ? null : a.fields.get("saveAs"));
                if (!v.isEmpty()) seen.add(v);
            }
        }
        boolean anyEnabled = s.steps.stream().anyMatch(st -> st.enabled && st.actions.stream().anyMatch(a -> a.enabled));
        if (!anyEnabled) out.add(Problem.general("Add at least one action"));
        out.addAll(data(s.data));
        out.addAll(variables(s));
        return out;
    }

    // ------------------------------------------------------------------ variables and data

    /** Where a Save as variable name is saved, for the messages. */
    private record Saver(Step step, int stepNumber, int actionNumber, boolean runs, int position) {}

    /**
     * Every variable used by an action that will run must exist: a data column (and at least one data row), or a
     * Save as variable on an earlier action that runs. Earlier means in run order: setup steps first.
     */
    public static List<Problem> variables(AutomationScript s) {
        List<Problem> out = new ArrayList<>();
        DataTables data = s.data == null ? new DataTables() : s.data;
        int rows = data.permutations();
        Map<String, Saver> savers = new HashMap<>();
        int position = 0;
        for (Step st : RunEngine.inRunOrder(s)) {
            for (int i = 0; i < st.actions.size(); i++, position++) {
                Action a = st.actions.get(i);
                String v = str(a.fields == null ? null : a.fields.get("saveAs"));
                ActionType t = ActionCatalog.type(a.type);
                if (t != null && t.get() && !v.isEmpty()) {
                    Saver old = savers.get(v);
                    boolean runs = st.enabled && a.enabled;
                    if (old == null || (!old.runs() && runs)) savers.put(v, new Saver(st, s.steps.indexOf(st) + 1, i + 1, runs, position));
                }
            }
        }
        Set<String> available = new HashSet<>();
        position = 0;
        for (Step st : RunEngine.inRunOrder(s)) {
            int stepNumber = s.steps.indexOf(st) + 1;
            for (int i = 0; i < st.actions.size(); i++, position++) {
                Action a = st.actions.get(i);
                if (!st.enabled || !a.enabled) continue;
                ActionType t = ActionCatalog.type(a.type);
                for (Variables.Use u : Variables.uses(a)) {
                    Variables.Ref r = u.ref();
                    String why = switch (r.source()) {
                        case Variables.REQUEST -> dataProblem(data.request, "Request Data", r.name(), rows);
                        case Variables.EXPECTED -> dataProblem(data.expected, "Expected Data", r.name(), rows);
                        default -> varProblem(available, savers.get(r.name()), r.name(), position);
                    };
                    if (why != null) out.add(problem(st, stepNumber, a, i + 1, t, u.field(), u.label(), r.text() + " – " + why));
                }
                String v = str(a.fields == null ? null : a.fields.get("saveAs"));
                if (t != null && t.get() && !v.isEmpty()) available.add(v);
            }
        }
        return out;
    }

    private static String varProblem(Set<String> available, Saver sv, String name, int position) {
        if (available.contains(name)) return null;
        if (sv == null) return "no action saves a variable called " + name + ". Use Save as variable on a Get action before this one.";
        String where = "step " + sv.stepNumber() + " (" + sv.step().name + "), action " + sv.actionNumber();
        if (!sv.runs()) return "it is saved by " + where + ", which is disabled.";
        if (sv.position() >= position) return "it is only saved later, by " + where + ". Move that action before this one.";
        return "it is saved by " + where + ", which doesn't run before this action.";
    }

    private static String dataProblem(DataTable table, String tableName, String column, int rows) {
        if (table == null || !table.columns.contains(column)) return "there is no " + tableName + " column called " + column + ".";
        if (rows == 0) return "the data tables have no rows yet. Add a row under Data Sources on the SCRIPT tab.";
        return null;
    }

    /** The Data Sources tables. */
    public List<Problem> data(DataTables d) {
        List<Problem> out = new ArrayList<>();
        if (d == null) return out;
        table(d.request, "data.request", "Request Data", out);
        table(d.expected, "data.expected", "Expected Data", out);
        return out;
    }

    private static void table(DataTable t, String field, String label, List<Problem> out) {
        if (t == null) return;
        if (t.columns.size() > MAX_COLUMNS) out.add(general(field, label, label + " can have at most " + MAX_COLUMNS + " columns."));
        if (t.rows.size() > MAX_ROWS) out.add(general(field, label, label + " can have at most " + MAX_ROWS + " rows."));
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < t.columns.size(); i++) {
            String c = t.columns.get(i) == null ? "" : t.columns.get(i);
            if (c.isBlank()) out.add(general(field, label, label + ": column " + (i + 1) + " has no name."));
            else if (!VARIABLE.matcher(c).matches()) out.add(general(field, label, label + ": the column name '" + c + "' can only use letters, numbers and underscores (no spaces)."));
            else if (c.length() > 60) out.add(general(field, label, label + ": the column name " + c + " is too long (60 characters at most)."));
            else if (!seen.add(c.toLowerCase(Locale.ROOT))) out.add(general(field, label, label + ": there are two columns called " + c + "."));
        }
        for (int i = 0; i < t.rows.size(); i++) {
            List<String> r = t.rows.get(i);
            int n = r == null ? 0 : r.size();
            if (n != t.columns.size()) {
                out.add(general(field, label, label + ": row " + (i + 1) + " has " + n + " value" + (n == 1 ? "" : "s") + ", but there "
                        + (t.columns.size() == 1 ? "is 1 column." : "are " + t.columns.size() + " columns.")));
                continue;
            }
            for (String cell : r) {
                if (cell != null && cell.length() > MAX_CELL) {
                    out.add(general(field, label, label + ": a value in row " + (i + 1) + " is too long (" + String.format("%,d", MAX_CELL) + " characters at most)."));
                    break;
                }
            }
        }
    }

    private List<Problem> action(Step step, int stepNumber, Action a, int number, Set<String> seenVariables, boolean checkIdFormat) {
        List<Problem> out = new ArrayList<>();
        ActionType type = ActionCatalog.type(a.type);
        if (type == null) {
            out.add(problem(step, stepNumber, a, number, null, "type", "Action type", "Choose an action type."));
            return out;
        }
        if (!com.tcm.automation.WaitPolicy.usesBase(a)) {
            if (a.waitMs < AutomationSettings.MIN_WAIT_MS || a.waitMs > AutomationSettings.MAX_WAIT_MS) {
                out.add(problem(step, stepNumber, a, number, type, "waitMs", "Wait for", waitMessage()));
            }
        } else if (a.extraWaitMs < 0 || a.extraWaitMs > com.tcm.automation.WaitPolicy.MAX_EXTRA_MS) {
            out.add(problem(step, stepNumber, a, number, type, "extraWaitMs", "Extra wait",
                    "It must be between 0 and 300,000 ms. It's added to the 1-minute default."));
        }
        if ("required".equals(type.locator()) || ("optional".equals(type.locator()) && a.locator != null)) {
            locator(a.locator, checkIdFormat).forEach(p -> out.add(problem(step, stepNumber, a, number, type, p[0], p[1], p[2])));
        }
        if ("switch_frame".equals(a.type) && "locator".equals(str(a.fields == null ? null : a.fields.get("by"))) && a.locator == null) {
            out.add(problem(step, stepNumber, a, number, type, "locator.value", "How & where to find", "Say how to find the iFrame."));
        }
        if ("verify_download".equals(a.type) && "size_greater".equals(str(a.fields.get("check"))) && !str(a.fields.get("expected")).isEmpty()
                && !Variables.has(str(a.fields.get("expected"))) && !str(a.fields.get("expected")).matches("\\d+")) {
            out.add(problem(step, stepNumber, a, number, type, "expected", "Expected", "Enter the size as a whole number of bytes."));
        }
        if ("retry_block".equals(a.type)) {
            int after = step.actions.size() - number;
            Object c = a.fields == null ? null : a.fields.get("count");
            int wanted;
            try {
                wanted = c == null ? 0 : Integer.parseInt(c.toString().trim());
            } catch (NumberFormatException e) {
                wanted = 0;
            }
            if (wanted > after) out.add(problem(step, stepNumber, a, number, type, "count", "Actions in the block",
                    after == 0 ? "There are no actions after this one to repeat." : "There " + (after == 1 ? "is only 1 action" : "are only " + after + " actions") + " after this one."));
        }
        for (Field f : type.fields()) {
            if (!shown(f, a)) continue;
            Object value = a.fields == null ? null : a.fields.get(f.key());
            if ("locator".equals(f.kind())) {
                Locator nested = com.tcm.automation.model.Locators.of(value);
                if (nested == null) {
                    if (f.required()) out.add(problem(step, stepNumber, a, number, type, f.key() + ".value", f.label(), "Say how to find the element (" + f.label().toLowerCase() + ")."));
                } else {
                    for (String[] p : locator(nested, checkIdFormat)) {
                        out.add(problem(step, stepNumber, a, number, type, f.key() + p[0].substring("locator".length()), f.label() + " – " + p[1], p[2]));
                    }
                }
                continue;
            }
            if ("action".equals(f.kind())) {
                String id = str(value);
                Action ref = id.isEmpty() ? null : step.actions.stream().filter(x -> id.equals(x.id)).findFirst().orElse(null);
                ActionType refType = ref == null ? null : ActionCatalog.type(ref.type);
                String m = id.isEmpty() ? (f.required() ? "Choose the Get action to repeat." : null)
                        : ref == null ? "That action isn't in this step any more. Choose another one."
                        : ref == a ? "Choose another action, not this one."
                        : refType == null || !refType.get() ? "Choose a Get action (one that reads a value)." : null;
                if (m != null) out.add(problem(step, stepNumber, a, number, type, f.key(), f.label(), m));
                continue;
            }
            String message = field(f, value, a);
            if (message != null) out.add(problem(step, stepNumber, a, number, type, f.key(), f.label(), message));
        }
        String variable = str(a.fields == null ? null : a.fields.get("saveAs"));
        if (type.get() && !variable.isEmpty()) {
            if (!VARIABLE.matcher(variable).matches()) {
                out.add(problem(step, stepNumber, a, number, type, "saveAs", "Save as variable", "Use only letters, numbers and underscores."));
            } else if (!seenVariables.add(variable)) {
                out.add(problem(step, stepNumber, a, number, type, "saveAs", "Save as variable", "The name " + variable + " is already used in this script."));
            }
        }
        return out;
    }

    /** Whether a field applies, given showWhen, like "direction=down|up". */
    static boolean shown(Field f, Action a) {
        if (f.showWhen() == null || f.showWhen().isEmpty()) return true;
        String[] parts = f.showWhen().split("=", 2);
        Object current = a.fields == null ? null : a.fields.get(parts[0]);
        return List.of(parts[1].split("\\|")).contains(str(current));
    }

    /** The message for one field's value, or null if it's fine. */
    private String field(Field f, Object value, Action a) {
        String text = str(value);
        if (text.isEmpty()) {
            if ("multi".equals(f.kind()) || "switch".equals(f.kind())) return null;
            return f.required() ? "Enter " + f.label().toLowerCase() + "." : null;
        }
        // A variable's value is only known when the test runs; it's checked then
        if (Variables.has(text) && ("text".equals(f.kind()) || "textarea".equals(f.kind()) || "number".equals(f.kind()))) return null;
        switch (f.kind()) {
            case "number" -> {
                long n;
                try {
                    n = Long.parseLong(text);
                } catch (NumberFormatException e) {
                    return "Enter a whole number.";
                }
                if (f.min() != null && n < f.min()) return "It can't be less than " + f.min() + ".";
                if (f.max() != null && n > f.max()) return "It can't be more than " + f.max() + ".";
            }
            case "select" -> {
                if (f.options().stream().noneMatch(o -> o.value().equals(text))) return "Choose one of the options.";
            }
            case "multi" -> {
                if (value instanceof Collection<?> c) {
                    for (Object x : c) {
                        if (f.options().stream().noneMatch(o -> o.value().equals(str(x)))) return "Choose from the options.";
                    }
                } else return "Choose from the options.";
            }
            case "file" -> {
                if (text.startsWith(TestFiles.PREFIX)) {
                    if (text.length() == TestFiles.PREFIX.length()) return "Choose a file.";
                } else if (!files.names().contains(text)) return "Choose one of the sample files.";
            }
            default -> { }
        }
        if ("url".equals(f.key()) && "open_url".equals(a.type)) {
            String u = text.trim().toLowerCase();
            if (!(u.startsWith("http://") || u.startsWith("https://") || u.startsWith("/practice") || u.equals("about:blank"))) {
                return "Start the address with http://, https:// or /practice.";
            }
        }
        if ("expected".equals(f.key()) && "regex".equals(str(a.fields.get("mode")))) {
            try {
                Pattern.compile(text);
            } catch (PatternSyntaxException e) {
                return "This regex isn't valid: " + e.getDescription() + ".";
            }
        }
        if ("values".equals(f.key()) && "index".equals(str(a.fields.get("selectBy")))) {
            for (String line : text.split("\\R")) {
                if (!line.isBlank() && !line.trim().matches("\\d+")) return "An index is a whole number, counting from 0.";
            }
        }
        return null;
    }

    /** {field, label, message} for each problem with a locator. Public for the Object Bank, which uses the same rules. */
    public static List<String[]> locator(Locator l, boolean checkIdFormat) {
        List<String[]> out = new ArrayList<>();
        if (l == null) {
            out.add(new String[]{"locator.value", "How & where to find", "Say how to find the element."});
            return out;
        }
        if (ActionCatalog.LOCATOR_TYPES.stream().noneMatch(o -> o.value().equals(l.type))) {
            out.add(new String[]{"locator.type", "Locator type", "Choose how to find the element."});
            return out;
        }
        if ("object_bank".equals(l.type)) {
            // the item has its own locator; whether it still exists is checked by the script service and before a run
            if (blank(l.bankId)) out.add(new String[]{"locator.bankId", "Object Bank item", "Choose an item from the Object Bank."});
            return out;
        }
        if ("role".equals(l.type) && (l.role == null || !ActionCatalog.ROLES.contains(l.role))) {
            out.add(new String[]{"locator.role", "Role", "Choose a role."});
        }
        if (blank(l.value)) {
            out.add(new String[]{"locator.value", "Locator value", "Enter the locator value."});
        } else if (Variables.has(l.value)) {
            // checked when the test runs, once the value is known
        } else if ("xpath".equals(l.type)) {
            String m = xpathProblem(l.value);
            if (m != null) out.add(new String[]{"locator.value", "Locator value", m});
        } else if ("css".equals(l.type)) {
            String m = cssProblem(l.value);
            if (m != null) out.add(new String[]{"locator.value", "Locator value", m});
        } else if ("name".equals(l.type) || ("id".equals(l.type) && checkIdFormat)) {
            String m = plainValueProblem(l.type, l.value);
            if (m != null) out.add(new String[]{"locator.value", "Locator value", m});
        }
        for (String part : com.tcm.automation.runner.LocatorBuilder.framePath(l.inFrame)) {
            String m = Variables.has(part) ? null : cssProblem(part);
            if (m != null) { out.add(new String[]{"locator.inFrame", "Inside iFrame", m.replace("CSS selector", "iFrame selector")}); break; }
        }
        if (!ActionCatalog.PICKS.contains(l.pick == null ? "all" : l.pick)) {
            out.add(new String[]{"locator.pick", "Pick", "Choose all, first, last or nth."});
        } else if ("nth".equals(l.pick) && (l.nth == null || l.nth < 0)) {
            out.add(new String[]{"locator.nth", "Index", "Enter which one, counting from 0."});
        }
        return out;
    }

    /** For ID and Name the tester types only the id or name. Null when it's fine, or for any other locator type. */
    public static String plainValueProblem(String type, String value) {
        if (!"id".equals(type) && !"name".equals(type)) return null;
        String start = "id".equals(type) ? "For ID, type only the id" : "For Name, type only the name";
        if (value.startsWith("#")) return start + ", without #.";
        if (value.chars().anyMatch(Character::isWhitespace)) return start + ", without spaces.";
        return null;
    }

    /** Null when the XPath is fine. */
    public static String xpathProblem(String xpath) {
        String balance = balanceProblem(xpath, "XPath");
        if (balance != null) return balance;
        try {
            XPathFactory.newInstance().newXPath().compile(xpath);
            return null;
        } catch (XPathExpressionException | RuntimeException e) { // the parser can also crash on nonsense like ///
            Throwable c = e.getCause() == null ? e : e.getCause();
            String why = c instanceof RuntimeException || c.getMessage() == null ? "" : c.getMessage().replaceAll("^.*?:\\s*", "");
            return "This XPath isn't valid" + (why.isBlank() ? ". Check it against an example like //button[@id='save']." : ": " + why);
        }
    }

    /** A basic check; the page does the full check with the browser's own parser. Null when it looks fine. */
    public static String cssProblem(String css) {
        String balance = balanceProblem(css, "CSS selector");
        if (balance != null) return balance;
        String s = css.trim();
        if (s.endsWith(">") || s.endsWith("+") || s.endsWith("~") || s.endsWith(",")) {
            return "This CSS selector isn't valid: it ends with " + s.charAt(s.length() - 1) + ".";
        }
        if (s.startsWith("//") || s.startsWith("(//")) return "This looks like an XPath. Choose XPath as the locator type.";
        return null;
    }

    /** Checks quotes, square brackets and round brackets. */
    private static String balanceProblem(String s, String what) {
        char quote = 0;
        List<Character> open = new ArrayList<>();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (quote != 0) {
                if (c == quote) quote = 0;
                continue;
            }
            if (c == '\'' || c == '"') quote = c;
            else if (c == '[' || c == '(') open.add(c);
            else if (c == ']' || c == ')') {
                char want = c == ']' ? '[' : '(';
                if (open.isEmpty() || open.remove(open.size() - 1) != want) return "This " + what + " isn't valid: there's a " + c + " with nothing to close.";
            }
        }
        if (quote != 0) return "This " + what + " isn't valid: a quote is missing. Check the ' and \" marks.";
        if (!open.isEmpty()) return "This " + what + " isn't valid: a " + (open.get(open.size() - 1) == '[' ? "]" : ")") + " is missing.";
        return null;
    }

    private static Problem general(String field, String label, String message) {
        return new Problem(null, 0, null, null, 0, null, field, label, message);
    }

    private static Problem stepProblem(Step s, int number, String field, String label, String message) {
        return new Problem(s.id, number, s.name, null, 0, null, field, label, message);
    }

    private static Problem problem(Step s, int stepNumber, Action a, int number, ActionType type, String field, String label, String message) {
        return new Problem(s.id, stepNumber, s.name, a.id, number, type == null ? null : type.name(), field, label, message);
    }

    private static String waitMessage() {
        return "It must be between 100 and 300,000 ms.";
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    static String str(Object o) {
        if (o == null) return "";
        if (o instanceof Collection<?> c) return c.isEmpty() ? "" : c.toString();
        return o.toString().trim();
    }
}
