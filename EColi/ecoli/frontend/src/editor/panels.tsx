// The smaller parts of the script page: run options, script settings, test files and the runs list.
import { Checkbox, Group, Modal, Radio, Select, Switch, Text, Textarea, TextInput } from '@mantine/core';
import { Dropzone } from '@mantine/dropzone';
import { notifications } from '@mantine/notifications';
import { IconDownload, IconPlayerPlay, IconTrash, IconUpload } from '@tabler/icons-react';
import { useEffect, useState, type FormEvent } from 'react';
import { automation } from '../api/automation';
import { ApiError, messageOf } from '../api/client';
import type { RawCatalog, RawScript, RawStep, RawTestFile } from '../api/raw';
import { ConfirmDialog, FormError } from '../components/Dialogs';
import { GoButton, SoftButton } from '../components/Soft';
import { typeOf } from './model';

const SHOTS = [{ value: 'AFTER', label: 'After each action' }, { value: 'BEFORE_AND_AFTER', label: 'Before and after each action' }];

/* ---------- run options ---------- */

export interface RunChoice { rows?: number[] | null; screenshotMode?: string | null; stepId?: string | null; fromActionId?: string | null }

/** Which rows to run, the screenshots for this run, and (for one step) which action to start at. */
export function RunOptions({ opened, onClose, script, scope, dry, catalog, onRun }: {
  opened: boolean; onClose: () => void; script: RawScript; scope: { step?: RawStep; fromActionId?: string }; dry: boolean; catalog: RawCatalog; onRun: (c: RunChoice) => void;
}) {
  const rows = Math.max(script.data.request.rows.length, script.data.expected.rows.length);
  const [all, setAll] = useState(true);
  const [chosen, setChosen] = useState<number[]>([]);
  const [shots, setShots] = useState('');
  const [from, setFrom] = useState('');
  const [error, setError] = useState<string>();
  useEffect(() => { if (opened) { setAll(true); setChosen([]); setShots(''); setFrom(scope.fromActionId ?? ''); setError(undefined); } }, [opened, scope.fromActionId]);
  const { step } = scope;
  const preview = (i: number) => [...(script.data.request.rows[i] ?? []), ...(script.data.expected.rows[i] ?? [])].filter((v) => v.trim()).slice(0, 3).join(', ');
  const go = () => {
    if (!all && rows && !chosen.length) { setError('Choose at least one row.'); return; }
    onClose();
    onRun({ rows: all || !rows ? null : [...chosen].sort((x, y) => x - y), screenshotMode: shots || null, stepId: step?.id ?? null, fromActionId: from || null });
  };
  return (
    <Modal opened={opened} onClose={onClose} title={step ? `Run “${step.name}”` : 'Run options'}>
      <div style={{ display: 'flex', flexDirection: 'column', gap: 20 }}>
        {step && <Select label="Start at" description="Setup steps run first" value={from} allowDeselect={false} onChange={(v) => setFrom(v ?? '')}
          data={[{ value: '', label: 'The whole step' }, ...step.actions.map((a, i) => ({ value: a.id, label: `From action ${i + 1} · ${typeOf(a, catalog)?.name ?? ''}` }))]} />}
        {dry && <Text size="sm" c="var(--sc-warn)">Dry run is on: it only checks the script, so rows and screenshots don't matter.</Text>}
        {rows > 0 ? (
          <Radio.Group label="Data rows" value={all ? 'all' : 'some'} onChange={(v) => setAll(v === 'all')}>
            <div style={{ display: 'grid', gap: 10, marginTop: 8 }}>
              <Radio value="all" label={`All ${rows} row${rows === 1 ? '' : 's'}`} /><Radio value="some" label="Only these rows" />
              {!all && <Checkbox.Group value={chosen.map(String)} onChange={(v) => { setChosen(v.map(Number)); setError(undefined); }}>
                <div style={{ display: 'grid', gap: 8, paddingLeft: 30, maxHeight: 220, overflowY: 'auto' }}>{Array.from({ length: rows }, (_, i) => <Checkbox key={i} value={String(i + 1)} label={`Row ${i + 1}${preview(i) ? ` – ${preview(i)}` : ''}`} />)}</div>
              </Checkbox.Group>}
            </div>
          </Radio.Group>
        ) : <Text size="sm" c="var(--sc-muted)">This script has no data rows, so it runs once.</Text>}
        <Select label="Screenshots for this run" value={shots} allowDeselect={false} onChange={(v) => setShots(v ?? '')} data={[{ value: '', label: `As in the script (${SHOTS.find((x) => x.value === script.settings.screenshotMode)?.label.toLowerCase()})` }, ...SHOTS]} />
        <FormError>{error}</FormError>
        <Group justify="flex-end" gap={12}><SoftButton onClick={onClose}>Cancel</SoftButton><GoButton icon={<IconPlayerPlay size={17} />} onClick={go}>{dry ? 'Dry run' : 'Run'}</GoButton></Group>
      </div>
    </Modal>
  );
}

/* ---------- settings ---------- */

const details = (s: RawScript) => ({ name: s.name, description: s.description ?? '', status: s.status, screenshotMode: s.settings.screenshotMode, headless: s.settings.headless });

export function ScriptSettings({ script, onSaved, onDirty }: { script: RawScript; onSaved: (s: RawScript) => void; onDirty: (d: boolean) => void }) {
  const [d, setD] = useState(() => details(script));
  const [error, setError] = useState<string>();
  const [busy, setBusy] = useState(false);
  const dirty = JSON.stringify(d) !== JSON.stringify(details(script));
  useEffect(() => { onDirty(dirty); return () => onDirty(false); }, [dirty]);
  const save = async (e: FormEvent) => {
    e.preventDefault();
    if (!d.name.trim()) { setError('Give the script a name.'); return; }
    setBusy(true);
    setError(undefined);
    try {
      const s = await automation.updateScript(script.id, d);
      setD(details(s));
      onSaved(s);
      notifications.show({ title: 'Saved', message: 'The settings of this script.', color: 'tfblue' });
    } catch (err) { setError(messageOf(err)); } finally { setBusy(false); }
  };
  return (
    <form onSubmit={save} noValidate className="sc-soft" style={{ padding: 'clamp(16px, 3vw, 28px)', display: 'grid', gap: 20 }}>
      <TextInput label="Script name" maxLength={120} value={d.name} onChange={(e) => setD({ ...d, name: e.currentTarget.value })} />
      <Textarea label="Description" placeholder="What this script tests" autosize minRows={2} value={d.description} onChange={(e) => setD({ ...d, description: e.currentTarget.value })} />
      <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(min(240px, 100%), 1fr))', gap: 20 }}>
        <Select label="Status" description="Run all leaves inactive scripts out" allowDeselect={false} data={['Active', 'Inactive']} value={d.status} onChange={(v) => v && setD({ ...d, status: v })} />
        <Select label="Screenshots" description="Before and after takes more space" allowDeselect={false} data={SHOTS} value={d.screenshotMode} onChange={(v) => v && setD({ ...d, screenshotMode: v })} />
      </div>
      <Switch label="Run in the background" description="For new steps: no browser window opens. Each step has its own switch under Browser." checked={d.headless} onChange={(e) => setD({ ...d, headless: e.currentTarget.checked })} />
      <div><Text size="sm" fw={500}>Wait</Text><Text size="sm" c="var(--sc-muted)">Every action waits up to 1 minute and goes on as soon as it's ready. Give one action more time with its Extra wait.</Text></div>
      <FormError>{error}</FormError>
      <Group justify="flex-end"><GoButton type="submit" disabled={busy || !dirty}>Save settings</GoButton></Group>
    </form>
  );
}

