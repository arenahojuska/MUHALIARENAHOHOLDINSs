// Turns the real API JSON (raw.ts) into the shapes the screens use (types.ts).
import type { RawRunStatus, RawRunSummary, RawScript } from './raw';
import type { RunInfo, RunStatus, ScriptSummary } from './types';

export function runStatus(s?: RawRunStatus | null): RunStatus {
  return s ?? 'NOT_RUN';
}

export const isBusy = (s?: RunStatus) => s === 'QUEUED' || s === 'RUNNING';

/** The last 10 real runs, oldest first. Dry runs only check the script, so they don't count. `runs` comes newest first. */
export function lastRuns(runs: RawRunSummary[]): RunInfo[] {
  return runs.filter((r) => !r.dryRun).slice(0, 10).reverse()
    .map((r) => ({ id: r.id, number: r.number, status: runStatus(r.status), at: r.endedAt ?? r.startedAt ?? r.queuedAt }));
}

export const dataRows = (s: RawScript) => Math.max(s.data?.request?.rows?.length ?? 0, s.data?.expected?.rows?.length ?? 0);

export function toSummary(s: RawScript, runs: RawRunSummary[]): ScriptSummary {
  return {
    id: s.id, name: s.name, kind: 'UI', active: s.status !== 'Inactive', createdFrom: s.importedFrom ? 'REPORT' : 'MANUAL',
    steps: s.steps.length, actions: s.steps.reduce((n, st) => n + st.actions.length, 0), dataRows: dataRows(s), lastRuns: lastRuns(runs),
  };
}
