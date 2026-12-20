// The rules of the script editor, without any screen: what an action is called, needs and can use.
import type { RawAction, RawActionType, RawCatalog, RawCatalogField, RawLocator, RawProblem, RawScript, RawStep } from '../api/raw';
import { BASE_WAIT_MS, type ActionCategory } from '../api/types';

/* ---------- action types, grouped like the "Add an action" palette ---------- */

/** Which palette group a type is in. The server's categories are finer, and Get actions always go together. */
export function groupOf(t: RawActionType): string {
  if (t.id === 'upload_file' || t.id === 'clear_files') return 'Wait & more';
  if (t.category === 'tables') return 'Tables';
  if (t.assertion) return 'Check something';
  if (t.category === 'waits' || t.category === 'downloads') return 'Wait & more';
  if (t.category === 'dialogs' || t.category === 'frames') return 'Handle popups';
  if (t.get) return 'Get data';
  return t.category === 'pages' ? 'Go to a page' : 'Interact with something';
}

export const GROUP_ORDER = ['Go to a page', 'Interact with something', 'Check something', 'Get data', 'Tables', 'Handle popups', 'Wait & more'];

const CATEGORY: Record<string, ActionCategory> = {
  pages: 'PAGES', frames: 'POPUPS', dialogs: 'POPUPS', mouse: 'MOUSE', keys: 'TYPING', tables: 'TABLES', read: 'DATA', downloads: 'DOWNLOADS', verify: 'ASSERT', waits: 'WAITS',
};
export const categoryOf = (t?: RawActionType): ActionCategory => CATEGORY[t?.category ?? ''] ?? 'MOUSE';

export const typeOf = (a: RawAction, catalog: RawCatalog) => catalog.types.find((t) => t.id === a.type);

/** Fixed Wait is the only action that doesn't use the 1-minute base. */
export const isFixedWait = (a: RawAction) => a.type === 'wait_time';

export function newLocator(): RawLocator {
  return { type: 'role', role: 'button', value: '', exact: false, pick: 'all', nth: null, hasText: '', hasNotText: '' };
}

/** Made like the server's ids, so a new action can be chosen in "Wait Until Value" before it is saved. */
export const newActionId = () => 'ac' + Array.from(crypto.getRandomValues(new Uint8Array(6)), (b) => b.toString(16).padStart(2, '0')).join('');

const defaults = (t: RawActionType): Record<string, unknown> =>
  Object.fromEntries(t.fields.filter((f) => f.defaultValue !== null && f.defaultValue !== undefined).map((f) => [f.key, f.defaultValue]));

export function newAction(t: RawActionType): RawAction {
  return {
    id: newActionId(), type: t.id, description: '', fields: defaults(t), locator: t.locator === 'required' ? newLocator() : null,
    waitMs: 1000, extraWaitMs: 0, enabled: true, continueOnFailure: false,
  };
}

const KEEP = ['text', 'expected', 'url', 'saveAs', 'soft', 'not', 'customMessage'];

/** Another type keeps the locator, the description and the waits, and the values of the fields both types have. */
export function changeType(a: RawAction, t: RawActionType): RawAction {
  const same = t.fields.filter((f) => KEEP.includes(f.key) && ['text', 'textarea', 'switch'].includes(f.kind ?? '') && a.fields[f.key] !== undefined);
  return {
    ...a, type: t.id, fields: { ...defaults(t), ...Object.fromEntries(same.map((f) => [f.key, a.fields[f.key]])) },
    locator: t.locator === 'none' ? null : a.locator ?? (t.locator === 'required' ? newLocator() : null),
  };
}

/** `showWhen` is like "selectBy=value|label": the field only counts when the other one has one of these values. */
export function applies(f: RawCatalogField, fields: Record<string, unknown>) {
  if (!f.showWhen) return true;
  const at = f.showWhen.indexOf('=');
  return f.showWhen.slice(at + 1).split('|').includes(String(fields[f.showWhen.slice(0, at)] ?? ''));
}

/** "1 min", "1 min 20 s" – the 1-minute base plus the extra wait. */
export const totalWait = (extra: number) => {
  const tenths = Math.round((BASE_WAIT_MS + extra) / 100);
  const m = Math.floor(tenths / 600), s = (tenths % 600) / 10;
  return s ? `${m} min ${s} s` : `${m} min`;
};

/** The raw selector, shown in small type behind the sentence. */
export const selectorOf = (l?: RawLocator | null) => (l && ['css', 'xpath'].includes(l.type) && l.value ? l.value : '');

/* ---------- variables ---------- */

export interface Variable { text: string; from: string }

export const dataColumns = (s: RawScript): Variable[] => [
  ...(s.data?.request?.columns ?? []).map((c) => ({ text: `{{request_data.${c}}}`, from: 'Request Data column' })),
  ...(s.data?.expected?.columns ?? []).map((c) => ({ text: `{{expected_data.${c}}}`, from: 'Expected Data column' })),
];

