package com.tcm.automation.importer;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.tcm.automation.model.AutomationScript;

import java.util.ArrayList;
import java.util.List;

/**
 * What the review screen shows before anything is saved: the steps StepCraft will create, and for every report step
 * the action it became, or why it was skipped or needs review.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class ImportDraft {

    public static final String ACTION = "action";
    public static final String SKIPPED = "skipped";
    public static final String REVIEW = "review";
    public static final String SUGGESTED = "suggested";

    public String scriptName;
    /** Like 1536x864: the window the report was recorded in. */
    public String window;
    public List<DraftStep> steps = new ArrayList<>();

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class DraftStep {
        public String key;
        /** The report's page group it was made from (0 when everything is in one step). */
        public int group;
        public String name;
        public String pageUrl;
        public List<Item> items = new ArrayList<>();
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Item {
        /** Stable id: the action's id when there is an action. */
        public String id;
        /** The report step it came from; null for a suggested check or an action added on the review screen. */
        public Integer reportStep;
        /** action, skipped, review or suggested */
        public String kind;
        /** Whether it goes into the script. Actions: ticked. Needs review and suggested checks: unticked. */
        public boolean include;
        /** Why it was skipped or needs review, or why a check is suggested. */
        public String reason;
        /** A note on an action that is fine to keep, like "Locator taken from step 27". */
        public String warning;
        /** The report step as the report shows it. */
        public String reportText;
        /** The Object Bank name for its locator, used by "Save locators to the Object Bank". */
        public String objectName;
        /** The Request Data column for its value, used by "Turn typed values into Request Data". */
        public String column;
        /** The value recorded for that column. */
        public String columnValue;
        /** Null for a skipped item, or a review item with nothing to map to. */
        public AutomationScript.Action action;
    }

    /** "43 report steps → 38 actions · 2 skipped · 3 need review". */
    public record Summary(int reportSteps, int actions, int skipped, int review, int suggested) {
        public String text() {
            return reportSteps + " report step" + (reportSteps == 1 ? "" : "s") + " → " + actions + " action" + (actions == 1 ? "" : "s")
                    + " · " + skipped + " skipped · " + review + " need" + (review == 1 ? "s" : "") + " review"
                    + (suggested > 0 ? " · " + suggested + " suggested check" + (suggested == 1 ? "" : "s") : "");
        }
    }

    public Summary summary() {
        int actions = 0, skipped = 0, review = 0, suggested = 0;
        java.util.Set<Integer> reportSteps = new java.util.HashSet<>();
        for (DraftStep s : steps) {
            for (Item i : s.items) {
                if (i.reportStep != null) reportSteps.add(i.reportStep);
                switch (i.kind) {
                    case ACTION -> actions++;
                    case SKIPPED -> skipped++;
                    case REVIEW -> review++;
                    case SUGGESTED -> suggested++;
                    default -> { }
                }
            }
        }
        return new Summary(reportSteps.size(), actions, skipped, review, suggested);
    }
}
