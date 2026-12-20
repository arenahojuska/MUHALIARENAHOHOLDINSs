import { Group, Menu, Modal, Skeleton, Switch, Text } from '@mantine/core';
import { notifications } from '@mantine/notifications';
import {
  IconAdjustmentsHorizontal, IconArrowLeft, IconArrowRight, IconBrowser, IconClipboardText, IconCode, IconCopy, IconDeviceFloppy, IconDots, IconFiles, IconFileText,
  IconHistory, IconListDetails, IconPlayerPlay, IconPlus, IconTarget, IconTrash, IconX,
} from '@tabler/icons-react';
import { closestCenter, DndContext, KeyboardSensor, PointerSensor, useSensor, useSensors, type DragEndEvent } from '@dnd-kit/core';
import { arrayMove, SortableContext, sortableKeyboardCoordinates, verticalListSortingStrategy } from '@dnd-kit/sortable';
import { useCallback, useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { flushSync } from 'react-dom';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { automation } from '../api/automation';
import { ApiError, messageOf, problemsOf } from '../api/client';
import { dataRows, isBusy, lastRuns, runStatus } from '../api/map';
import type { RawActionType, RawAction, RawBankItem, RawCatalog, RawProblem, RawRunSummary, RawScript, RawStep, RawTestFile } from '../api/raw';
import { useSession } from '../api/session';
import { ago } from '../api/time';
import { ConfirmDialog, showError } from '../components/Dialogs';
import { RunBars } from '../components/RunBars';
import { UnsavedGuard } from '../components/UnsavedGuard';
import { GoButton, PageHeader, Pill, PillTabs, SoftButton, SoftIcon, SoftSection } from '../components/Soft';
import { OriginTag, StatusBadge } from '../components/StatusBadge';
import { ActionCard, type ActionOp } from '../editor/ActionCard';
import { AddActionPalette } from '../editor/AddActionPalette';
import { dataProblems, DataTables, type ScriptData } from '../editor/DataTables';
import type { EditorContext } from '../editor/fields';
import { actionErrors, newAction, newActionId, problemLine, typeOf, variablesFor, type FieldErrors } from '../editor/model';
import { RunOptions, ScriptSettings, TestFiles, type RunChoice } from '../editor/panels';
import { browserName, StepBrowser, StepOverview, StepVariables } from '../editor/StepSections';
import { KindPill, Stepper } from '../editor/Stepper';

const same = (a: unknown, b: unknown) => JSON.stringify(a) === JSON.stringify(b);
const count = (n: number, one: string) => `${n} ${one}${n === 1 ? '' : 's'}`;

function EmptyTab({ icon, title, text, children }: { icon: ReactNode; title: string; text: string; children?: ReactNode }) {
  return (
    <div className="sc-soft" style={{ padding: 'clamp(22px, 5vw, 40px)', textAlign: 'center', display: 'flex', flexDirection: 'column', alignItems: 'center', gap: 10 }}>
      <SoftIcon size={60}>{icon}</SoftIcon>
      <h2 className="sc-h" style={{ margin: '8px 0 0', fontSize: 22 }}>{title}</h2>
      <Text c="var(--sc-muted)" maw={520}>{text}</Text>
      {children}
    </div>
  );
}

/** Loads the script in the address, then opens it. */
export function ScriptEditorPage() {
  const { id = '' } = useParams();
  const { project, chooseProject, setCrumb } = useSession();
  const nav = useNavigate();
  const [loaded, setLoaded] = useState<{ script: RawScript; catalog: RawCatalog } | null>(null);
  const [error, setError] = useState<{ title: string; text: string; gone: boolean } | null>(null);
  const [tries, setTries] = useState(0);
  const projectRef = useRef(project?.id);
  projectRef.current = project?.id;

  useEffect(() => {
    let live = true;
    setLoaded(null);
    setError(null);
    Promise.all([automation.script(id), automation.catalog()]).then(([script, catalog]) => {
      if (!live) return;
      setLoaded({ script, catalog });
      setCrumb(script.name);
      if (script.projectId !== projectRef.current) chooseProject(script.projectId); // opened from a link or the search
    }).catch((e) => {
      if (!live) return;
      const gone = e instanceof ApiError && e.status === 404;
      setError({ gone, title: gone ? 'This script is not here' : "The script didn't open", text: gone ? 'It may have been deleted, or it belongs to someone else.' : messageOf(e) });
    });
    return () => { live = false; setCrumb(null); };
    // chooseProject changes with every session update; the script only needs loading when its address changes
  }, [id, tries]);

  if (error) {
    return <EmptyTab icon={<IconCode size={26} />} title={error.title} text={error.text}>
      <Group gap={12} mt={8}>{!error.gone && <SoftButton onClick={() => setTries((n) => n + 1)}>Try again</SoftButton>}<GoButton onClick={() => nav('/scripts')}>Go to my scripts</GoButton></Group>
    </EmptyTab>;
  }
  if (!loaded) return <div aria-busy="true" aria-label="Opening the script" style={{ display: 'grid', gap: 26 }}><Skeleton height={130} radius={22} /><Skeleton height={60} radius={18} /><Skeleton height={320} radius={22} /></div>;
  return <Editor key={loaded.script.id} loaded={loaded.script} catalog={loaded.catalog} projectName={project?.name ?? ''} />;
}

/* ---------- the parts above the steps ---------- */

function ResourceCard({ title, count: n, button, text }: { title: string; count?: number; button: ReactNode; text: string }) {
  return (
    <div className="sc-soft" style={{ padding: 22, display: 'flex', flexDirection: 'column', gap: 16 }}>
      <Group gap={10}><span className="sc-label" style={{ color: 'var(--sc-blue-ink)' }}>{title}</span>{n !== undefined && <span className="sc-go-btn sc-chip-count">{n}</span>}</Group>
      {button}
      <Group justify="space-between" wrap="nowrap"><Text size="sm" c="var(--sc-muted)">{text}</Text><span aria-hidden style={{ color: 'var(--sc-blue)', display: 'inline-flex' }}><IconArrowRight size={18} /></span></Group>
    </div>
  );
}

function Problems({ list, onGo, onClose }: { list: RawProblem[]; onGo: (p: RawProblem) => void; onClose: () => void }) {
  if (!list.length) return null;
  return (
    <div className="sc-error" role="alert" aria-label="Things to fix" style={{ padding: '14px 18px', display: 'flex', gap: 12 }}>
      <div style={{ flex: 1, minWidth: 0 }}>
        <b>{count(list.length, 'thing')} to fix first</b>
        <ul style={{ margin: '8px 0 0', paddingLeft: 18, display: 'grid', gap: 4 }}>
          {list.slice(0, 12).map((p, i) => <li key={i}>{p.stepId ? <button type="button" className="sc-link" style={{ color: 'inherit', textAlign: 'left' }} onClick={() => onGo(p)}>{problemLine(p)}</button> : problemLine(p)}</li>)}
          {list.length > 12 && <li>and {list.length - 12} more</li>}
        </ul>
      </div>
      <button type="button" className="sc-icon-btn" aria-label="Close this list" onClick={onClose}><IconX size={17} /></button>
    </div>
  );
}

function RunList({ s, runs }: { s: RawScript; runs: RawRunSummary[] }) {
  const [all, setAll] = useState(false);
  if (runs.length === 0) return <EmptyTab icon={<IconHistory size={26} />} title="No runs yet" text="Press Run, and each run of this script is listed here, newest first." />;
  return (
    <div className="sc-soft" style={{ padding: 'clamp(16px, 3vw, 24px)', display: 'flex', flexDirection: 'column', gap: 18 }}>
      <RunBars runs={lastRuns(runs)} />
      {(all ? runs : runs.slice(0, 20)).map((r) => (
        <Link key={r.id} to={`/scripts/${s.id}/runs/${r.id}`} className="sc-soft-sm sc-card-hover" style={{ padding: '12px 18px', display: 'flex', flexWrap: 'wrap', alignItems: 'center', gap: 14, color: 'inherit', textDecoration: 'none' }}>
          <Text fw={700} className="sc-h">{r.dryRun ? 'Dry run' : 'Run'} {r.number}</Text>
          <StatusBadge status={runStatus(r.status)} />
          <Text size="sm" c="var(--sc-muted)" style={{ flex: 1 }}>{ago(r.endedAt ?? r.startedAt ?? r.queuedAt)}{r.scopeLabel ? ` · ${r.scopeLabel}` : ''}{r.permutations ? ` · ${count(r.permutations, 'data row')}` : ''}</Text>
          <span className="sc-link sc-icon-link">Results <IconArrowRight size={16} /></span>
        </Link>
      ))}
      {!all && runs.length > 20 && <button type="button" className="sc-link" onClick={() => setAll(true)}>See all {runs.length} runs</button>}
    </div>
  );
}

/* ---------- the editor ---------- */

/**
 * `script` is what the server has. A step that was changed has a whole copy in `drafts` until Save sends it.
 * Adding, deleting, copying and moving whole steps is saved straight away, like in the old editor.
 */
function Editor({ loaded, catalog, projectName }: { loaded: RawScript; catalog: RawCatalog; projectName: string }) {
  const nav = useNavigate();
  const { setCrumb } = useSession();
  const [params, setParams] = useSearchParams();
  const [script, setScript] = useState(loaded);
  const [drafts, setDrafts] = useState<Record<string, RawStep>>({});
  const [dataDraft, setDataDraft] = useState<ScriptData | null>(null);
  const [settingsDirty, setSettingsDirty] = useState(false);
  const [runs, setRuns] = useState<RawRunSummary[]>([]);
  const [bank, setBank] = useState<RawBankItem[]>([]);
  const [files, setFiles] = useState<RawTestFile[]>([]);
  const [tab, setTab] = useState('SCRIPT');
  const [stepTab, setStepTab] = useState('DETAILS');
  const [current, setCurrent] = useState(loaded.steps[0]?.id ?? '');
  const [openAction, setOpenAction] = useState<string | null>(null);
  const [after, setAfter] = useState<string | null>(null); // "Add an action below": the next one goes after this
  const [sections, setSections] = useState<Record<string, boolean>>({ overview: false, browser: false, actions: true });
  const [dry, setDry] = useState(false);
  const [busy, setBusy] = useState(false); // saving, or changing the steps
  const [problems, setProblems] = useState<RawProblem[]>([]);
  const [checked, setChecked] = useState<string[]>([]); // actions whose mistakes are shown while they are being fixed
  const [serverErrors, setServerErrors] = useState<Record<string, FieldErrors>>({});
  const [dataErrors, setDataErrors] = useState<string[]>([]);
  const [options, setOptions] = useState<{ step?: RawStep } | null>(null);
  const [showFiles, setShowFiles] = useState(false);
  const [askDelete, setAskDelete] = useState(false);
  const searchRef = useRef<HTMLInputElement>(null);
  const sensors = useSensors(useSensor(PointerSensor, { activationConstraint: { distance: 4 } }), useSensor(KeyboardSensor, { coordinateGetter: sortableKeyboardCoordinates }));

  const steps = useMemo(() => script.steps.map((s) => drafts[s.id] ?? s), [script, drafts]);
  const step = steps.find((s) => s.id === current);
  const stepNumber = steps.findIndex((s) => s.id === current) + 1;
  const dirty = Object.keys(drafts).length > 0 || dataDraft !== null;
  const now = useRef({ script, drafts, dataDraft });
  now.current = { script, drafts, dataDraft };

  /* ---------- runs, Object Bank and files ---------- */

  const refreshRuns = useCallback(() => automation.runs(loaded.id).then((r) => setRuns(r.runs)), [loaded.id]);
  const reloadBank = useCallback(() => automation.objectBank(loaded.projectId).then(setBank), [loaded.projectId]);
  const reloadFiles = useCallback(() => automation.files(loaded.id).then((f) => setFiles(f.files)), [loaded.id]);
  useEffect(() => {
    refreshRuns().catch((e) => showError("The runs didn't load", e));
    reloadBank().catch((e) => showError("The Object Bank didn't load", e));
    reloadFiles().catch((e) => showError("The test files didn't load", e));
  }, [refreshRuns, reloadBank, reloadFiles]);
  const running = runs.some((r) => isBusy(r.status));
  useEffect(() => {
    if (!running) return;
    const t = setInterval(() => { refreshRuns().catch(() => {}); }, 2000); // a missed check: the next one tries again
    return () => clearInterval(t);
  }, [running, refreshRuns]);

  /* ---------- leaving with unsaved changes ---------- */

  const anyUnsaved = dirty || settingsDirty;
  /* ---------- going to a step or an action ---------- */

  const goTo = useCallback((stepId: string, actionId?: string | null, field?: string | null) => {
    setTab('SCRIPT');
    setStepTab('DETAILS');
    setCurrent(stepId);
    setAfter(null);
    setOpenAction(actionId ?? null);
    setSections((o) => ({ ...o, overview: o.overview || (!actionId && !!field && !field.startsWith('browser')), browser: o.browser || !!field?.startsWith('browser'), actions: true }));
    if (actionId) setTimeout(() => document.getElementById(`action-${actionId}`)?.scrollIntoView({ block: 'center' }), 80);
  }, []);
  // "Open in editor" from a run: /scripts/<id>?step=…&action=…
  useEffect(() => {
    const s = params.get('step');
    if (s && loaded.steps.some((x) => x.id === s)) goTo(s, params.get('action'));
    if (params.get('tab')) setTab(params.get('tab')!);
    if (params.size) setParams({}, { replace: true });
  }, []);

  /* ---------- changing a step ---------- */

  const setStep = (next: RawStep) => setDrafts((all) => {
    const { [next.id]: _old, ...rest } = all;
    return same(next, now.current.script.steps.find((s) => s.id === next.id)) ? rest : { ...rest, [next.id]: next };
  });
  const setActions = (actions: RawAction[]) => { if (step) setStep({ ...step, actions }); };
  const changeAction = (a: RawAction) => {
    if (!step) return;
    setActions(step.actions.map((x) => (x.id === a.id ? a : x)));
    setServerErrors(({ [a.id]: _gone, ...rest }) => rest);
  };
  const addAction = (t: RawActionType) => {
    if (!step) return;
    const a = newAction(t);
    const at = after ? step.actions.findIndex((x) => x.id === after) + 1 : step.actions.length;
    setActions([...step.actions.slice(0, at), a, ...step.actions.slice(at)]);
    setOpenAction(a.id);
    setAfter(null);
    setTimeout(() => document.getElementById(`action-${a.id}`)?.scrollIntoView({ block: 'nearest' }), 80);
  };
  const focusSearch = () => setTimeout(() => { searchRef.current?.scrollIntoView({ block: 'center' }); searchRef.current?.focus({ preventScroll: true }); }, 80);

  const onOp = (i: number, op: ActionOp) => {
    if (!step) return;
    const list = step.actions, a = list[i];
    if (op === 'up') setActions(arrayMove(list, i, i - 1));
    else if (op === 'down') setActions(arrayMove(list, i, i + 1));
    else if (op === 'duplicate') {
      const copy = structuredClone({ ...a, id: newActionId() });
      setActions([...list.slice(0, i + 1), copy, ...list.slice(i + 1)]);
      setOpenAction(copy.id);
    } else if (op === 'disable') changeAction({ ...a, enabled: !a.enabled });
    else if (op === 'below') { setAfter(a.id); focusSearch(); }
    else if (op === 'runFrom') start({ stepId: step.id, fromActionId: a.id });
    else if (op === 'delete') {
      const stepId = step.id, note = `deleted-${a.id}`;
      setActions(list.filter((x) => x.id !== a.id));
      if (after === a.id) setAfter(null);
      setProblems((p) => p.filter((x) => x.actionId !== a.id));
      const undo = () => {
        const { script: s, drafts: d } = now.current;
        const st = d[stepId] ?? s.steps.find((x) => x.id === stepId);
        if (st) setStep({ ...st, actions: [...st.actions.slice(0, i), a, ...st.actions.slice(i)] });
        notifications.hide(note);
      };
      notifications.show({ id: note, title: `Action ${i + 1} deleted`, message: <button type="button" className="sc-link" onClick={undo}>Undo</button>, color: 'tfblue' });
    }
  };
  const onDragEnd = (e: DragEndEvent) => {
    if (!step || !e.over || e.active.id === e.over.id) return;
    const at = (id: unknown) => step.actions.findIndex((x) => x.id === id);
    setActions(arrayMove(step.actions, at(e.active.id), at(e.over.id)));
  };

  /* ---------- saving ---------- */

  const showProblems = (list: RawProblem[]) => {
    setProblems(list);
    setChecked((c) => [...new Set([...c, ...list.map((p) => p.actionId).filter((x): x is string => !!x)])]);
    const first = list.find((p) => p.stepId);
    if (first?.stepId) goTo(first.stepId, first.actionId, first.field);
  };
  /** The server's answer, when it found something wrong with a step, or any other error. */
  const explain = (title: string, e: unknown) => {
    const list = problemsOf(e);
    if (!list.length) { showError(title, e); return; }
    const byAction: Record<string, FieldErrors> = {};
    for (const p of list) if (p.actionId && p.field) (byAction[p.actionId] ??= {})[p.field] = p.message;
    setServerErrors(byAction);
    showProblems(list);
  };
  const mistakes = (list: RawStep[]): RawProblem[] => list.flatMap((s) => {
    const stepNo = steps.findIndex((x) => x.id === s.id) + 1;
    const about = { stepId: s.id, stepNumber: stepNo, stepName: s.name, actionNumber: 0 };
    return [
      ...(s.name.trim() ? [] : [{ ...about, field: 'name', message: 'Give the step a name.' }]),
      ...s.actions.flatMap((a, i) => Object.entries(actionErrors(a, catalog)).map(([field, message]) => ({ ...about, actionId: a.id, actionNumber: i + 1, actionName: typeOf(a, catalog)?.name, field, message }))),
    ];
  });

  /** Saves every changed step and the data. False when something has to be fixed first. */
  const saveAll = async (): Promise<boolean> => {
    const { drafts: d, dataDraft: data } = now.current;
    const wrong = mistakes(Object.values(d));
    if (wrong.length) { setServerErrors({}); showProblems(wrong); return false; }
    const bad = data ? dataProblems(data) : [];
    setDataErrors(bad);
    if (bad.length) { setTab('DATA'); return false; }
    setBusy(true);
    try {
      for (const s of Object.values(d)) {
        const saved = await automation.updateStep(script.id, s);
        setScript(saved);
        // what was typed while it was saving stays a change
        flushSync(() => setDrafts((all) => { if (all[s.id] !== s) return all; const { [s.id]: _done, ...rest } = all; return rest; }));
      }
    } catch (e) { explain("The script didn't save", e); setBusy(false); return false; }
    try {
      if (data) {
        setScript(await automation.saveData(script.id, data));
        flushSync(() => setDataDraft((x) => (x === data ? null : x)));
      }
    } catch (e) { setTab('DATA'); setDataErrors(problemsOf(e).map((p) => p.message).concat(problemsOf(e).length ? [] : messageOf(e))); return false; } finally { setBusy(false); }
    setProblems([]); setChecked([]); setServerErrors({});
    return true;
  };
  const save = async () => { if (await saveAll()) notifications.show({ title: 'Saved', message: script.name, color: 'tfblue' }); };
  const saveRef = useRef(save);
  saveRef.current = save;
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => { if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 's') { e.preventDefault(); if (Object.keys(now.current.drafts).length || now.current.dataDraft) saveRef.current(); } };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, []);

  /* ---------- whole steps ---------- */

  const stepChange = async (title: string, call: () => Promise<RawScript>) => {
    setBusy(true);
    try {
      const before = now.current.script.steps.map((s) => s.id);
      const next = await call();
      setScript(next);
      return next.steps.find((s) => !before.includes(s.id)) ?? null;
    } catch (e) { showError(title, e); return null; } finally { setBusy(false); }
  };
  const addStep = async (setup: boolean) => {
    const made = await stepChange("The step wasn't added", () => automation.addStep(script.id, { name: setup ? 'Setup' : '', setup, stopOnFailure: setup, actions: [] }));
    if (made) { goTo(made.id); focusSearch(); }
  };
  const orderSteps = async (ids: string[]) => {
    const before = script;
    const byId = new Map(script.steps.map((s) => [s.id, s]));
    setScript({ ...script, steps: ids.map((id) => byId.get(id)!) }); // shown at once; put back when the server says no
    setBusy(true);
    try { setScript(await automation.orderSteps(script.id, ids)); } catch (e) { setScript(before); showError("The steps weren't moved", e); } finally { setBusy(false); }
  };
  const moveStep = (by: number) => orderSteps(arrayMove(steps.map((s) => s.id), stepNumber - 1, stepNumber - 1 + by));
  const copyStep = async () => {
    if (!step || (drafts[step.id] && !(await saveAll()))) return; // the server copies what is saved
    const made = await stepChange("The step wasn't copied", () => automation.duplicateStep(script.id, step.id));
    if (made) goTo(made.id);
  };
  const deleteStep = async () => {
    if (!step) return;
    const next = await automation.deleteStep(script.id, step.id);
    setScript(next);
    setDrafts(({ [step.id]: _gone, ...rest }) => rest);
    setProblems((p) => p.filter((x) => x.stepId !== step.id));
    setCurrent(next.steps[Math.min(stepNumber - 1, next.steps.length - 1)]?.id ?? '');
    setAskDelete(false);
  };

  /* ---------- running ---------- */

  const start = async (choice: RunChoice = {}) => {
    if (settingsDirty) {
      setTab('SETTINGS');
      notifications.show({ title: 'Save the settings first', message: 'You changed the settings of this script and they are not saved yet.', color: 'scfail' });
      return;
    }
    if (dirty && !(await saveAll())) return; // a run uses what is saved
    setBusy(true);
    try {
      const { id } = await automation.run(script.id, { ...choice, dryRun: dry });
      setProblems([]);
      nav(`/scripts/${script.id}/runs/${id}`);
    } catch (e) { explain(`${script.name} didn't start`, e); } finally { setBusy(false); }
  };

  /* ---------- what's on the screen ---------- */

  const actionCount = steps.reduce((n, s) => n + s.actions.length, 0);
  const rows = dataRows(script);
  const last = runs.find((r) => !r.dryRun);
  const lastBusy = isBusy(last?.status);
  const cannotRun = busy || actionCount === 0 || (lastBusy && !dry);
  const stepErrors: FieldErrors = Object.fromEntries(problems.filter((p) => p.stepId === current && !p.actionId && p.field).map((p) => [p.field, p.message]));
  const ctx = useMemo<EditorContext | null>(() => step ? {
    scriptId: script.id, projectId: script.projectId, catalog, bank, files, step, reloadBank, variables: (actionId) => variablesFor(script, steps, catalog, step.id, actionId),
  } : null, [script, steps, step, catalog, bank, files, reloadBank]);
  const errorsOf = (a: RawAction): FieldErrors => ({ ...serverErrors[a.id], ...(checked.includes(a.id) ? actionErrors(a, catalog) : {}) });
  const toggle = (k: string) => () => setSections((o) => ({ ...o, [k]: !o[k] }));
  const crumb = { color: 'var(--sc-muted)', textDecoration: 'none' };
  const afterNumber = step && after ? step.actions.findIndex((x) => x.id === after) + 1 : 0;

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 26 }}>
      <Text size="sm" c="var(--sc-muted)"><Link to="/scripts" style={crumb}>Automation</Link> › <Link to="/scripts" style={crumb}>{projectName}</Link> › <span style={{ color: 'var(--sc-blue-ink)', fontWeight: 600 }}>{script.name}</span></Text>

      <PageHeader icon={<IconCode size={28} />} title={<span style={{ overflowWrap: 'anywhere' }}>{script.name}</span>}
        extra={<><Pill tone={script.status === 'Inactive' ? 'none' : 'pass'} outline={false}>{script.status === 'Inactive' ? 'INACTIVE' : 'ACTIVE'}</Pill>{anyUnsaved && <Pill tone="warn" outline={false}>UNSAVED CHANGES</Pill>}</>}
        sub={<Group gap={10}>
          <OriginTag from={script.importedFrom ? 'REPORT' : 'MANUAL'} />
          <Text size="sm" c="var(--sc-muted)">{script.importedFrom ? `${script.importedFrom} · ` : ''}{count(steps.length, 'step')} · {count(actionCount, 'action')}{last ? ` · last run ${ago(last.endedAt ?? last.startedAt ?? last.queuedAt)}` : ''}</Text>
          <StatusBadge status={last ? runStatus(last.status) : 'NOT_RUN'} />
        </Group>}
        actions={<>
          <SoftButton icon={<IconArrowLeft size={18} />} onClick={() => nav('/scripts')}>Back</SoftButton>
          <SoftButton icon={<IconDeviceFloppy size={18} />} onClick={save} disabled={!dirty || busy} title="Ctrl + S">Save</SoftButton>
          <div className="sc-soft-btn" style={{ height: 44, padding: '0 18px 0 12px', display: 'inline-flex', alignItems: 'center' }}><Switch checked={dry} onChange={(e) => setDry(e.currentTarget.checked)} label="Dry run" /></div>
          <SoftButton icon={<IconAdjustmentsHorizontal size={18} />} aria-label="Run options" title="Run options" disabled={cannotRun} onClick={() => setOptions({})} />
          <GoButton size="lg" icon={<IconPlayerPlay size={18} />} onClick={() => start()} disabled={cannotRun} title={actionCount === 0 ? 'Add an action first' : undefined}>{lastBusy ? 'Running' : 'Run'}</GoButton>
        </>} />

      <PillTabs label="Script sections" tabs={['SCRIPT', 'DATA', 'SETTINGS', 'RESULTS']} value={tab} onChange={setTab} />
      <Problems list={problems} onGo={(p) => goTo(p.stepId!, p.actionId, p.field)} onClose={() => setProblems([])} />

      {tab === 'DATA' && <DataTables data={dataDraft ?? script.data} scriptName={script.name} dirty={dataDraft !== null} saving={busy} errors={dataErrors} onErrors={setDataErrors}
        onChange={(d) => setDataDraft(same(d, script.data) ? null : d)} onDiscard={() => { setDataDraft(null); setDataErrors([]); }} onSave={save} />}
      {/* stays on the page, so half-changed settings survive looking at another tab */}
      <div hidden={tab !== 'SETTINGS'}><ScriptSettings script={script} onDirty={setSettingsDirty} onSaved={(s) => { setScript(s); setCrumb(s.name); }} /></div>
      {tab === 'RESULTS' && <RunList s={script} runs={runs} />}

      {tab === 'SCRIPT' && <>
        <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(min(280px, 100%), 1fr))', gap: 22 }}>
          <ResourceCard title="Data sources" text={rows ? `${count(rows, 'row')} · each row runs the script once` : 'No data rows · the script runs once'}
            button={<SoftButton icon={<IconFileText size={17} />} style={{ height: 54 }} onClick={() => setTab('DATA')}>Request and expected data</SoftButton>} />
          <ResourceCard title="Object Bank" count={bank.length} text="Saved locators you can reuse in any action"
            button={<SoftButton icon={<IconTarget size={18} />} style={{ height: 54 }} onClick={() => nav('/object-bank')}>View Object Bank</SoftButton>} />
          <ResourceCard title="Test files" count={files.length} text="Files your Upload File actions can use"
            button={<SoftButton icon={<IconFiles size={18} />} style={{ height: 54 }} onClick={() => setShowFiles(true)}>View files</SoftButton>} />
        </div>

        {steps.length === 0 ? (
          <EmptyTab icon={<IconPlus size={26} />} title="Your script is ready" text="It's empty. Add the first action – most scripts start with “Open URL”. StepCraft puts it in Step 1 for you.">
            <GoButton size="lg" style={{ marginTop: 8 }} icon={<IconPlus size={18} />} disabled={busy} onClick={() => addStep(false)}>Add action</GoButton>
          </EmptyTab>
        ) : (
          <Stepper steps={steps} current={current} bad={[...new Set(problems.map((p) => p.stepId).filter((x): x is string => !!x))]} onPick={(id) => goTo(id)} onAdd={addStep} onOrder={orderSteps} />
        )}

        {step && ctx && <>
          <Group justify="space-between" wrap="wrap" gap="md">
            <Group gap={12} wrap="wrap" style={{ minWidth: 0 }}><KindPill />{step.setup && <Pill tone="warn" outline={false}>SETUP</Pill>}<h2 className="sc-h" style={{ margin: 0, fontSize: 'clamp(20px, 2.6vw, 24px)', fontWeight: 700, overflowWrap: 'anywhere' }}>{step.name === `Step ${stepNumber}` ? step.name : `Step ${stepNumber}: ${step.name || 'No name'}`}</h2></Group>
            <Group gap={12}>
              <PillTabs label="Step sections" tabs={['DETAILS', 'VARIABLES']} value={stepTab} onChange={setStepTab} />
              <SoftButton icon={<IconPlayerPlay size={17} />} disabled={cannotRun || step.actions.length === 0} onClick={() => start({ stepId: step.id })}>Run this step</SoftButton>
              <Menu position="bottom-end" width={230}>
                <Menu.Target><SoftButton aria-label="More for this step" icon={<IconDots size={19} />} /></Menu.Target>
                <Menu.Dropdown>
                  <Menu.Item leftSection={<IconAdjustmentsHorizontal size={16} />} disabled={cannotRun || step.actions.length === 0} onClick={() => setOptions({ step })}>Run with options…</Menu.Item>
                  <Menu.Item leftSection={<IconArrowLeft size={16} />} disabled={busy || stepNumber === 1} onClick={() => moveStep(-1)}>Move earlier</Menu.Item>
                  <Menu.Item leftSection={<IconArrowRight size={16} />} disabled={busy || stepNumber === steps.length} onClick={() => moveStep(1)}>Move later</Menu.Item>
                  <Menu.Item leftSection={<IconCopy size={16} />} disabled={busy} onClick={copyStep}>Duplicate step</Menu.Item>
                  <Menu.Item leftSection={<IconTrash size={16} />} disabled={busy} style={{ color: 'var(--sc-fail)' }} onClick={() => setAskDelete(true)}>Delete step</Menu.Item>
                </Menu.Dropdown>
              </Menu>
            </Group>
          </Group>

          {stepTab === 'VARIABLES' ? <StepVariables variables={variablesFor(script, steps, catalog, step.id, null)} /> : <>
            <SoftSection n={1} title="Overview" icon={<IconClipboardText size={18} />} open={sections.overview} onToggle={toggle('overview')}><StepOverview step={step} errors={stepErrors} onChange={setStep} /></SoftSection>
            <SoftSection n={2} title={`Browser · ${browserName(step.browser)} ${step.browser.width} × ${step.browser.height}`} icon={<IconBrowser size={18} />} open={sections.browser} onToggle={toggle('browser')}><StepBrowser step={step} errors={stepErrors} onChange={setStep} /></SoftSection>
            <SoftSection n={3} title="Actions" icon={<IconListDetails size={18} />} badge={step.actions.length} open={sections.actions} onToggle={toggle('actions')}>
              <DndContext sensors={sensors} collisionDetection={closestCenter} onDragEnd={onDragEnd}>
                <SortableContext items={step.actions.map((a) => a.id)} strategy={verticalListSortingStrategy}>
                  <div role="list" aria-label="Actions" style={{ display: 'flex', flexDirection: 'column', gap: 16 }}>
                    {step.actions.map((a, i) => (
                      <ActionCard key={a.id} a={a} n={i + 1} count={step.actions.length} open={openAction === a.id} ctx={ctx} errors={errorsOf(a)}
                        onOpen={() => setOpenAction(openAction === a.id ? null : a.id)} onChange={changeAction} onOp={(op) => onOp(i, op)} />
                    ))}
                  </div>
                </SortableContext>
              </DndContext>
              {step.actions.length === 0 && (
                <div className="sc-dashed" style={{ padding: 28, textAlign: 'center' }}>
                  <Text fw={700} className="sc-h">This step has no actions yet</Text>
                  <Text size="sm" c="var(--sc-muted)" mt={4}>Search below or pick a group – start with “Open URL” for a new page.</Text>
                  <GoButton style={{ marginTop: 14 }} icon={<IconPlus size={16} />} onClick={focusSearch}>Add action</GoButton>
                </div>
              )}
              <div style={{ marginTop: 22 }}><AddActionPalette catalog={catalog} after={afterNumber || undefined} onEnd={() => setAfter(null)} onAdd={addAction} searchRef={searchRef} /></div>
            </SoftSection>
          </>}
        </>}
      </>}

      <RunOptions opened={!!options} onClose={() => setOptions(null)} script={{ ...script, data: dataDraft ?? script.data }} scope={{ step: options?.step }} dry={dry} catalog={catalog} onRun={start} />
      <Modal opened={showFiles} onClose={() => setShowFiles(false)} title="Test files" size="lg"><TestFiles script={{ ...script, steps }} files={files} onChanged={reloadFiles} /></Modal>
      <ConfirmDialog opened={askDelete} onClose={() => setAskDelete(false)} title="Delete this step?" okLabel="Delete step" onOk={deleteStep}
        text={`“${step?.name ?? ''}” and its ${count(step?.actions.length ?? 0, 'action')} go for good.`} />
      <UnsavedGuard dirty={anyUnsaved} name={script.name} onSave={settingsDirty ? undefined : saveAll} />
    </div>
  );
}
