package com.tcm.automation.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * An automated test, built from forms: a script has steps, and a step has actions. It belongs to one project and
 * one user, and is saved as data/automation/scripts/&lt;id&gt;.json. Fields are public so the JSON stays simple.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class AutomationScript {

    public static final String ACTIVE = "Active";
    public static final String INACTIVE = "Inactive";
    public static final String SHOTS_AFTER = "AFTER";
    public static final String SHOTS_BEFORE_AND_AFTER = "BEFORE_AND_AFTER";
    /** The "Wait up to" every action had before the project setting existed. */
    public static final int OLD_DEFAULT_WAIT_MS = 30_000;
    /**
     * 2: a failed step doesn't stop the run unless it says so.
     * 3: every action waits the server's base wait (1 minute) plus its own Extra wait; no project default any more.
     */
    public static final int CURRENT_VERSION = 3;

    public String id;
    public String ownerId;
    public String projectId;
    public String name;
    public String description;
    /** Active or Inactive */
    public String status = ACTIVE;
    public Settings settings = new Settings();
    public Instant createdAt;
    public String createdBy;
    public Instant updatedAt;
    public String updatedBy;
    /** For later: the generated test case this script came from. */
    public String sourceTestCase;
    /** Part 2E: the report file this script (or its last imported steps) came from, and when. Null when it wasn't imported. */
    public String importedFrom;
    public Instant importedAt;
    /** How many runs this script has had; the next run takes the next number. */
    public int runCount;
    /** Which rules the saved file follows; files saved before "Run behaviour" have 0 and are brought up to date when loaded. */
    public int version;
    /** Request Data and Expected Data: row N of both is permutation N. */
    public DataTables data = new DataTables();
    public List<Step> steps = new ArrayList<>();

    /** The Data Sources card. Scripts saved before Phase 2 have empty tables, so they run once, as before. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class DataTables {
        public DataTable request = new DataTable();
        public DataTable expected = new DataTable();

        /** How many times one run goes through the script: the larger table's row count (0 means once, with no data). */
        public int permutations() {
            return Math.max(request == null ? 0 : request.rows.size(), expected == null ? 0 : expected.rows.size());
        }
    }

    /** A table of text: each row has one value per column, in column order. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class DataTable {
        public List<String> columns = new ArrayList<>();
        public List<List<String>> rows = new ArrayList<>();

        /** Row n (from 1) as column → value. A row this table doesn't have gives empty values. */
        public Map<String, String> row(int n) {
            Map<String, String> out = new LinkedHashMap<>();
            List<String> r = n >= 1 && n <= rows.size() ? rows.get(n - 1) : List.of();
            for (int i = 0; i < columns.size(); i++) out.put(columns.get(i), i < r.size() && r.get(i) != null ? r.get(i) : "");
            return out;
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Settings {
        /** Before the project setting "Default wait up to": the Wait up to of new actions. Kept only so old files read the same. */
        public int defaultWaitMs = OLD_DEFAULT_WAIT_MS;
        /** AFTER or BEFORE_AND_AFTER */
        public String screenshotMode = SHOTS_AFTER;
        /** Only the default for new steps; a step's own setting decides. */
        public boolean headless = true;
    }

    /** One part of a script, like "Login". Each step has its own browser settings. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Step {
        public String id;
        public int order;
        public String name;
        public String description;
        /** "Web UI" in Phase 1. */
        public String type = "Web UI";
        public boolean enabled = true;
        /** A setup step runs first. */
        public boolean setup;
        /** "Stop the run if this step fails": when on and the step fails, the rest of that permutation is skipped. Off: the next step still runs. */
        public boolean stopOnFailure;
        public Browser browser = new Browser();
        public List<Action> actions = new ArrayList<>();
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Browser {
        /** chromium, chrome or msedge */
        public String type = "chromium";
        public int width = 1280;
        public int height = 800;
        public boolean headless = true;
        public BrowserOptions options = new BrowserOptions();
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class BrowserOptions {
        public boolean disablePasswordManager;
        public boolean disableNotifications;
        public boolean disableDialogs;
        public boolean disableInfobars;
        public boolean disableGeolocation;
        public boolean blockAds;
    }

    /** One thing the test does or checks. What's in "fields" depends on the action type (see ActionCatalog). */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Action {
        public String id;
        public int order;
        /** An ActionCatalog id, like "click". */
        public String type;
        public String description;
        public Map<String, Object> fields = new LinkedHashMap<>();
        /** Which element it works on, for actions that have one. */
        public Locator locator;
        /**
         * Fixed Wait: how long to pause, in milliseconds. Every other action: how long it may wait in total, always
         * set by the server to the base wait + extraWaitMs (WaitPolicy) – what a client sends here is ignored.
         */
        public int waitMs = 60_000;
        /** "Extra wait (ms)": added to the 1-minute base wait, 0 to 300,000. Not used by Fixed Wait. */
        public int extraWaitMs;
        /** Version 2 only (project default wait); read from old files, no longer used. */
        public boolean ownWait;
        public boolean enabled = true;
        public boolean continueOnFailure;
    }

    /** "How and where to find" an element. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Locator {
        /** role, label, placeholder, text, alt, title, testid, id, name, css, xpath or object_bank */
        public String type = "role";
        /** For type role: button, link, ... */
        public String role;
        public String value;
        /** For types role and text. */
        public boolean exact;
        /** all, first, last or nth */
        public String pick = "all";
        /** For pick nth: counts from 0. */
        public Integer nth;
        public String hasText;
        public String hasNotText;
        /** "Inside iFrame": the iFrame's CSS selector, or #outer >> #inner for a frame inside a frame. Empty: not in an iFrame. */
        public String inFrame;
        /** For type object_bank: the Object Bank item this action uses. */
        public String bankId;
        /** Filled in at run time from the item, so results can say which item was used. Not something to save. */
        public String bankName;
    }
}
