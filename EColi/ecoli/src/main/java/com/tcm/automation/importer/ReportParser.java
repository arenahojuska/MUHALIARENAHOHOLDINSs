package com.tcm.automation.importer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tcm.automation.service.ValidationException;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads a TestFlow Report Steps report. JSON and HTML are exact (the HTML carries the same JSON in a script block).
 * A PDF is read from its text with PDFBox: screenshots, print headers and footers are left out, and an XPath or
 * value wrapped over several lines is joined back together. No AI is used here.
 */
public class ReportParser {

    public static final String FORMAT = "testflow-report-steps";
    public static final long MAX_BYTES = 20L * 1024 * 1024;
    public static final int MAX_PAGES = 60;

    public static final String NO_TEXT = "This PDF has no readable text. Save the report again with 'Print / Save as PDF', or upload the report's JSON.";

    /** The report's action labels and the actionType the JSON uses for each. */
    public static final Map<String, String> LABELS = labels();

    private static Map<String, String> labels() {
        Map<String, String> m = new LinkedHashMap<>();
        String[][] pairs = {
                {"Open URL", "open"}, {"Page changed", "navigate"}, {"Click", "click"}, {"Double click", "dblclick"},
                {"Right click", "rclick"}, {"Hover", "hover"}, {"Type", "type"}, {"Clear field", "clear"},
                {"Press key", "key"}, {"Select option", "select"}, {"Tick checkbox", "check"}, {"Untick checkbox", "uncheck"},
                {"Choose radio", "radio"}, {"Switch", "toggle"}, {"Pick date", "date"}, {"Move slider", "slider"},
                {"Upload file", "upload"}, {"Scroll", "scroll"}, {"Drag and drop", "drag"}, {"Enter iframe", "frame"},
                {"Leave iframe", "frameout"}, {"New tab", "tab"}, {"Switch tab", "tabswitch"}, {"Tab closed", "tabclose"},
                {"Browser dialog", "alert"}, {"Back", "back"}, {"Forward", "forward"}, {"Reload", "reload"},
                {"Copy text", "copy"}, {"Paste", "paste"}, {"Note", "note"}, {"Interact", "interact"},
        };
        for (String[] p : pairs) m.put(p[0], p[1]);
        return m;
    }

    /** Labels longest first, so "Switch tab" wins over "Switch". */
    private static final List<String> LABELS_LONGEST_FIRST = LABELS.keySet().stream()
            .sorted(Comparator.comparingInt(String::length).reversed()).toList();

    private final ObjectMapper mapper;

