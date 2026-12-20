import { Group, Text, TextInput, Menu, Skeleton, UnstyledButton, Tooltip } from '@mantine/core';
import { notifications } from '@mantine/notifications';
import { IconPlayerPlayFilled, IconPlus, IconSearch, IconRoute, IconApi, IconDots, IconFolderPlus, IconAlertTriangle, IconLayoutGrid, IconList, IconArrowRight, IconCopy, IconTrash, IconStack2 } from '@tabler/icons-react';
import { useMemo, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { automation } from '../api/automation';
import { messageOf } from '../api/client';
import { useSession } from '../api/session';
import { ago } from '../api/time';
import type { ScriptSummary } from '../api/types';
import { isScriptBusy, useScripts } from '../api/useScripts';
import { ConfirmDialog, NameDialog, showError } from '../components/Dialogs';
import { NewScriptMenu } from '../components/NewScriptMenu';
import { OriginTag, StatusBadge } from '../components/StatusBadge';
import { RunBars } from '../components/RunBars';
import { GoButton, PageHeader, PillTabs, SoftButton, SoftIcon } from '../components/Soft';

interface CardProps { s: ScriptSummary; onRun: () => void; onDuplicate: () => void; onDelete: () => void }

function MoreMenu({ s, onDuplicate, onDelete }: CardProps) {
  return (
    <Menu position="bottom-end" width={240}>
      <Menu.Target><button type="button" className="sc-icon-btn" aria-label={`More for ${s.name}`}><IconDots size={18} /></button></Menu.Target>
      <Menu.Dropdown>
        <Menu.Item leftSection={<IconCopy size={16} />} onClick={onDuplicate}>Duplicate</Menu.Item>
        <Menu.Item leftSection={<IconStack2 size={16} />} disabled>Add to a suite · coming soon</Menu.Item>
        <Menu.Divider />
        <Menu.Item leftSection={<IconTrash size={16} />} style={{ color: 'var(--sc-fail)' }} onClick={onDelete}>Delete</Menu.Item>
      </Menu.Dropdown>
    </Menu>
  );
}

function RunButton({ s, onRun }: CardProps) {
  const busy = isScriptBusy(s);
  const why = busy ? 'This script is running' : s.actions === 0 ? 'Add an action first' : undefined;
  return (
    <Tooltip label={why} disabled={!why}>
      <span style={{ display: 'inline-flex' }}><GoButton size="sm" icon={<IconPlayerPlayFilled size={13} />} onClick={onRun} disabled={!!why} aria-label={why ? `Run ${s.name} – ${why.toLowerCase()}` : `Run ${s.name}`}>{busy ? 'Running' : 'Run'}</GoButton></span>
    </Tooltip>
  );
}

const counts = (s: ScriptSummary) => `${s.steps} step${s.steps === 1 ? '' : 's'} · ${s.actions} action${s.actions === 1 ? '' : 's'}`;

function LastRun({ s }: { s: ScriptSummary }) {
  const last = s.lastRuns[s.lastRuns.length - 1];
  return <Group gap={10} wrap="nowrap" style={{ minWidth: 0 }}><StatusBadge status={last?.status ?? 'NOT_RUN'} />{last?.at && <Text size="sm" c="var(--sc-muted)" truncate>{ago(last.at)}</Text>}</Group>;
}

const Inactive = () => <Text span size="xs" fw={600} c="var(--sc-muted)">Inactive</Text>;

function KindIcon({ s, size = 48 }: { s: ScriptSummary; size?: number }) {
  return <SoftIcon size={size} tone={s.kind === 'API' ? 'cat-api' : 'blue'}>{s.kind === 'API' ? <IconApi size={size * 0.46} /> : <IconRoute size={size * 0.46} />}</SoftIcon>;
}

function ScriptCard(props: CardProps) {
  const { s } = props;
  return (
    <article className="sc-soft sc-card-hover" style={{ padding: 22, display: 'flex', flexDirection: 'column', gap: 18 }} aria-label={s.name}>
      <Group justify="space-between" wrap="nowrap">
        <Group gap={12} wrap="nowrap"><KindIcon s={s} /><OriginTag from={s.createdFrom} />{!s.active && <Inactive />}</Group>
        <Group gap={6} wrap="nowrap">
          <RunButton {...props} />
          <MoreMenu {...props} />
        </Group>
      </Group>
      <div>
        <Link to={`/scripts/${s.id}`} style={{ color: 'inherit', textDecoration: 'none' }}>
          <h3 className="sc-h" style={{ margin: 0, fontSize: 19, fontWeight: 700, overflowWrap: 'anywhere' }}>{s.name}</h3>
        </Link>
        <Text size="sm" c="var(--sc-muted)" mt={4}>{counts(s)}{s.dataRows ? ` · ${s.dataRows} data row${s.dataRows === 1 ? '' : 's'}` : ' · no data rows'}</Text>
      </div>
      <RunBars runs={s.lastRuns} />
      <Group justify="space-between" wrap="nowrap" mt="auto">
        <LastRun s={s} />
        <Link to={`/scripts/${s.id}`} className="sc-link" style={{ display: 'inline-flex', alignItems: 'center', gap: 4, textDecoration: 'none' }}>Open <IconArrowRight size={16} /></Link>
      </Group>
    </article>
  );
}

function ScriptRow(props: CardProps) {
  const { s } = props;
  return (
    <div className="sc-soft-sm" style={{ padding: '14px 18px', display: 'flex', flexWrap: 'wrap', alignItems: 'center', gap: 16 }}>
      <KindIcon s={s} size={40} />
      <div style={{ flex: '1 1 220px', minWidth: 0 }}>
        <Link to={`/scripts/${s.id}`} style={{ color: 'inherit', textDecoration: 'none' }}><Text fw={700} className="sc-h" truncate>{s.name}</Text></Link>
        <Group gap={8} mt={2}><OriginTag from={s.createdFrom} /><Text size="xs" c="var(--sc-muted)">{counts(s)}</Text>{!s.active && <Inactive />}</Group>
      </div>
      <div style={{ flex: '1 1 220px', maxWidth: 320 }}><RunBars runs={s.lastRuns} /></div>
      <LastRun s={s} />
      <Group gap={6} wrap="nowrap">
        <RunButton {...props} />
        <MoreMenu {...props} />
      </Group>
    </div>
  );
}

const FILTERS = [{ label: 'All', value: 'all' }, { label: 'Manual', value: 'manual' }, { label: 'From report', value: 'report' }, { label: 'API', value: 'api' }];

/** Before the first project: name one, or look around with the samples. */
function NoProjects() {
  const { createProject, reloadProjects } = useSession();
  const nav = useNavigate();
  const [naming, setNaming] = useState(false);
  const [busy, setBusy] = useState(false);
  const samples = async () => {
    setBusy(true);
    try { await reloadProjects((await automation.addSamples()).projectId); } catch (e) { showError("Couldn't add the samples", e); setBusy(false); }
  };
  return (
    <div className="sc-soft" style={{ padding: 'clamp(24px, 5vw, 48px)', textAlign: 'center', display: 'flex', flexDirection: 'column', alignItems: 'center', gap: 12 }}>
      <SoftIcon size={60}><IconFolderPlus size={26} /></SoftIcon>
      <h1 className="sc-h" style={{ margin: '8px 0 0', fontSize: 24 }}>Start with a project</h1>
      <Text c="var(--sc-ink-2)" maw={520}>A project holds the scripts for one system. Name yours, or add the StepCraft Demo project with sample scripts to look around.</Text>
      <Group gap={12} justify="center" mt="sm"><GoButton icon={<IconPlus size={18} />} onClick={() => setNaming(true)}>New project</GoButton><SoftButton onClick={samples} disabled={busy}>Add the samples</SoftButton></Group>
      <NameDialog opened={naming} onClose={() => setNaming(false)} title="New project" label="Project name" hint="Usually the system you test, like Leave portal" okLabel="Create project" max={200} onOk={async (n) => { await createProject(n); nav('/new'); }} />
    </div>
  );
}

export function ScriptsPage() {
  const { project } = useSession();
  return project ? <ProjectScripts key={project.id} projectId={project.id} projectName={project.name} /> : <NoProjects />;
}

function ProjectScripts({ projectId, projectName }: { projectId: string; projectName: string }) {
  const { scripts: loaded, error, reload, run } = useScripts(projectId);
  const scripts = useMemo(() => loaded ?? [], [loaded]);
  const [toDelete, setToDelete] = useState<ScriptSummary | null>(null);
  const [starting, setStarting] = useState(false);
  const [q, setQ] = useState('');
  const [filter, setFilter] = useState('all');
  const [tab, setTab] = useState('SCRIPTS');
  const [view, setView] = useState<'grid' | 'list'>('grid');
  const list = useMemo(() => scripts.filter((s) =>
    s.name.toLowerCase().includes(q.trim().toLowerCase()) &&
    (filter === 'all' || (filter === 'manual' && s.createdFrom === 'MANUAL') || (filter === 'report' && s.createdFrom === 'REPORT') || (filter === 'api' && s.kind === 'API'))), [scripts, q, filter]);
  const passing = scripts.filter((s) => s.lastRuns[s.lastRuns.length - 1]?.status === 'PASSED').length;

  const props = (s: ScriptSummary): CardProps => ({
    s,
    onRun: () => run(s).catch((e) => showError(`${s.name} didn't start`, e)),
    onDuplicate: () => automation.duplicateScript(s.id)
      .then((c) => { notifications.show({ title: 'Duplicated', message: c.name, color: 'tfblue' }); return reload(); })
      .catch((e) => showError(`Couldn't duplicate ${s.name}`, e)),
    onDelete: () => setToDelete(s),
  });

  const ready = scripts.filter((s) => s.active && s.actions > 0 && !isScriptBusy(s));
  const runAll = async () => {
    setStarting(true);
    const failed: string[] = [];
    for (const s of ready) await run(s).catch((e) => failed.push(`${s.name}: ${messageOf(e)}`)); // in list order, one by one into the queue
    setStarting(false);
    const ok = ready.length - failed.length;
    const left = scripts.length - ready.length;
    if (ok) notifications.show({ title: `${ok} script${ok === 1 ? '' : 's'} started`, message: left ? `${left} left out (inactive, empty or already running).` : 'Results appear on the cards.', color: 'tfblue' });
    if (failed.length) notifications.show({ title: `${failed.length} didn't start`, message: failed.join(' · '), color: 'scfail', autoClose: 12000 });
  };

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 26 }}>
      <PageHeader icon={<IconLayoutGrid size={28} />} eyebrow={`Project · ${projectName}`} title="Automation scripts"
        sub={<Text c="var(--sc-ink-2)">{loaded ? `${scripts.length} script${scripts.length === 1 ? '' : 's'} · ${passing} passing on ${passing === 1 ? 'its' : 'their'} last run` : error ? ' ' : 'Loading…'}</Text>}
        actions={<>
          <SoftButton icon={<IconPlayerPlayFilled size={14} />} onClick={runAll} disabled={starting || ready.length === 0}>Run all</SoftButton>
          <NewScriptMenu><GoButton icon={<IconPlus size={18} />}>New script</GoButton></NewScriptMenu>
        </>} />

      <Group justify="space-between" wrap="wrap" gap="md">
        <PillTabs label="Scripts or suites" tabs={['SCRIPTS', 'SUITES']} value={tab} onChange={setTab} />
        <Group gap={8} role="group" aria-label="Show as">
          <Tooltip label="Cards"><SoftButton size="sm" icon={<IconLayoutGrid size={17} />} pressed={view === 'grid'} onClick={() => setView('grid')} aria-label="Show as cards" style={{ width: 40, height: 40 }} /></Tooltip>
          <Tooltip label="List"><SoftButton size="sm" icon={<IconList size={17} />} pressed={view === 'list'} onClick={() => setView('list')} aria-label="Show as a list" style={{ width: 40, height: 40 }} /></Tooltip>
        </Group>
      </Group>

      {tab === 'SUITES' ? (
        <div className="sc-soft" style={{ padding: 40, textAlign: 'center' }}>
          <SoftIcon size={60}><IconStack2 size={26} /></SoftIcon>
          <h2 className="sc-h" style={{ margin: '16px 0 6px', fontSize: 22 }}>Suites are coming soon</h2>
          <Text c="var(--sc-muted)">A suite runs several scripts together, in order. Until then, “Run all” runs every script in the project.</Text>
        </div>
      ) : (
        <>
          <Group gap="md" wrap="wrap">
            <TextInput value={q} onChange={(e) => setQ(e.currentTarget.value)} placeholder="Search scripts" leftSection={<IconSearch size={16} />} radius="xl" style={{ flex: '1 1 300px' }} aria-label="Search scripts" />
            <Group gap={8} role="group" aria-label="Filter scripts">
              {FILTERS.map((f) => <SoftButton key={f.value} size="sm" pressed={filter === f.value} onClick={() => setFilter(f.value)} style={{ height: 40 }}>{f.label}</SoftButton>)}
            </Group>
          </Group>

          {error && (
            <div className="sc-error" role="alert" style={{ display: 'flex', flexWrap: 'wrap', alignItems: 'center', gap: 12 }}>
              <IconAlertTriangle size={18} /><span style={{ flex: 1 }}>{error}</span><SoftButton size="sm" onClick={reload}>Try again</SoftButton>
            </div>
          )}
          {!loaded && !error && (
            <div aria-busy="true" aria-label="Loading scripts" style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fill, minmax(min(320px, 100%), 1fr))', gap: 26 }}>{[1, 2, 3].map((i) => <Skeleton key={i} height={300} radius={22} />)}</div>
          )}

          {loaded && scripts.length > 0 && list.length === 0 && (
            <Text c="var(--sc-muted)" ta="center" py="xl">{q.trim() ? `No scripts match “${q}”.` : 'No scripts of this kind yet.'} <button type="button" className="sc-link" onClick={() => { setQ(''); setFilter('all'); }}>Show all scripts</button></Text>
          )}

          {loaded && (view === 'grid' ? (
            <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fill, minmax(min(320px, 100%), 1fr))', gap: 26 }}>
              {list.map((s) => <ScriptCard key={s.id} {...props(s)} />)}
              <NewScriptMenu>
                <UnstyledButton className="sc-dashed" style={{ minHeight: 300, display: 'flex', flexDirection: 'column', alignItems: 'center', justifyContent: 'center', gap: 12, color: 'var(--sc-blue-ink)', padding: 24 }}>
                  <span className="sc-go-btn" style={{ width: 56, height: 56, display: 'inline-flex', alignItems: 'center', justifyContent: 'center' }}><IconPlus size={26} /></span>
                  <Text fw={700} size="lg" className="sc-h">New script</Text>
                  <Text size="sm" c="var(--sc-muted)" ta="center">Write it yourself, upload a report<br />or upload an API file</Text>
                </UnstyledButton>
              </NewScriptMenu>
            </div>
          ) : (
            <div style={{ display: 'flex', flexDirection: 'column', gap: 14 }}>
              {list.map((s) => <ScriptRow key={s.id} {...props(s)} />)}
              <NewScriptMenu>
                <UnstyledButton className="sc-dashed" style={{ padding: 16, display: 'flex', alignItems: 'center', justifyContent: 'center', gap: 10, color: 'var(--sc-blue-ink)', fontWeight: 700 }}><IconPlus size={18} />New script</UnstyledButton>
              </NewScriptMenu>
            </div>
          ))}
        </>
      )}
      <ConfirmDialog opened={!!toDelete} onClose={() => setToDelete(null)} title="Delete this script?" okLabel="Delete script"
        text={`“${toDelete?.name ?? ''}” goes, with all its runs and screenshots. You can't undo this.`}
        onOk={async () => { if (!toDelete) return; await automation.deleteScript(toDelete.id); setToDelete(null); await reload(); }} />
    </div>
  );
}
