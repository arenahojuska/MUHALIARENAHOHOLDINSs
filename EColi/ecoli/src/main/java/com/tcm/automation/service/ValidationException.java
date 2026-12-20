package com.tcm.automation.service;

import java.util.List;

/** What's wrong with something a tester tried to save or run, field by field. */
public class ValidationException extends RuntimeException {

    /**
     * One problem. stepNumber and actionNumber start at 1 and are 0 when it isn't about a step or action.
     * field is the field's key, like "text", "waitMs" or "locator.value"; null when it's about the whole thing.
     */
    public record Problem(String stepId, int stepNumber, String stepName, String actionId, int actionNumber, String actionName,
                          String field, String fieldLabel, String message) {

        public static Problem general(String message) {
            return new Problem(null, 0, null, null, 0, null, null, null, message);
        }
    }

    private final transient List<Problem> problems;

    public ValidationException(List<Problem> problems) {
        super(problems.isEmpty() ? "Something isn't valid." : problems.get(0).message());
        this.problems = List.copyOf(problems);
    }

    public ValidationException(String message) {
        this(List.of(Problem.general(message)));
    }

    public List<Problem> problems() {
        return problems;
    }
}
