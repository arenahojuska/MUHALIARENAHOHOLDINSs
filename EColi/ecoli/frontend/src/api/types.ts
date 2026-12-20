// Shapes the screens need. Map these to the real StepCraft JSON from the Spring Boot API.
export type RunStatus = 'PASSED' | 'FAILED' | 'RUNNING' | 'QUEUED' | 'CANCELLED' | 'SOFT_FAILED' | 'BLOCKED' | 'SKIPPED' | 'WAITING' | 'NOT_RUN';
export type CreatedFrom = 'MANUAL' | 'REPORT' | 'API_FILE';

/** One real run (never a dry run). */
export interface RunInfo { id: string; number: number; status: RunStatus; at?: string; }

export interface ScriptSummary {
  id: string;
  active: boolean;
  name: string;
  kind: 'UI' | 'API';
  createdFrom: CreatedFrom;
  steps: number;
  actions: number;
  dataRows: number;
  lastRuns: RunInfo[];   // newest last, up to 10
}

/** The pills on action cards (components/CategoryIcon.tsx). */
export type ActionCategory = 'MOUSE' | 'FORMS' | 'TYPING' | 'ASSERT' | 'PAGES' | 'API' | 'WAITS' | 'POPUPS' | 'TABLES' | 'DATA' | 'DOWNLOADS';

export const BASE_WAIT_MS = 60_000;
