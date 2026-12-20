import { Collapse, Group, Menu, Modal, Skeleton, Switch, Text, UnstyledButton } from '@mantine/core';
import { notifications } from '@mantine/notifications';
import {
  IconAlertTriangle, IconArrowLeft, IconArrowRight, IconChevronDown, IconChevronUp, IconClockHour4, IconCopy, IconDots, IconDownload, IconListCheck, IconPencil, IconPlayerPlay,
  IconPlayerStop, IconPlayerTrackNext, IconRefresh, IconReportAnalytics,
} from '@tabler/icons-react';
import { useCallback, useEffect, useRef, useState, type ReactNode } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { automation } from '../api/automation';
import { messageOf } from '../api/client';
import { isBusy } from '../api/map';
import type { RawActionResult, RawActionType, RawFailure, RawPermutation, RawRun } from '../api/raw';
import { useSession } from '../api/session';
import { ago, duration } from '../api/time';
import type { RunStatus } from '../api/types';
import { CategoryPill } from '../components/CategoryIcon';
import { FormError, showError } from '../components/Dialogs';
import { GoButton, PageHeader, Pill, SoftButton, SoftIcon } from '../components/Soft';
import { statusDot, StatusBadge, statusLabel } from '../components/StatusBadge';
import { categoryOf, problemLine } from '../editor/model';

const some = (n: number, one: string) => `${n} ${one}${n === 1 ? '' : 's'}`;
const isFailure = (x: RawActionResult) => x.status === 'FAILED' || x.status === 'SOFT_FAILED';
const statusOf = (s?: string | null) => (s ?? 'WAITING') as RunStatus;

/* ---------- live updates ---------- */

/** The run, kept up to date while it goes. When the connection drops it loads the run again and reconnects. */
function useRun(id: string) {
  const [run, setRun] = useState<RawRun | null>(null);
  const [error, setError] = useState<string>();
  const load = useCallback(() => automation.runDetail(id).then((r) => { setRun(r); setError(undefined); return r; }), [id]);
  useEffect(() => {
    let stream: EventSource | null = null, timer: ReturnType<typeof setTimeout>, live = true;
    const stop = () => { stream?.close(); stream = null; };
    const start = () => {
      load().then((r) => { if (live && isBusy(r.status)) follow(); }).catch((e) => {
        if (!live) return;
        setError(messageOf(e));
      });
    };
    const again = (ms: number) => { stop(); clearTimeout(timer); if (live) timer = setTimeout(start, ms); };
    const follow = () => {
      stop();
      stream = automation.runEvents(id);
      stream.addEventListener('action', (e) => {
        const d = JSON.parse((e as MessageEvent).data) as { index: number; result: RawActionResult; totals: RawRun['totals'] };
        setRun((r) => (r ? { ...r, totals: d.totals, results: r.results.map((x, i) => (i === d.index ? d.result : x)) } : r));
      });
      stream.addEventListener('run', (e) => {
        const d = JSON.parse((e as MessageEvent).data) as Partial<RawRun>;
        if (d.status && !isBusy(d.status)) again(0); else setRun((r) => (r ? { ...r, ...d } : r));
      });
      stream.onerror = () => again(1500);
    };
    setRun(null);
    setError(undefined);
    start();
    return () => { live = false; stop(); clearTimeout(timer); };
  }, [id, load]);
  return { run, error, reload: load };
}

/* ---------- pictures ---------- */

interface Shot { file: string; title: string }

function shotsOf(run: RawRun): Shot[] {
  return run.results.flatMap((x) => x.screenshots.map((s) => ({
    file: s.file, title: `${x.permutation ? `Row ${x.permutation} · ` : ''}Step ${x.stepNumber}: ${x.stepName} · Action ${x.actionNumber}: ${x.actionName}${s.when === 'before' ? ' (before)' : ''}`,
  })));
}

