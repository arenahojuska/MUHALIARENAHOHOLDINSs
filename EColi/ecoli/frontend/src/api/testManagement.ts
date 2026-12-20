// Test management, Test case generation and the signed-in user.
import { api, del, enc, get, patch, post, put } from './client';
import type { RawGeneration, RawMe, RawProject } from './raw';

export const auth = {
  me: () => get<RawMe>('/auth/me'),
  login: (email: string, password: string) => post<RawMe>('/auth/login', { email, password }),
  changePassword: (currentPassword: string, newPassword: string) => post<RawMe>('/auth/password', { currentPassword, newPassword }),
  updateProfile: (p: { name?: string; jobTitle?: string }) => patch<RawMe>('/auth/me', p),
  logout: () => post<void>('/auth/logout'),
  stats: () => get<{ suites: number; testPoints: number; executed: number; passed: number; failed: number; executedByMe: number }>('/auth/stats'),
};

/* ---------- suites and test cases ---------- */

export type Outcome = 'PASS' | 'FAIL' | 'BLOCKED' | 'NOT_APPLICABLE' | 'NOT_RUN';
export interface Shot { id: string; addedBy?: string | null; addedAt?: string | null }
export interface CaseStep { number: number; action?: string | null; expected?: string | null; outcome?: Outcome | null; comment?: string | null; screenshots?: Shot[] }
export interface TestCase {
  number: number; externalId?: string | null; title: string; scenario?: string | null; preconditions?: string | null; testData?: string | null; priority?: string | null;
  expectedResult?: string | null; steps: CaseStep[]; otherFields: Record<string, string>; sheet?: string | null; status: Outcome; actualResult?: string | null; comment?: string | null;
  executedBy?: string | null; executedAt?: string | null; editedBy?: string | null; editedAt?: string | null; screenshots?: Shot[];
}
export interface Suite { id: string; projectId: string; name: string; fileName?: string | null; uploadedAt?: string | null; layout?: string | null; testCases: TestCase[] }
export interface SuiteSummary { id: string; projectId: string; name: string; fileName?: string | null; uploadedAt?: string | null; layout?: string | null; total: number; counts: Partial<Record<Outcome, number>> }
export interface CaseBody {
  title: string; externalId: string; priority: string; scenario: string; preconditions: string; testData: string; expectedResult: string;
  steps: { from: number | null; action: string; expected: string }[]; sheet?: string | null; requirements?: string[] | null;
}
export interface ResultBody { status?: Outcome; actualResult?: string; comment?: string; steps?: { index: number; outcome?: Outcome; comment?: string }[] }

const S = '/suites';
export const suites = {
  list: () => get<SuiteSummary[]>(S),
  get: (id: string) => get<Suite>(`${S}/${enc(id)}`),
  upload: (projectId: string, file: File) => { const f = new FormData(); f.set('file', file); f.set('projectId', projectId); return post<Suite>(S, f); },
  create: (projectId: string, name: string) => post<Suite>(`${S}/create`, { projectId, name }),
  change: (id: string, body: { name?: string; projectId?: string }) => patch<SuiteSummary>(`${S}/${enc(id)}`, body),
  remove: (ids: string[]) => post<{ deleted: number }>(`${S}/delete`, { ids }),
  reset: (id: string) => post<Suite>(`${S}/${enc(id)}/reset`),
  outcome: (id: string, numbers: number[], status: Outcome) => post<TestCase[]>(`${S}/${enc(id)}/outcome`, { numbers, status }),
  addCase: (id: string, body: CaseBody) => post<TestCase>(`${S}/${enc(id)}/testcases`, body),
  editCase: (id: string, n: number, body: CaseBody) => put<TestCase>(`${S}/${enc(id)}/testcases/${n}/details`, body),
  deleteCase: (id: string, n: number) => del<Suite>(`${S}/${enc(id)}/testcases/${n}`),
  /** keepalive: a note typed just before the tab closes still gets saved. */
  result: (id: string, n: number, body: ResultBody) => api<TestCase>(`${S}/${enc(id)}/testcases/${n}`, { method: 'PUT', body: JSON.stringify(body), keepalive: true }),
  addShot: (id: string, n: number, step: number | null, file: File) => {
    const f = new FormData();
    f.set('file', file, file.name || 'screenshot.png');
    return post<TestCase>(`${S}/${enc(id)}/testcases/${n}/screenshots${step == null ? '' : `?step=${step}`}`, f);
  },
  deleteShot: (id: string, n: number, shot: string) => del<TestCase>(`${S}/${enc(id)}/testcases/${n}/screenshots/${enc(shot)}`),
  shotUrl: (id: string, shot: string) => `/api${S}/${enc(id)}/screenshots/${enc(shot)}`,
  excelUrl: (id: string) => `/api${S}/${enc(id)}/export`,
  wordUrl: (id: string, n: number) => `/api${S}/${enc(id)}/testcases/${n}/word`,
  wordZipUrl: (id: string, numbers: number[]) => `/api${S}/${enc(id)}/word-zip${numbers.length ? `?numbers=${numbers.join(',')}` : ''}`,
};

