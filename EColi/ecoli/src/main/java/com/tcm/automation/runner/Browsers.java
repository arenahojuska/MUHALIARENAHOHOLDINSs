package com.tcm.automation.runner;

import com.microsoft.playwright.Playwright;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** Starts Playwright, and says whether its test browser is installed on this computer. */
@Component
public class Browsers {

    public static final String INSTALL_COMMAND = "mvn exec:java -Dexec.mainClass=com.microsoft.playwright.CLI -Dexec.args=\"install chromium\"";
    public static final String NOT_INSTALLED = "The test browser isn't installed on this computer. Ask your admin to run: " + INSTALL_COMMAND;
    private static final long REMEMBER_MS = 30_000;

    public record Status(boolean installed, String path, String message) {}

    /** A running Playwright, with its helper process so a run can be stopped in the middle of an action. */
    public record Started(Playwright playwright, ProcessHandle driver) {

        /** Ends the helper process and the browser it started. Whatever is waiting on them stops at once. */
        public void kill() {
            if (driver == null) return;
            driver.descendants().forEach(ProcessHandle::destroyForcibly);
            driver.destroyForcibly();
        }
    }

    private volatile Status last;
    private volatile long lastAt;

    /**
     * A new Playwright. Each run has its own, because Playwright can't be shared between threads. It never
     * downloads a browser by itself: a missing browser is reported instead of holding a run up for minutes.
     */
    public static synchronized Started start() {
        Set<Long> before = children();
        Playwright p = Playwright.create(new Playwright.CreateOptions().setEnv(Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD", "1")));
        List<ProcessHandle> added = ProcessHandle.current().children().filter(c -> !before.contains(c.pid())).toList();
        return new Started(p, added.isEmpty() ? null : added.get(0));
    }

    private static Set<Long> children() {
        return ProcessHandle.current().children().map(ProcessHandle::pid).collect(Collectors.toSet());
    }

    /** Whether Chromium is installed (both the normal browser and the one used for headless runs). */
    public Status chromium() {
        Status s = last;
        if (s != null && System.currentTimeMillis() - lastAt < REMEMBER_MS) return s;
        s = check();
        last = s;
        lastAt = System.currentTimeMillis();
        return s;
    }

    /** Null when this browser type is installed; otherwise what to tell the tester. Doesn't open anything. */
    public String missing(String type) {
        return switch (type == null ? "" : type) {
            case "chrome" -> found(CHROME) ? null : "Google Chrome isn't installed on this computer. Install it, or choose Chromium for this step.";
            case "msedge" -> found(EDGE) ? null : "Microsoft Edge isn't installed on this computer. Install it, or choose Chromium for this step.";
            default -> chromium().installed() ? null : chromium().message();
        };
    }

    private static boolean found(List<String> paths) {
        return paths.stream().anyMatch(p -> Files.isRegularFile(Paths.get(p)));
    }

    private static String env(String name, String fallback) {
        String v = System.getenv(name);
        return v == null ? fallback : v;
    }

    private static final List<String> CHROME = List.of(
            env("ProgramFiles", "C:\\Program Files") + "\\Google\\Chrome\\Application\\chrome.exe",
            env("ProgramFiles(x86)", "C:\\Program Files (x86)") + "\\Google\\Chrome\\Application\\chrome.exe",
            env("LOCALAPPDATA", "C:") + "\\Google\\Chrome\\Application\\chrome.exe",
            "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome", "/usr/bin/google-chrome", "/opt/google/chrome/chrome");
    private static final List<String> EDGE = List.of(
            env("ProgramFiles(x86)", "C:\\Program Files (x86)") + "\\Microsoft\\Edge\\Application\\msedge.exe",
            env("ProgramFiles", "C:\\Program Files") + "\\Microsoft\\Edge\\Application\\msedge.exe",
            "/Applications/Microsoft Edge.app/Contents/MacOS/Microsoft Edge", "/usr/bin/microsoft-edge", "/opt/microsoft/msedge/msedge");

    private static Status check() {
        try (Playwright p = start().playwright()) {
            Path exe = Paths.get(p.chromium().executablePath());
            boolean ok = Files.isRegularFile(exe) && headlessShellThere(exe);
            return new Status(ok, exe.toString(), ok ? "The test browser is installed." : NOT_INSTALLED);
        } catch (RuntimeException e) {
            return new Status(false, null, "Playwright couldn't start: " + ErrorExplainer.firstLine(e.getMessage()));
        }
    }

    /** .../ms-playwright/chromium-1248/chrome-win64/chrome.exe has .../ms-playwright/chromium_headless_shell-1248 beside it. */
    private static boolean headlessShellThere(Path exe) {
        for (Path p = exe; p != null; p = p.getParent()) {
            String name = p.getFileName() == null ? "" : p.getFileName().toString();
            if (name.startsWith("chromium-")) return Files.isDirectory(p.resolveSibling(name.replace("chromium-", "chromium_headless_shell-")));
        }
        return true; // a custom browser location
    }
}
