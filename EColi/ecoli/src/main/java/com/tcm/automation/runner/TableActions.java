package com.tcm.automation.runner;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.microsoft.playwright.Frame;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.options.WaitForSelectorState;
import com.tcm.automation.model.AutomationScript.Action;
import com.tcm.automation.model.Locators;

import java.text.Collator;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The Tables actions. The locator may point at the table or at anything inside it; the row and column the tester
 * chose decide what is read. Header names ignore sort arrows (▲ ▼ ↑ ↓) and extra spaces, so "Salary ▲" is "Salary".
 */
final class TableActions {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** Reads the table in the browser. Rows are the rows it shows (not header or footer rows), counted from 1. */
    private static final String READ = """
            (el, args) => {
              const norm = s => (s || '').replace(/[\\u25B2-\\u25BF\\u2191\\u2193\\u2195\\u21C5\\u2B06\\u2B07\\u23F6\\u23F7]/g, '').replace(/\\s+/g, ' ').trim();
              const sel = 'table, [role=table], [role=grid], [role=treegrid]';
              const table = el.closest(sel) || el.querySelector(sel);
              if (!table) return { error: 'notable' };
              const html = table.tagName === 'TABLE';
              const rows = html ? [...table.rows] : [...table.querySelectorAll('[role=row]')];
              const cells = r => html ? [...r.cells] : [...r.querySelectorAll('[role=cell],[role=gridcell],[role=columnheader],[role=rowheader]')];
              const section = r => r.parentElement ? r.parentElement.tagName : '';
              const isHead = r => section(r) === 'THEAD' || (cells(r).length > 0 && cells(r).every(c => c.tagName === 'TH' || c.getAttribute('role') === 'columnheader'));
              const shown = r => r.getClientRects().length > 0 && getComputedStyle(r).visibility !== 'hidden';
              const text = c => (c.innerText || c.textContent || '').replace(/\\s+/g, ' ').trim();
              const head = rows.find(isHead);
              const headers = head ? cells(head).map(c => norm(text(c))) : [];
              const body = rows.filter(r => !isHead(r) && section(r) !== 'TFOOT' && shown(r));
              const out = { headers, rowCount: body.length, colCount: headers.length || body.reduce((n, r) => Math.max(n, cells(r).length), 0) };
              let ri = -1, ci = -1;
              if (args.rowBy === 'text') {
                const want = (args.rowText || '').toLowerCase();
                ri = body.findIndex(r => text(r).toLowerCase().includes(want));
                if (ri < 0) return { ...out, error: 'norow' };
              } else if (args.row != null) {
                ri = args.row - 1;
                if (ri < 0 || ri >= body.length) return { ...out, error: 'rowrange' };
              }
              if (args.colBy === 'header') {
                const want = norm(args.header).toLowerCase();
                ci = headers.findIndex(h => h.toLowerCase() === want);
                if (ci < 0) return { ...out, error: 'nocol' };
              } else if (args.column != null) {
                ci = args.column - 1;
                if (ci < 0 || ci >= out.colCount) return { ...out, error: 'colrange' };
              }
              out.rowIndex = ri;
              out.colIndex = ci;
              if (ri >= 0) out.row = cells(body[ri]).map(text);
              if (ci >= 0) out.column = body.map(r => { const c = cells(r)[ci]; return c ? text(c) : ''; });
              if (ri >= 0 && ci >= 0) {
                const c = cells(body[ri])[ci];
                out.cell = c ? text(c) : '';
                if (args.mark && c) {
                  document.querySelectorAll('[data-sc-cell]').forEach(x => x.removeAttribute('data-sc-cell'));
                  c.setAttribute('data-sc-cell', args.mark);
                }
              }
              return out;
            }""";

    private final Frame frame;

    TableActions(Frame frame) {
        this.frame = frame;
    }