    public ReportParser(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    /** Reads the file by its type (.pdf, .json or .html/.htm). Problems come back as a ValidationException with a clear message. */
    public Report parse(String fileName, byte[] bytes) {
        String name = fileName == null ? "" : fileName.trim();
        String lower = name.toLowerCase(Locale.ROOT);
        if (bytes == null || bytes.length == 0) throw new ValidationException(name + " is empty. Choose the report's PDF, JSON or HTML file.");
        if (bytes.length > MAX_BYTES) {
            throw new ValidationException(String.format(Locale.ROOT, "%s is %.1f MB. Reports can be 20 MB at most.", name, bytes.length / 1048576.0));
        }
        Report r;
        if (lower.endsWith(".pdf")) r = pdf(bytes);
        else if (lower.endsWith(".json")) r = json(new String(bytes, StandardCharsets.UTF_8));
        else if (lower.endsWith(".html") || lower.endsWith(".htm")) r = html(new String(bytes, StandardCharsets.UTF_8));
        else throw new ValidationException(name + " isn't a report file. Upload the TestFlow Report Steps report as a .pdf, .json or .html file.");
        r.fileName = name;
        if (r.steps.isEmpty()) throw new ValidationException("No steps were found in " + name + ". Check it is a TestFlow Report Steps report with at least one step.");
        return r;
    }

    // ------------------------------------------------------------------ JSON and HTML

    public Report json(String text) {
        JsonNode root;
        try {
            root = mapper.readTree(text);
        } catch (IOException e) {
            throw new ValidationException("This JSON file can't be read. Export the report again from TestFlow Report Steps and upload that file.");
        }
        if (root == null || !root.isObject() || !FORMAT.equals(root.path("format").asText())) {
            throw new ValidationException("This JSON isn't a TestFlow Report Steps export. Export the report from the extension (format \"testflow-report-steps\") and upload that file.");
        }
        int version = root.path("version").asInt(-1);
        if (version != 1) {
            throw new ValidationException("This report uses format version " + (version < 0 ? "?" : version)
                    + ", and StepCraft can only import version 1. Export it again, or upload the PDF.");
        }
        Report r = new Report();
        r.format = "json";
        JsonNode s = root.path("session");
        r.sessionName = textOrNull(s.path("name"));
        r.browser = textOrNull(s.path("browser"));
        r.window = textOrNull(s.path("window"));
        r.declaredSteps = s.path("stepCount").asInt(0);
        Map<String, JsonNode> pages = new LinkedHashMap<>();
        for (JsonNode p : root.path("pages")) pages.put(p.path("id").asText(), p);
        String lastPage = null;
        Report.Group g = null;
        for (JsonNode n : root.path("steps")) {
            String pageId = n.path("pageId").asText("");
            if (g == null || !pageId.equals(lastPage)) {
                JsonNode p = pages.get(pageId);
                g = new Report.Group(r.groups.size() + 1, p == null ? "Page" : p.path("title").asText("Page"), p == null ? null : textOrNull(p.path("url")));
                r.groups.add(g);
                lastPage = pageId;
            }
            Report.Step st = new Report.Step();
            st.number = n.path("number").asInt(r.steps.size() + 1);
            st.group = g.index;
            st.label = textOrNull(n.path("action"));
            st.actionType = typeOf(textOrNull(n.path("actionType")), st.label);
            st.description = textOrNull(n.path("description"));
            st.xpath = textOrNull(n.path("xpath"));
            st.value = textOrNull(n.path("value"));
            st.note = textOrNull(n.path("note"));
            st.time = textOrNull(n.path("time"));
            g.steps.add(st);
            r.steps.add(st);
        }
        return r;
    }

    private static final Pattern DATA_BLOCK = Pattern.compile(
            "<script\\b[^>]*\\bid\\s*=\\s*[\"']tf-report-data[\"'][^>]*>(.*?)</script>", Pattern.DOTALL | Pattern.CASE_INSENSITIVE);

    public Report html(String text) {
        Matcher m = DATA_BLOCK.matcher(text);
        if (!m.find()) {
            throw new ValidationException("This HTML file has no report data in it (the tf-report-data block is missing). "
                    + "Save the report again from TestFlow Report Steps, or upload its JSON or PDF.");
        }
        Report r = json(m.group(1).trim());
        r.format = "html";
        return r;
    }

    private static String typeOf(String actionType, String label) {
        if (actionType != null && !actionType.isBlank()) {
            String t = actionType.trim().toLowerCase(Locale.ROOT);
            return "info".equals(t) ? "note" : t;
        }
        if (label == null) return "unknown";
        if ("Info".equalsIgnoreCase(label.trim())) return "note";
        return LABELS.getOrDefault(label.trim(), "unknown");
    }

    private static String textOrNull(JsonNode n) {
        return n == null || n.isNull() || n.isMissingNode() ? null : n.asText();
    }

    // ------------------------------------------------------------------ PDF

    public Report pdf(byte[] bytes) {
        String text;
        try (PDDocument d = PDDocument.load(bytes)) {
            if (d.isEncrypted()) throw new ValidationException("This PDF is password-protected. Save the report again with 'Print / Save as PDF' without a password.");
            if (d.getNumberOfPages() > MAX_PAGES) {
                throw new ValidationException("This PDF has " + d.getNumberOfPages() + " pages. Reports can be " + MAX_PAGES
                        + " pages at most – split the recording, or upload the report's JSON.");
            }
            PDFTextStripper s = new PDFTextStripper();
            s.setSortByPosition(true);
            text = s.getText(d);
        } catch (IOException e) {
            throw new ValidationException("This file can't be opened as a PDF. Save the report again with 'Print / Save as PDF', or upload the report's JSON.");
        }
        if (text.replaceAll("\\s+", "").length() < 20) throw new ValidationException(NO_TEXT);
        return pdfText(text);
    }

    private static final Pattern TIME6 = Pattern.compile("^(\\d{2})(\\d{2})(\\d{2})$");
    private static final Pattern TIME = Pattern.compile("^\\d{1,2}:\\d{2}:\\d{2}$");
    private static final Pattern OFFSET = Pattern.compile("^\\+\\d+:\\d{2}(:\\d{2})?$");
    private static final Pattern PRINT_HEADER = Pattern.compile("^\\d{1,2}/\\d{1,2}/\\d{2,4},? \\d{1,2}:\\d{2}( ?[AP]M)?\\s+.*$");
    private static final Pattern PRINT_FOOTER = Pattern.compile("^\\S+://\\S*\\s+\\d+/\\d+$");
    private static final Pattern SCREENSHOT = Pattern.compile("^Screenshot\\s*·\\s*step\\s+\\d+.*$");
    private static final Pattern URL_START = Pattern.compile("^(https?|file|about|chrome|data|ftp)[:].*", Pattern.CASE_INSENSITIVE);
    private static final Pattern STEPS_COUNT = Pattern.compile("^(\\d+)\\s+(\\d+)$");
    private static final List<String> FIELDS = List.of("XPath", "Value", "Note", "Info");

    private enum Mode { HEADER, BETWEEN, STEP, FIELD, SKIP }

    /** Reads the text PDFBox extracted from a report PDF. */
    public Report pdfText(String raw) {
        List<String> lines = new ArrayList<>();
        for (String l : raw.replace("\r", "").split("\n")) {
            String t = l.strip();
            if (t.isEmpty()) continue;
            if (PRINT_HEADER.matcher(t).matches() && t.contains("TestFlow Report Steps")) continue;
            if (PRINT_FOOTER.matcher(t).matches()) continue;
            lines.add(t);
        }
        Report r = new Report();
        r.format = "pdf";
        r.sourceText = String.join("\n", lines);
        if (lines.stream().noneMatch(l -> l.contains("TestFlow Report Steps"))) {
            throw new ValidationException("This PDF isn't a TestFlow Report Steps report. Upload the PDF the extension saved with 'Print / Save as PDF'.");
        }
        Mode mode = Mode.HEADER;
        Report.Step step = null;
        String field = null;
        StringBuilder fieldText = null;
        Report.Group group = null;
        int expected = 1;
        boolean sawTitle = false;
        for (int i = 0; i < lines.size(); i++) {
            String l = lines.get(i);
            if (l.startsWith("Generated by TestFlow Report Steps")) {
                if (step != null) finishField(step, field, fieldText);
                break;
            }
            if (mode == Mode.HEADER) {
                if (!sawTitle && l.equals("TestFlow Report Steps")) {
                    sawTitle = true;
                    if (i + 1 < lines.size()) r.sessionName = lines.get(i + 1);
                    continue;
                }
                if (l.equals("Steps Pages visited") && i + 1 < lines.size()) {
                    Matcher c = STEPS_COUNT.matcher(lines.get(i + 1));
                    if (c.matches()) r.declaredSteps = Integer.parseInt(c.group(1));
                    continue;
                }
                if (l.equals("Browser Window") && i + 1 < lines.size()) {
                    String b = lines.get(i + 1);
                    Matcher w = Pattern.compile("^(.*?)\\s+(\\d{3,5})\\s*\\D?\\s*(\\d{3,5})$").matcher(b);
                    if (w.matches()) {
                        r.browser = w.group(1).replace(" · ", " ").trim();
                        r.window = w.group(2) + "x" + w.group(3);
                    }
                    i++;
                    mode = Mode.BETWEEN;
                    continue;
                }
                if (pageHeaderAt(lines, i)) mode = Mode.BETWEEN; // a report without the usual summary
                else continue;
            }
            // a new step?
            Report.Step next = stepStart(l, expected);
            if (next != null) {
                if (step != null) finishField(step, field, fieldText);
                field = null;
                fieldText = null;
                if (group == null) {
                    group = new Report.Group(1, "Page", null);
                    r.groups.add(group);
                }
                next.group = group.index;
                group.steps.add(next);
                r.steps.add(next);
                step = next;
                expected = next.number + 1;
                mode = Mode.STEP;
                continue;
            }
            if (mode == Mode.STEP) {
                if (FIELDS.contains(l)) {
                    field = l;
                    fieldText = new StringBuilder();
                    mode = Mode.FIELD;
                    if (i + 1 < lines.size()) fieldText.append(lines.get(++i)); // a field always has a first line, even if it looks like a time
                    continue;
                }
                if (isTime(l)) {
                    step.time = time(l);
                    mode = Mode.BETWEEN;
                    continue;
                }
                step.description = step.description == null ? l : step.description + " " + l;
                continue;
            }
            if (mode == Mode.FIELD) {
                if (FIELDS.contains(l)) {
                    finishField(step, field, fieldText);
                    field = l;
                    fieldText = new StringBuilder();
                    if (i + 1 < lines.size()) fieldText.append(lines.get(++i));
                    continue;
                }
                if (isTime(l)) {
                    finishField(step, field, fieldText);
                    field = null;
                    fieldText = null;
                    step.time = time(l);
                    mode = Mode.BETWEEN;
                    continue;
                }
                fieldText.append(l); // wrapped line: joined with nothing, as the report breaks long values anywhere
                continue;
            }
            // BETWEEN or SKIP: offsets, screenshots and their labels, or a page header
            if (OFFSET.matcher(timeText(l)).matches()) continue;
            if (SCREENSHOT.matcher(l).matches()) {
                mode = Mode.SKIP;
                continue;
            }
            if (pageHeaderAt(lines, i)) {
                StringBuilder url = new StringBuilder(lines.get(i + 1));
                int j = i + 2;
                while (j < lines.size() && stepStart(lines.get(j), expected) == null && !lines.get(j).contains(" ") && !SCREENSHOT.matcher(lines.get(j)).matches()) {
                    url.append(lines.get(j));
                    j++;
                }
                group = new Report.Group(r.groups.size() + 1, l, url.toString());
                r.groups.add(group);
                i = j - 1;
                mode = Mode.BETWEEN;
            }
            // anything else between steps is a screenshot label: left out
        }
        if (r.declaredSteps > 0 && r.declaredSteps != r.steps.size()) {
            r.notes.add("The report says it has " + r.declaredSteps + " steps, but " + r.steps.size() + " could be read from the PDF.");
        }
        return r;
    }

    /** A page title line followed by its address. */
    private boolean pageHeaderAt(List<String> lines, int i) {
        return i + 1 < lines.size() && !URL_START.matcher(lines.get(i)).matches() && URL_START.matcher(lines.get(i + 1)).matches()
                && !FIELDS.contains(lines.get(i)) && stepStart(lines.get(i), Integer.MIN_VALUE) == null;
    }

    /**
     * "12 Select option Chose a leave type" → a step. The number must be the next one expected (or any number when
     * expected is MIN_VALUE), which stops a screenshot label like "15 working days" being read as a step.
     */
    private Report.Step stepStart(String l, int expected) {
        int space = l.indexOf(' ');
        if (space < 1) return null;
        String num = l.substring(0, space);
        if (!num.chars().allMatch(Character::isDigit) || num.length() > 4) return null;
        int n = Integer.parseInt(num);
        if (expected != Integer.MIN_VALUE && n != expected) return null;
        String rest = l.substring(space + 1);
        for (String label : LABELS_LONGEST_FIRST) {
            if (rest.equals(label) || rest.startsWith(label + " ")) {
                Report.Step s = new Report.Step();
                s.number = n;
                s.label = label;
                s.actionType = LABELS.get(label);
                String d = rest.substring(label.length()).strip();
                s.description = d.isEmpty() ? null : d;
                return s;
            }
        }
        return null;
    }

    /** Some PDFs draw the ":" of a time with a private font character, so 18:02:11 comes out as 18\uE09202\uE09211 (or 180211). */
    private static String timeText(String l) {
        return l.replaceAll("[\\uE000-\\uF8FF]", "");
    }

    private static boolean isTime(String l) {
        String t = timeText(l);
        return TIME6.matcher(t).matches() || TIME.matcher(t).matches();
    }

    private static String time(String l) {
        String t = timeText(l);
        Matcher m = TIME6.matcher(t);
        return m.matches() ? m.group(1) + ":" + m.group(2) + ":" + m.group(3) : t;
    }

    /** True when the PDF lost a character here (a private font character or the replacement character), so it can't be trusted as exact. */
    public static boolean lostCharacters(String s) {
        return s != null && s.chars().anyMatch(c -> (c >= 0xE000 && c <= 0xF8FF) || c == 0xFFFD);
    }

    private static void finishField(Report.Step s, String field, StringBuilder text) {
        if (field == null || text == null) return;
        String v = text.toString();
        switch (field) {
            case "XPath" -> s.xpath = v;
            case "Value" -> s.value = v;
            default -> s.note = s.note == null ? v : s.note + " · " + v; // Note and Info
        }
    }

    // ------------------------------------------------------------------ descriptions

    /** PDF text loses some characters (a closing quote comes out as ˮ). Only used on descriptions, never on XPaths or values. */
    public static String normaliseDescription(String d) {
        if (d == null) return null;
        return d.replace('\u02EE', '\u201D').replace('\u02BA', '\u201D').replace('\u02BB', '\u2018').replace('\u02BC', '\u2019')
                .replace('\u00A0', ' ').replaceAll("\\s{2,}", " ").trim();
    }
}