function Pictures({ run, file, onFile }: { run: RawRun; file: string | null; onFile: (f: string | null) => void }) {
  const all = shotsOf(run);
  const at = all.findIndex((s) => s.file === file);
  const shots = file && at < 0 ? [{ file, title: 'The page when it failed' }] : all; // the boxed picture isn't in the list
  const i = Math.max(0, at);
  const go = (by: number) => onFile(shots[(i + by + shots.length) % shots.length].file);
  return (
    <Modal opened={!!file} onClose={() => onFile(null)} size="xl" title={file ? shots[i]?.title : ''}
      onKeyDown={(e) => { if (shots.length > 1 && e.key === 'ArrowLeft') go(-1); if (shots.length > 1 && e.key === 'ArrowRight') go(1); }}>
      {file && <img src={automation.screenshotUrl(run.id, file)} alt={shots[i].title} style={{ width: '100%', borderRadius: 12, display: 'block' }} />}
      {shots.length > 1 && <Group justify="space-between" mt="md">
        <SoftButton size="sm" icon={<IconArrowLeft size={16} />} onClick={() => go(-1)}>Previous</SoftButton>
        <Text size="sm" c="var(--sc-muted)">{i + 1} of {shots.length}</Text>
        <SoftButton size="sm" onClick={() => go(1)} data-autofocus>Next <IconArrowRight size={16} /></SoftButton>
      </Group>}
    </Modal>
  );
}

/* ---------- why it failed ---------- */

/** Marks what is different between two texts: everything between their common start and end. */
function Different({ text, other }: { text: string; other: string }) {
  let start = 0, end = 0;
  while (start < text.length && start < other.length && text[start] === other[start]) start++;
  while (end < text.length - start && end < other.length - start && text[text.length - 1 - end] === other[other.length - 1 - end]) end++;
  const mid = text.slice(start, text.length - end);
  return <>{text.slice(0, start)}{mid && <mark>{mid}</mark>}{text.slice(text.length - end)}</>;
}

function Panel({ label, children }: { label: string; children: ReactNode }) {
  return <div className="sc-panel"><span className="sc-label">{label}</span><div style={{ marginTop: 6 }}>{children}</div></div>;
}