    String perform(Action a, Locator loc) {
        Locator table = loc.first();
        table.waitFor(new Locator.WaitForOptions().setState(WaitForSelectorState.ATTACHED).setTimeout(a.waitMs));
        Map<String, Object> args = new LinkedHashMap<>();
        boolean needsRow = List.of("table_row_data", "table_cell", "table_click_cell").contains(a.type);
        boolean needsCol = List.of("table_column_data", "table_cell", "table_click_cell", "table_verify_sort").contains(a.type);
        if ("table_find_row".equals(a.type)) {
            args.put("rowBy", "text");
            args.put("rowText", ActionPerformer.text(a, "rowText"));
        } else if (needsRow) {
            args.put("rowBy", ActionPerformer.text(a, "rowBy"));
            if ("text".equals(ActionPerformer.text(a, "rowBy"))) args.put("rowText", ActionPerformer.text(a, "rowText"));
            else args.put("row", whole(a, "row", "Row number"));
        }
        if (needsCol) {
            args.put("colBy", ActionPerformer.text(a, "colBy"));
            if ("number".equals(ActionPerformer.text(a, "colBy"))) args.put("column", whole(a, "column", "Column number"));
            else args.put("header", ActionPerformer.text(a, "header"));
        }
        String mark = "c" + System.nanoTime();
        if ("table_click_cell".equals(a.type)) args.put("mark", mark);
        @SuppressWarnings("unchecked")
        Map<String, Object> t = (Map<String, Object>) table.evaluate(READ, args, new Locator.EvaluateOptions().setTimeout(a.waitMs));
        problem(t, args);
        return switch (a.type) {
            case "table_headers" -> json(t.get("headers"));
            case "table_row_count" -> String.valueOf(((Number) t.get("rowCount")).intValue());
            case "table_column_count" -> String.valueOf(((Number) t.get("colCount")).intValue());
            case "table_row_data" -> json(rowObject(t));
            case "table_column_data" -> json(t.get("column"));
            case "table_cell" -> (String) t.get("cell");
            case "table_find_row" -> String.valueOf(((Number) t.get("rowIndex")).intValue() + 1);
            case "table_click_cell" -> { click(a, mark); yield null; }
            case "table_verify_sort" -> { verifySort(a, t); yield null; }
            default -> throw new IllegalArgumentException("Unknown table action: " + a.type);
        };
    }

    private void click(Action a, String mark) {
        Locator cell = frame.locator("[data-sc-cell='" + mark + "']");
        com.tcm.automation.model.AutomationScript.Locator inside = Locators.of(a.fields.get("inside"));
        Locator target = inside == null ? cell : LocatorBuilder.within(cell, inside);
        target.click(new Locator.ClickOptions().setTimeout(a.waitMs));
    }

