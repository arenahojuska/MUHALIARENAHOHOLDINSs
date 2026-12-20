// The fields on an action card: text with {{variable}} suggestions, the locator, and each type's own fields.
import { Group, Modal, MultiSelect, Select, Switch, Text, Textarea, TextInput } from '@mantine/core';
import { notifications } from '@mantine/notifications';
import { IconLoader2, IconSearch, IconTarget, IconVariable } from '@tabler/icons-react';
import { useId, useRef, useState, type FormEvent, type KeyboardEvent, type ReactNode } from 'react';
import { Link } from 'react-router-dom';
import { automation } from '../api/automation';
import { messageOf, problemsOf } from '../api/client';
import type { RawAction, RawBankItem, RawCatalog, RawCatalogField, RawLocator, RawLocatorTest, RawStep, RawTestFile } from '../api/raw';
import { FormError, showError } from '../components/Dialogs';
import { GoButton, SoftButton } from '../components/Soft';
import { hasVariable, newLocator, typeOf, type FieldErrors, type Variable } from './model';

/** What every card needs to know about the script around it. */
export interface EditorContext {
  scriptId: string;
  projectId: string;
  catalog: RawCatalog;
  bank: RawBankItem[];
  files: RawTestFile[];
  step: RawStep;
  variables: (actionId: string) => Variable[];
  reloadBank: () => Promise<void>;
  /** Screens other than the editor test a locator their own way. */
  test?: (a: RawAction, field?: string) => Promise<RawLocatorTest>;
  /** The Object Bank's own items can't come from the Object Bank. */
  noBank?: boolean;
}

export function Field({ label, required, children, hint }: { label: string; required?: boolean; children: ReactNode; hint?: ReactNode }) {
  return (
    <div>
      <span className="sc-label">{required && <span className="sc-req" aria-hidden>● </span>}{label}{required && <span className="sc-sr-only"> (required)</span>}</span>
      <div style={{ marginTop: 10 }}>{children}</div>
      {hint && <Text size="xs" c="var(--sc-muted)" mt={6}>{hint}</Text>}
    </div>
  );
}

/* ---------- text with variable suggestions ---------- */

interface VarInputProps { value: string; onChange: (v: string) => void; variables: Variable[]; label: string; error?: string; placeholder?: string; multiline?: boolean; mono?: boolean; numeric?: boolean }

/** A text box where typing {{ lists the variables this action can use. Arrow keys, Enter and Escape work in the list. */
export function VarInput({ value, onChange, variables, label, error, placeholder, multiline, mono, numeric }: VarInputProps) {
  const ref = useRef<HTMLInputElement & HTMLTextAreaElement>(null);
  const [typed, setTyped] = useState<{ start: number; q: string } | null>(null);
  const [at, setAt] = useState(0);
  const listId = useId();
  const hits = typed ? variables.filter((v) => v.text.toLowerCase().includes(typed.q)) : [];

  const look = () => {
    const el = ref.current;
    if (!el) return;
    const before = el.value.slice(0, el.selectionStart ?? el.value.length);
    const m = before.match(/\{\{\s*([\w.]*)$/);
    setTyped(m ? { start: before.length - m[0].length, q: m[1].toLowerCase() } : null);
    setAt(0);
  };
  const choose = (v: Variable) => {
    const el = ref.current;
    if (!el || !typed) return;
    const rest = el.value.slice(el.selectionStart ?? el.value.length).replace(/^[\w.]*\s*\}\}/, '');
    const caret = typed.start + v.text.length;
    onChange(el.value.slice(0, typed.start) + v.text + rest);
    setTyped(null);
    requestAnimationFrame(() => { el.focus(); el.setSelectionRange(caret, caret); });
  };
  const onKeyDown = (e: KeyboardEvent) => {
    if (!typed) return;
    if (e.key === 'Escape') { e.preventDefault(); e.stopPropagation(); setTyped(null); }
    else if (!hits.length) return;
    else if (e.key === 'ArrowDown') { e.preventDefault(); setAt((i) => (i + 1) % hits.length); }
    else if (e.key === 'ArrowUp') { e.preventDefault(); setAt((i) => (i - 1 + hits.length) % hits.length); }
    else if (e.key === 'Enter' || e.key === 'Tab') { e.preventDefault(); choose(hits[at]); }
  };
  const common = {
    ref, value, placeholder, error, 'aria-label': label, 'aria-autocomplete': 'list' as const, 'aria-expanded': !!typed, 'aria-controls': typed ? listId : undefined,
    classNames: { input: `sc-field${mono || hasVariable(value) ? ' sc-mono' : ''}${hasVariable(value) ? ' sc-var' : ''}` },
    onClick: look, onKeyDown, onBlur: () => setTyped(null),
  };
  return (
    <div style={{ position: 'relative', flex: '1 1 240px', minWidth: 0 }}>
      {multiline
        ? <Textarea {...common} autosize minRows={2} maxRows={10} onChange={(e) => { onChange(e.currentTarget.value); look(); }} />
        : <TextInput {...common} inputMode={numeric ? 'numeric' : undefined} onChange={(e) => { onChange(e.currentTarget.value); look(); }} />}
      {typed && (
        <div id={listId} role="listbox" aria-label="Variables you can use here" className="sc-var-list">
          {hits.map((v, i) => (
            <button key={v.text} type="button" role="option" aria-selected={i === at} tabIndex={-1} onMouseDown={(e) => e.preventDefault()} onClick={() => choose(v)}>
              <code>{v.text}</code><small>{v.from}</small>
            </button>
          ))}
          {hits.length === 0 && <p><IconVariable size={15} aria-hidden /> No variables here yet. Add columns on the DATA tab, or save a result in an action before this one.</p>}
        </div>
      )}
    </div>
  );
}