function Why({ run, x, f, onShot }: { run: RawRun; x: RawActionResult; f: RawFailure; onShot: (file: string) => void }) {
  const copy = () => {
    const p = run.permutations.find((r) => r.row === x.permutation);
    const text = [
      `Script: ${run.scriptName} (run ${run.number})`, p && `Data row ${p.row}: ${Object.entries({ ...p.request, ...p.expected }).map(([k, v]) => `${k}=${v}`).join(', ')}`,
      `Step ${x.stepNumber}: ${x.stepName}`, `Action ${x.actionNumber}: ${x.actionName}${x.summary ? ` – ${x.summary}` : ''}`, `Why: ${f.reason}`, f.customMessage && `Message: ${f.customMessage}`, f.waited,
      f.expected != null && `Expected: ${f.expected}`, f.actual != null && `Actual: ${f.actual}`, f.url && `Page: ${f.url}`,
    ].filter(Boolean).join('\n');
    navigator.clipboard.writeText(text).then(() => notifications.show({ title: 'Copied', message: 'Paste it into your bug report.', color: 'tfblue' }), () => showError("Couldn't copy", new Error('The browser refused to copy.')));
  };
  const list = (items: string[], none: string) => (items.length ? <ul style={{ margin: 0, paddingLeft: 18 }}>{items.map((m, i) => <li key={i}>{m}</li>)}</ul> : <Text size="sm" c="var(--sc-muted)">{none}</Text>);
  const picture = (file: string, caption: string) => (
    <figure style={{ margin: 0, flex: '1 1 260px', minWidth: 0 }}><figcaption style={{ fontSize: 13, color: 'var(--sc-ink-2)', marginBottom: 6 }}>{caption}</figcaption>
      <button type="button" className="sc-thumb" style={{ width: '100%', aspectRatio: '16 / 10' }} aria-label={`Open the picture: ${caption}`} onClick={() => onShot(file)}><img src={automation.screenshotUrl(run.id, file)} alt="" loading="lazy" /></button></figure>
  );
  return (
    <section className={`sc-why${x.status === 'SOFT_FAILED' ? ' is-soft' : ''}`} aria-label={`Why action ${x.actionNumber} failed`}>
      <Group gap={8}><IconAlertTriangle size={18} color={`var(--sc-${x.status === 'SOFT_FAILED' ? 'warn' : 'fail'})`} /><b className="sc-h">Why it failed</b></Group>
      {f.customMessage && <Text fw={600} mt={8}>{f.customMessage}</Text>}
      <Text mt={6} style={{ overflowWrap: 'anywhere' }}>{f.reason}</Text>
      {f.waited && <Text size="sm" mt={6} c="var(--sc-ink-2)" style={{ display: 'flex', gap: 6, alignItems: 'center' }}><IconClockHour4 size={16} style={{ flexShrink: 0 }} />{f.waited}</Text>}
      {f.suggestion && <Text size="sm" mt={8}><b>Try this: </b>{f.suggestion}</Text>}
      <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(min(240px, 100%), 1fr))', gap: 12, marginTop: 14 }}>
        {f.expected != null && <Panel label="Expected"><Different text={f.expected} other={f.actual ?? ''} /></Panel>}
        {f.expected != null && <Panel label="Actual"><Different text={f.actual ?? ''} other={f.expected} /></Panel>}
        {f.locator && <Panel label="Locator"><code className="sc-mono" style={{ fontSize: 13 }}>{f.locator}</code>{f.matchCount != null && <Text size="xs" c="var(--sc-muted)">{some(f.matchCount, 'element')} matched when it failed</Text>}</Panel>}
        {f.url && <Panel label="Page"><code className="sc-mono" style={{ fontSize: 13 }}>{f.url}</code>{f.title && <Text size="xs" c="var(--sc-muted)">{f.title}</Text>}</Panel>}
        <Panel label="Browser errors">{list(x.consoleErrors, 'None')}</Panel>
        <Panel label="Failed requests">{list(x.networkErrors, 'None')}</Panel>
      </div>
      {(f.screenshot || f.lastPassedScreenshot) && <div style={{ display: 'flex', flexWrap: 'wrap', gap: 16, marginTop: 14 }}>
        {f.screenshot && picture(f.screenshot, x.notes.includes('element not on screen') ? 'When it failed (the element is not on screen)' : 'When it failed (the element has a red box)')}
        {f.lastPassedScreenshot && picture(f.lastPassedScreenshot, `The last action that passed: ${f.lastPassedName ?? ''}`)}
      </div>}
      <Group gap={10} mt={14}>
        <Link className="sc-go-btn" style={{ height: 34, padding: '0 14px', display: 'inline-flex', alignItems: 'center', gap: 8, fontSize: 13, textDecoration: 'none' }} to={`/scripts/${run.scriptId}?step=${x.stepId}&action=${x.actionId}`}><IconPencil size={15} />Open in editor</Link>
        <SoftButton size="sm" icon={<IconCopy size={15} />} onClick={copy}>Copy the error</SoftButton>
      </Group>
      {f.technical && <details style={{ marginTop: 12 }}><summary className="sc-link" style={{ cursor: 'pointer' }}>Technical details</summary><pre>{f.technical}</pre></details>}
    </section>
  );
}

/* ---------- one action, one step ---------- */

