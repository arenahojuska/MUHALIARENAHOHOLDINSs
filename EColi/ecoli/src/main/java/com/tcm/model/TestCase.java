package com.tcm.model;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** A single test case extracted from the spreadsheet, plus its execution result. */
public class TestCase {
    /** Sequential number 1..N assigned by the app. */
    private int number;
    /** The ID from the spreadsheet (e.g. "DA_TC_142732_TS_01_001" or "158137"), if any. */
    private String externalId;
    private String title;
    private String scenario;
    private String preconditions;
    private String testData;
    private String priority;
    /** Overall expected result (used when the sheet gives one expected result per test case). */
    private String expectedResult;
    private List<Step> steps = new ArrayList<>();
    /** Every other column from the sheet, kept so nothing is lost. */
    private Map<String, String> otherFields = new LinkedHashMap<>();
    private String sheet;
    /** 0-based row in the uploaded sheet where this test case starts (used to write results back). */
    private Integer sourceRow;

    // Execution
    private Status status = Status.NOT_RUN;
    private String actualResult;
    private String comment;
    private String executedBy;
    private Instant executedAt;
    /** Set when someone changed the test case's text or steps in the app. */
    private boolean edited;
    private String editedBy;
    private Instant editedAt;
    /**
     * Rows of the uploaded sheet that held this test case's steps before it was first edited
     * (one-row-per-step layout). The Excel download writes the edited steps back into these rows.
     */
    private List<Integer> stepRows;

    public boolean isEdited() { return edited; }
    public void setEdited(boolean edited) { this.edited = edited; }
    public String getEditedBy() { return editedBy; }
    public void setEditedBy(String editedBy) { this.editedBy = editedBy; }
    public Instant getEditedAt() { return editedAt; }
    public void setEditedAt(Instant editedAt) { this.editedAt = editedAt; }
    public List<Integer> getStepRows() { return stepRows; }
    public void setStepRows(List<Integer> stepRows) { this.stepRows = stepRows; }

    /** Evidence screenshots for the test as a whole (used when the test case has no steps). */
    private List<Screenshot> screenshots = new ArrayList<>();

    public List<Screenshot> getScreenshots() { return screenshots; }
    public void setScreenshots(List<Screenshot> screenshots) {
        this.screenshots = screenshots == null ? new ArrayList<>() : screenshots;
    }

    public int getNumber() { return number; }
    public void setNumber(int number) { this.number = number; }
    public String getExternalId() { return externalId; }
    public void setExternalId(String externalId) { this.externalId = externalId; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getScenario() { return scenario; }
    public void setScenario(String scenario) { this.scenario = scenario; }
    public String getPreconditions() { return preconditions; }
    public void setPreconditions(String preconditions) { this.preconditions = preconditions; }
    public String getTestData() { return testData; }
    public void setTestData(String testData) { this.testData = testData; }
    public String getPriority() { return priority; }
    public void setPriority(String priority) { this.priority = priority; }
    public String getExpectedResult() { return expectedResult; }
    public void setExpectedResult(String expectedResult) { this.expectedResult = expectedResult; }
    public List<Step> getSteps() { return steps; }
    public void setSteps(List<Step> steps) { this.steps = steps; }
    public Map<String, String> getOtherFields() { return otherFields; }
    public void setOtherFields(Map<String, String> otherFields) { this.otherFields = otherFields; }
    public Integer getSourceRow() { return sourceRow; }
    public void setSourceRow(Integer sourceRow) { this.sourceRow = sourceRow; }
    public String getSheet() { return sheet; }
    public void setSheet(String sheet) { this.sheet = sheet; }
    public Status getStatus() { return status; }
    public void setStatus(Status status) { this.status = status; }
    public String getActualResult() { return actualResult; }
    public void setActualResult(String actualResult) { this.actualResult = actualResult; }
    public String getComment() { return comment; }
    public void setComment(String comment) { this.comment = comment; }
    public String getExecutedBy() { return executedBy; }
    public void setExecutedBy(String executedBy) { this.executedBy = executedBy; }
    public Instant getExecutedAt() { return executedAt; }
    public void setExecutedAt(Instant executedAt) { this.executedAt = executedAt; }
}
