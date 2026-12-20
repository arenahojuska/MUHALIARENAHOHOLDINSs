import { Group, Menu, Skeleton, Text, TextInput } from '@mantine/core';
import { notifications } from '@mantine/notifications';
import { IconArrowLeft, IconChecklist, IconChevronDown, IconDots, IconDownload, IconFileTypeDocx, IconPencil, IconPlayerPlay, IconPlus, IconRefresh, IconSearch, IconTrash } from '@tabler/icons-react';
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { messageOf } from '../api/client';
import { useSession } from '../api/session';
import { projects as projectApi, suites, type Outcome, type Requirement, type Suite, type TestCase } from '../api/testManagement';
import { ConfirmDialog, FormError, NameDialog, showError } from '../components/Dialogs';
import { GoButton, PageHeader, PillTabs, SoftButton } from '../components/Soft';
import { CaseEditor } from '../tm/CaseEditor';
import { CaseTable, sorted, useLayout } from '../tm/CaseTable';
import { countsOf, download, fmtDate, groupsOf, ORDER, OUTCOME, some, statsOf } from '../tm/model';
import { Charts, PlaceDialog, RunPanel } from '../tm/parts';
import { Runner } from '../tm/Runner';

type Dialog = 'rename' | 'move' | 'reset' | 'delete' | { remove: TestCase } | { edit: TestCase | null };

