package com.tcm.automation.runner;

/**
 * A failure StepCraft itself found (not Playwright), already in plain English: the reason is shown as it is,
 * with the expected and actual values when there are some.
 */
public class CheckFailed extends AssertionError {

    private final String expected;
    private final String actual;
    private final String suggestion;

    public CheckFailed(String reason) {
        this(reason, null, null, null);
    }

    public CheckFailed(String reason, String expected, String actual, String suggestion) {
        super(reason);
        this.expected = expected;
        this.actual = actual;
        this.suggestion = suggestion;
    }

    public String expected() {
        return expected;
    }

    public String actual() {
        return actual;
    }

    public String suggestion() {
        return suggestion;
    }
}
