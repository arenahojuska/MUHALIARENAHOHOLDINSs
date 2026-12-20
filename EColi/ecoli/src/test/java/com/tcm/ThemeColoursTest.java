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

/** Every colour lives in one place: frontend/src/styles.css and theme.ts for the app, practice/theme.css for the practice site. */
class ThemeColoursTest {

    private static final Path STATIC = Path.of("src/main/resources/static");
    private static final Pattern HEX = Pattern.compile("(?<![\\w&/])#(?:[0-9a-fA-F]{3,4}|[0-9a-fA-F]{6}|[0-9a-fA-F]{8})\\b");
    /** A colour inside an SVG picture written into the CSS, like stroke='%239404C3'. */
    private static final Pattern URL_HEX = Pattern.compile("%23[0-9a-fA-F]{3,8}\\b");
    private static final Pattern FUNC = Pattern.compile("\\b(?:rgba?|hsla?)\\s*\\(", Pattern.CASE_INSENSITIVE);
    private static final Pattern NAMED = Pattern.compile(
            "(?:color|background(?:-color)?|fill|stroke|border(?:-[a-z]+)*|outline|shadow|accent-color)\\s*[:=]\\s*[\"']?[^;\"'\\n{}]*?\\b"
                    + "(white|black|red|green|blue|purple|gray|grey|orange|yellow|silver|navy|maroon|teal|pink|violet|indigo|gold|lime|aqua|fuchsia|olive)\\b",
            Pattern.CASE_INSENSITIVE);

    @Test
    void noColourIsWrittenOutsideTheThemeFile() throws IOException {
        List<String> found = new ArrayList<>();
        List<Path> files;
        try (Stream<Path> s = Files.walk(STATIC)) {
            files = s.filter(Files::isRegularFile)
                    .filter(p -> p.toString().matches(".*\\.(css|js|html)$"))
                    .filter(p -> !p.getFileName().toString().equals("theme.css"))
                    .filter(p -> !STATIC.relativize(p).startsWith("vendor")) // third-party (Mermaid), not ours
                    .toList();
        }
        assertTrue(files.size() > 10, "found the practice site");
        for (Path f : files) {
            List<String> lines = Files.readAllLines(f, StandardCharsets.UTF_8);
            for (int i = 0; i < lines.size(); i++) {
                String line = lines.get(i);
                String rel = STATIC.relativize(f).toString().replace('\\', '/');
                // theme variables like var(--tf-blue) are what we want; their names aren't colours
                String plain = line.replaceAll("var\\(--[\\w-]+\\)", "var()");
                for (Pattern p : List.of(HEX, URL_HEX, FUNC, NAMED)) {
                    Matcher m = p.matcher(plain);
                    while (m.find()) found.add(rel + ":" + (i + 1) + "  " + m.group().trim() + "   ← " + line.trim());
                }
            }
        }
        assertTrue(found.isEmpty(), "Hard-coded colours (use a var(--tf-…) from practice/theme.css instead):\n" + String.join("\n", found));
    }

    /** The new React front end: colours only in frontend/src/styles.css and frontend/src/theme.ts. */
    @Test
    void noColourIsWrittenOutsideTheFrontEndTokenFiles() throws IOException {
        Path src = Path.of("frontend/src");
        if (!Files.isDirectory(src)) return; // not unpacked yet
        List<String> found = new ArrayList<>();
        List<Path> files;
        try (Stream<Path> s = Files.walk(src)) {
            files = s.filter(Files::isRegularFile)
                    .filter(p -> p.toString().matches(".*\\.(tsx?|css|html)$"))
                    .filter(p -> !p.getFileName().toString().equals("styles.css") && !p.getFileName().toString().equals("theme.ts"))
                    .toList();
        }
        assertTrue(files.size() > 5, "found the front-end files");
        for (Path f : files) {
            List<String> lines = Files.readAllLines(f, StandardCharsets.UTF_8);
            String rel = src.relativize(f).toString().replace('\\', '/');
            for (int i = 0; i < lines.size(); i++) {
                String line = lines.get(i);
                String plain = line.replaceAll("var\\(--[\\w-]+\\)", "var()");
                for (Pattern p : List.of(HEX, URL_HEX, FUNC, NAMED)) {
                    Matcher m = p.matcher(plain);
                    while (m.find()) found.add(rel + ":" + (i + 1) + "  " + m.group().trim() + "   ← " + line.trim());
                }
            }
        }
        assertTrue(found.isEmpty(), "Hard-coded colours (use a var(--sc-…) from frontend/src/styles.css instead):\n" + String.join("\n", found));
    }

    /** One front end: nothing of the old plain HTML pages is left in the jar's own files. */
    @Test
    void onlyThePracticeSiteAndMermaidAreStaticFiles() throws IOException {
        try (Stream<Path> s = Files.list(STATIC)) {
            assertEquals(List.of("practice", "vendor"), s.map(p -> p.getFileName().toString()).sorted().toList());
        }
        assertTrue(Files.readString(STATIC.resolve("practice/practice.css")).startsWith("@import url(\"theme.css\")"), "the practice site has its own colours");
        String styles = Files.readString(Path.of("frontend/src/styles.css"));
        for (String v : List.of("--sc-blue: #0078D4", "--sc-blue-ink: #005A9E", "--sc-bg: #E9EDF3", "--sc-soft: #EEF1F6", "--sc-ink: #0B1B32", "--sc-nav: #0B1B32")) {
            assertTrue(styles.contains(v), "the template's " + v);
        }
    }
}
