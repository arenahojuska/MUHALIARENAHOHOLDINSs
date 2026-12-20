package com.tcm.automation.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.tcm.automation.service.ValidationException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** One run of a script, with every action's result. Saved as data/automation/runs/&lt;id&gt;.json. */
@JsonIgnoreProperties(ignoreUnknown = true)
public class AutomationRun {

    public enum Status {
        QUEUED, RUNNING, PASSED, FAILED, CANCELLED;

        public boolean finished() {
            return this == PASSED || this == FAILED || this == CANCELLED;
        }
    }

    /** SOFT_FAILED: a soft assertion failed; the test carried on and ends as Failed. */
    /** BLOCKED: didn't run because a variable it needs should have been saved by an action that failed or was skipped. */
    public enum ActionStatus { WAITING, RUNNING, PASSED, FAILED, SOFT_FAILED, SKIPPED, CANCELLED, BLOCKED }

    public String id;
    public String scriptId;
    public String projectId;
    public String ownerId;
    public String scriptName;
    /** This script's run number. */
    public int number;
    public String startedBy;
    public Instant queuedAt;
    public Instant startedAt;
    public Instant endedAt;
    public Status status = Status.QUEUED;
    /** script (the whole script), step (Run this step) or from (Run from here). */
    public String scope = "script";
    /** For Run this step and Run from here: the step, and where it started. */
    public String stepId;
    public String fromActionId;
    /** Words for the header, like "Only step 2 (Leave), after the setup steps". Null for the whole script. */
    public String scopeLabel;
    public boolean dryRun;
    /** The screenshot mode chosen for this run only; null means the script's setting. */
    public String screenshotMode;
    /** Set on a "Re-run failed" run: the number of the run it repeats. */
    public Integer rerunOf;
    /** One per data row that runs. Empty when the script has no data rows (it runs once, as in Phase 1). */
    public List<Permutation> permutations = new ArrayList<>();
    /** Browser of the first step that ran, for the run header. */
    public String browser;
    public boolean headless = true;
    /** When the whole run went wrong, why. */
    public String error;
    /** Things worth knowing, like a new browser being opened part way. */
    public List<String> notes = new ArrayList<>();
    /** What a dry run found. */
    public List<ValidationException.Problem> problems = new ArrayList<>();
    public List<ActionResult> results = new ArrayList<>();

    /** The numbers at the top of the run view. */
    public record Totals(int total, int passed, int failed, int softFailed, int skipped, int cancelled, int blocked, Integer passRate, Long durationMs) {}

    @com.fasterxml.jackson.annotation.JsonProperty(value = "totals", access = com.fasterxml.jackson.annotation.JsonProperty.Access.READ_ONLY)
    public Totals totals() {
        int passed = 0, failed = 0, soft = 0, skipped = 0, cancelled = 0, blocked = 0;
        for (ActionResult r : results) {
            switch (r.status) {
                case PASSED -> passed++;
                case FAILED -> failed++;
                case SOFT_FAILED -> soft++;
                case SKIPPED -> skipped++;
                case CANCELLED -> cancelled++;
                case BLOCKED -> blocked++;
                default -> { }
            }
        }
        Integer rate = passed + failed + soft == 0 ? null : (int) Math.round(passed * 100.0 / (passed + failed + soft));
        Long ms = startedAt == null ? null : (endedAt == null ? Instant.now() : endedAt).toEpochMilli() - startedAt.toEpochMilli();
        return new Totals(results.size(), passed, failed, soft, skipped, cancelled, blocked, rate, ms);
    }

    /** One go through the script with one data row. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Permutation {
        /** The data row, from 1. */
        public int row;
        public Map<String, String> request = new LinkedHashMap<>();
        public Map<String, String> expected = new LinkedHashMap<>();
        /** RUNNING, PASSED, FAILED or CANCELLED; null while it waits. */
        public Status status;
    }

    /** A file kept with a run (Save Download): file is its name in the run's folder, name what it was called. */
    public record RunFile(String file, String name, long size) {}

    /** A field that had variables in it, and what it became, like Text: "21" from {{request_data.leaveDays}}. */
    public record UsedValue(String field, String template, String value) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class ActionResult {
        /** Which data row this result belongs to (from 1); 0 when the script has no data rows. */
        public int permutation;
        public String stepId;
        public String actionId;
        public int stepNumber;
        public String stepName;
        public boolean setupStep;
        public int actionNumber;
        public String actionName;
        public String type;
        public String category;
        /** A short line about what it works on, like getByLabel('Days') = 21. */
        public String summary;
        public ActionStatus status = ActionStatus.WAITING;
        /** Why it was skipped or cancelled, like "Disabled". */
        public String detail;
        public Instant startedAt;
        public Long durationMs;
        /** What a Get action read. */
        public String value;
        /** The Save as variable name. */
        public String variable;
        /** The real values used for fields with variables. */
        public List<UsedValue> used = new ArrayList<>();
        /** Files kept with the run by Save Download. */
        public List<RunFile> files = new ArrayList<>();
        public List<Shot> screenshots = new ArrayList<>();
        /** Small remarks, like "element not on screen". */
        public List<String> notes = new ArrayList<>();
        public List<String> consoleErrors = new ArrayList<>();
        public List<String> networkErrors = new ArrayList<>();
        public Failure failure;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Shot {
        public String file;
        /** "before" or "after" */
        public String when;

        public Shot() {}

        public Shot(String file, String when) {
            this.file = file;
            this.when = when;
        }
    }

    /** Everything the "Why it failed" panel shows. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Failure {
        public String reason;
        public String customMessage;
        public String expected;
        public String actual;
        public String locator;
        public Integer matchCount;
        public String screenshot;
        public String lastPassedScreenshot;
        public String lastPassedName;
        public String url;
        public String title;
        public String suggestion;
        /** How long it waited, like: Waited 60 s for //button[.='Save'] to be visible. Null when it didn't wait the full time. */
        public String waited;
        public String technical;
    }
}
