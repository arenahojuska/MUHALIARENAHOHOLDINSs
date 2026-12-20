package com.tcm.automation.runner;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.PlaywrightException;
import com.tcm.automation.model.AutomationScript;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

/** One open browser with its page. Steps with the same browser settings carry on in the same session. */
public final class BrowserSession {

    /** Well-known ad and tracking domains, for the Block Ads option. */
    private static final Pattern ADS = Pattern.compile("^https?://([a-z0-9-]+\\.)*(doubleclick\\.net|googlesyndication\\.com|googleadservices\\.com|"
            + "google-analytics\\.com|googletagmanager\\.com|adservice\\.google\\.com|adnxs\\.com|adsrvr\\.org|amazon-adsystem\\.com|"
            + "criteo\\.com|outbrain\\.com|taboola\\.com|scorecardresearch\\.com|quantserve\\.com|hotjar\\.com|facebook\\.net|"
            + "moatads\\.com|rubiconproject\\.com|pubmatic\\.com|openx\\.net)(:\\d+)?(/.*)?$", Pattern.CASE_INSENSITIVE);

    private static final double LAUNCH_LIMIT_MS = 90_000;

    private final AutomationScript.Browser settings;
    private final Browser browser;
    private final BrowserContext context;
    private final Page page;
    private boolean touch;

    private BrowserSession(AutomationScript.Browser settings, Browser browser, BrowserContext context, Page page) {
        this.settings = settings;
        this.browser = browser;
        this.context = context;
        this.page = page;
    }

    public Page page() {
        return page;
    }

    public BrowserContext context() {
        return context;
    }

    /** Whether this browser was opened with a touch screen (needed for Tap). */
    public boolean touch() {
        return touch;
    }

    /** Whether a step with these settings can carry on in this session. */
    public boolean suits(AutomationScript.Browser other) {
        return key(settings).equals(key(other));
    }

    private static List<Object> key(AutomationScript.Browser b) {
        AutomationScript.BrowserOptions o = b.options;
        return List.of(Objects.toString(b.type), b.width, b.height, b.headless, o.disablePasswordManager, o.disableNotifications,
                o.disableDialogs, o.disableInfobars, o.disableGeolocation, o.blockAds);
    }

    /** Opens a browser. A browser that isn't installed comes back as a BrowserMissing with a clear message. */
    public static BrowserSession open(Playwright playwright, AutomationScript.Browser b) {
        return open(playwright, b, false);
    }

    /** touch: the page gets a touch screen, so Tap works. Only steps that tap ask for it, so other pages behave as before. */
    public static BrowserSession open(Playwright playwright, AutomationScript.Browser b, boolean touch) {
        BrowserType.LaunchOptions launch = new BrowserType.LaunchOptions().setHeadless(b.headless).setTimeout(LAUNCH_LIMIT_MS);
        if ("chrome".equals(b.type) || "msedge".equals(b.type)) launch.setChannel(b.type);
        List<String> args = new ArrayList<>();
        List<String> dropDefaults = new ArrayList<>();
        AutomationScript.BrowserOptions o = b.options;
        if (o.disableNotifications) args.add("--disable-notifications");
        if (o.disableInfobars) {
            args.add("--disable-infobars");
            dropDefaults.add("--enable-automation"); // this is what shows the "controlled by automated software" bar
        }
        if (o.disablePasswordManager) {
            args.add("--disable-save-password-bubble");
            args.add("--disable-features=PasswordManagerOnboarding,AutofillServerCommunication");
            args.add("--password-store=basic");
        }
        if (o.disableGeolocation) args.add("--deny-permission-prompts");
        launch.setArgs(args);
        if (!dropDefaults.isEmpty()) launch.setIgnoreDefaultArgs(dropDefaults);

        Browser browser;
        try {
            browser = playwright.chromium().launch(launch);
        } catch (PlaywrightException e) {
            throw missingOr(e, b.type);
        }
        BrowserContext context = browser.newContext(new Browser.NewContextOptions().setViewportSize(b.width, b.height).setHasTouch(touch));
        if (o.disableGeolocation) context.clearPermissions();
        if (o.blockAds) context.route(ADS, route -> route.abort());
        BrowserSession s = new BrowserSession(b, browser, context, context.newPage());
        s.touch = touch;
        return s;
    }

    /** When the browser can't be opened at all; the message says why, for the tester. */
    public static final class BrowserMissing extends RuntimeException {
        public BrowserMissing(String message) {
            super(message);
        }
    }

    private static RuntimeException missingOr(PlaywrightException e, String type) {
        String m = e.getMessage() == null ? "" : e.getMessage();
        boolean notThere = m.contains("Executable doesn't exist") || m.contains("is not found at") || m.contains("Chromium distribution");
        if (!notThere) {
            String hint = m.contains("Timeout") ? "It didn't start within 90 seconds. If Headless is off, try turning it on." : ErrorExplainer.firstLine(m);
            return new BrowserMissing("The browser couldn't be opened. " + hint);
        }
        return switch (type) {
            case "chrome" -> new BrowserMissing("Google Chrome isn't installed on this computer. Install it, or choose Chromium for this step.");
            case "msedge" -> new BrowserMissing("Microsoft Edge isn't installed on this computer. Install it, or choose Chromium for this step.");
            default -> new BrowserMissing(Browsers.NOT_INSTALLED);
        };
    }

    /** Closes the browser. Never throws: a browser that's already gone is fine. */
    public void close() {
        try {
            context.close();
        } catch (RuntimeException ignored) { }
        try {
            browser.close();
        } catch (RuntimeException ignored) { }
    }
}
