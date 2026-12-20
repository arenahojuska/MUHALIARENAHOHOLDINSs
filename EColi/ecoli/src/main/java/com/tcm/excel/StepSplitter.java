package com.tcm.excel;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Splits a single cell of steps into separate steps. Handles:
 *   - one step per line ("1. Open site\n2. Log in", or plain lines, or "- bullets")
 *   - numbered steps on one line ("1. Open site. 2. Log in. 3. Click Save.")
 * Numbers must run 1, 2, 3... in order, so values like "R150.00" or "qty 8." are not split.
 */
public final class StepSplitter {

    private StepSplitter() {}

    /** "1." "2)" "Step 3:" "Step 4" (the word "Step" makes the punctuation optional), or a bullet. */
    private static final Pattern LINE_MARKER = Pattern.compile(
            "^\\s*(?:step\\s*\\d{1,3}\\s*[.):-]?(?=\\s|$)|\\d{1,3}\\s*[.):-]|[-*•▪–])\\s*", Pattern.CASE_INSENSITIVE);

    /** A number inside a line: "1. " "2) ", or "Step 3: " / "Step 3 ". */
    private static final Pattern INLINE_MARKER = Pattern.compile(
            "(?:^|(?<=[\\s;,]))(?:step\\s*(\\d{1,3})\\s*[.):-]?|(\\d{1,3})\\s*[.)])\\s+", Pattern.CASE_INSENSITIVE);

    /** "Step 3:" or "Step 3 -" anywhere in a cell, used to match expected results to their steps. */
    private static final Pattern STEP_LABEL = Pattern.compile(
            "(?:^|(?<=[\\s;,.]))step\\s*(\\d{1,3})\\s*[.):-]?\\s+", Pattern.CASE_INSENSITIVE);

    public static List<String> split(String text) {
        List<String> out = new ArrayList<>();
        if (text == null || text.isBlank()) return out;

        List<String> lines = new ArrayList<>();
        for (String l : text.split("\n")) if (!l.isBlank()) lines.add(l.trim());

        if (lines.size() > 1) {
            boolean anyMarked = lines.stream().anyMatch(l -> LINE_MARKER.matcher(l).find());
            for (String line : lines) {
                Matcher m = LINE_MARKER.matcher(line);
                boolean marked = m.find();
                String clean = marked ? line.substring(m.end()).trim() : line;
                if (anyMarked && !marked && !out.isEmpty()) {
                    // Wrapped text that belongs to the previous numbered step.
                    out.set(out.size() - 1, out.get(out.size() - 1) + " " + clean);
                } else if (!clean.isEmpty()) {
                    out.add(clean);
                }
            }
            return out;
        }

        return splitInline(lines.get(0));
    }

    /**
     * Text labelled with step numbers, such as "Step 2: dialog closes. Step 5: file downloads.", as
     * step number → text. The numbers must go up but may skip steps. Text before the first label is
     * returned under 0. Returns an empty map when there are no "Step N" labels.
     */
    public static java.util.Map<Integer, String> byStepNumber(String text) {
        java.util.Map<Integer, String> out = new java.util.LinkedHashMap<>();
        if (text == null || text.isBlank()) return out;
        Matcher m = STEP_LABEL.matcher(text);
        List<int[]> marks = new ArrayList<>(); // [number, labelStart, textStart]
        int last = 0;
        while (m.find()) {
            int n = Integer.parseInt(m.group(1));
            if (n > last) { marks.add(new int[]{n, m.start(), m.end()}); last = n; }
        }
        if (marks.isEmpty()) return out;
        String before = text.substring(0, marks.get(0)[1]).trim();
        if (!before.isEmpty()) out.put(0, before);
        for (int i = 0; i < marks.size(); i++) {
            int end = i + 1 < marks.size() ? marks.get(i + 1)[1] : text.length();
            String part = text.substring(marks.get(i)[2], end).trim();
            if (!part.isEmpty()) out.put(marks.get(i)[0], part);
        }
        return out;
    }

    private static List<String> splitInline(String line) {
        List<int[]> markers = new ArrayList<>(); // [markerStart, textStart]
        Matcher m = INLINE_MARKER.matcher(line);
        int expect = 1;
        while (m.find()) {
            int n = Integer.parseInt(m.group(1) != null ? m.group(1) : m.group(2));
            if (n == expect) {
                markers.add(new int[]{m.start(), m.end()});
                expect++;
            }
        }
        List<String> out = new ArrayList<>();
        if (markers.size() < 2) {
            out.add(TestCaseExtractor.stripNumbering(line));
            return out;
        }
        String before = line.substring(0, markers.get(0)[0]).trim();
        for (int i = 0; i < markers.size(); i++) {
            int start = markers.get(i)[1];
            int end = i + 1 < markers.size() ? markers.get(i + 1)[0] : line.length();
            String step = line.substring(start, end).trim();
            if (i == 0 && !before.isEmpty()) step = before + " " + step;
            if (!step.isEmpty()) out.add(step);
        }
        return out;
    }
}
