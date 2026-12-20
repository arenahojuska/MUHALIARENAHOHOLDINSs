import { Checkbox, FileButton, Group, Menu, Skeleton, Text, TextInput } from '@mantine/core';
import { notifications } from '@mantine/notifications';
import { IconChecklist, IconDots, IconDownload, IconPencil, IconPlus, IconSearch, IconTrash, IconUpload } from '@tabler/icons-react';
import { useCallback, useEffect, useRef, useState } from 'react';
import { Link, useNavigate, useSearchParams } from 'react-router-dom';
import { messageOf } from '../api/client';
import { useSession } from '../api/session';
import { projects as projectApi, suites, type SuiteSummary } from '../api/testManagement';
import { ConfirmDialog, FormError, NameDialog, showError } from '../components/Dialogs';
import { GoButton, PageHeader, PillTabs, SoftButton } from '../components/Soft';
import { addUp, download, fmtDate, some, statsOf } from '../tm/model';
import { Charts, OutcomeBar, PlaceDialog, RunPanel } from '../tm/parts';
import { DesignTab } from '../tm/ProjectTabs';

const TABS = { suites: 'Test cases', requirements: 'Requirements', flow: 'Process flow', matrix: 'Traceability', source: 'Source', chart: 'Chart' } as const;
type Tab = keyof typeof TABS;
const ACCEPT = '.xlsx,.xlsm,.xls,.html,.htm';

