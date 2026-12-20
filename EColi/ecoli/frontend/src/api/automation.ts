// StepCraft (Automation) endpoints: /api/automation/...
import { del, enc, get, post, put } from './client';
import type { ImportOptions, RawBankItem, RawCatalog, RawImport, RawImportDraft, RawLocator, RawLocatorTest, RawOverview, RawRun, RawRunSummary, RawScript, RawStep, RawTestFile } from './raw';

const A = '/automation';

export const automation = {
  health: () => get<{ status: string; browserInstalled: boolean; message?: string }>(`${A}/health`),
  catalog: () => get<RawCatalog>(`${A}/catalog`),
  overview: () => get<RawOverview>(`${A}/overview`),

  /** The project's scripts, complete (steps and data too). */
  scripts: (projectId: string) => get<RawScript[]>(`${A}/projects/${enc(projectId)}/scripts`),
  createScript: (projectId: string, name: string, description?: string) =>
    post<RawScript>(`${A}/projects/${enc(projectId)}/scripts`, { name, description }),
  script: (id: string) => get<RawScript>(`${A}/scripts/${enc(id)}`),
  updateScript: (id: string, d: { name?: string; description?: string; status?: string; screenshotMode?: string; headless?: boolean }) =>
    put<RawScript>(`${A}/scripts/${enc(id)}`, d),
  deleteScript: (id: string) => del<void>(`${A}/scripts/${enc(id)}`),
  duplicateScript: (id: string) => post<RawScript>(`${A}/scripts/${enc(id)}/duplicate`),

  addStep: (scriptId: string, step: Partial<RawStep>) => post<RawScript>(`${A}/scripts/${enc(scriptId)}/steps`, step),
  updateStep: (scriptId: string, step: RawStep) => put<RawScript>(`${A}/scripts/${enc(scriptId)}/steps/${enc(step.id)}`, step),
  deleteStep: (scriptId: string, stepId: string) => del<RawScript>(`${A}/scripts/${enc(scriptId)}/steps/${enc(stepId)}`),
  duplicateStep: (scriptId: string, stepId: string) => post<RawScript>(`${A}/scripts/${enc(scriptId)}/steps/${enc(stepId)}/duplicate`),
  orderSteps: (scriptId: string, ids: string[]) => post<RawScript>(`${A}/scripts/${enc(scriptId)}/steps/order`, { ids }),

  saveData: (scriptId: string, data: RawScript['data']) => put<RawScript>(`${A}/scripts/${enc(scriptId)}/data`, data),

  run: (scriptId: string, options: Record<string, unknown> = {}) => post<{ id: string }>(`${A}/scripts/${enc(scriptId)}/runs`, options),
  runs: (scriptId: string) => get<{ runs: RawRunSummary[]; running: boolean }>(`${A}/scripts/${enc(scriptId)}/runs`),
  runDetail: (runId: string) => get<RawRun>(`${A}/runs/${enc(runId)}`),
  stopRun: (runId: string) => post<unknown>(`${A}/runs/${enc(runId)}/stop`),
  rerunFailed: (runId: string) => post<{ id: string }>(`${A}/runs/${enc(runId)}/rerun-failed`),
  /** Live run updates (Server-Sent Events). */
  runEvents: (runId: string) => new EventSource(`/api${A}/runs/${enc(runId)}/events`),
  screenshotUrl: (runId: string, file: string) => `/api${A}/runs/${enc(runId)}/screenshots/${enc(file)}`,

  runFileUrl: (runId: string, file: string) => `/api${A}/runs/${enc(runId)}/files/${enc(file)}`,

  objectBank: (projectId: string) => get<RawBankItem[]>(`${A}/projects/${enc(projectId)}/object-bank`),
  addBankItem: (projectId: string, item: { name: string; description?: string; locator: RawLocator }) =>
    post<RawBankItem>(`${A}/projects/${enc(projectId)}/object-bank`, item),
  updateBankItem: (projectId: string, id: string, item: { name: string; description?: string; locator: RawLocator }) =>
    put<RawBankItem>(`${A}/projects/${enc(projectId)}/object-bank/${enc(id)}`, item),
  deleteBankItem: (projectId: string, id: string) => del<void>(`${A}/projects/${enc(projectId)}/object-bank/${enc(id)}`),
  testBankLocator: (projectId: string, url: string, locator: RawLocator) => post<RawLocatorTest>(`${A}/projects/${enc(projectId)}/object-bank/test`, { url, locator }),
  /** `step` is what's in the editor, saved or not; `field` is for an action's second locator, like Drop on. */
  testLocator: (scriptId: string, step: RawStep, actionIndex: number, field?: string) =>
    post<RawLocatorTest>(`${A}/scripts/${enc(scriptId)}/test-locator`, { step, actionIndex, field: field ?? null }),

  files: (scriptId: string) => get<{ files: RawTestFile[]; maxBytes: number }>(`${A}/scripts/${enc(scriptId)}/files`),
  uploadFile: (scriptId: string, file: File, replace = false) => {
    const f = new FormData();
    f.set('file', file);
    f.set('replace', String(replace));
    return post<RawTestFile>(`${A}/scripts/${enc(scriptId)}/files`, f);
  },
  deleteFile: (scriptId: string, name: string) => del<void>(`${A}/scripts/${enc(scriptId)}/files/${enc(name)}`),
  fileUrl: (scriptId: string, name: string) => `/api${A}/scripts/${enc(scriptId)}/files/${enc(name)}`,

  /** Uploads a TestFlow report and starts reading it; the review screen takes it from there. */
  importReport: (projectId: string, file: File, options?: ImportOptions, scriptId?: string | null) => {
    const f = new FormData();
    f.set('file', file);
    if (scriptId) f.set('scriptId', scriptId);
    Object.entries(options ?? {}).forEach(([k, v]) => f.set(k, String(v)));
    return post<RawImport>(`${A}/projects/${enc(projectId)}/imports`, f);
  },

  importJob: (id: string) => get<RawImport>(`${A}/imports/${enc(id)}`),
  createFromImport: (id: string, draft: RawImportDraft) => post<{ scriptId: string; projectId: string; scriptName: string; messages: string[] }>(`${A}/imports/${enc(id)}/create`, draft),
  cancelImport: (id: string) => del<void>(`${A}/imports/${enc(id)}`),
  testImportLocator: (id: string, step: RawStep, actionIndex: number, field?: string) =>
    post<RawLocatorTest>(`${A}/imports/${enc(id)}/test-locator`, { step, actionIndex, field: field ?? null }),

  addSamples: () => post<{ projectId: string }>(`${A}/samples`),
};
