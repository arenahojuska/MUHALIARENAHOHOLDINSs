// The JSON the Spring Boot API really sends (field names as in the Java classes). The screens use types.ts;
// map.ts turns these into those.

export type RawRunStatus = 'QUEUED' | 'RUNNING' | 'PASSED' | 'FAILED' | 'CANCELLED';
export type RawActionStatus = 'WAITING' | 'RUNNING' | 'PASSED' | 'FAILED' | 'SOFT_FAILED' | 'SKIPPED' | 'BLOCKED' | string;

export interface RawLocator {
  type: string; role?: string | null; value?: string | null; exact?: boolean; pick?: string; nth?: number | null;
  hasText?: string | null; hasNotText?: string | null; inFrame?: string | null; bankId?: string | null; bankName?: string | null;
}

export interface RawAction {
  id: string; order?: number; type: string | null; description?: string | null;
  fields: Record<string, unknown>; locator?: RawLocator | null;
  /** Fixed Wait: the pause. Others: base + extraWaitMs, set by the server. */
  waitMs: number; extraWaitMs: number; enabled: boolean; continueOnFailure: boolean;
}

export interface RawBrowser { type: string; width: number; height: number; headless: boolean; options: Record<string, boolean> }

export interface RawStep {
  id: string; order?: number; name: string; description?: string | null; type?: string; enabled: boolean;
  setup: boolean; stopOnFailure: boolean; browser: RawBrowser; actions: RawAction[];
}

export interface RawDataTable { columns: string[]; rows: string[][]; }

export interface RawScript {
  id: string; ownerId?: string; projectId: string; name: string; description?: string | null; status: 'Active' | 'Inactive' | string;
  settings: { screenshotMode: string; headless: boolean };
  createdAt?: string; createdBy?: string; updatedAt?: string; updatedBy?: string;
  importedFrom?: string | null; importedAt?: string | null; runCount: number; version: number;
  data: { request: RawDataTable; expected: RawDataTable }; steps: RawStep[];
}

/** What's wrong with something that couldn't be saved or run. Numbers start at 1; 0 = not about a step or action. */
export interface RawProblem {
  stepId?: string | null; stepNumber: number; stepName?: string | null; actionId?: string | null; actionNumber: number; actionName?: string | null;
  field?: string | null; fieldLabel?: string | null; message: string;
}

export interface RawBankItem {
  id: string; name: string; description?: string | null; locator: RawLocator; describe: string;
  usages: { scriptId: string; scriptName: string; stepId: string; stepNumber: number; stepName: string; actionId: string; actionNumber: number; actionName: string }[];
  updatedAt?: string; updatedBy?: string;
}
export interface RawTestFile { name: string; size: number; [k: string]: unknown }
export interface RawLocatorTest { count: number | null; message: string; image?: string | null }

/** One run in a list (RunService.Summary). Lists come newest first. */
export interface RawRunSummary {
  id: string; scriptId: string; projectId: string; scriptName: string; number: number; startedBy?: string; queuedAt: string;
  startedAt?: string | null; endedAt?: string | null; status: RawRunStatus; dryRun: boolean; passRate?: number | null; durationMs?: number | null;
  permutations: number; failedPermutations: number; rerunOf?: number | null; scopeLabel?: string | null;
}

export interface RawScriptSummary {
  id: string; projectId: string; name: string; description?: string | null; status: string; steps: number; actions: number;
  lastRun?: RawRunSummary | null;
}

export interface RawProjectScripts { id: string; name: string; scripts: RawScriptSummary[] }

export interface RawOverview {
  projects: RawProjectScripts[]; baseWaitMs: number; recentRuns: RawRunSummary[];
  projectNames: Record<string, string>; passed: number; failed: number;
}

export interface RawCatalogField { key: string; label: string; kind?: string; required?: boolean; options?: { value: string; label: string }[] | null; defaultValue?: unknown; hint?: string | null; min?: number | null; max?: number | null; showWhen?: string | null }
export interface RawActionType { id: string; name: string; category: string; help: string; locator: 'none' | 'optional' | 'required' | string; fields: RawCatalogField[]; assertion: boolean; get: boolean; warning?: string | null }
export interface RawCatalog { categories: { id: string; name: string; [k: string]: unknown }[]; types: RawActionType[]; locatorTypes: { value: string; label: string }[]; roles: string[]; practiceFiles: string[]; [k: string]: unknown }

