import { Group, Skeleton, Text, TextInput } from '@mantine/core';
import { notifications } from '@mantine/notifications';
import { IconPencil, IconPlus, IconSearch, IconTarget, IconTrash } from '@tabler/icons-react';
import { useCallback, useEffect, useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import { automation } from '../api/automation';
import { messageOf, problemsOf } from '../api/client';
import type { RawAction, RawBankItem, RawCatalog, RawLocator, RawStep } from '../api/raw';
import { useSession } from '../api/session';
import { ConfirmDialog, FormError } from '../components/Dialogs';
import { GoButton, PageHeader, Pill, SoftButton, SoftIcon } from '../components/Soft';
import { UnsavedGuard } from '../components/UnsavedGuard';
import { Field, LocatorField, type EditorContext } from '../editor/fields';
import { locatorErrors, newLocator, type FieldErrors } from '../editor/model';

const used = (n: number) => `Used in ${n} action${n === 1 ? '' : 's'}`;

interface Draft { id: string | null; name: string; description: string; locator: RawLocator }

function ItemEditor({ item, catalog, projectId, onDone, onDirty }: { item: RawBankItem | null; catalog: RawCatalog; projectId: string; onDone: (saved: boolean) => void; onDirty: (d: boolean) => void }) {
  const [first] = useState<Draft>(() => ({ id: item?.id ?? null, name: item?.name ?? '', description: item?.description ?? '', locator: { ...newLocator(), ...item?.locator } }));
  const [d, setD] = useState(first);
  const [url, setUrl] = useState('');
  const [errors, setErrors] = useState<FieldErrors>({});
  const [failed, setFailed] = useState<string>();
  const [busy, setBusy] = useState(false);
  const dirty = JSON.stringify(d) !== JSON.stringify(first);
  useEffect(() => { onDirty(dirty); return () => onDirty(false); }, [dirty]);
  const action: RawAction = { id: 'bank', type: 'click', fields: {}, locator: d.locator, waitMs: 0, extraWaitMs: 0, enabled: true, continueOnFailure: false };
  const ctx = useMemo<EditorContext>(() => ({
    scriptId: '', projectId, catalog, bank: [], files: [], noBank: true, variables: () => [], reloadBank: async () => {},
    step: { id: 'bank', name: '', actions: [action] } as unknown as RawStep,
    test: async (a) => {
      if (!url.trim()) throw new Error('Type the page to test on first, like /practice/login.html.');
      return automation.testBankLocator(projectId, url.trim(), a.locator!);
    },
  }), [projectId, catalog, url, d.locator]);
  const save = async () => {
    const bad: FieldErrors = { ...(d.name.trim() ? {} : { name: 'Give the item a name.' }), ...locatorErrors(d.locator, 'locator.') };
    setErrors(bad);
    setFailed(undefined);
    if (Object.keys(bad).length) return;
    setBusy(true);
    try {
      const body = { name: d.name.trim(), description: d.description.trim(), locator: d.locator };
      if (item) await automation.updateBankItem(projectId, item.id, body); else await automation.addBankItem(projectId, body);
      notifications.show({ title: 'Saved', message: item?.usages.length ? `${used(item.usages.length)} – ${item.usages.length === 1 ? 'it uses' : 'they all use'} the new locator now.` : d.name.trim(), color: 'tfblue' });
      onDone(true);
    } catch (e) {
      const list = problemsOf(e);
      setErrors(Object.fromEntries(list.filter((p) => p.field).map((p) => [p.field, p.message])));
      if (!list.length) setFailed(messageOf(e));
    } finally { setBusy(false); }
  };
  return (
    <article className="sc-soft sc-selected" aria-label={item ? `Edit ${item.name}` : 'New item'} style={{ padding: 'clamp(16px, 3vw, 24px)', display: 'grid', gap: 20 }}>
      <Group gap={12}><SoftIcon size={42}><IconTarget size={20} /></SoftIcon><h2 className="sc-h" style={{ margin: 0, fontSize: 19 }}>{item ? `Edit ${item.name}` : 'New item'}</h2></Group>
      {!!item?.usages.length && <div className="sc-notice">Changing this item changes the {item.usages.length} action{item.usages.length === 1 ? '' : 's'} that use{item.usages.length === 1 ? 's' : ''} it.</div>}
      <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(min(260px, 100%), 1fr))', gap: 20 }}>
        <Field label="Name" required><TextInput aria-label="Item name" autoFocus maxLength={80} placeholder="For example: Log in button" value={d.name} error={errors.name} onChange={(e) => setD({ ...d, name: e.currentTarget.value })} /></Field>
        <Field label="Description"><TextInput aria-label="Item description" maxLength={500} placeholder="Optional" value={d.description} error={errors.description} onChange={(e) => setD({ ...d, description: e.currentTarget.value })} /></Field>
      </div>
      <LocatorField a={action} ctx={ctx} value={d.locator} onChange={(locator) => setD({ ...d, locator })} prefix="locator." label="How & where to find" required errors={errors} />
      <Field label="Page to test on" hint="Only for “Test locator”. It isn't saved."><TextInput aria-label="Page to test on" placeholder="/practice/login.html" maw={460} value={url} onChange={(e) => setUrl(e.currentTarget.value)} /></Field>
      <FormError>{failed}</FormError>
      <Group justify="flex-end" gap={12}><SoftButton onClick={() => onDone(false)}>Cancel</SoftButton><GoButton disabled={busy} onClick={save}>Save item</GoButton></Group>
    </article>
  );
}