/* ---------- how and where to find ---------- */

const PLACEHOLDER: Record<string, string> = {
  role: 'Accessible name, like Save', text: 'Text on the page', label: "The field's label", placeholder: 'Placeholder text', alt: 'Alt text', title: 'Title', testid: 'Test ID',
  css: 'CSS selector, like #save', xpath: "XPath, like //button[@id='save']", id: "The element's id, like username", name: "The element's name, like username",
};

const RECOMMENDED = ['role', 'label', 'placeholder', 'text', 'alt', 'title', 'testid'];

/** `prefix` is "locator." for the action's own locator, or like "target." for a second one kept in a field. */
export function LocatorField({ a, ctx, value, onChange, prefix, field, label, required, hint, errors }: {
  a: RawAction; ctx: EditorContext; value: RawLocator | null | undefined; onChange: (l: RawLocator) => void;
  prefix: string; field?: string; label: string; required: boolean; hint?: string | null; errors: FieldErrors;
}) {
  const l = value ?? newLocator();
  const set = (p: Partial<RawLocator>) => { setTest(null); onChange({ ...l, ...p }); };
  const refined = (l.pick && l.pick !== 'all') || !!l.hasText || !!l.hasNotText || !!l.inFrame;
  const [open, setOpen] = useState(refined);
  const [test, setTest] = useState<RawLocatorTest | null>(null);
  const [testing, setTesting] = useState(false);
  const [saving, setSaving] = useState(false);
  const bank = l.type === 'object_bank';
  const item = bank ? ctx.bank.find((b) => b.id === l.bankId) : undefined;
  const ready = bank ? !!l.bankId : !!l.value?.trim();
  const vars = ctx.variables(a.id);
  const types = [
    { group: 'Best choices', items: ctx.catalog.locatorTypes.filter((t) => RECOMMENDED.includes(t.value)) },
    { group: 'Others', items: ctx.catalog.locatorTypes.filter((t) => !RECOMMENDED.includes(t.value) && !(ctx.noBank && t.value === 'object_bank')) },
  ];

  const runTest = async () => {
    setTesting(true);
    setTest(null);
    try { setTest(await (ctx.test ? ctx.test(a, field) : automation.testLocator(ctx.scriptId, ctx.step, ctx.step.actions.findIndex((x) => x.id === a.id), field))); }
    catch (e) { showError("The locator couldn't be tested", e); }
    finally { setTesting(false); }
  };

  return (
    <Field label={label} required={required} hint={hint}>
      <Group gap={10} wrap="wrap" align="flex-start">
        <Select aria-label={`${label}: find it by`} value={l.type} data={types} w={180} allowDeselect={false} style={{ flexShrink: 0 }} error={errors[`${prefix}type`]}
          onChange={(type) => type && set({ type, role: type === 'role' ? l.role ?? 'button' : l.role })} />
        {l.type === 'role' && <Select aria-label={`${label}: role`} value={l.role ?? 'button'} data={ctx.catalog.roles} w={150} searchable allowDeselect={false} error={errors[`${prefix}role`]} onChange={(role) => role && set({ role })} />}
        {bank
          ? <Select aria-label={`${label}: Object Bank item`} value={item ? l.bankId ?? null : null} searchable placeholder={ctx.bank.length ? 'Choose an item' : 'The Object Bank is empty'} style={{ flex: '1 1 260px', minWidth: 0 }}
              data={ctx.bank.map((b) => ({ value: b.id, label: b.name }))} error={errors[`${prefix}bankId`] ?? (l.bankId && !item ? "This item isn't in the Object Bank any more. Choose another one." : undefined)}
              onChange={(bankId) => set({ bankId })} />
          : <VarInput label={`${label}: value`} value={l.value ?? ''} onChange={(v) => set({ value: v })} variables={vars} placeholder={PLACEHOLDER[l.type]} mono={l.type === 'css' || l.type === 'xpath'} error={errors[`${prefix}value`]} />}
      </Group>
      {item && <Text size="xs" c="var(--sc-muted)" mt={6} style={{ overflowWrap: 'anywhere' }}>Uses <code className="sc-mono">{item.describe}</code>{item.description ? ` – ${item.description}` : ''}</Text>}
      <Group gap={18} mt={10}>
        <button type="button" className="sc-link sc-icon-link" onClick={runTest} disabled={!ready || testing}>{testing ? <IconLoader2 size={15} className="sc-spin" /> : <IconSearch size={15} />}{testing ? 'Testing…' : 'Test locator'}</button>
        {!bank && <button type="button" className="sc-link" aria-expanded={open} onClick={() => setOpen(!open)}>Refine</button>}
        {bank ? <Link className="sc-link" to="/object-bank">Open the Object Bank</Link>
          : !ctx.noBank && <button type="button" className="sc-link sc-icon-link" disabled={!ready} onClick={() => setSaving(true)}><IconTarget size={15} />Save to Object Bank</button>}
        {(l.type === 'role' || l.type === 'text') && <Switch size="sm" label="Exact match" checked={!!l.exact} onChange={(e) => set({ exact: e.currentTarget.checked })} />}
      </Group>
      <div aria-live="polite">
        {test && (
          <div className="sc-well" style={{ padding: 14, marginTop: 12 }}>
            <Text size="sm" fw={600} c={test.count === 1 ? 'var(--sc-pass)' : 'var(--sc-warn)'}>{test.message}</Text>
            {test.image && <img src={`data:image/png;base64,${test.image}`} alt="The page, with the matches boxed" style={{ width: '100%', borderRadius: 10, marginTop: 10, display: 'block' }} />}
          </div>
        )}
      </div>
      {open && !bank && (
        <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(min(200px, 100%), 1fr))', gap: 12, marginTop: 14 }}>
          <Select label="If more than one matches" value={l.pick ?? 'all'} allowDeselect={false} error={errors[`${prefix}pick`]}
            data={[{ value: 'all', label: 'There must be only one' }, { value: 'first', label: 'Use the first' }, { value: 'last', label: 'Use the last' }, { value: 'nth', label: 'Use number…' }]} onChange={(pick) => pick && set({ pick })} />
          {l.pick === 'nth' && <TextInput label="Which one (from 0)" inputMode="numeric" value={l.nth ?? ''} error={errors[`${prefix}nth`]} onChange={(e) => { const v = e.currentTarget.value.trim(); if (/^\d*$/.test(v)) set({ nth: v === '' ? null : Number(v) }); }} />}
          <div><Text size="sm" fw={500} mb={4}>Has this text in it</Text><VarInput label="Has text" value={l.hasText ?? ''} onChange={(hasText) => set({ hasText })} variables={vars} /></div>
          <div><Text size="sm" fw={500} mb={4}>Doesn't have this text</Text><VarInput label="Has not text" value={l.hasNotText ?? ''} onChange={(hasNotText) => set({ hasNotText })} variables={vars} /></div>
          <div><Text size="sm" fw={500} mb={4}>Inside an iFrame (CSS)</Text><VarInput label="Inside iFrame" value={l.inFrame ?? ''} onChange={(inFrame) => set({ inFrame })} variables={vars} placeholder="#outer >> #inner" error={errors[`${prefix}inFrame`]} mono /></div>
        </div>
      )}
      <SaveToBank opened={saving} onClose={() => setSaving(false)} ctx={ctx} locator={l} onSaved={(b) => { setTest(null); onChange({ ...newLocator(), type: 'object_bank', bankId: b.id }); }} />
    </Field>
  );
}

