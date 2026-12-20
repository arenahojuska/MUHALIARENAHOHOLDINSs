package com.tcm.automation.importer;

import java.util.ArrayList;
import java.util.List;

/**
 * A TestFlow Report Steps report, read from its PDF, JSON or HTML: the session, the page groups in the order they
 * were visited, and every recorded step. Nothing here is guessed: it is exactly what the report says.
 */
public class Report {

    /** pdf, json or html */
    public String format;
    public String fileName;
    public String sessionName;
    public String browser;
    /** Like 1536x864, or null when the report doesn't say. */
    public String window;
    /** The step count the report's summary gives (0 when it has none). */
    public int declaredSteps;
    /** The page groups in report order. Going back to a page after Switch tab starts a new group. */
    public List<Group> groups = new ArrayList<>();
    /** Every step in report order. */
    public List<Step> steps = new ArrayList<>();
    /**
     * For a PDF: the extracted text, used to check every XPath and value appears in the report exactly.
     * For JSON and HTML the values are read directly, so this is null.
     */
    public String sourceText;
    /** Things the parser noticed that the tester should know (e.g. a step number that couldn't be read). */
    public List<String> notes = new ArrayList<>();

    public static class Group {
        public int index;
        public String title;
        public String url;
        public List<Step> steps = new ArrayList<>();

        public Group() {}

        Group(int index, String title, String url) {
            this.index = index;
            this.title = title;
            this.url = url;
        }
    }

    public static class Step {
        public int number;
        /** The group (from 1) this step belongs to. */
        public int group;
        /** open, click, type, ... (see ReportParser.LABELS); "unknown" for a label StepCraft doesn't know. */
        public String actionType;
        /** The label as the report shows it, like "Tick checkbox". */
        public String label;
        public String description;
        public String xpath;
        public String value;
        /** The Note row, plus any Info row. */
        public String note;
        /** hh:mm:ss */
        public String time;

        /** The step as the report shows it, for the review screen. */
        public String reportText() {
            StringBuilder b = new StringBuilder();
            b.append(number).append(' ').append(label == null ? "" : label);
            if (description != null && !description.isBlank()) b.append(" – ").append(description);
            if (xpath != null) b.append("\nXPath: ").append(xpath);
            if (value != null) b.append("\nValue: ").append(value);
            if (note != null) b.append("\nNote: ").append(note);
            return b.toString();
        }
    }
}