export function TestManagementPage() {
  const nav = useNavigate();
  const { project, reloadProjects } = useSession();
  const [params, setParams] = useSearchParams();
  const tab: Tab = (params.get('tab') ?? '') in TABS ? (params.get('tab') as Tab) : 'suites';
  const [list, setList] = useState<SuiteSummary[] | null>(null);
  const [error, setError] = useState<string>();
  const [find, setFind] = useState('');
  const [chosen, setChosen] = useState<Set<string>>(new Set());
  const [dialog, setDialog] = useState<'new' | 'delete' | 'rename' | 'deleteProject' | null>(null);
  const [place, setPlace] = useState<File[] | null>(null); // files dropped when there's no project yet
  const [busy, setBusy] = useState<string | null>(null);
  const [over, setOver] = useState(false);
  const projectId = project?.id;

  const load = useCallback(() => {
    let live = true;
    setList(null); setError(undefined); setChosen(new Set()); setFind('');
    if (!projectId) { setList([]); return; }
    suites.list().then((l) => live && setList(l.filter((s) => s.projectId === projectId))).catch((e) => live && setError(messageOf(e)));
    return () => { live = false; };
  }, [projectId]);
  useEffect(load, [load]);

  const uploadTo = async (target: string, files: File[]) => {
    const done: string[] = [];
    for (const f of files) {
      setBusy(f.name);
      try {
        const s = await suites.upload(target, f);
        done.push(s.id);
        notifications.show({ title: `${f.name} is in`, message: some(s.testCases.length, 'test case'), color: 'tfblue' });
      } catch (e) { showError(`${f.name} wasn't added`, e); }
    }
    setBusy(null);
    if (done.length === 1 && files.length === 1) nav(`/test-management/suites/${done[0]}`); else if (done.length) load();
  };
  const upload = (files: File[]) => { if (!files.length || busy) return; if (projectId) uploadTo(projectId, files); else setPlace(files); };
  // An Excel file can be dropped anywhere on the page.
  const drop = useRef(upload);
  drop.current = upload;
  useEffect(() => {
    const has = (e: DragEvent) => !!e.dataTransfer?.types.includes('Files');
    const on = (e: DragEvent) => { if (!has(e)) return; e.preventDefault(); setOver(true); };
    const off = (e: DragEvent) => { if (!e.relatedTarget) setOver(false); };
    const land = (e: DragEvent) => { if (!has(e)) return; e.preventDefault(); setOver(false); drop.current([...e.dataTransfer!.files]); };
    window.addEventListener('dragover', on); window.addEventListener('dragleave', off); window.addEventListener('drop', land);
    return () => { window.removeEventListener('dragover', on); window.removeEventListener('dragleave', off); window.removeEventListener('drop', land); };
  }, []);

  const q = find.trim().toLowerCase();
  const shown = (list ?? []).filter((s) => !q || s.name.toLowerCase().includes(q) || s.fileName?.toLowerCase().includes(q));
  const st = statsOf(addUp((list ?? []).map((s) => s.counts)));
  const picked = (list ?? []).filter((s) => chosen.has(s.id));
  const uploader = (go: boolean) => <FileButton multiple accept={ACCEPT} onChange={upload}>{(p) => { const B = go ? GoButton : SoftButton; return <B {...p} icon={<IconUpload size={17} />} disabled={!!busy}>{busy ? 'Uploading…' : 'Upload Excel'}</B>; }}</FileButton>;

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 24 }}>
      <PageHeader icon={<IconChecklist size={28} />} eyebrow="Test management" title={project?.name ?? 'Start with your test cases'}
        sub={<Text c="var(--sc-ink-2)">{project ? `${some(list?.length ?? 0, 'suite')} · ${some(st.total, 'test case')}${project.createdAt ? ` · created ${fmtDate(project.createdAt)}` : ''}` : 'Upload an Excel file of test cases, or start an empty suite. Both ask which project they belong to.'}</Text>}
        actions={<>{uploader(true)}<SoftButton icon={<IconPlus size={17} />} onClick={() => setDialog('new')}>Empty suite</SoftButton>
          {project && <Menu position="bottom-end"><Menu.Target><SoftButton icon={<IconDots size={18} />} aria-label="More for this project" /></Menu.Target><Menu.Dropdown>
            <Menu.Item leftSection={<IconDownload size={16} />} disabled={!list?.length} onClick={() => download(projectApi.reportUrl(project.id))}>Download Excel report</Menu.Item>
            <Menu.Item leftSection={<IconPencil size={16} />} onClick={() => setDialog('rename')}>Rename project</Menu.Item><Menu.Divider />
            <Menu.Item leftSection={<IconTrash size={16} />} className="sc-danger" onClick={() => setDialog('deleteProject')}>Delete project</Menu.Item>
          </Menu.Dropdown></Menu>}</>} />
      {project && <PillTabs label="Project" tabs={Object.values(TABS)} value={TABS[tab]} onChange={(t) => { const k = (Object.keys(TABS) as Tab[]).find((x) => TABS[x] === t)!; setParams(k === 'suites' ? {} : { tab: k }, { replace: true }); }} />}
      {error && <Group><FormError>{error}</FormError><SoftButton onClick={load}>Try again</SoftButton></Group>}
      {!list && !error && <Skeleton height={320} radius={22} aria-label="Loading" />}

      {project && tab !== 'suites' && tab !== 'chart' && <DesignTab key={`${project.id}-${tab}`} projectId={project.id} name={project.name} tab={tab} />}

      {list && tab === 'chart' && <Charts name={`${project?.name ?? ''}: all suites`} st={st}>
        <section className="sc-soft" aria-label="By suite" style={{ padding: 'clamp(16px, 3vw, 24px)', gridColumn: '1 / -1' }}><h2 className="sc-h" style={{ margin: '0 0 14px', fontSize: 19 }}>By suite</h2>
          {list.length ? <div style={{ display: 'grid', gap: 14 }}>{list.map((s) => <div key={s.id} style={{ display: 'grid', gridTemplateColumns: 'minmax(110px, 260px) minmax(0, 1fr) 40px', gap: 14, alignItems: 'center' }}><Link className="sc-link" style={{ overflowWrap: 'anywhere' }} to={`/test-management/suites/${s.id}`}>{s.name}</Link><OutcomeBar st={statsOf(s.counts)} /><Text size="sm" ta="right">{s.total}</Text></div>)}</div> : <Text c="var(--sc-muted)">No suites yet.</Text>}
        </section>
      </Charts>}

      {list && tab === 'suites' && (list.length === 0 ? (
        <div className="sc-dashed" style={{ padding: 'clamp(28px, 6vw, 56px)', textAlign: 'center', display: 'grid', justifyItems: 'center', gap: 14 }}>
          <h2 className="sc-h" style={{ margin: 0, fontSize: 21 }}>No test cases here yet</h2>
          <Text c="var(--sc-ink-2)" maw={520}>Drop an Excel file or HTML report anywhere on this page, or let Egoli write test cases from your requirements.</Text>
          <Group justify="center">{uploader(false)}<SoftButton onClick={() => nav('/generation')}>Generate test cases</SoftButton></Group>
        </div>
      ) : <>
        <RunPanel st={st} />
        <section className="sc-soft" aria-label="Test suites" style={{ padding: 'clamp(16px, 3vw, 24px)', minWidth: 0 }}>
          <Group justify="space-between" mb={14}><h2 className="sc-h" style={{ margin: 0, fontSize: 19 }}>Test suites ({shown.length}{shown.length !== list.length ? ` of ${list.length}` : ''})</h2>
            <Group gap={12}>{picked.length > 0 && <SoftButton className="sc-danger" icon={<IconTrash size={16} />} onClick={() => setDialog('delete')}>Delete ({picked.length})</SoftButton>}<TextInput aria-label="Search suites" placeholder="Search" leftSection={<IconSearch size={16} />} value={find} onChange={(e) => setFind(e.currentTarget.value)} /></Group></Group>
          <div className="sc-scroll" tabIndex={0} role="group" aria-label="Table of test suites"><table className="sc-grid" style={{ minWidth: 720 }}>
            <thead><tr><th style={{ width: 44 }}><Checkbox size="sm" aria-label="Select all suites" checked={shown.length > 0 && shown.every((s) => chosen.has(s.id))} indeterminate={shown.some((s) => chosen.has(s.id)) && !shown.every((s) => chosen.has(s.id))} onChange={(e) => setChosen(new Set(e.currentTarget.checked ? shown.map((s) => s.id) : []))} /></th>
              <th>Suite</th><th className="r">Test cases</th><th style={{ width: '24%' }}>Progress</th><th className="r">Run</th><th className="r">Pass rate</th><th>Added</th></tr></thead>
            <tbody>{shown.map((s) => { const x = statsOf(s.counts); return (
              <tr key={s.id} className={chosen.has(s.id) ? 'is-chosen' : undefined}>
                <td><Checkbox size="sm" aria-label={`Select ${s.name}`} checked={chosen.has(s.id)} onChange={(e) => { const c = new Set(chosen); if (e.currentTarget.checked) c.add(s.id); else c.delete(s.id); setChosen(c); }} /></td>
                <td><Link className="sc-link" to={`/test-management/suites/${s.id}`}>{s.name}</Link><Text size="xs" c="var(--sc-muted)" mt={2}>{s.fileName || 'Created in the app'}</Text></td>
                <td className="r">{s.total}</td><td><OutcomeBar st={x} /></td><td className="r">{x.runPct}%</td><td className="r">{x.run ? `${x.passPct}%` : '–'}</td><td style={{ whiteSpace: 'nowrap' }}>{fmtDate(s.uploadedAt)}</td>
              </tr>); })}</tbody>
          </table></div>
          {!shown.length && <Text c="var(--sc-muted)" mt={14}>No suite matches “{find}”.</Text>}
        </section>
      </>)}

      {over && <div className="sc-dropping" aria-hidden><Text fw={700} size="xl" className="sc-h">Drop it to add it{project ? ` to ${project.name}` : ''}</Text></div>}
      <PlaceDialog opened={dialog === 'new'} onClose={() => setDialog(null)} askName title="New empty suite" okLabel="Create suite" onOk={async ({ projectId: p, name }) => { const s = await suites.create(p, name); nav(`/test-management/suites/${s.id}`); }} />
      <PlaceDialog opened={!!place} onClose={() => setPlace(null)} title="Where does it go?" text={place?.map((f) => f.name).join(', ')} okLabel="Upload" onOk={async ({ projectId: p }) => { const f = place!; setPlace(null); await uploadTo(p, f); }} />
      <ConfirmDialog opened={dialog === 'delete'} onClose={() => setDialog(null)} title={`Delete ${some(picked.length, 'suite')}?`} okLabel="Delete" text={`${picked.map((s) => s.name).join(', ')}. All their results and screenshots are deleted too. This can't be undone.`} onOk={async () => { await suites.remove(picked.map((s) => s.id)); setDialog(null); load(); }} />
      {project && <>
        <NameDialog opened={dialog === 'rename'} onClose={() => setDialog(null)} title="Rename project" label="Project name" hint={`Now: ${project.name}`} okLabel="Rename" max={200} onOk={async (name) => { await projectApi.rename(project.id, name); await reloadProjects(project.id); setDialog(null); }} />
        <ConfirmDialog opened={dialog === 'deleteProject'} onClose={() => setDialog(null)} title={`Delete “${project.name}”?`} okLabel="Delete project" text={`Everything in it is deleted too: ${some(list?.length ?? 0, 'test suite')} with results and screenshots, its automation scripts and their runs, and its test designs. This can't be undone.`}
          onOk={async () => { await projectApi.remove(project.id); setDialog(null); await reloadProjects(); }} />
      </>}
    </div>
  );
}