function SaveToBank({ opened, onClose, ctx, locator, onSaved }: { opened: boolean; onClose: () => void; ctx: EditorContext; locator: RawLocator; onSaved: (b: RawBankItem) => void }) {
  const [name, setName] = useState('');
  const [description, setDescription] = useState('');
  const [error, setError] = useState<string>();
  const [busy, setBusy] = useState(false);
  const save = async (e: FormEvent) => {
    e.preventDefault();
    e.stopPropagation();
    if (!name.trim()) { setError('Give it a name.'); return; }
    setBusy(true);
    try {
      const { bankId: _id, bankName: _name, ...plain } = locator;
      const b = await automation.addBankItem(ctx.projectId, { name: name.trim(), description: description.trim(), locator: plain });
      await ctx.reloadBank();
      onSaved(b);
      onClose();
      setName(''); setDescription(''); setError(undefined);
      notifications.show({ title: 'Saved to the Object Bank', message: `This action now uses “${b.name}”. Save the script to keep that.`, color: 'tfblue' });
    } catch (err) { setError(problemsOf(err).map((p) => p.message).join(' ') || messageOf(err)); } finally { setBusy(false); }
  };
  return (
    <Modal opened={opened} onClose={onClose} title="Save to Object Bank">
      <form onSubmit={save} noValidate style={{ display: 'flex', flexDirection: 'column', gap: 16 }}>
        <Text size="sm" c="var(--sc-ink-2)">Other actions in this project can then use it with “From Object Bank”.</Text>
        <TextInput label="Name" placeholder="For example: Log in button" maxLength={80} value={name} onChange={(e) => setName(e.currentTarget.value)} data-autofocus />
        <TextInput label="Description" placeholder="Optional" maxLength={500} value={description} onChange={(e) => setDescription(e.currentTarget.value)} />
        <FormError>{error}</FormError>
        <Group justify="flex-end" gap={12}><SoftButton onClick={onClose}>Cancel</SoftButton><GoButton type="submit" disabled={busy}>Save item</GoButton></Group>
      </form>
    </Modal>
  );
}

