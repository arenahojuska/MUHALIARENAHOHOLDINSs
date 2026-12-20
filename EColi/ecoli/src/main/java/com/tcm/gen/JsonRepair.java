package com.tcm.gen;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Turns a broken JSON answer from the model into valid JSON by CUTTING and CLOSING only – it never adds data:
 * removes ``` fences and any text around the JSON, removes trailing commas, and if the answer was cut off, drops the
 * last unfinished list item (a whole test case, not half of one) and closes the open brackets.
 * Returns null when nothing usable is left.
 */
public final class JsonRepair {

    private static final Pattern FENCE = Pattern.compile("```(?:json)?", Pattern.CASE_INSENSITIVE);
    private static final Pattern TRAILING_COMMA = Pattern.compile(",(\\s*[}\\]])");
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private JsonRepair() {}

    /** An open bracket: the character that closes it, and whether it is an item of a list. */
    private record Open(char closer, boolean listItem) {}

    /** The repaired JSON (an object or an array), or null. */
    public static JsonNode repair(String raw) {
        if (raw == null) return null;
        String s = FENCE.matcher(raw).replaceAll("");
        int start = firstOpen(s);
        if (start < 0) return null;
        s = s.substring(start);

        List<Integer> cutAt = new ArrayList<>();       // how much of the text to keep…
        List<String> cutClosers = new ArrayList<>();   // …and the brackets that then need closing
        Deque<Open> open = new ArrayDeque<>();
        boolean inString = false, escaped = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (inString) {
                if (escaped) escaped = false;
                else if (c == '\\') escaped = true;
                else if (c == '"') inString = false;
                continue;
            }
            switch (c) {
                case '"' -> inString = true;
                case '{', '[' -> {
                    boolean item = !open.isEmpty() && open.peek().closer() == ']';
                    open.push(new Open(c == '{' ? '}' : ']', item));
                    if (safe(open)) { cutAt.add(i + 1); cutClosers.add(closers(open)); }
                }
                case '}', ']' -> {
                    if (open.isEmpty() || open.peek().closer() != c) return best(s, cutAt, cutClosers); // mismatched: keep what was fine
                    open.pop();
                    if (open.isEmpty()) { // the whole value is complete: ignore any text after it
                        JsonNode whole = tryParse(s.substring(0, i + 1));
                        return whole != null ? whole : best(s, cutAt, cutClosers);
                    }
                    if (safe(open)) { cutAt.add(i + 1); cutClosers.add(closers(open)); }
                }
                case ',' -> { if (safe(open)) { cutAt.add(i); cutClosers.add(closers(open)); } }
                default -> { }
            }
        }
        return best(s, cutAt, cutClosers); // cut off: keep the most that parses
    }

    /** A cut is safe when no list item is still open – so an unfinished item is dropped whole. */
    private static boolean safe(Deque<Open> open) {
        for (Open o : open) if (o.listItem()) return false;
        return true;
    }

    /** Tries the cut points from the last (keeps the most) to the first, until one parses. */
    private static JsonNode best(String s, List<Integer> at, List<String> closers) {
        for (int k = at.size() - 1; k >= 0; k--) {
            JsonNode n = tryParse(s.substring(0, at.get(k)) + closers.get(k));
            if (n != null) return n;
        }
        return null;
    }

    private static String closers(Deque<Open> open) {
        StringBuilder b = new StringBuilder();
        for (Open o : open) b.append(o.closer()); // the stack iterates from the innermost
        return b.toString();
    }

    private static int firstOpen(String s) {
        int a = s.indexOf('{'), b = s.indexOf('[');
        if (a < 0) return b;
        if (b < 0) return a;
        return Math.min(a, b);
    }

    private static JsonNode tryParse(String json) {
        try {
            JsonNode n = MAPPER.readTree(TRAILING_COMMA.matcher(json).replaceAll("$1"));
            return n != null && (n.isObject() || n.isArray()) ? n : null;
        } catch (Exception e) {
            return null;
        }
    }
}