function Result({ run, x, type, canRun, onShot, onRunFrom }: { run: RawRun; x: RawActionResult; type?: RawActionType; canRun: boolean; onShot: (f: string) => void; onRunFrom: () => void }) {
  const nav = useNavigate();
  return (
    <div className="sc-result" role="listitem" aria-label={`Action ${x.actionNumber}: ${x.actionName}, ${statusLabel(statusOf(x.status)).toLowerCase()}`} style={{ padding: '14px 0' }}>
      <div style={{ display: 'flex', alignItems: 'flex-start', gap: 12, flexWrap: 'wrap' }}>
        <span className="sc-chip-count" style={{ borderRadius: 999, fontWeight: 700, background: `var(--sc-soft-in)`, color: 'var(--sc-ink-2)', outline: `2px solid ${statusDot(statusOf(x.status))}`, outlineOffset: -2, width: 30, height: 30, flexShrink: 0 }}>{x.actionNumber}</span>
        <div style={{ flex: '1 1 220px', minWidth: 0 }}>
          <Text fw={700}>{x.actionName}</Text>
          {x.summary && <Text size="sm" c="var(--sc-ink-2)" style={{ overflowWrap: 'anywhere' }}>{x.summary}</Text>}
          {x.value != null && x.status === 'PASSED' && <Text size="sm" mt={4}>{x.variable ? <code className="sc-mono">{x.variable}</code> : 'It read'} = <span className="sc-chip">{x.value || 'nothing'}</span></Text>}
          {x.used.map((u, i) => <Text key={i} size="sm" mt={4} c="var(--sc-ink-2)">{u.field}: <span className="sc-chip">{u.value || 'empty'}</span> <Text span size="xs" c="var(--sc-muted)">from {u.template}</Text></Text>)}
          {x.files.map((f) => <a key={f.file} className="sc-link sc-icon-link" style={{ marginTop: 4 }} href={automation.runFileUrl(run.id, f.file)} download={f.name}><IconDownload size={15} />{f.name}</a>)}
          {x.detail && <Text size="sm" c="var(--sc-muted)" mt={4}>{x.detail}</Text>}
          {x.notes.map((n, i) => <Text key={i} size="xs" c="var(--sc-muted)" mt={2}>{n}</Text>)}
        </div>
        {type && <span className="sc-hide-xs"><CategoryPill category={categoryOf(type)} /></span>}
        <StatusBadge status={statusOf(x.status)} />
        <Text size="sm" c="var(--sc-muted)" w={64} ta="right" style={{ paddingTop: 3 }}>{duration(x.durationMs)}</Text>
        {x.screenshots.map((s) => <button key={s.file} type="button" className="sc-thumb" style={{ width: 76, height: 48 }} aria-label={`Open the picture of action ${x.actionNumber}${s.when === 'before' ? ' before it ran' : ''}`} onClick={() => onShot(s.file)}><img src={automation.screenshotUrl(run.id, s.file)} alt="" loading="lazy" /></button>)}
        <Menu position="bottom-end" width={200}>
          <Menu.Target><button type="button" className="sc-icon-btn" aria-label={`More for action ${x.actionNumber}`}><IconDots size={18} /></button></Menu.Target>
          <Menu.Dropdown>
            <Menu.Item leftSection={<IconPencil size={16} />} onClick={() => nav(`/scripts/${run.scriptId}?step=${x.stepId}&action=${x.actionId}`)}>Open in editor</Menu.Item>
            <Menu.Item leftSection={<IconPlayerTrackNext size={16} />} disabled={!canRun} onClick={onRunFrom}>Run from here</Menu.Item>
          </Menu.Dropdown>
        </Menu>
      </div>
      {isFailure(x) && x.failure && <Why run={run} x={x} f={x.failure} onShot={onShot} />}
    </div>
  );
}

interface Group_ { id: string; number: number; name: string; setup: boolean; items: RawActionResult[] }

function steps(results: RawActionResult[]): Group_[] {
  const out: Group_[] = [];
  for (const x of results) {
    const last = out[out.length - 1];
    if (last?.id === x.stepId) last.items.push(x);
    else out.push({ id: x.stepId, number: x.stepNumber, name: x.stepName, setup: x.setupStep, items: [x] });
  }
  return out;
}

/** A step fails when one of its actions does; a step that only waited, was skipped or stopped says so. */
function stepStatus(items: RawActionResult[]): RunStatus {
  const has = (s: string) => items.some((x) => x.status === s);
  for (const s of ['RUNNING', 'FAILED', 'SOFT_FAILED', 'BLOCKED', 'CANCELLED'] as RunStatus[]) if (has(s)) return s;
  if (has('PASSED')) return has('WAITING') ? 'RUNNING' : 'PASSED';
  return has('WAITING') ? 'WAITING' : 'SKIPPED';
}

