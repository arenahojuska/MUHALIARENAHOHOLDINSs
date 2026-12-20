package com.tcm.gen;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * One run of the test case generator: what was uploaded, how far it got, and what the AI produced
 * (requirements, business process flow, test scenarios with the traceability between them, and test cases).
 * Saved as data/generations/&lt;id&gt;.json. Fields are public so the JSON stays simple.
 */
@JsonIgnoreProperties(ignoreUnknown = true) // test designs saved by older versions may hold more
public class Generation {

    /** PAUSED: stopped part way (after its time per run, or when asked) and can carry on with Continue generating. */
    public enum Status { QUEUED, RUNNING, PAUSED, DONE, FAILED }

    public String id;
    public String ownerId;
    public String projectId;
    /** What the user called it, e.g. "Policy upload" (used for file names and the saved suite). */
    public String name;
    public String createdBy;
    public Instant createdAt;
    public Instant finishedAt;

    public Status status = Status.QUEUED;
    /** What it's doing right now, in words, e.g. "Writing test cases for scenario 3 of 8". */
    public String stage;
    public int progress;
    public String error;
    /** What the background job is doing: "generate" (the five stages) or "refine" (applying a prompt). */
    public String task = "generate";
    public Instant updatedAt;
    /** How long it has worked in earlier runs (pauses don't count). */
    public long workedMillis;
    /** What only matters while it runs: waits and retries for the progress screen. Never saved. */
    @JsonIgnore
    public final Live live = new Live();

    public static class Live {
        public volatile Instant startedAt;
        public volatile boolean pausing;
        public volatile Instant waitUntil;
        public volatile boolean waitForLimit;
        public volatile int retryAttempt;
        public volatile int retryPart;
        public volatile boolean retrySmaller;

        void calm() {
            waitUntil = null;
            retryAttempt = 0;
        }
    }
    public List<String> warnings = new ArrayList<>();

    /** Extra instructions or pasted requirement text from the user. */
    public String notes;

    public List<SourceInfo> sources = new ArrayList<>();

    // ---- results
    public String processId;
    public String processName;
    public String summary;
    public List<String> actors = new ArrayList<>();
    public List<Requirement> requirements = new ArrayList<>();
    public List<FlowStep> flow = new ArrayList<>();
    public List<Scenario> scenarios = new ArrayList<>();
    public List<GenCase> testCases = new ArrayList<>();
    /** Questions for the business analyst: gaps, unclear behaviour and contradictions in the documents. */
    public List<Question> questions = new ArrayList<>();

    // ---- where the generation got to, so Continue generating carries on instead of starting again
    /** What the vision model said about each picture (screens and scanned pages). */
    public List<PictureNote> pictureNotes = new ArrayList<>();
    /** How many parts of the documents have been read for requirements, out of requirementParts. */
    public int requirementPartsDone;
    public int requirementParts;
    /** How many scenarios have their test cases written. */
    public int scenariosWritten;
    /**
     * Parts Egoli couldn't answer as valid JSON, and how many times to halve them next time (1 = halves, 2 = quarters…),
     * so Continue generating really asks in smaller pieces. Keys: "req-1", "flow", "scenarios", "cases-TS_03".
     */
    public Map<String, Integer> splitLevels = new HashMap<>();
    /** Scenarios whose test cases were kept as first written because the rule check failed. */
    public List<String> uncheckedScenarios = new ArrayList<>();

    // ---- the user's own prompts after the test cases were written
    public List<PromptEntry> prompts = new ArrayList<>();
    /** The test cases and questions as they were before the last prompt (for Undo). */
    public List<GenCase> undoCases;
    public List<Question> undoQuestions;
    public List<Requirement> undoRequirements;
    public List<Scenario> undoScenarios;

    /** The suite the test cases were saved as, once saved to the project. */
    public String suiteId;

    // ---- master list item 1B: the Test management project made from this test design
    /** What the generate form asked for: create the project when done, new or existing, and its name. */
    public ProjectTarget target = new ProjectTarget();
    /** The Test management project that holds these test cases (set once it's made; later runs update it). */
    public String tmProjectId;
    /** "Project created in Test management – 21 test cases in 9 suites", or null. */
    public String tmMessage;
    /** Why making the project failed (the test cases are kept; Try again makes it). */
    public String tmError;
    /** What the last update of the project changed, in a short sentence. */
    public String tmChanges;
    /** The model that wrote the test cases (shown on the project's Source tab). */
    public String model;
    /** True once the browser has sent a picture of the flow diagram (used in the Word document). */
    public boolean hasFlowImage;

    /** Where the test cases go in Test management when the generation is done. */
    public static class ProjectTarget {
        /** "When it's done, create a project in Test management" (on by default). */
        public boolean create = true;
        /** "new" (a new project named after the test design) or "existing". */
        public String mode = "new";
        /** For mode existing: the project to add to. */
        public String projectId;
        /** For mode new: the name (empty = the test design's name). */
        public String name;
    }