/* ---------- a type's own fields ---------- */

const secret = (a: RawAction) => /pass(word)?|pwd/i.test(a.locator?.value ?? '');

/** One field from the action catalog. Switches, Save as and the wait have their own places on the card. */
export function CatalogField({ a, f, ctx, errors, onChange }: { a: RawAction; f: RawCatalogField; ctx: EditorContext; errors: FieldErrors; onChange: (v: unknown) => void }) {
  const v = a.fields[f.key];
  const error = errors[f.key];
  if (f.kind === 'locator') {
    return <div style={{ gridColumn: '1 / -1' }}><LocatorField a={a} ctx={ctx} value={v as RawLocator | undefined} onChange={onChange} prefix={`${f.key}.`} field={f.key} label={f.label} required={!!f.required} hint={f.hint} errors={errors} /></div>;
  }
  let control: ReactNode;
  if (f.kind === 'select') {
    control = <Select aria-label={f.label} value={String(v ?? f.defaultValue ?? '')} data={(f.options ?? []).map((o) => ({ value: o.value, label: o.label }))} allowDeselect={false} error={error} onChange={(x) => x !== null && onChange(x)} />;
  } else if (f.kind === 'multi') {
    control = <MultiSelect aria-label={f.label} classNames={{ input: 'sc-field' }} size="md" radius="md" value={(v as string[] | undefined) ?? []} data={f.options ?? []} placeholder={(v as string[] | undefined)?.length ? undefined : 'None'} error={error} onChange={(x) => onChange(x.length ? x : undefined)} />;
  } else if (f.kind === 'action') {
    const gets = ctx.step.actions.filter((x) => x.id !== a.id && typeOf(x, ctx.catalog)?.get);
    control = <Select aria-label={f.label} value={gets.some((x) => x.id === v) ? String(v) : null} placeholder={gets.length ? 'Choose a Get action' : 'This step has no Get action yet'} error={error}
      data={gets.map((x) => ({ value: x.id, label: `Action ${ctx.step.actions.indexOf(x) + 1} · ${typeOf(x, ctx.catalog)?.name}` }))} onChange={(x) => onChange(x ?? undefined)} />;
  } else if (f.kind === 'file') {
    const mine = ctx.files.map((x) => ({ value: `test:${x.name}`, label: x.name }));
    const gone = String(v ?? '').startsWith('test:') && !mine.some((x) => x.value === v);
    control = <Select aria-label={f.label} value={v ? String(v) : null} placeholder="Choose a file" searchable onChange={(x) => onChange(x ?? undefined)}
      error={error ?? (gone ? "This file isn't in Test files any more." : undefined)}
      data={[{ group: 'Test files of this script', items: gone ? [...mine, { value: String(v), label: String(v).slice(5) }] : mine }, { group: 'Practice site files', items: ctx.catalog.practiceFiles }]} />;
  } else {
    const numeric = f.kind === 'number';
    control = (
      <VarInput label={f.label} value={String(v ?? '')} variables={ctx.variables(a.id)} error={error} multiline={f.kind === 'textarea'} numeric={numeric} mono={f.key === 'script'}
        onChange={(x) => onChange(x === '' ? undefined : numeric && /^-?\d+$/.test(x.trim()) ? Number(x) : x)} />
    );
  }
  const plain = f.key === 'text' && ['fill', 'type_slowly'].includes(a.type ?? '') && secret(a);
  return (
    <Field label={f.label} required={f.required} hint={plain ? <b>Use a test account – this value is saved as plain text.</b> : ['text', 'textarea', 'number'].includes(f.kind ?? '') ? <>{f.hint ? `${f.hint}. `.replace(/\.\. $/, '. ') : ''}Type {'{{'} to use data or a saved variable</> : f.hint}>
      {control}
    </Field>
  );
}