    @SuppressWarnings("unchecked")
    private static Object rowObject(Map<String, Object> t) {
        List<String> headers = (List<String>) t.get("headers");
        List<String> row = (List<String>) t.get("row");
        if (headers == null || headers.size() != row.size()) return row;
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i < row.size(); i++) m.put(headers.get(i).isEmpty() ? "Column " + (i + 1) : headers.get(i), row.get(i));
        return m;
    }

    @SuppressWarnings("unchecked")
    private static void problem(Map<String, Object> t, Map<String, Object> args) {
        Object error = t.get("error");
        if (error == null) return;
        int rows = t.get("rowCount") instanceof Number n ? n.intValue() : 0;
        int cols = t.get("colCount") instanceof Number n ? n.intValue() : 0;
        List<String> headers = t.get("headers") instanceof List<?> l ? (List<String>) l : List.of();
        switch (error.toString()) {
            case "notable" -> throw new CheckFailed("The locator doesn't point to a table, or to anything inside one.", null, null,
                    "Point the locator at the <table> (or a cell in it).");
            case "norow" -> throw new CheckFailed("No row contains '" + args.get("rowText") + "' (the table shows " + rows + " row" + (rows == 1 ? "" : "s") + ").",
                    String.valueOf(args.get("rowText")), null, "The row may be on another page of the table, or the text may be different.");
            case "rowrange" -> throw new CheckFailed("Row " + args.get("row") + " doesn't exist: the table shows " + rows + " row" + (rows == 1 ? "" : "s") + ".");
            case "nocol" -> throw new CheckFailed("No column called '" + args.get("header") + "'. The columns are: " + String.join(", ", headers) + ".",
                    String.valueOf(args.get("header")), String.join(", ", headers), null);
            case "colrange" -> throw new CheckFailed("Column " + args.get("column") + " doesn't exist: the table has " + cols + " column" + (cols == 1 ? "" : "s") + ".");
            default -> throw new CheckFailed("The table couldn't be read.");
        }
    }

    @SuppressWarnings("unchecked")
    private static void verifySort(Action a, Map<String, Object> t) {
        List<String> values = (List<String>) t.get("column");
        String order = ActionPerformer.text(a, "order");
        String as = ActionPerformer.text(a, "compareAs");
        boolean not = Boolean.TRUE.equals(a.fields.get("not"));
        String column = "number".equals(ActionPerformer.text(a, "colBy")) ? "column " + ActionPerformer.text(a, "column") : "'" + ActionPerformer.text(a, "header") + "' column";
        String broken = sortProblem(values, "desc".equals(order), as);
        String want = "desc".equals(order) ? "descending" : "ascending";
        if ((broken == null) == not) {
            String reason = not ? "The " + column + " is in " + want + " order, but NOT was on." : "The " + column + " isn't in " + want + " order: " + broken;
            throw new CheckFailed(reason, (not ? "not " : "") + want, String.join(", ", values), null);
        }
    }

    /** Null when the values are in order; otherwise where they aren't. Also used by List Is Sorted. */
    static String sortProblem(List<String> values, boolean descending, String compareAs) {
        Collator text = Collator.getInstance(Locale.ENGLISH);
        text.setStrength(Collator.SECONDARY);
        for (int i = 1; i < values.size(); i++) {
            String prev = values.get(i - 1), cur = values.get(i);
            int c = switch (compareAs) {
                case "number" -> Double.compare(number(prev), number(cur));
                case "date" -> date(prev).compareTo(date(cur));
                default -> text.compare(prev, cur);
            };
            if (descending ? c < 0 : c > 0) return "row " + (i + 1) + " (" + cur + ") comes after row " + i + " (" + prev + ").";
        }
        return null;
    }

    /** "R 52,000.00" → 52000. */
    static double number(String s) {
        String clean = s == null ? "" : s.replaceAll("[^0-9.,\\-]", "").replace(",", "");
        try {
            return Double.parseDouble(clean);
        } catch (NumberFormatException e) {
            throw new CheckFailed("'" + s + "' isn't a number.");
        }
    }

    private static final List<DateTimeFormatter> DATES = List.of(DateTimeFormatter.ISO_LOCAL_DATE, DateTimeFormatter.ofPattern("d/M/uuuu"),
            DateTimeFormatter.ofPattern("d-M-uuuu"), DateTimeFormatter.ofPattern("d MMM uuuu", Locale.ENGLISH), DateTimeFormatter.ofPattern("d MMMM uuuu", Locale.ENGLISH),
            DateTimeFormatter.ofPattern("MMM d, uuuu", Locale.ENGLISH), DateTimeFormatter.ofPattern("uuuu/M/d"));

    static LocalDate date(String s) {
        String v = s == null ? "" : s.trim();
        for (DateTimeFormatter f : DATES) {
            try {
                return LocalDate.parse(v, f);
            } catch (DateTimeParseException ignored) { }
        }
        throw new CheckFailed("'" + s + "' couldn't be read as a date. Use a date like 2026-11-14 or 14/11/2026.");
    }

    private static int whole(Action a, String key, String label) {
        try {
            return Integer.parseInt(ActionPerformer.text(a, key).trim());
        } catch (NumberFormatException e) {
            throw new CheckFailed(label + " '" + ActionPerformer.text(a, key) + "' isn't a whole number.");
        }
    }

    static String json(Object o) {
        try {
            return JSON.writeValueAsString(o);
        } catch (JsonProcessingException e) {
            return String.valueOf(o);
        }
    }

    /** A list from a variable: JSON like ["a","b"], or one item per line. */
    static List<String> list(String s) {
        List<String> out = new ArrayList<>();
        String v = s == null ? "" : s.trim();
        if (v.startsWith("[")) {
            try {
                for (Object o : JSON.readValue(v, List.class)) out.add(String.valueOf(o));
                return out;
            } catch (JsonProcessingException ignored) { } // not JSON after all: read it line by line
        }
        for (String line : v.split("\\R")) if (!line.isBlank()) out.add(line.trim());
        return out;
    }
}