    public static class PictureNote {
        public String label;
        public String text;

        public PictureNote() {}

        public PictureNote(String label, String text) {
            this.label = label;
            this.text = text;
        }
    }

    /** One prompt the user gave after the test cases were written, and what the AI did with it. */
    public static class PromptEntry {
        public String id;
        public String text;
        /** A scenario id, or null for all test cases. */
        public String scenarioId;
        public String by;
        public Instant at;
        /** RUNNING, DONE or FAILED */
        public String status;
        /** The AI's summary of what it changed. */
        public String reply;
        public String error;
        public int added;
        public int changed;
        public int removed;
        /** "prompt", or "requirements" for updated requirements (files or pasted text). */
        public String kind = "prompt";
        public List<String> files = new ArrayList<>();
        public int requirementsNew;
        public int requirementsChanged;
        public int requirementsNotApplicable;
    }

    public static class SourceInfo {
        public String name;
        /** pdf, word, excel, text, api, html, image */
        public String kind;
        public int chars;
        public String note;

        public SourceInfo() {}

        public SourceInfo(String name, String kind, int chars, String note) {
            this.name = name;
            this.kind = kind;
            this.chars = chars;
            this.note = note;
        }
    }

    public static class Requirement {
        public String id;
        public String title;
        public String description;
        /** Functional, Business rule, Validation, Interface/API, UI, Non-functional */
        public String type;
        public String source;
        /** Null while unchanged; "New", "Changed" or "Not applicable" after updated requirements were added. */
        public String status;
        /** What changed and why (from the updated requirements). */
        public String changeNote;

        public boolean notApplicable() {
            return "Not applicable".equals(status);
        }
    }

    public static class FlowStep {
        public String id;
        /** start, task, decision, end */
        public String type;
        public String actor;
        public String label;
        public String description;
        public List<Link> next = new ArrayList<>();
        public List<String> requirementIds = new ArrayList<>();
    }

    public static class Link {
        public String to;
        public String label;

        public Link() {}

        public Link(String to, String label) {
            this.to = to;
            this.label = label;
        }
    }

    public static class Scenario {
        public String id;
        public String name;
        public String description;
        public String priority;
        public List<String> requirementIds = new ArrayList<>();
        public List<String> stepIds = new ArrayList<>();
    }

    public static class GenCase {
        public int number;
        public String scenarioId;
        public String title;
        public String priority;
        /** Positive, Negative, Boundary, ... */
        public String category;
        public String preconditions;
        public String testData;
        public List<GenStep> steps = new ArrayList<>();
        public List<String> requirementIds = new ArrayList<>();
        /** Questions for the business analyst about this test case (the Notes column). */
        public String notes;
        /** Manual or Automation: whether it's worth automating. */
        public String execution;
        /** Why, in a few words, e.g. "Stable API check, repeated every release". */
        public String executionReason;
    }

    /** Something the documents don't say, leave unclear or contradict, to ask the business analyst. */
    public static class Question {
        public String id;
        public String question;
        /** The document sections it comes from (both sections for a contradiction). */
        public String source;
        /** Gap, Unclear or Contradiction */
        public String kind;
        public List<String> requirementIds = new ArrayList<>();
        /** The scenario it came up in, if any. */
        public String scenarioId;
    }

    public static class GenStep {
        public String action;
        public String expected;

        public GenStep() {}

        public GenStep(String action, String expected) {
            this.action = action;
            this.expected = expected;
        }
    }

    /** One row of the traceability matrix: a requirement and everything that covers it. */
    public record TraceRow(Requirement requirement, List<FlowStep> steps, List<Scenario> scenarios, List<GenCase> testCases) {
        public boolean covered() {
            return !testCases.isEmpty();
        }

        public boolean notApplicable() {
            return requirement.notApplicable();
        }
    }

    /** The traceability matrix, worked out from the links (requirement → flow steps, scenarios, test cases). */
    public List<TraceRow> traceability() {
        List<TraceRow> rows = new ArrayList<>();
        for (Requirement r : requirements) {
            List<FlowStep> st = flow.stream().filter(s -> s.requirementIds.contains(r.id)).toList();
            List<Scenario> sc = scenarios.stream().filter(s -> s.requirementIds.contains(r.id)).toList();
            List<GenCase> tc = testCases.stream().filter(c -> c.requirementIds.contains(r.id)
                    || (c.requirementIds.isEmpty() && sc.stream().anyMatch(s -> s.id.equals(c.scenarioId)))).toList();
            rows.add(new TraceRow(r, st, sc, tc));
        }
        return rows;
    }
}
