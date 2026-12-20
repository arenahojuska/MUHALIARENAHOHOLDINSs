package com.tcm.automation;

import com.tcm.automation.model.AutomationScript;

import java.util.Locale;

/**
 * The one place that decides how long an action may wait: every action and assertion gets the base wait from the
 * server (stepcraft.wait.base-ms, 1 minute) plus its own Extra wait (0 to 5 minutes). Fixed Wait is an exact pause
 * and keeps its own time. An action goes on as soon as its element or condition is ready; it never sleeps the whole
 * time.
 */
public record WaitPolicy(int baseMs) {

    public static final int DEFAULT_BASE_MS = 60_000;
    public static final int MAX_EXTRA_MS = 300_000;

    public WaitPolicy {
        if (baseMs < 100) baseMs = 100;
    }

    /** Fixed Wait is the only action that doesn't take the base wait. */
    public static boolean usesBase(AutomationScript.Action a) {
        return a != null && !"wait_time".equals(a.type);
    }

    /** How long the action may wait, in milliseconds. */
    public int effective(AutomationScript.Action a) {
        return usesBase(a) ? baseMs + Math.max(0, Math.min(MAX_EXTRA_MS, a.extraWaitMs)) : a.waitMs;
    }

    /** Sets every action's wait to base + extra, so the runner (which reads waitMs) uses the policy. */
    public void apply(AutomationScript s) {
        if (s == null || s.steps == null) return;
        for (AutomationScript.Step st : s.steps) apply(st);
    }

    public void apply(AutomationScript.Step st) {
        if (st == null || st.actions == null) return;
        for (AutomationScript.Action a : st.actions) if (usesBase(a)) a.waitMs = effective(a);
    }

    /** "1 min 20 s (1 min default + 20 s extra)", or "1 min (the default)" without extra. */
    public static String describe(int totalMs, int extraMs) {
        int extra = Math.max(0, Math.min(extraMs, totalMs));
        int base = totalMs - extra;
        return extra == 0 ? time(totalMs) + " (the default)" : time(totalMs) + " (" + time(base) + " default + " + time(extra) + " extra)";
    }

    /** "1 min 20 s", "1 min", "45 s", "1.5 s". */
    public static String time(int ms) {
        if (ms < 60_000 || ms % 1000 != 0) {
            if (ms >= 60_000) return ms / 60_000 + " min " + String.format(Locale.ROOT, "%.1f s", (ms % 60_000) / 1000.0);
            return ms % 1000 == 0 ? ms / 1000 + " s" : String.format(Locale.ROOT, "%.1f s", ms / 1000.0);
        }
        int min = ms / 60_000, s = (ms % 60_000) / 1000;
        return min + " min" + (s == 0 ? "" : " " + s + " s");
    }
}