function StepCard({ g, ranAnyway, only, children }: { g: Group_; ranAnyway?: number; only: boolean; children: (x: RawActionResult) => ReactNode }) {
  const status = stepStatus(g.items);
  const [chosen, setChosen] = useState<boolean | null>(null);
  const open = chosen ?? (['FAILED', 'SOFT_FAILED', 'RUNNING', 'BLOCKED'].includes(status) || g.items.length <= 12);
  const items = only ? g.items.filter(isFailure) : g.items;
  if (only && !items.length) return null;
  return (
    <section className="sc-soft" aria-label={`Step ${g.number}: ${g.name}`} style={{ padding: '6px clamp(14px, 3vw, 22px)' }}>
      <UnstyledButton aria-expanded={open} onClick={() => setChosen(!open)} style={{ width: '100%', display: 'flex', flexWrap: 'wrap', alignItems: 'center', gap: 12, padding: '14px 0' }}>
        <span className="sc-go-btn sc-chip-count" style={{ width: 32, height: 32, borderRadius: 16, fontSize: 14 }}>{g.number}</span>
        <Text className="sc-h" fw={700} style={{ flex: '1 1 160px', minWidth: 0, overflowWrap: 'anywhere' }}>{g.name}</Text>
        {g.setup && <Pill tone="warn" outline={false}>SETUP</Pill>}
        {ranAnyway && <Text size="sm" c="var(--sc-muted)">Ran anyway – step {ranAnyway} failed</Text>}
        <StatusBadge status={status} />
        {open ? <IconChevronUp size={18} color="var(--sc-blue-ink)" /> : <IconChevronDown size={18} color="var(--sc-blue-ink)" />}
      </UnstyledButton>
      <Collapse expanded={open}><div role="list" aria-label={`Actions of step ${g.number}`} style={{ paddingBottom: 10 }}>{open && items.map(children)}</div></Collapse>
    </section>
  );
}

/* ---------- the top of the page ---------- */

/** What happened, in one line. */
function headline(r: RawRun): string {
  if (r.status === 'QUEUED') return 'Waiting for its turn';
  if (r.status === 'RUNNING') {
    const at = r.results.filter((x) => !['WAITING', 'RUNNING'].includes(x.status)).length;
    return `Running – action ${Math.min(at + 1, r.results.length)} of ${r.results.length}`;
  }
  if (r.dryRun) return r.problems.length ? `${some(r.problems.length, 'thing')} to fix` : 'Everything is valid';
  if (r.status === 'CANCELLED') return 'Stopped';
  if (r.status === 'PASSED') return 'Passed';
  const bad = r.permutations.filter((p) => p.status === 'FAILED').length;
  if (r.permutations.length) return `Failed – ${bad} of ${some(r.permutations.length, 'data row')}`;
  const first = r.results.find((x) => x.status === 'FAILED') ?? r.results.find((x) => x.status === 'SOFT_FAILED');
  return first ? `Failed at step ${first.stepNumber}, action ${first.actionNumber}` : 'Failed';
}

function Counts({ run, only, onOnly }: { run: RawRun; only: boolean; onOnly: (v: boolean) => void }) {
  const t = run.totals;
  const waiting = t.total - t.passed - t.failed - t.softFailed - t.blocked - t.skipped - t.cancelled;
  const parts: [RunStatus, number][] = [['PASSED', t.passed], ['FAILED', t.failed], ['SOFT_FAILED', t.softFailed], ['BLOCKED', t.blocked], ['SKIPPED', t.skipped], ['CANCELLED', t.cancelled], ['WAITING', waiting]];
  const shown = parts.filter(([s, n]) => n > 0 || s === 'PASSED' || s === 'FAILED');
  return (
    <section className="sc-soft" aria-label="Summary" style={{ padding: 'clamp(16px, 3vw, 22px)', display: 'grid', gap: 16 }}>
      <div className="sc-soft-in" role="img" aria-label={shown.map(([s, n]) => `${n} ${statusLabel(s).toLowerCase()}`).join(', ')} style={{ display: 'flex', gap: 3, padding: 5, borderRadius: 999 }}>
        {parts.filter(([, n]) => n > 0).map(([s, n]) => <span key={s} className={s === 'WAITING' && isBusy(run.status) ? 'sc-shimmer' : undefined} style={{ flex: n, height: 14, borderRadius: 999, background: s === 'WAITING' ? undefined : statusDot(s), transition: 'flex .3s ease' }} />)}
      </div>
      <Group gap="10px 22px">
        {shown.map(([s, n]) => <span key={s} style={{ display: 'inline-flex', alignItems: 'center', gap: 8, fontSize: 14 }}><span aria-hidden style={{ width: 10, height: 10, borderRadius: 5, background: statusDot(s) }} /><b>{n}</b> {statusLabel(s).toLowerCase()}</span>)}
        <Text size="sm" c="var(--sc-muted)" style={{ marginLeft: 'auto' }}>{duration(t.durationMs)}{t.passRate != null ? ` · ${t.passRate}% passed` : ''}</Text>
        <Switch size="sm" label="Failures only" checked={only} onChange={(e) => onOnly(e.currentTarget.checked)} />
      </Group>
    </section>
  );
}