/* ---------- test files ---------- */

const size = (n: number) => (n < 1024 ? `${n} B` : n < 1048576 ? `${(n / 1024).toFixed(1)} KB` : `${(n / 1048576).toFixed(1)} MB`);
const MAX_FILE = 20 * 1024 ** 2;

/** One script's test files: upload, download, replace and delete. */
export function TestFiles({ script, files, onChanged }: { script: RawScript; files: RawTestFile[]; onChanged: () => Promise<void> }) {
  const [errors, setErrors] = useState<string[]>([]);
  const [busy, setBusy] = useState(false);
  const [replace, setReplace] = useState<File | null>(null);
  const [remove, setRemove] = useState<RawTestFile | null>(null);
  const used = (name: string) => script.steps.flatMap((s) => s.actions).filter((a) => a.type === 'upload_file' && a.fields.file === `test:${name}`).length;
  const upload = async (list: File[]) => {
    setBusy(true);
    const bad: string[] = [];
    for (const f of list) {
      if (files.some((x) => x.name.toLowerCase() === f.name.toLowerCase())) { setReplace(f); continue; }
      try { await automation.uploadFile(script.id, f); } catch (e) {
        if (e instanceof ApiError && e.status === 409) setReplace(f); else bad.push(`${f.name}: ${messageOf(e)}`);
      }
    }
    setErrors(bad);
    await onChanged();
    setBusy(false);
  };
  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 14 }}>
      <Dropzone onDrop={upload} maxSize={MAX_FILE} loading={busy} radius="lg" className="sc-soft-in" style={{ border: '2px dashed var(--sc-line-strong)', background: 'var(--sc-soft-in)' }}
        onReject={(bad) => setErrors(bad.map((b) => `${b.file.name} is bigger than 20 MB.`))}>
        <Group justify="center" gap={8}><IconUpload size={18} color="var(--sc-blue-ink)" /><Text fw={600} size="sm">Drop files or browse</Text></Group>
        <Text ta="center" size="xs" c="var(--sc-muted)" mt={4}>Up to 20 MB each. Upload File actions can use them.</Text>
      </Dropzone>
      {errors.length > 0 && <div className="sc-error" role="alert">{errors.map((m) => <div key={m}>{m}</div>)}</div>}
      {files.length === 0 && <Text size="sm" c="var(--sc-muted)" ta="center">No test files yet.</Text>}
      {files.map((f) => (
        <div key={f.name} className="sc-soft-sm" style={{ padding: '10px 14px', display: 'flex', alignItems: 'center', gap: 10 }}>
          <div style={{ flex: 1, minWidth: 0 }}><Text size="sm" fw={600} style={{ overflowWrap: 'anywhere' }}>{f.name}</Text><Text size="xs" c="var(--sc-muted)">{size(f.size)} · {used(f.name) ? `used by ${used(f.name)} action${used(f.name) === 1 ? '' : 's'}` : 'not used yet'}</Text></div>
          <a className="sc-icon-btn" href={automation.fileUrl(script.id, f.name)} download aria-label={`Download ${f.name}`}><IconDownload size={17} /></a>
          <button type="button" className="sc-icon-btn sc-danger" aria-label={`Delete ${f.name}`} onClick={() => setRemove(f)}><IconTrash size={17} /></button>
        </div>
      ))}
      <ConfirmDialog opened={!!replace} onClose={() => setReplace(null)} title="Replace the file?" okLabel="Replace" text={`There is already a test file called “${replace?.name ?? ''}”.`}
        onOk={async () => { if (replace) { await automation.uploadFile(script.id, replace, true); setReplace(null); await onChanged(); } }} />
      <ConfirmDialog opened={!!remove} onClose={() => setRemove(null)} title="Delete this file?" okLabel="Delete file"
        text={remove && used(remove.name) ? `“${remove.name}” is used by ${used(remove.name)} action${used(remove.name) === 1 ? '' : 's'}, which won't run without it.` : `“${remove?.name ?? ''}” goes for good.`}
        onOk={async () => { if (remove) { await automation.deleteFile(script.id, remove.name); setRemove(null); await onChanged(); } }} />
    </div>
  );
}
