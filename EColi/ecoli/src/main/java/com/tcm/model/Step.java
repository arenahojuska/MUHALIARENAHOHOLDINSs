package com.tcm.model;

/** One step of a test case: what to do, what should happen, and (once run) how it went. */
public class Step {
    private int number;
    private String action;
    private String expected;
    /** Result of this step in the test runner. NOT_RUN until the tester marks it. */
    private Status outcome = Status.NOT_RUN;
    private String comment;
    /** 0-based row in the uploaded sheet for steps that had their own row (one-row-per-step layout). */
    private Integer sourceRow;
    /** Evidence screenshots for this step, in the order they were added. */
    private java.util.List<Screenshot> screenshots = new java.util.ArrayList<>();

    public Step() {}

    public java.util.List<Screenshot> getScreenshots() { return screenshots; }
    public void setScreenshots(java.util.List<Screenshot> screenshots) {
        this.screenshots = screenshots == null ? new java.util.ArrayList<>() : screenshots;
    }

    public Step(int number, String action, String expected) {
        this.number = number;
        this.action = action;
        this.expected = expected;
    }

    public int getNumber() { return number; }
    public void setNumber(int number) { this.number = number; }
    public String getAction() { return action; }
    public void setAction(String action) { this.action = action; }
    public String getExpected() { return expected; }
    public void setExpected(String expected) { this.expected = expected; }
    public Status getOutcome() { return outcome == null ? Status.NOT_RUN : outcome; }
    public void setOutcome(Status outcome) { this.outcome = outcome; }
    public String getComment() { return comment; }
    public void setComment(String comment) { this.comment = comment; }
    public Integer getSourceRow() { return sourceRow; }
    public void setSourceRow(Integer sourceRow) { this.sourceRow = sourceRow; }
}