function Rows({ run, row, onRow }: { run: RawRun; row: RawPermutation; onRow: (n: number) => void }) {
  const chips = (label: string, m: Record<string, string>) => Object.keys(m).length > 0 && (
    <Group gap={8}><Text size="sm" fw={600} c="var(--sc-ink-2)">{label}</Text>{Object.entries(m).map(([k, v]) => <span key={k} className="sc-chip"><b>{k}</b> = {v || 'empty'}</span>)}</Group>
  );
  return (
    <section className="sc-soft" aria-label="Data rows" style={{ padding: 'clamp(16px, 3vw, 22px)', display: 'grid', gap: 14 }}>
      <Group gap={12}>
        {run.permutations.map((p) => (
          <button key={p.row} type="button" className="sc-row-pill" aria-label={`Row ${p.row}: ${statusLabel(statusOf(p.status))}`} aria-pressed={p.row === row.row} onClick={() => onRow(p.row)}>
            <span aria-hidden className={p.status === 'RUNNING' ? 'sc-live' : undefined} style={{ width: 9, height: 9, borderRadius: 5, background: statusDot(statusOf(p.status)) }} />Row {p.row}
          </button>
        ))}
      </Group>
      {chips('Request Data', row.request)}
      {chips('Expected Data', row.expected)}
    </section>
  );
}

/* ---------- page ---------- */