function Item({ b, disabled, onEdit, onDelete }: { b: RawBankItem; disabled: boolean; onEdit: () => void; onDelete: () => void }) {
  const n = b.usages.length;
  return (
    <article className="sc-soft" aria-label={b.name} style={{ padding: '18px clamp(16px, 3vw, 22px)', display: 'grid', gap: 10 }}>
      <div style={{ display: 'flex', alignItems: 'center', gap: 12, flexWrap: 'wrap' }}>
        <SoftIcon size={42}><IconTarget size={20} /></SoftIcon>
        <div style={{ flex: '1 1 200px', minWidth: 0 }}><Text className="sc-h" fw={700} style={{ overflowWrap: 'anywhere' }}>{b.name}</Text>{b.description && <Text size="sm" c="var(--sc-ink-2)">{b.description}</Text>}</div>
        <Pill tone={n ? 'cat-mouse' : 'none'} outline={false}>{n ? used(n) : 'Not used yet'}</Pill>
        <button type="button" className="sc-icon-btn" aria-label={`Edit ${b.name}`} disabled={disabled} onClick={onEdit}><IconPencil size={18} /></button>
        <button type="button" className="sc-icon-btn sc-danger" aria-label={`Delete ${b.name}`} disabled={disabled} onClick={onDelete}><IconTrash size={18} /></button>
      </div>
      <div><code className="sc-chip">{b.describe}</code></div>
      {n > 0 && <details><summary className="sc-link" style={{ cursor: 'pointer' }}>Where it is used</summary>
        <ul style={{ margin: '10px 0 0', paddingLeft: 20, display: 'grid', gap: 6 }}>{b.usages.map((u) => <li key={u.scriptId + u.actionId}><Link className="sc-link" to={`/scripts/${u.scriptId}?step=${u.stepId}&action=${u.actionId}`}>{u.scriptName} › Step {u.stepNumber} ({u.stepName}) › Action {u.actionNumber} ({u.actionName})</Link></li>)}</ul></details>}
    </article>
  );
}

/** Named locators that every script of the project can use. */
export function ObjectBankPage() {
  const { project } = useSession();
  const pid = project?.id;
  const [items, setItems] = useState<RawBankItem[] | null>(null);
  const [catalog, setCatalog] = useState<RawCatalog | null>(null);
  const [error, setError] = useState<string>();
  const [editing, setEditing] = useState<string | null>(null); // an id, or "new"
  const [dirty, setDirty] = useState(false);
  const [remove, setRemove] = useState<RawBankItem | null>(null);
  const [q, setQ] = useState('');
  const load = useCallback(async () => {
    if (!pid) { setItems([]); return; }
    try { const [l, c] = await Promise.all([automation.objectBank(pid), automation.catalog()]); setItems(l); setCatalog(c); setError(undefined); } catch (e) { setError(messageOf(e)); }
  }, [pid]);
  useEffect(() => { setItems(null); setEditing(null); load(); }, [load]);
  const done = (saved: boolean) => { setEditing(null); if (saved) load(); };
  const needle = q.trim().toLowerCase();
  const shown = (items ?? []).filter((b) => b.id === editing || `${b.name} ${b.description ?? ''} ${b.describe}`.toLowerCase().includes(needle));
  const editor = (b: RawBankItem | null) => catalog && pid && <ItemEditor key={b?.id ?? 'new'} item={b} catalog={catalog} projectId={pid} onDone={done} onDirty={setDirty} />;
  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 24 }}>
      <PageHeader icon={<IconTarget size={28} />} eyebrow={`Project · ${project?.name ?? ''}`} title="Object Bank" sub={<Text c="var(--sc-ink-2)" maw={640}>Saved locators. Actions choose them with “From Object Bank”, so when you change an item, every action that uses it changes too.</Text>}
        actions={<GoButton size="lg" icon={<IconPlus size={18} />} disabled={!pid || !catalog || !!editing} onClick={() => setEditing('new')}>New item</GoButton>} />
      {error && <Group><FormError>{error}</FormError><SoftButton onClick={load}>Try again</SoftButton></Group>}
      {(items?.length ?? 0) > 0 && <TextInput aria-label="Search the Object Bank" placeholder="Search by name or locator" radius="xl" maw={420} leftSection={<IconSearch size={17} />} value={q} onChange={(e) => setQ(e.currentTarget.value)} />}
      {editing === 'new' && editor(null)}
      {!items && !error && <Skeleton height={110} radius={22} />}
      {items?.length === 0 && editing !== 'new' && <div className="sc-dashed" style={{ padding: 36, textAlign: 'center' }}><Text fw={700} className="sc-h">The Object Bank is empty</Text><Text size="sm" c="var(--sc-muted)" mt={4}>Add an item here, or use “Save to Object Bank” on any action.</Text></div>}
      {items && items.length > 0 && shown.length === 0 && <Text c="var(--sc-muted)" ta="center">Nothing matches “{q}”.</Text>}
      {shown.map((b) => (b.id === editing ? editor(b) : <Item key={b.id} b={b} disabled={!!editing} onEdit={() => setEditing(b.id)} onDelete={() => setRemove(b)} />))}
      <ConfirmDialog opened={!!remove} onClose={() => setRemove(null)} title="Delete this item?" okLabel="Delete item"
        text={remove?.usages.length ? `“${remove.name}” is used in ${remove.usages.length} action${remove.usages.length === 1 ? '' : 's'}. Give them another locator first.` : `“${remove?.name ?? ''}” goes for good.`}
        onOk={async () => { if (remove && pid) { await automation.deleteBankItem(pid, remove.id); setRemove(null); await load(); } }} />
      <UnsavedGuard dirty={dirty} name={items?.find((b) => b.id === editing)?.name ?? 'the new item'} />
    </div>
  );
}