/**
 * What an action can use: the data columns, and what the actions that run before it save (setup steps run first).
 * `until` is the action itself; null means everything up to the end of the step.
 */
export function variablesFor(s: RawScript, steps: RawStep[], catalog: RawCatalog, stepId: string, until: string | null): Variable[] {
  const out = dataColumns(s);
  for (const st of [...steps.filter((x) => x.setup), ...steps.filter((x) => !x.setup)]) {
    for (const [i, a] of st.actions.entries()) {
      if (a.id === until) return out;
      const name = String(a.fields.saveAs ?? '').trim();
      if (st.enabled && a.enabled && name && typeOf(a, catalog)?.get) out.push({ text: `{{var.${name}}}`, from: `Saved by step ${steps.indexOf(st) + 1}, action ${i + 1}` });
    }
    if (st.id === stepId) return out;
  }
  return out;
}

const VARIABLE = /\{\{\s*(request_data|expected_data|var)\.([A-Za-z0-9_]+)\s*\}\}/;
export const hasVariable = (text?: unknown) => VARIABLE.test(String(text ?? ''));

/* ---------- checks before saving (the server checks everything again) ---------- */

export type FieldErrors = Record<string, string>;

const oddNumber = (text: string, ch: string) => (text.split(ch).length - 1) % 2 === 1;
const different = (text: string, a: string, b: string) => text.split(a).length !== text.split(b).length;

function xpathMessage(v: string) {
  if (oddNumber(v, "'") || oddNumber(v, '"')) return "This XPath isn't valid: a quote is missing. Check the ' and \" marks.";
  if (different(v, '[', ']')) return "This XPath isn't valid: a [ or ] is missing.";
  if (different(v, '(', ')')) return "This XPath isn't valid: a ( or ) is missing.";
  return "This XPath isn't valid. Check it against an example like //button[@id='save'].";
}

export function locatorErrors(l: RawLocator | null | undefined, prefix: string): FieldErrors {
  if (!l) return { [`${prefix}value`]: 'Say how to find the element.' };
  if (l.type === 'object_bank') return l.bankId ? {} : { [`${prefix}bankId`]: 'Choose an item from the Object Bank.' };
  const out: FieldErrors = {};
  const v = l.value ?? '';
  if (!v.trim()) out[`${prefix}value`] = 'Enter what to look for.';
  else if (!hasVariable(v) && l.type === 'css') {
    try { document.createDocumentFragment().querySelector(v); } catch { out[`${prefix}value`] = "This CSS selector isn't valid. Check it against an example like #save or button.primary."; }
  } else if (!hasVariable(v) && l.type === 'xpath') {
    try { document.createExpression(v); } catch { out[`${prefix}value`] = xpathMessage(v); }
  }
  if (l.pick === 'nth' && (l.nth === null || l.nth === undefined || l.nth < 0)) out[`${prefix}nth`] = 'Enter which one, counting from 0.';
  return out;
}

/** An optional locator counts only once something is filled in. */
const filled = (l?: RawLocator | null) => !!l && (l.type === 'object_bank' || !!l.value?.trim());

export function actionErrors(a: RawAction, catalog: RawCatalog): FieldErrors {
  const t = typeOf(a, catalog);
  if (!t) return { type: 'Choose an action type.' };
  const out: FieldErrors = {};
  if (t.locator === 'required' || (t.locator === 'optional' && filled(a.locator))) Object.assign(out, locatorErrors(a.locator, 'locator.'));
  for (const f of t.fields) {
    if (!applies(f, a.fields)) continue;
    const v = a.fields[f.key];
    if (f.kind === 'locator') {
      const l = v as RawLocator | undefined;
      if (f.required || filled(l)) Object.assign(out, locatorErrors(l, `${f.key}.`));
    } else if (f.required && f.kind !== 'switch' && f.kind !== 'multi' && String(v ?? '').trim() === '') {
      out[f.key] = `Fill in ${f.label.toLowerCase()}.`;
    }
  }
  const name = String(a.fields.saveAs ?? '').trim();
  if (name && !/^[A-Za-z0-9_]+$/.test(name)) out.saveAs = 'Use only letters, numbers and underscores.';
  return out;
}

/** "Step 2 (Log in) · Action 3 (Click) · Locator value: Enter …" */
export function problemLine(p: RawProblem): string {
  const where = [
    p.stepNumber ? `Step ${p.stepNumber}${p.stepName ? ` (${p.stepName})` : ''}` : '',
    p.actionNumber ? `Action ${p.actionNumber}${p.actionName ? ` (${p.actionName})` : ''}` : '', p.fieldLabel ?? '',
  ].filter(Boolean);
  return (where.length ? `${where.join(' · ')}: ` : '') + p.message;
}