export function RunPage() {
  const { id = '', runId = '' } = useParams();
  const nav = useNavigate();
  const { project, chooseProject, setCrumb } = useSession();
  const { run, error, reload } = useRun(runId);
  const [types, setTypes] = useState<Map<string, RawActionType>>(new Map());
  const [row, setRow] = useState<number | null>(null); // null: follow what matters
  const [only, setOnly] = useState(false);
  const [shot, setShot] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  useEffect(() => { setRow(null); setOnly(false); setShot(null); }, [runId]);
  // only for the coloured type labels: without it the results still show
  useEffect(() => { automation.catalog().then((c) => setTypes(new Map(c.types.map((t) => [t.id, t])))).catch(() => {}); }, []);
  const projectRef = useRef(project?.id);
  projectRef.current = project?.id;
  const name = run?.scriptName, pid = run?.projectId;
  useEffect(() => {
    if (!name || !pid) return;
    setCrumb(name);
    if (pid !== projectRef.current) chooseProject(pid);
    return () => setCrumb(null);
  }, [name, pid]);

  if (error && !run) {
    return <div className="sc-soft" style={{ padding: 40, display: 'grid', justifyItems: 'center', gap: 16, textAlign: 'center' }}>
      <SoftIcon size={60}><IconReportAnalytics size={26} /></SoftIcon><h1 className="sc-h" style={{ margin: 0, fontSize: 24 }}>This run didn't open</h1><FormError>{error}</FormError>
      <GoButton onClick={() => nav(`/scripts/${id}?tab=RESULTS`)}>Back to the script</GoButton></div>;
  }
  if (!run) return <div aria-busy="true" aria-label="Opening the results" style={{ display: 'grid', gap: 26 }}><Skeleton height={130} radius={22} /><Skeleton height={90} radius={22} /><Skeleton height={320} radius={22} /></div>;

  const going = isBusy(run.status);
  const perm = run.permutations.find((p) => p.row === row) ?? run.permutations.find((p) => p.status === (going ? 'RUNNING' : 'FAILED')) ?? run.permutations[0];
  const groups = steps(perm ? run.results.filter((x) => x.permutation === perm.row) : run.results);
  const failedRows = run.permutations.some((p) => p.status === 'FAILED');
  const act = async (title: string, call: () => Promise<{ id: string } | unknown>) => {
    setBusy(true);
    try {
      const made = (await call()) as { id?: string } | undefined;
      if (made?.id && made.id !== run.id) nav(`/scripts/${run.scriptId}/runs/${made.id}`); else await reload();
    } catch (e) { showError(title, e); } finally { setBusy(false); }
  };
  const again = (options: Record<string, unknown>) => act("It didn't start", () => automation.run(run.scriptId, options));
  let failedBefore: number | undefined;

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 24 }}>
      <PageHeader icon={<IconReportAnalytics size={28} />} eyebrow={`${run.dryRun ? 'Dry run' : 'Run'} ${run.number} · ${run.scriptName}`}
        title={<span role="status">{headline(run)}</span>} extra={<StatusBadge status={run.status} />}
        sub={<Text size="sm" c="var(--sc-muted)">{[
          `Started ${ago(run.startedAt ?? run.queuedAt)}${run.startedBy ? ` by ${run.startedBy}` : ''}`, run.browser && `${run.browser}${run.headless ? ', in the background' : ''}`,
          run.scopeLabel, run.rerunOf && `the rows that failed in run ${run.rerunOf}`, run.screenshotMode && `pictures ${run.screenshotMode === 'AFTER' ? 'after' : 'before and after'} each action`,
        ].filter(Boolean).join(' · ')}</Text>}
        actions={<>
          <SoftButton icon={<IconArrowLeft size={18} />} onClick={() => nav(`/scripts/${run.scriptId}?tab=RESULTS`)}>Back</SoftButton>
          <SoftButton icon={<IconPencil size={18} />} onClick={() => nav(`/scripts/${run.scriptId}`)}>Open in editor</SoftButton>
          {!going && !run.dryRun && failedRows && <SoftButton icon={<IconRefresh size={18} />} disabled={busy} onClick={() => act("The failed rows didn't start", () => automation.rerunFailed(run.id))}>Re-run failed</SoftButton>}
          {going ? <GoButton size="lg" icon={<IconPlayerStop size={18} />} disabled={busy} onClick={() => act("It didn't stop", () => automation.stopRun(run.id).then(() => undefined))}>Stop</GoButton>
            : <GoButton size="lg" icon={<IconPlayerPlay size={18} />} disabled={busy} onClick={() => again({ dryRun: run.dryRun, stepId: run.stepId ?? null, fromActionId: run.fromActionId ?? null })}>Run again</GoButton>}
        </>} />

      {run.error && <FormError>{run.error}</FormError>}
      {run.notes.map((n, i) => <div key={i} className="sc-notice">{n}</div>)}

      {run.dryRun ? (!going && (
        <section className="sc-soft" style={{ padding: 'clamp(18px, 3vw, 28px)' }}>
          <Group gap={12}><SoftIcon tone={run.problems.length ? 'fail' : 'pass'}>{run.problems.length ? <IconAlertTriangle size={22} /> : <IconListCheck size={22} />}</SoftIcon><Text fw={600}>{run.problems.length ? 'Fix these, then run it.' : 'The script can run. No browser was opened.'}</Text></Group>
          {run.problems.length > 0 && <ul style={{ margin: '16px 0 0', paddingLeft: 20, display: 'grid', gap: 8 }}>{run.problems.map((p, i) => <li key={i}>{p.stepId ? <Link className="sc-link" to={`/scripts/${run.scriptId}?step=${p.stepId}${p.actionId ? `&action=${p.actionId}` : ''}`}>{problemLine(p)}</Link> : problemLine(p)}</li>)}</ul>}
        </section>
      )) : <>
        <Counts run={run} only={only} onOnly={setOnly} />
        {perm && <Rows run={run} row={perm} onRow={setRow} />}
        {only && !groups.some((g) => g.items.some(isFailure)) && <Text ta="center" c="var(--sc-muted)" py="lg">Nothing failed{perm ? ' in this row' : ''}.</Text>}
        {groups.map((g) => {
          const ran = g.items.some((x) => ['PASSED', 'FAILED', 'SOFT_FAILED'].includes(x.status));
          const anyway = ran ? failedBefore : undefined;
          if (g.items.some((x) => x.status === 'FAILED')) failedBefore ??= g.number;
          return (
            <StepCard key={`${perm?.row ?? 0}-${g.id}`} g={g} ranAnyway={anyway} only={only}>
              {(x) => <Result key={x.actionId} run={run} x={x} type={types.get(x.type)} canRun={!going && !busy} onShot={setShot} onRunFrom={() => again({ stepId: x.stepId, fromActionId: x.actionId })} />}
            </StepCard>
          );
        })}
      </>}
      <Pictures run={run} file={shot} onFile={setShot} />
    </div>
  );
}
