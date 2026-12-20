package com.tcm.automation;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** The StepCraft settings from application.properties. */
@Component
public class AutomationSettings {

    public static final int MIN_WAIT_MS = 100;
    public static final int MAX_WAIT_MS = 300_000;

    private final int maxParallelRuns;
    private final WaitPolicy waits;
    private final String practiceBaseUrl;
    private final boolean headless;
    private final int keepRuns;
    private final int serverPort;

    public AutomationSettings(@Value("${tcm.automation.max-parallel-runs:1}") int maxParallelRuns,
                              @Value("${stepcraft.wait.base-ms:60000}") int baseWaitMs,
                              @Value("${tcm.automation.practice-base-url:}") String practiceBaseUrl,
                              @Value("${tcm.automation.headless:true}") boolean headless,
                              @Value("${tcm.automation.keep-runs:50}") int keepRuns,
                              @Value("${server.port:8080}") int serverPort) {
        this.maxParallelRuns = Math.max(1, maxParallelRuns);
        this.waits = new WaitPolicy(Math.max(MIN_WAIT_MS, Math.min(MAX_WAIT_MS, baseWaitMs)));
        this.practiceBaseUrl = practiceBaseUrl == null ? "" : practiceBaseUrl.trim();
        this.headless = headless;
        this.keepRuns = Math.max(1, keepRuns);
        this.serverPort = serverPort;
    }

    public int maxParallelRuns() { return maxParallelRuns; }
    /** The base wait every action gets (1 minute), plus its own Extra wait. */
    public WaitPolicy waits() { return waits; }
    public int baseWaitMs() { return waits.baseMs(); }
    public boolean headless() { return headless; }
    public int keepRuns() { return keepRuns; }

    /** Where the practice site lives (the part before /practice), without a slash at the end. */
    public String practiceOrigin() {
        String base = practiceBaseUrl.isEmpty() ? "http://localhost:" + serverPort : practiceBaseUrl;
        base = base.replaceAll("/+$", "");
        return base.endsWith("/practice") ? base.substring(0, base.length() - "/practice".length()) : base;
    }
}
