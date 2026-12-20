package com.tcm.gen;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Everything Test case generation produced for a Test management project (master list 1B), copied into the project
 * so it stays when the test design is deleted. Each generation that updates the project adds a version.
 * Saved as data/project-designs/&lt;projectId&gt;/design.json; the source documents sit next to it in sources/v&lt;N&gt;/.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class ProjectDesign {

    public String projectId;
    public String ownerId;
    /** Which suite holds the test cases of each scenario ("&lt;generation id&gt;/TS_01" → suite id), so a later run updates the same suites. */
    public Map<String, String> scenarioSuites = new LinkedHashMap<>();
    /** The test designs that updated this project. */
    public List<String> generationIds = new ArrayList<>();
    public List<Version> versions = new ArrayList<>();

    public Version latest() {
        return versions.isEmpty() ? null : versions.get(versions.size() - 1);
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Version {
        public int number;
        public Instant at;
        public String by;
        public String generationId;
        public String generationName;
        public String model;
        /** Made from a generation that stopped or failed part way ("from what's done so far"). */
        public boolean partial;
        /** "Generated from Leave_Request_BRS_v1.pdf on 19 Dec 2026, 07:26 SAST" */
        public String sourceLine;
        /** The source documents kept with this version (file names in sources/v&lt;number&gt;/). */
        public List<String> sources = new ArrayList<>();
        public String processName;
        public String summary;
        public List<String> actors = new ArrayList<>();
        public List<Generation.Requirement> requirements = new ArrayList<>();
        public List<Generation.FlowStep> flow = new ArrayList<>();
        public List<Generation.Scenario> scenarios = new ArrayList<>();
        public List<Generation.Question> questions = new ArrayList<>();
        /** The traceability matrix as generated: requirement id → the generated test case ids ("TC 3") that cover it. */
        public Map<String, List<String>> matrix = new LinkedHashMap<>();
        /** How many test cases the generation wrote. */
        public int testCases;
        /** What changed compared with the version before, in a short sentence. */
        public String changes;
    }
}
