// Data, Test files and Settings from the side menu: choose a script, then the same parts the editor uses.
import { Group, Select, Skeleton, Text } from '@mantine/core';
import { notifications } from '@mantine/notifications';
import { IconDatabase, IconFiles, IconPencil, IconSettings } from '@tabler/icons-react';
import { useCallback, useEffect, useState, type ReactNode } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { automation } from '../api/automation';
import { messageOf, problemsOf } from '../api/client';
import type { RawScript, RawTestFile } from '../api/raw';
import { useSession } from '../api/session';
import { FormError, showError } from '../components/Dialogs';
import { PageHeader, SoftButton } from '../components/Soft';
import { UnsavedGuard } from '../components/UnsavedGuard';
import { dataProblems, DataTables, type ScriptData } from '../editor/DataTables';
import { ScriptSettings, TestFiles } from '../editor/panels';

/** The header, the script to choose, and the script's part under it. The choice is in the address. */
function PerScript({ icon, title, text, children }: { icon: ReactNode; title: string; text: string; children: (s: RawScript, onSaved: (s: RawScript) => void) => ReactNode }) {
  const { project } = useSession();
  const [params, setParams] = useSearchParams();
  const [scripts, setScripts] = useState<RawScript[] | null>(null);
  const [error, setError] = useState<string>();
  const load = useCallback(() => {
    setScripts(null);
    setError(undefined);
    if (!project) { setScripts([]); return; }
    automation.scripts(project.id).then(setScripts).catch((e) => setError(messageOf(e)));
  }, [project?.id]);
  useEffect(load, [load]);
  const script = scripts?.find((s) => s.id === params.get('script')) ?? scripts?.[0];
  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 24 }}>
      <PageHeader icon={icon} eyebrow={`Project · ${project?.name ?? ''}`} title={title} sub={<Text c="var(--sc-ink-2)" maw={640}>{text}</Text>} />
      {error && <Group><FormError>{error}</FormError><SoftButton onClick={load}>Try again</SoftButton></Group>}
      {!scripts && !error && <Skeleton height={240} radius={22} />}
      {scripts?.length === 0 && <div className="sc-dashed" style={{ padding: 36, textAlign: 'center' }}><Text fw={700} className="sc-h">No scripts yet</Text><Text size="sm" c="var(--sc-muted)" mt={4}><Link className="sc-link" to="/new">Create a script</Link> first.</Text></div>}
      {script && <>
        <Group gap={16} align="flex-end">
          <Select label="Script" searchable allowDeselect={false} style={{ flex: '1 1 260px', maxWidth: 460 }} value={script.id} data={scripts!.map((s) => ({ value: s.id, label: s.name }))} onChange={(id) => id && setParams({ script: id }, { replace: true })} />
          <Link className="sc-link sc-icon-link" style={{ paddingBottom: 10 }} to={`/scripts/${script.id}`}><IconPencil size={16} />Open in editor</Link>
        </Group>
        <div key={script.id}>{children(script, (n) => setScripts((l) => l?.map((s) => (s.id === n.id ? n : s)) ?? null))}</div>
      </>}
    </div>
  );
}

function DataOf({ script, onSaved }: { script: RawScript; onSaved: (s: RawScript) => void }) {
  const [draft, setDraft] = useState<ScriptData | null>(null);
  const [errors, setErrors] = useState<string[]>([]);
  const [busy, setBusy] = useState(false);
  const save = async () => {
    if (!draft) return true;
    const bad = dataProblems(draft);
    setErrors(bad);
    if (bad.length) return false;
    setBusy(true);
    try {
      onSaved(await automation.saveData(script.id, draft));
      setDraft(null);
      notifications.show({ title: 'Saved', message: `The data of ${script.name}`, color: 'tfblue' });
      return true;
    } catch (e) { const l = problemsOf(e).map((p) => p.message); setErrors(l.length ? l : [messageOf(e)]); return false; } finally { setBusy(false); }
  };
  return <>
    <DataTables data={draft ?? script.data} scriptName={script.name} dirty={!!draft} saving={busy} errors={errors} onErrors={setErrors} onSave={save} onDiscard={() => { setDraft(null); setErrors([]); }}
      onChange={(d) => setDraft(JSON.stringify(d) === JSON.stringify(script.data) ? null : d)} />
    <UnsavedGuard dirty={!!draft} name={script.name} onSave={save} />
  </>;
}

function FilesOf({ script }: { script: RawScript }) {
  const [files, setFiles] = useState<RawTestFile[]>([]);
  const load = useCallback(() => automation.files(script.id).then((f) => setFiles(f.files)), [script.id]);
  useEffect(() => { load().catch((e) => showError("The files didn't load", e)); }, [load]);
  return <section className="sc-soft" aria-label="Test files" style={{ padding: 'clamp(16px, 3vw, 24px)' }}><TestFiles script={script} files={files} onChanged={load} /></section>;
}

function SettingsOf({ script, onSaved }: { script: RawScript; onSaved: (s: RawScript) => void }) {
  const [dirty, setDirty] = useState(false);
  return <><ScriptSettings script={script} onSaved={onSaved} onDirty={setDirty} /><UnsavedGuard dirty={dirty} name={script.name} /></>;
}

export const DataPage = () => <PerScript icon={<IconDatabase size={28} />} title="Data" text="Each script has its own tables. Every row runs the script once, with that row's values.">{(s, saved) => <DataOf script={s} onSaved={saved} />}</PerScript>;
export const FilesPage = () => <PerScript icon={<IconFiles size={28} />} title="Test files" text="Files that a script's Upload File actions can use.">{(s) => <FilesOf script={s} />}</PerScript>;
export const SettingsPage = () => <PerScript icon={<IconSettings size={28} />} title="Settings" text="Name, status, pictures and browser window – for one script at a time.">{(s, saved) => <SettingsOf script={s} onSaved={saved} />}</PerScript>;