/* ---------- projects, and what generation made for them ---------- */

export interface Requirement { id: string; title: string; description?: string | null; type?: string | null; source?: string | null; status?: string | null; changeNote?: string | null }
export interface FlowStep { id: string; type: string; actor?: string | null; label: string; description?: string | null; next: { to: string; label?: string | null }[]; requirementIds: string[] }
export interface Scenario { id: string; name: string; description?: string | null; priority?: string | null; requirementIds: string[]; stepIds: string[] }
export interface Question { id: string; question: string; source?: string | null; kind: string; requirementIds: string[]; scenarioId?: string | null }
export interface DesignVersion {
  number: number; at: string; by?: string | null; generationId?: string | null; generationName?: string | null; model?: string | null; partial: boolean; sourceLine?: string | null; sources: string[];
  processName?: string | null; summary?: string | null; actors: string[]; requirements: Requirement[]; flow: FlowStep[]; scenarios: Scenario[]; questions: Question[];
  matrix: Record<string, string[]>; testCases: number; changes?: string | null;
}
export interface Design { latest: DesignVersion; versions: { number: number; at: string; partial: boolean; changes: string; generationName: string }[] }
export interface MatrixCase { suiteId: string; number: number; id?: string | null; title: string; status: string }
export interface MatrixRow { requirementId: string; title: string; description?: string | null; source?: string | null; type?: string | null; notApplicable: boolean; testCases: MatrixCase[] }
export interface Matrix { version: number; requirements: number; covered: number; coveragePercent: number; rows: MatrixRow[] }

const P = '/projects';
export const projects = {
  list: () => get<RawProject[]>(P),
  create: (name: string) => post<RawProject>(P, { name }),
  rename: (id: string, name: string) => patch<RawProject>(`${P}/${enc(id)}`, { name }),
  remove: (id: string) => del<unknown>(`${P}/${enc(id)}`),
  /** 404 when the project wasn't generated. */
  design: (id: string) => get<Design>(`${P}/${enc(id)}/design`),
  designVersion: (id: string, n: number) => get<DesignVersion>(`${P}/${enc(id)}/design/versions/${n}`),
  matrix: (id: string) => get<Matrix>(`${P}/${enc(id)}/design/matrix`),
  reportUrl: (id: string) => `/api${P}/${enc(id)}/export`,
  matrixUrl: (id: string, format: 'xlsx' | 'pdf') => `/api${P}/${enc(id)}/design/matrix/${format}`,
  sourceUrl: (id: string, version: number, name: string) => `/api${P}/${enc(id)}/design/versions/${version}/sources/${enc(name)}`,
  flowPdf: async (id: string, png: Blob) => {
    const f = new FormData();
    f.set('file', png, 'flow.png');
    const res = await fetch(`/api${P}/${enc(id)}/design/flow.pdf`, { method: 'POST', body: f, credentials: 'same-origin' });
    if (!res.ok) throw new Error((await res.json().catch(() => null) as { error?: string } | null)?.error ?? "The PDF couldn't be made.");
    return res.blob();
  },
};