/** Everything "Why it failed" shows. */
export interface RawFailure {
  reason: string; customMessage?: string | null; expected?: string | null; actual?: string | null; locator?: string | null; matchCount?: number | null;
  screenshot?: string | null; lastPassedScreenshot?: string | null; lastPassedName?: string | null; url?: string | null; title?: string | null;
  suggestion?: string | null; waited?: string | null; technical?: string | null;
}
export interface RawActionResult {
  /** The data row from 1; 0 when the script has no data rows. */
  permutation: number; stepId: string; actionId: string; stepNumber: number; stepName: string; setupStep: boolean;
  actionNumber: number; actionName: string; type: string; category?: string | null; summary?: string | null; status: RawActionStatus;
  detail?: string | null; startedAt?: string | null; durationMs?: number | null; value?: string | null; variable?: string | null;
  used: { field: string; template: string; value: string }[]; files: { file: string; name: string; size: number }[];
  screenshots: { file: string; when: string }[]; notes: string[]; consoleErrors: string[]; networkErrors: string[]; failure?: RawFailure | null;
}
export interface RawPermutation { row: number; request: Record<string, string>; expected: Record<string, string>; status?: RawRunStatus | null }
export interface RawTotals { total: number; passed: number; failed: number; softFailed: number; skipped: number; cancelled: number; blocked: number; passRate?: number | null; durationMs?: number | null }
export interface RawRun {
  id: string; scriptId: string; projectId: string; scriptName: string; number: number; startedBy?: string | null; status: RawRunStatus;
  queuedAt: string; startedAt?: string | null; endedAt?: string | null; stepId?: string | null; fromActionId?: string | null; scopeLabel?: string | null;
  dryRun: boolean; screenshotMode?: string | null; rerunOf?: number | null; permutations: RawPermutation[]; browser?: string | null; headless: boolean;
  error?: string | null; notes: string[]; problems: RawProblem[]; results: RawActionResult[]; totals: RawTotals;
}

/* ---------- import from a report ---------- */

export interface RawImportItem {
  id: string; reportStep?: number | null; kind: 'action' | 'skipped' | 'review' | 'suggested'; include: boolean; reason?: string | null; warning?: string | null;
  reportText?: string | null; action?: RawAction | null; [k: string]: unknown;
}
export interface RawImportStep { key: string; group: number; name: string; pageUrl?: string | null; items: RawImportItem[] }
export interface RawImportDraft { scriptName?: string | null; window?: string | null; steps: RawImportStep[] }
export interface RawImport {
  id: string; projectId: string; scriptId?: string | null; fileName: string; status: 'RUNNING' | 'READY' | 'FAILED'; stage: string; done: string[];
  error?: string | null; banner?: string | null; notes: string[]; draft?: RawImportDraft | null;
}
export interface ImportOptions { oneStep: boolean; requestData: boolean; objectBank: boolean; suggestChecks: boolean }

export interface RawProject { id: string; name: string; createdAt?: string; suites: number; total: number; counts: Record<string, number> }

export interface RawMe { id: string; name: string; email: string; jobTitle?: string | null; initials: string; mustChangePassword: boolean; lastLoginAt?: string | null }

export type RawGenerationStatus = 'QUEUED' | 'RUNNING' | 'PAUSED' | 'DONE' | 'FAILED';
/** One prompt, or one set of changed requirements, given after the test cases were written. */
export interface RawPrompt {
  id: string; text?: string | null; scenarioId?: string | null; by?: string | null; at: string; status: 'RUNNING' | 'DONE' | 'FAILED' | 'UNDONE'; reply?: string | null; error?: string | null;
  added: number; changed: number; removed: number; kind: 'prompt' | 'requirements'; files: string[]; requirementsNew: number; requirementsChanged: number; requirementsNotApplicable: number;
}
export interface RawGenCase {
  number: number; scenarioId: string; title: string; priority?: string | null; category?: string | null; preconditions?: string | null; testData?: string | null;
  requirementIds: string[]; steps: { action: string; expected?: string | null }[]; notes?: string | null; execution?: string | null; executionReason?: string | null;
}
export interface RawGeneration {
  id: string; projectId: string; name: string; status: RawGenerationStatus; task: 'generate' | 'refine'; stage?: string | null; progress: number; error?: string | null;
  createdAt?: string; createdBy?: string | null; warnings: string[]; processName?: string | null; summary?: string | null; actors: string[];
  sources: { name: string; kind?: string | null; note?: string | null }[];
  requirements: { id: string; title: string; description?: string | null; type?: string | null; source?: string | null; status?: string | null; changeNote?: string | null }[];
  flow: { id: string; type: string; actor?: string | null; label: string; description?: string | null; next: { to: string; label?: string | null }[]; requirementIds: string[] }[];
  scenarios: { id: string; name: string; description?: string | null; priority?: string | null; requirementIds: string[]; stepIds: string[] }[];
  testCases: RawGenCase[]; questions: { id: string; question: string; source?: string | null; kind: string; requirementIds: string[]; scenarioId?: string | null }[];
  prompts: RawPrompt[]; undoCases?: unknown[] | null; suiteId?: string | null; hasFlowImage: boolean;
  target?: { create: boolean; mode: 'new' | 'existing'; projectId?: string | null; name?: string | null };
  tmProjectId?: string | null; tmMessage?: string | null; tmError?: string | null; tmChanges?: string | null; model?: string | null;
}
