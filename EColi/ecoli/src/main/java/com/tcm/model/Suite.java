package com.tcm.model;

import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** One uploaded spreadsheet and the test cases extracted from it. */
public class Suite {
    private String id;
    /** The user who uploaded this suite; only they can see or change it. */
    private String ownerId;
    /** The project this suite belongs to. */
    private String projectId;
    private String name;
    private String fileName;
    private Instant uploadedAt;
    /** "One row per test case" or "One row per step" (or both, across sheets). */
    private String layout;
    private List<TestCase> testCases = new ArrayList<>();
    /**
     * Rows of the uploaded workbook (by sheet name) that held test cases deleted in the app.
     * The Excel download empties them.
     */
    private Map<String, List<Integer>> removedRows = new java.util.LinkedHashMap<>();

    public Map<String, List<Integer>> getRemovedRows() { return removedRows; }
    public void setRemovedRows(Map<String, List<Integer>> removedRows) {
        this.removedRows = removedRows == null ? new java.util.LinkedHashMap<>() : removedRows;
    }

    public Map<Status, Integer> counts() {
        Map<Status, Integer> c = new EnumMap<>(Status.class);
        for (Status s : Status.values()) c.put(s, 0);
        for (TestCase tc : testCases) c.merge(tc.getStatus(), 1, Integer::sum);
        return c;
    }

    public String getProjectId() { return projectId; }
    public void setProjectId(String projectId) { this.projectId = projectId; }
    public String getOwnerId() { return ownerId; }
    public void setOwnerId(String ownerId) { this.ownerId = ownerId; }
    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getFileName() { return fileName; }
    public void setFileName(String fileName) { this.fileName = fileName; }
    public Instant getUploadedAt() { return uploadedAt; }
    public void setUploadedAt(Instant uploadedAt) { this.uploadedAt = uploadedAt; }
    public String getLayout() { return layout; }
    public void setLayout(String layout) { this.layout = layout; }
    public List<TestCase> getTestCases() { return testCases; }
    public void setTestCases(List<TestCase> testCases) { this.testCases = testCases; }
}