/* ---------- test case generation ---------- */

export interface StartGeneration {
  projectId: string; name: string; notes?: string; files: File[];
  createProject?: boolean; projectMode?: 'new' | 'existing'; targetProjectId?: string; projectName?: string;
}
export interface GenerationSummary {
  id: string; projectId: string; name: string; status: RawGeneration['status']; stage?: string | null; progress: number; error?: string | null; createdAt?: string; createdBy?: string | null;
  requirements: number; steps: number; scenarios: number; testCases: number; questions: number; suiteId?: string | null;
}
/** What the live progress screen shows; see GenerationProgress.java. */
export interface Progress {
  id: string; projectId: string; name: string; status: RawGeneration['status']; task: 'generate' | 'refine'; stage: number; percent: number; doing: string; scenario?: string | null; pausing: boolean;
  message: string; error?: string | null; documents: number; requirements: number; scenariosFinished: number; testCases: number; elapsedSeconds: number; waitSeconds: number; waitForLimit: boolean;
  retryAttempt: number; retryOf: number; retryPart: number; retrySmaller: boolean; scenarios: { id: string; name: string; state: 'done' | 'active' | 'queued'; testCases: string[] }[];
  tmProjectId?: string | null; tmMessage?: string | null; tmError?: string | null; tmChanges?: string | null; hasInputs: boolean;
}

const G = '/generations';
const filesForm = (files: File[]) => { const f = new FormData(); files.forEach((x) => f.append('files', x, x.name)); return f; };
export const generations = {
  /** Without a project: all of the user's, which is what the finished-notification looks at. */
  list: (projectId?: string) => get<GenerationSummary[]>(`${G}${projectId ? `?projectId=${enc(projectId)}` : ''}`),
  get: (id: string) => get<RawGeneration>(`${G}/${enc(id)}`),
  progress: (id: string) => get<Progress>(`${G}/${enc(id)}/progress`),
  start: (s: StartGeneration) => {
    const f = filesForm(s.files);
    f.set('projectId', s.projectId);
    f.set('name', s.name);
    if (s.notes) f.set('notes', s.notes);
    if (s.createProject !== undefined) f.set('createProject', String(s.createProject));
    if (s.projectMode) f.set('projectMode', s.projectMode);
    if (s.targetProjectId) f.set('targetProjectId', s.targetProjectId);
    if (s.projectName) f.set('projectName', s.projectName);
    return post<RawGeneration>(G, f);
  },
  pause: (id: string) => post<RawGeneration>(`${G}/${enc(id)}/pause`),
  continueRun: (id: string) => post<RawGeneration>(`${G}/${enc(id)}/continue`),
  retry: (id: string) => post<RawGeneration>(`${G}/${enc(id)}/retry`),
  undo: (id: string) => post<RawGeneration>(`${G}/${enc(id)}/undo`),
  prompt: (id: string, prompt: string, scenarioId: string | null) => post<RawGeneration>(`${G}/${enc(id)}/prompt`, { prompt, scenarioId }),
  changeRequirements: (id: string, text: string, files: File[]) => { const f = filesForm(files); if (text) f.set('text', text); return post<RawGeneration>(`${G}/${enc(id)}/requirements`, f); },
  setExecution: (id: string, n: number, execution: string) => put<RawGeneration['testCases'][number]>(`${G}/${enc(id)}/cases/${n}/execution`, { execution }),
  save: (id: string, name: string) => post<Suite>(`${G}/${enc(id)}/save`, { name }),
  /** Try again, or "Create the project from what's done so far". */
  makeProject: (id: string, target?: RawGeneration['target']) => post<RawGeneration>(`${G}/${enc(id)}/project`, target ?? {}),
  saveFlowImage: (id: string, png: Blob) => { const f = new FormData(); f.set('file', png, 'flow.png'); return post<unknown>(`${G}/${enc(id)}/flow-image`, f); },
  downloadUrl: (id: string, what: 'all' | 'testcases' | 'traceability' | 'flow') => `/api${G}/${enc(id)}/download/${what}`,
  remove: (id: string) => del<void>(`${G}/${enc(id)}`),
};
