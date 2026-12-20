package com.tcm.excel;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads the tables of an HTML page (for example a test case report exported from another tool) as
 * rows of text, the same shape WorkbookReader gives for a spreadsheet, so TestCaseExtractor can find
 * the test cases in it. Each &lt;table&gt; becomes one "sheet". Line breaks (&lt;br&gt;, paragraphs,
 * list items) are kept as new lines, so "Step 1 ...&lt;br&gt;Step 2 ..." still splits into steps.
 */
public class HtmlTableReader {

    private static final int F = Pattern.CASE_INSENSITIVE | Pattern.DOTALL;
    private static final Pattern DROP = Pattern.compile("<!--.*?-->|<(script|style|template|noscript)\\b[^>]*>.*?</\\1\\s*>", F);
    private static final Pattern TABLE = Pattern.compile("<table\\b[^>]*>(.*?)</table\\s*>", F);
    private static final Pattern CAPTION = Pattern.compile("<caption\\b[^>]*>(.*?)</caption\\s*>", F);
    private static final Pattern TITLE = Pattern.compile("<title\\b[^>]*>(.*?)</title\\s*>", F);
    private static final Pattern ROW = Pattern.compile("<tr\\b[^>]*>(.*?)(?=<tr\\b|</table|</tbody|</thead|</tfoot|$)", F);
    private static final Pattern CELL = Pattern.compile("<(td|th)\\b([^>]*)>(.*?)(?=<td\\b|<th\\b|</tr|$)", F);
    private static final Pattern COLSPAN = Pattern.compile("colspan\\s*=\\s*[\"']?(\\d{1,2})", F);
    private static final Pattern LINE_BREAK = Pattern.compile("<br\\s*/?>|</(p|div|li|h[1-6])\\s*>|<li\\b[^>]*>", F);
    private static final Pattern TAG = Pattern.compile("<[^>]*>");
    private static final Pattern ENTITY = Pattern.compile("&(#x[0-9a-fA-F]{1,6}|#\\d{1,7}|[a-zA-Z]{2,8});");

    private static final Map<String, String> NAMED = Map.ofEntries(
            Map.entry("amp", "&"), Map.entry("lt", "<"), Map.entry("gt", ">"), Map.entry("quot", "\""),
            Map.entry("apos", "'"), Map.entry("nbsp", " "), Map.entry("mdash", "—"), Map.entry("ndash", "–"),
            Map.entry("hellip", "…"), Map.entry("lsquo", "‘"), Map.entry("rsquo", "’"), Map.entry("ldquo", "“"),
            Map.entry("rdquo", "”"), Map.entry("bull", "•"), Map.entry("middot", "·"), Map.entry("copy", "©"),
            Map.entry("reg", "®"), Map.entry("trade", "™"), Map.entry("times", "×"), Map.entry("rarr", "→"),
            Map.entry("larr", "←"), Map.entry("laquo", "«"), Map.entry("raquo", "»"), Map.entry("deg", "°"));

    public List<SheetData> read(byte[] html) {
        String page = DROP.matcher(new String(html, StandardCharsets.UTF_8)).replaceAll(" ");
        String title = firstText(TITLE, page);
        List<SheetData> sheets = new ArrayList<>();
        Matcher t = TABLE.matcher(page);
        int n = 0;
        while (t.find()) {
            n++;
            String body = t.group(1);
            List<List<String>> rows = new ArrayList<>();
            Matcher r = ROW.matcher(body);
            while (r.find()) {
                List<String> cells = new ArrayList<>();
                Matcher c = CELL.matcher(r.group(1));
                while (c.find()) {
                    String text = cellText(c.group(3));
                    cells.add(text);
                    Matcher span = COLSPAN.matcher(c.group(2));
                    int extra = span.find() ? Math.min(Integer.parseInt(span.group(1)), 50) - 1 : 0;
                    for (int i = 0; i < extra; i++) cells.add("");
                }
                if (!cells.isEmpty()) rows.add(cells);
            }
            if (rows.isEmpty()) continue;
            String caption = firstText(CAPTION, body);
            String name = caption != null ? caption : title != null ? title : "Table";
            if (n > 1 || caption == null && hasMoreTables(page, t.end())) name = name + " (" + n + ")";
            sheets.add(new SheetData(shorten(name), rows));
        }
        return sheets;
    }

    private static boolean hasMoreTables(String page, int from) {
        return TABLE.matcher(page).region(from, page.length()).find();
    }

    private static String firstText(Pattern p, String s) {
        Matcher m = p.matcher(s);
        if (!m.find()) return null;
        String text = cellText(m.group(1)).replace('\n', ' ').trim();
        return text.isEmpty() ? null : text;
    }

    /** Visible text of any piece of HTML, with line breaks kept and entities decoded. */
    public static String textOf(String html) {
        return cellText(html);
    }

    /** Visible text of a cell, with line breaks kept. A cell holding only a dash means "nothing". */
    static String cellText(String html) {
        String s = LINE_BREAK.matcher(html).replaceAll("\n");
        s = TAG.matcher(s).replaceAll("");
        s = decode(s);
        StringBuilder out = new StringBuilder();
        for (String line : s.split("\n")) {
            String clean = line.replace('\u00A0', ' ').replaceAll("[ \\t\\r\\f]+", " ").trim();
            if (clean.isEmpty()) continue;
            if (out.length() > 0) out.append('\n');
            out.append(clean);
        }
        String text = out.toString();
        return text.matches("[—–\\-]+") ? "" : text;
    }

    static String decode(String s) {
        Matcher m = ENTITY.matcher(s);
        StringBuilder b = new StringBuilder();
        while (m.find()) {
            String e = m.group(1), rep;
            try {
                if (e.startsWith("#x") || e.startsWith("#X")) rep = new String(Character.toChars(Integer.parseInt(e.substring(2), 16)));
                else if (e.startsWith("#")) rep = new String(Character.toChars(Integer.parseInt(e.substring(1))));
                else rep = NAMED.getOrDefault(e.toLowerCase(), m.group());
            } catch (IllegalArgumentException ex) {
                rep = m.group();
            }
            m.appendReplacement(b, Matcher.quoteReplacement(rep));
        }
        m.appendTail(b);
        return b.toString();
    }

    private static String shorten(String s) {
        return s.length() > 80 ? s.substring(0, 80).trim() : s;
    }
}
