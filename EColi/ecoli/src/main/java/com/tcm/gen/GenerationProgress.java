package com.tcm.gen;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Everything the live progress screen shows about a running test design, and nothing more, so it can be asked for every
 * two seconds. Worked out from the generation as it stands; nothing here is estimated or made up.
 *
 * @param stage          0 Reading documents, 1 Business process flow, 2 Traceability matrix, 3 Test case designs,
 *                       4 Test management project, 5 finished
 * @param doing          what it's doing right now, in words, without any wait or retry
 * @param scenario       the scenario being written, or null
 * @param waitSeconds    seconds left of a wait for Egoli, 0 when it isn't waiting
 * @param waitForLimit   true when the wait is the free plan's limit, false when Egoli is busy or can't be reached
 * @param retryAttempt   0 when it isn't retrying
 * @param elapsedSeconds how long it has worked in total (pauses don't count)
 */
public record GenerationProgress(String id, String projectId, String name, String status, String task, int stage, int percent,
                                 String doing, String scenario, boolean pausing, String message, String error, int documents,
                                 int requirements, int scenariosFinished, int testCases, long elapsedSeconds,
                                 long waitSeconds, boolean waitForLimit, int retryAttempt, int retryOf, int retryPart, boolean retrySmaller,
                                 List<ScenarioProgress> scenarios, String tmProjectId, String tmMessage, String tmError, String tmChanges,
                                 boolean hasInputs) {

    /** One scenario, with the titles of its finished test cases. state: done, active or queued. */
    public record ScenarioProgress(String id, String name, String state, List<String> testCases) {}

    public static GenerationProgress of(Generation g, boolean hasInputs) {
        boolean running = g.status == Generation.Status.RUNNING || g.status == Generation.Status.QUEUED;
        int stage = stage(g);
        Generation.Live live = g.live;
        long wait = live.waitUntil == null || !running ? 0 : Math.max(0, (Duration.between(Instant.now(), live.waitUntil).toMillis() + 999) / 1000);

        List<ScenarioProgress> list = new ArrayList<>();
        List<Generation.Scenario> scenarios = new ArrayList<>(g.scenarios); // the job adds to these while we read
        List<Generation.GenCase> cases = new ArrayList<>(g.testCases);
        for (int i = 0; i < scenarios.size(); i++) {
            Generation.Scenario s = scenarios.get(i);
            String state = i < g.scenariosWritten ? "done" : i == g.scenariosWritten && stage == 3 ? "active" : "queued";
            list.add(new ScenarioProgress(s.id, s.name, state, cases.stream().filter(c -> s.id.equals(c.scenarioId)).map(c -> c.title).toList()));
        }
        String stageText = g.stage == null ? "" : g.stage;
        String doing = stageText.split(" · ", 2)[0];
        long elapsed = g.workedMillis + (live.startedAt == null ? 0 : Duration.between(live.startedAt, Instant.now()).toMillis());
        return new GenerationProgress(g.id, g.projectId, g.name, g.status.name(), g.task, stage, g.progress, doing,
                stage == 3 && g.scenariosWritten < scenarios.size() ? scenarios.get(g.scenariosWritten).name : null,
                running && live.pausing, stageText, g.error, g.sources.size(), g.requirements.size(), g.scenariosWritten, cases.size(),
                Math.max(0, elapsed / 1000), wait, live.waitForLimit, running ? live.retryAttempt : 0, SafeJson.RETRIES, live.retryPart, live.retrySmaller,
                list, g.tmProjectId, g.tmMessage, g.tmError, g.tmChanges, hasInputs);
    }

    /** Worked out from what's finished, not from the percentage. */
    static int stage(Generation g) {
        if (g.status == Generation.Status.DONE) return 5;
        if (g.requirements.isEmpty() || g.requirementPartsDone < g.requirementParts) return 0;
        if (g.flow.isEmpty()) return 1;
        if (g.scenarios.isEmpty()) return 2;
        return g.scenariosWritten < g.scenarios.size() ? 3 : 4;
    }
}
