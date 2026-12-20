package com.tcm;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The app calls its assistant "Egoli". No text a user can see may say "the AI": not the pages (HTML, JS) and not
 * the messages the server sends back (Java strings). Allowed: code comments and server log lines.
 */
class EgoliWordingTest {

    private static final Path STATIC = Path.of("src/main/resources/static");
    private static final Path JAVA = Path.of("src/main/java");
    private static final Pattern THE_AI = Pattern.compile("\\bthe\\s+AI\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern LOG_LINE = Pattern.compile("\\blog\\s*\\.\\s*(?:trace|debug|info|warn|error)\\s*\\(");

    @Test
    void pagesNeverSayTheAi() throws IOException {
        List<String> found = new ArrayList<>();
        for (Path f : files(STATIC, ".*\\.(js|html)$")) {
            if (STATIC.relativize(f).startsWith("vendor")) continue; // third-party code, not ours
            String text = Files.readString(f, StandardCharsets.UTF_8);
            boolean html = f.toString().endsWith(".html");
            text = html ? stripHtmlComments(text) : stripJsComments(text);
            collect(found, STATIC.relativize(f).toString(), text, !html);
        }
        assertTrue(found.isEmpty(), "Say \"Egoli\" instead of \"the AI\" in:\n" + String.join("\n", found));
    }

    /** The React front end: in TSX the visible text sits between tags, not in quotes, so all of it is checked (minus comments). */
    @Test
    void reactScreensNeverSayTheAi() throws IOException {
        Path src = Path.of("frontend/src");
        if (!Files.isDirectory(src)) return; // not unpacked yet
        List<String> found = new ArrayList<>();
        for (Path f : files(src, ".*\\.(tsx?|html)$")) {
            collect(found, src.relativize(f).toString(), stripJsComments(Files.readString(f, StandardCharsets.UTF_8)), false);
        }
        assertTrue(found.isEmpty(), "Say \"Egoli\" instead of \"the AI\" in:\n" + String.join("\n", found));
    }

    @Test
    void serverMessagesNeverSayTheAi() throws IOException {
        List<String> found = new ArrayList<>();
        for (Path f : files(JAVA, ".*\\.java$")) {
            List<String> lines = Files.readAllLines(f, StandardCharsets.UTF_8);
            StringBuilder kept = new StringBuilder();
            for (String line : lines) kept.append(LOG_LINE.matcher(line).find() ? "" : line).append('\n'); // log lines are allowed
            collect(found, JAVA.relativize(f).toString(), stripJsComments(kept.toString()), true);
        }
        assertTrue(found.isEmpty(), "Say \"Egoli\" instead of \"the AI\" in:\n" + String.join("\n", found));
    }

    @Test
    void theCheckCatchesTheWords() {
        List<String> found = new ArrayList<>();
        collect(found, "a.js", stripJsComments("// the AI is fine here\nh(\"p\", { text: \"Tell the AI what to do\" });"), true);
        collect(found, "b.html", stripHtmlComments("<!-- the AI --><small>Ask The AI</small>"), false);
        assertEquals(2, found.size(), found.toString());
    }

    /** In code only strings are visible text; in HTML everything outside comments is. */
    private static void collect(List<String> found, String file, String text, boolean stringsOnly) {
        if (stringsOnly) {
            int i = 0, n = text.length();
            while (i < n) {
                char c = text.charAt(i);
                if (c != '"' && c != '\'' && c != '`') { i++; continue; }
                int j = i + 1;
                while (j < n && text.charAt(j) != c && !(c != '`' && text.charAt(j) == '\n')) j += text.charAt(j) == '\\' ? 2 : 1;
                j = Math.min(n, j + 1);
                String s = text.substring(i, j);
                if (THE_AI.matcher(s).find()) found.add(file + ":" + line(text, i) + "  " + (s.length() > 160 ? s.substring(0, 160) + "…" : s));
                i = j;
            }
        } else {
            Matcher m = THE_AI.matcher(text);
            while (m.find()) found.add(file + ":" + line(text, m.start()));
        }
    }

    private static int line(String text, int at) {
        return (int) text.substring(0, at).chars().filter(c -> c == '\n').count() + 1;
    }

    /** Blanks out // and block comments (keeping line breaks so line numbers stay right), but not inside strings. */
    static String stripJsComments(String src) {
        StringBuilder out = new StringBuilder(src.length());
        int i = 0, n = src.length();
        while (i < n) {
            char c = src.charAt(i);
            if (c == '"' || c == '\'' || c == '`') {
                int j = i + 1;
                while (j < n && src.charAt(j) != c && !(c != '`' && src.charAt(j) == '\n')) j += src.charAt(j) == '\\' ? 2 : 1;
                j = Math.min(n, j + 1);
                out.append(src, i, j);
                i = j;
            } else if (c == '/' && i + 1 < n && src.charAt(i + 1) == '/' && (i == 0 || src.charAt(i - 1) != ':')) {
                while (i < n && src.charAt(i) != '\n') i++;
            } else if (c == '/' && i + 1 < n && src.charAt(i + 1) == '*') {
                int end = src.indexOf("*/", i + 2);
                end = end < 0 ? n : end + 2;
                src.substring(i, end).chars().filter(ch -> ch == '\n').forEach(ch -> out.append('\n'));
                i = end;
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }

    private static String stripHtmlComments(String src) {
        Matcher m = Pattern.compile("<!--.*?-->", Pattern.DOTALL).matcher(src);
        StringBuilder out = new StringBuilder();
        while (m.find()) m.appendReplacement(out, Matcher.quoteReplacement(m.group().replaceAll("[^\\n]", "")));
        m.appendTail(out);
        return out.toString();
    }

    private static List<Path> files(Path root, String pattern) throws IOException {
        try (Stream<Path> s = Files.walk(root)) {
            List<Path> list = s.filter(Files::isRegularFile).filter(p -> p.toString().matches(pattern)).toList();
            assertFalse(list.isEmpty(), "found files under " + root);
            return list;
        }
    }
}