export function SuitePage() {
  const { id = '' } = useParams();
  const nav = useNavigate();
  const { project, projects, chooseProject, setCrumb, reloadProjects } = useSession();
  const [params, setParams] = useSearchParams();
  const [suite, setSuite] = useState<Suite | null>(null);
  const [requirements, setRequirements] = useState<Requirement[]>([]);
  const [error, setError] = useState<string>();
  const [tab, setTab] = useState('Run');
  const [find, setFind] = useState('');
  const [outcome, setOutcome] = useState<Outcome | null>(null);
  const [chosen, setChosen] = useState<Set<number>>(new Set());
  const [layout, setLayout] = useLayout();
  const [run, setRun] = useState<{ queue: number[]; start: number } | null>(null);
  const [dialog, setDialog] = useState<Dialog | null>(null);
  const asked = useRef<string | null>(null);

  const load = useCallback(() => {
    let live = true;
    setSuite(null); setError(undefined); setChosen(new Set()); setRun(null);
    suites.get(id).then((s) => {
      if (!live) return;
      setSuite(s); setCrumb(s.name);
      chooseProject(s.projectId); // the side menu shows the suite's own project
      projectApi.design(s.projectId).then((d) => live && setRequirements(d.latest.requirements.filter((r) => r.status !== 'Not applicable'))).catch(() => live && setRequirements([])); // most projects have none
    }).catch((e) => live && setError(messageOf(e)));
    return () => { live = false; setCrumb(null); };
  }, [id]);
  useEffect(load, [load]);

  const groups = useMemo(() => (suite ? groupsOf(suite) : null), [suite]);
  const groupName = params.get('group');
  const group = groups && groupName && groups.items.some((g) => g.name === groupName) ? { key: groups.key, name: groupName } : null;
  const scope = useMemo(() => (suite ? suite.testCases.filter((t) => !group || t[group.key] === group.name) : []), [suite, group?.key, group?.name]);
  const q = find.trim().toLowerCase();
  const list = useMemo(() => sorted(scope.filter((t) => (!outcome || t.status === outcome) && (!q || [t.title, t.externalId, t.scenario, t.priority, String(t.number)].some((x) => x?.toLowerCase().includes(q)))), layout), [scope, outcome, q, layout]);

  // ?case=5 opens that test case (links from the traceability matrix)
  const wanted = params.get('case');
  useEffect(() => {
    if (!suite || !wanted || asked.current === `${id}/${wanted}`) return;
    asked.current = `${id}/${wanted}`;
    const queue = suite.testCases.map((t) => t.number), start = queue.indexOf(Number(wanted));
    if (start >= 0) setRun({ queue, start }); else showError("That test case isn't here any more", new Error('It may have been deleted.'));
  }, [suite, wanted, id]);

  if (error) return <div style={{ display: 'grid', gap: 18, justifyItems: 'start' }}><FormError>{error}</FormError><Group><SoftButton onClick={load}>Try again</SoftButton><Link className="sc-link" to="/test-management">All suites</Link></Group></div>;
  if (!suite) return <Skeleton height={420} radius={22} aria-label="Loading" />;

  const put = (t: TestCase) => setSuite((s) => s && { ...s, testCases: s.testCases.map((x) => (x.number === t.number ? t : x)) });
  const picked = scope.filter((t) => chosen.has(t.number)).map((t) => t.number);
  const mark = async (numbers: number[], o: Outcome) => {
    try {
      const done = new Map((await suites.outcome(suite.id, numbers, o)).map((t) => [t.number, t]));
      setSuite((s) => s && { ...s, testCases: s.testCases.map((t) => done.get(t.number) ?? t) });
      notifications.show({ title: OUTCOME[o].label, message: some(numbers.length, 'test case'), color: 'tfblue' });
    } catch (e) { showError("The outcome wasn't saved", e); }
  };
  const open = (n: number) => { const queue = list.map((t) => t.number); setRun(queue.includes(n) ? { queue, start: queue.indexOf(n) } : { queue: scope.map((t) => t.number), start: Math.max(0, scope.findIndex((t) => t.number === n)) }); };
  const start = () => { const queue = picked.length ? sorted(scope.filter((t) => chosen.has(t.number)), layout).map((t) => t.number) : list.map((t) => t.number); if (queue.length) setRun({ queue, start: 0 }); };
  const closeRun = () => { setRun(null); if (wanted) { params.delete('case'); setParams(params, { replace: true }); } };
  const pickGroup = (g: string | null) => { setChosen(new Set()); setParams(g ? { group: g } : {}, { replace: true }); };
  const outcomes = (numbers: number[]) => ORDER.map((o) => <Menu.Item key={o} onClick={() => mark(numbers, o)}><span className="sc-badge" style={{ padding: 0 }}><span aria-hidden style={{ background: `var(--sc-${OUTCOME[o].tone}-dot)` }} />{OUTCOME[o].label}</span></Menu.Item>);
  const is = (d: string) => dialog === d;

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 24 }}>
      <Link className="sc-link sc-icon-link" style={{ alignSelf: 'flex-start' }} to="/test-management"><IconArrowLeft size={16} />All suites</Link>
      <PageHeader icon={<IconChecklist size={28} />} eyebrow={`Test management · ${projects.find((p) => p.id === suite.projectId)?.name ?? project?.name ?? ''}`} title={suite.name}
        sub={<Text c="var(--sc-ink-2)" style={{ overflowWrap: 'anywhere' }}>{some(suite.testCases.length, 'test case')} · {suite.fileName || 'Created in the app'} · added {fmtDate(suite.uploadedAt)}</Text>}
        actions={<>
          <GoButton icon={<IconPlayerPlay size={17} />} disabled={!list.length && !picked.length} onClick={start}>{picked.length ? `Run selected (${picked.length})` : 'Run'}</GoButton>
          <SoftButton icon={<IconPlus size={17} />} onClick={() => setDialog({ edit: null })}>New test case</SoftButton>
          <Menu position="bottom-end"><Menu.Target><SoftButton icon={<IconDots size={18} />} aria-label="More for this suite" /></Menu.Target><Menu.Dropdown>
            <Menu.Item leftSection={<IconDownload size={16} />} onClick={() => download(suites.excelUrl(suite.id))}>Download Excel</Menu.Item>
            <Menu.Item leftSection={<IconFileTypeDocx size={16} />} disabled={!scope.length} onClick={() => download(suites.wordZipUrl(suite.id, picked.length ? picked : group ? scope.map((t) => t.number) : []))}>Word documents ({picked.length || (group ? scope.length : 'all')})</Menu.Item>
            <Menu.Divider />
            <Menu.Item leftSection={<IconPencil size={16} />} onClick={() => setDialog('rename')}>Rename</Menu.Item>
            <Menu.Item leftSection={<IconArrowLeft size={16} style={{ transform: 'scaleX(-1)' }} />} onClick={() => setDialog('move')}>Move to another project</Menu.Item>
            <Menu.Item leftSection={<IconRefresh size={16} />} onClick={() => setDialog('reset')}>Reset all outcomes</Menu.Item>
            <Menu.Divider />
            <Menu.Item leftSection={<IconTrash size={16} />} className="sc-danger" onClick={() => setDialog('delete')}>Delete suite</Menu.Item>
          </Menu.Dropdown></Menu>
        </>} />
      {groups && <nav aria-label="Sub-suites" style={{ display: 'flex', flexWrap: 'wrap', gap: 10 }}>
        <button type="button" className="sc-row-pill" aria-pressed={!group} onClick={() => pickGroup(null)}>All ({suite.testCases.length})</button>
        {groups.items.map((g) => <button key={g.name} type="button" className="sc-row-pill" style={{ textAlign: 'left' }} aria-pressed={group?.name === g.name} onClick={() => pickGroup(g.name)}>{g.name} ({g.count})</button>)}
      </nav>}
      <RunPanel st={statsOf(countsOf(scope))} cases={scope} outcome={outcome} onOutcome={(o) => { setOutcome(o); setTab('Run'); }} onOpen={open} />
      <div><PillTabs tabs={['Run', 'Chart']} value={tab} onChange={setTab} label="Suite" /></div>
      {tab === 'Chart' ? <Charts name={group?.name ?? suite.name} st={statsOf(countsOf(scope))} /> : (
        <section className="sc-soft" aria-label="Test cases" style={{ padding: 'clamp(16px, 3vw, 24px)', minWidth: 0 }}>
          <Group justify="space-between" mb={10}>
            <h2 className="sc-h" style={{ margin: 0, fontSize: 19 }}>Test cases ({list.length}{list.length !== scope.length ? ` of ${scope.length}` : ''})</h2>
            <Group gap={12}>
              <TextInput aria-label="Search test cases" placeholder="Search" leftSection={<IconSearch size={16} />} value={find} onChange={(e) => setFind(e.currentTarget.value)} />
              <Menu position="bottom-end"><Menu.Target><SoftButton disabled={!picked.length}>Mark outcome{picked.length ? ` (${picked.length})` : ''} <IconChevronDown size={16} /></SoftButton></Menu.Target><Menu.Dropdown>{outcomes(picked)}</Menu.Dropdown></Menu>
            </Group>
          </Group>
          {list.length ? <CaseTable list={list} scope={scope} layout={layout} setLayout={setLayout} chosen={chosen} setChosen={setChosen} showScenario={!(group?.key === 'scenario')} onOpen={open} menu={(t) => <>
            <Menu.Item leftSection={<IconPlayerPlay size={16} />} onClick={() => open(t.number)}>Run</Menu.Item>
            <Menu.Item leftSection={<IconPencil size={16} />} onClick={() => setDialog({ edit: t })}>Edit</Menu.Item>
            <Menu.Item leftSection={<IconFileTypeDocx size={16} />} onClick={() => download(suites.wordUrl(suite.id, t.number))}>Word document</Menu.Item>
            <Menu.Divider /><Menu.Label>Mark as</Menu.Label>{outcomes([t.number])}
            <Menu.Divider /><Menu.Item leftSection={<IconTrash size={16} />} className="sc-danger" onClick={() => setDialog({ remove: t })}>Delete</Menu.Item>
          </>} /> : scope.length ? <Text c="var(--sc-muted)" py={18}>No test cases match. <button type="button" className="sc-link" onClick={() => { setFind(''); setOutcome(null); }}>Show all</button></Text>
            : <Text c="var(--sc-muted)" py={18}>This suite has no test cases yet. <button type="button" className="sc-link" onClick={() => setDialog({ edit: null })}>Write the first one</button></Text>}
        </section>
      )}

      {run && <Runner suite={suite} queue={run.queue} start={run.start} onClose={closeRun} onCase={put} paused={!!dialog} onEdit={(n) => setDialog({ edit: suite.testCases.find((t) => t.number === n) ?? null })} />}
      {typeof dialog === 'object' && dialog && 'edit' in dialog && <CaseEditor suite={suite} tc={dialog.edit} group={group} requirements={requirements} onClose={() => setDialog(null)} onSaved={(t, isNew) => (isNew ? setSuite((s) => s && { ...s, testCases: [...s.testCases, t] }) : put(t))} />}
      <NameDialog opened={is('rename')} onClose={() => setDialog(null)} title="Rename suite" label="Suite name" hint={`Now: ${suite.name}`} okLabel="Rename" max={200} onOk={async (name) => { await suites.change(suite.id, { name }); setSuite({ ...suite, name }); setCrumb(name); setDialog(null); }} />
      <PlaceDialog opened={is('move')} onClose={() => setDialog(null)} title="Move to another project" text={`“${suite.name}” moves with all its results.`} okLabel="Move" exclude={suite.projectId} onOk={async ({ projectId }) => {
        await suites.change(suite.id, { projectId });
        await reloadProjects(projectId);
        setSuite({ ...suite, projectId }); setDialog(null);
        notifications.show({ title: 'Moved', message: suite.name, color: 'tfblue' });
      }} />
      <ConfirmDialog opened={is('reset')} onClose={() => setDialog(null)} title="Reset all outcomes?" okLabel="Reset" text="Every outcome, comment and step result in this suite is cleared. The test cases stay. This can't be undone." onOk={async () => { setSuite(await suites.reset(suite.id)); setDialog(null); }} />
      <ConfirmDialog opened={is('delete')} onClose={() => setDialog(null)} title={`Delete “${suite.name}”?`} okLabel="Delete suite" text={`Its ${some(suite.testCases.length, 'test case')}, with their results and screenshots, are deleted too. This can't be undone.`} onOk={async () => { await suites.remove([suite.id]); nav('/test-management', { replace: true }); }} />
      <ConfirmDialog opened={typeof dialog === 'object' && !!dialog && 'remove' in dialog} onClose={() => setDialog(null)} title="Delete this test case?" okLabel="Delete" text={typeof dialog === 'object' && dialog && 'remove' in dialog ? `“${dialog.remove.title}”, with its results and screenshots. This can't be undone.` : ''}
        onOk={async () => { if (typeof dialog !== 'object' || !dialog || !('remove' in dialog)) return; setSuite(await suites.deleteCase(suite.id, dialog.remove.number)); setChosen(new Set()); setDialog(null); }} />
    </div>
  );
}
