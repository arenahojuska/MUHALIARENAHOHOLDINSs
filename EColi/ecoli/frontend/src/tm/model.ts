// Outcomes, counts and small rules of Test management.
import type { Outcome, Suite, TestCase } from '../api/testManagement';

/** Each outcome: its words and the colour pair in styles.css. */
export const OUTCOME: Record<Outcome, { label: string; tone: string }> = {
  PASS: { label: 'Passed', tone: 'pass' },
  FAIL: { label: 'Failed', tone: 'fail' },
  BLOCKED: { label: 'Blocked', tone: 'warn' },
  NOT_APPLICABLE: { label: 'Not applicable', tone: 'none' },
  NOT_RUN: { label: 'Active', tone: 'run' },
};
export const ORDER: Outcome[] = ['PASS', 'FAIL', 'BLOCKED', 'NOT_APPLICABLE', 'NOT_RUN'];
export const SETTABLE: Outcome[] = ['PASS', 'FAIL', 'BLOCKED', 'NOT_APPLICABLE'];

export interface Stats { c: Record<Outcome, number>; total: number; run: number; runPct: number; passPct: number }

export function statsOf(counts: Partial<Record<Outcome, number>>): Stats {
  const c = Object.fromEntries(ORDER.map((k) => [k, counts[k] ?? 0])) as Record<Outcome, number>;
  const total = ORDER.reduce((n, k) => n + c[k], 0), run = total - c.NOT_RUN;
  return { c, total, run, runPct: total ? Math.round((run * 100) / total) : 0, passPct: run ? Math.round((c.PASS * 100) / run) : 0 };
}

export function countsOf(list: TestCase[]): Partial<Record<Outcome, number>> {
  const c: Partial<Record<Outcome, number>> = {};
  list.forEach((t) => { c[t.status] = (c[t.status] ?? 0) + 1; });
  return c;
}

export const addUp = (list: Partial<Record<Outcome, number>>[]) => {
  const c: Partial<Record<Outcome, number>> = {};
  list.forEach((x) => ORDER.forEach((k) => { c[k] = (c[k] ?? 0) + (x[k] ?? 0); }));
  return c;
};

/** Sub-suites of a suite: by scenario, otherwise by sheet. */
export function groupsOf(s: Suite): { key: 'scenario' | 'sheet'; items: { name: string; count: number }[] } | null {
  for (const key of ['scenario', 'sheet'] as const) {
    const m = new Map<string, number>();
    s.testCases.forEach((t) => { const v = t[key]; if (v) m.set(v, (m.get(v) ?? 0) + 1); });
    if (m.size > 1) return { key, items: [...m].map(([name, count]) => ({ name, count })) };
  }
  return null;
}

const LEVEL: Record<string, number> = {
  critical: 4, blocker: 4, urgent: 4, highest: 4, p1: 4, '1': 4, high: 3, major: 3, p2: 3, '2': 3,
  medium: 2, normal: 2, moderate: 2, p3: 2, '3': 2, low: 1, minor: 1, lowest: 1, trivial: 1, p4: 1, '4': 1,
};
/** 4 critical … 1 low, 0 when it isn't a priority we know. */
export const priorityLevel = (text?: string | null) => LEVEL[(text ?? '').trim().toLowerCase()] ?? 0;

/** The value of one of the spreadsheet's other columns, whatever its exact spelling. */
export function otherField(t: TestCase, ...names: string[]): string | null {
  for (const [k, v] of Object.entries(t.otherFields ?? {})) if (names.includes(k.toLowerCase().replace(/[^a-z0-9]/g, ''))) return v;
  return null;
}
export const assignedTo = (t: TestCase) => otherField(t, 'assignedto', 'assignee', 'owner', 'testowner')?.replace(/\s*<[^>]*>\s*$/, '') ?? null;
export const requirementIds = (t: TestCase) => (t.otherFields?.Requirements ?? '').split(/[,;\s]+/).filter(Boolean);

/** What the steps say about the whole test: one failed step fails it, all passed passes it. */
export function suggested(outcomes: (Outcome | null | undefined)[]): Outcome | null {
  if (!outcomes.length) return null;
  if (outcomes.includes('FAIL')) return 'FAIL';
  return outcomes.every((o) => o === 'PASS') ? 'PASS' : null;
}

const day: Intl.DateTimeFormatOptions = { day: 'numeric', month: 'short', year: 'numeric' };
export const fmtDate = (iso?: string | null) => (iso ? new Date(iso).toLocaleDateString('en-ZA', day) : '');
export const fmtTime = (iso?: string | null) => (iso ? new Date(iso).toLocaleString('en-ZA', { day: 'numeric', month: 'short', hour: '2-digit', minute: '2-digit' }) : '');
export const fmtDateTime = (iso?: string | null) => (iso ? new Date(iso).toLocaleString('en-ZA', { ...day, hour: '2-digit', minute: '2-digit' }) : '');
export const some = (n: number, one: string, many = `${one}s`) => `${n} ${n === 1 ? one : many}`;

/** Saves something the server sends as a file, without leaving the page. */
export function download(url: string, name = '') {
  const a = document.createElement('a');
  a.href = url;
  a.download = name;
  document.body.append(a);
  a.click();
  a.remove();
}
export function downloadBlob(blob: Blob, name: string) {
  const url = URL.createObjectURL(blob);
  download(url, name);
  setTimeout(() => URL.revokeObjectURL(url), 2000);
}
export const safeName = (s: string) => s.replace(/[\\/:*?"<>|]/g, ' ').replace(/\s+/g, ' ').trim();
