import { FileButton, Group, Modal, Text, Textarea, TextInput } from '@mantine/core';
import { IconArrowLeft, IconArrowRight, IconCamera, IconCheck, IconFileTypeDocx, IconPencil, IconTrash, IconX } from '@tabler/icons-react';
import { useCallback, useEffect, useRef, useState } from 'react';
import { suites, type Outcome, type ResultBody, type Shot, type Suite, type TestCase } from '../api/testManagement';
import { ConfirmDialog, showError } from '../components/Dialogs';
import { GoButton, SoftButton } from '../components/Soft';
import { download, fmtTime, OUTCOME, SETTABLE, suggested } from './model';
import { OutcomeBadge, Priority } from './parts';

/** A step's index, or "tc" for the test case as a whole. */
type Target = number | 'tc';
const TYPES = ['image/png', 'image/jpeg', 'image/gif'];
const MAX = 10 * 1024 ** 2;

/** Where a pasted screenshot goes when no step was picked: the first step that hasn't run. */
const firstTarget = (t: TestCase): Target => { if (!t.steps.length) return 'tc'; const i = t.steps.findIndex((s) => !s.outcome || s.outcome === 'NOT_RUN'); return i < 0 ? t.steps.length - 1 : i; };
const shotsOf = (t: TestCase, target: Target): Shot[] => (target === 'tc' ? t.screenshots : t.steps[target]?.screenshots) ?? [];

function images(dt: DataTransfer | null): File[] {
  const out = [...(dt?.items ?? [])].filter((i) => i.kind === 'file').map((i) => i.getAsFile()).filter((f): f is File => !!f);
  return out.length ? out : [...(dt?.files ?? [])];
}

/** Keeps what's typed in a note and saves it a moment later, when the box is left, or when the test case changes. */
function Note({ value, onSave, multiline, ...rest }: { value: string; onSave: (v: string) => void; multiline?: boolean; label?: string; placeholder?: string; 'aria-label'?: string; autoFocus?: boolean; id?: string }) {
  const [v, setV] = useState(value);
  const timer = useRef<ReturnType<typeof setTimeout>>(undefined);
  const waiting = useRef<string | null>(null);
  const save = useRef(onSave);
  save.current = onSave;
  const flush = useCallback(() => { clearTimeout(timer.current); if (waiting.current !== null) { const t = waiting.current; waiting.current = null; save.current(t); } }, []);
  useEffect(() => { window.addEventListener('beforeunload', flush); return () => { window.removeEventListener('beforeunload', flush); flush(); }; }, [flush]);
  const change = (t: string) => { setV(t); waiting.current = t; clearTimeout(timer.current); timer.current = setTimeout(flush, 700); };
  return multiline ? <Textarea {...rest} autosize minRows={2} value={v} onChange={(e) => change(e.currentTarget.value)} onBlur={flush} /> : <TextInput {...rest} value={v} onChange={(e) => change(e.currentTarget.value)} onBlur={flush} />;
}

function Shots({ suiteId, list, what, invite, busy, onAdd, onOpen, onDelete }: { suiteId: string; list: Shot[]; what: string; invite: boolean; busy: boolean; onAdd: (f: File[]) => void; onOpen: (id: string) => void; onDelete: (id: string) => void }) {
  return (
    <div style={{ display: 'flex', flexWrap: 'wrap', gap: 12, alignItems: 'center', marginTop: 12 }}>
      {list.map((s, i) => (
        <span key={s.id} style={{ position: 'relative', display: 'inline-flex' }}>
          <button type="button" className="sc-thumb" style={{ width: 132, height: 84 }} aria-label={`Screenshot ${i + 1} for ${what}, view full size`} onClick={() => onOpen(s.id)}><img src={suites.shotUrl(suiteId, s.id)} alt="" loading="lazy" /></button>
          <button type="button" className="sc-soft-btn sc-thumb-x" aria-label={`Delete screenshot ${i + 1} for ${what}`} onClick={() => onDelete(s.id)}><IconX size={14} /></button>
        </span>
      ))}
      <FileButton onChange={onAdd} accept={TYPES.join(',')} multiple>
        {(p) => <SoftButton {...p} size="sm" disabled={busy} icon={<IconCamera size={16} />} aria-label={`Add a screenshot for ${what}`}>{busy ? 'Uploading…' : list.length ? 'Add another' : 'Add screenshot'}</SoftButton>}
      </FileButton>
      {invite && !list.length && <Text size="xs" c="var(--sc-muted)">Paste with Ctrl+V, drop a picture here, or browse</Text>}
    </div>
  );
}

/** Runs test cases one by one: steps, outcome, notes and evidence. Everything saves by itself. */
export function Runner({ suite, queue, start, onClose, onCase, onEdit, paused }: { suite: Suite; queue: number[]; start: number; onClose: () => void; onCase: (t: TestCase) => void; onEdit: (n: number) => void; paused: boolean }) {
  const [at, setAt] = useState(start);
  const tc = suite.testCases.find((t) => t.number === queue[at]);
  const [target, setTarget] = useState<Target>(() => (tc ? firstTarget(tc) : 'tc'));
  const [uploading, setUploading] = useState<Target | null>(null);
  const [view, setView] = useState<{ target: Target; i: number } | null>(null);
  const [remove, setRemove] = useState<string | null>(null);
  const [note, setNote] = useState<{ step: number } | 'actual' | null>(null); // the box to type in next
  const top = useRef<HTMLDivElement>(null);

  const go = (by: number) => {
    const n = at + by, next = suite.testCases.find((t) => t.number === queue[n]);
    if (!next) return;
    setAt(n); setTarget(firstTarget(next)); setNote(null);
    top.current?.scrollIntoView({ block: 'start' });
  };
  const save = async (n: number, body: ResultBody) => { try { const t = await suites.result(suite.id, n, body); onCase(t); return t; } catch (e) { showError("It wasn't saved", e); return null; } };

  const step = async (i: number, o: Outcome) => {
    if (!tc) return;
    const next = tc.steps[i].outcome === o ? 'NOT_RUN' : o;
    const whole = suggested(tc.steps.map((s, j) => (j === i ? next : s.outcome)));
    if (next !== 'NOT_RUN') setTarget(i);
    if (await save(tc.number, { steps: [{ index: i, outcome: next }], ...(whole && whole !== tc.status ? { status: whole } : {}) })) setNote(next === 'FAIL' ? { step: i } : null);
  };
  const mark = async (status: Outcome) => {
    if (!tc) return;
    const n = tc.number, t = await save(n, { status });
    if (!t) return;
    if (status === 'PASS' && at < queue.length - 1) setTimeout(() => go(1), 250); // on to the next one
    if (status === 'FAIL' && !t.actualResult) { setNote('actual'); setTimeout(() => document.getElementById('run-actual')?.focus(), 0); }
  };
  const upload = async (files: File[], to: Target) => {
    if (!tc || !files.length) return;
    const n = tc.number;
    setUploading(to);
    for (const f of files) {
      if (!TYPES.includes(f.type)) { showError("That file isn't a picture", new Error(`“${f.name || 'It'}” isn't a PNG, JPG or GIF.`)); continue; }
      if (f.size > MAX) { showError('That picture is too big', new Error('Screenshots can be 10 MB at most. Save it smaller and try again.')); continue; }
      try { onCase(await suites.addShot(suite.id, n, to === 'tc' ? null : tc.steps[to].number, f)); } catch (e) { showError("The screenshot wasn't added", e); }
    }
    setUploading(null);
  };

  const shown = view && tc ? shotsOf(tc, view.target) : [];
  const other = paused || !!view || !!remove; // something is open on top
  // Keys: J next, K previous, P passed, F failed, B blocked. Ctrl+V adds a screenshot to the marked step.
  const keys = useRef<(e: KeyboardEvent) => void>(() => {});
  keys.current = (e) => {
    if (view && !remove && !paused) { if (e.key === 'ArrowLeft' && view.i > 0) setView({ ...view, i: view.i - 1 }); if (e.key === 'ArrowRight' && view.i < shown.length - 1) setView({ ...view, i: view.i + 1 }); return; }
    if (other || e.ctrlKey || e.metaKey || e.altKey || (e.target as HTMLElement).closest?.('input, textarea, select')) return;
    const k = e.key.toLowerCase();
    if (k === 'j') go(1); else if (k === 'k') go(-1); else if (k === 'p') mark('PASS'); else if (k === 'f') { e.preventDefault(); mark('FAIL'); } else if (k === 'b') mark('BLOCKED');
  };
  const paste = useRef<(e: ClipboardEvent) => void>(() => {});
  paste.current = (e) => {
    const files = images(e.clipboardData).filter((f) => f.type.startsWith('image/'));
    if (other || !files.length) return;
    // in a text box, text wins: copied Excel cells bring both text and a picture
    if ((e.target as HTMLElement).closest?.('input, textarea') && e.clipboardData?.types.includes('text/plain')) return;
    e.preventDefault();
    upload(files, target);
  };
  useEffect(() => {
    const k = (e: KeyboardEvent) => keys.current(e), p = (e: ClipboardEvent) => paste.current(e);
    document.addEventListener('keydown', k); document.addEventListener('paste', p);
    return () => { document.removeEventListener('keydown', k); document.removeEventListener('paste', p); };
  }, []);

  if (!tc) return null;
  const shots = (to: Target, what: string, invite: boolean) => <Shots suiteId={suite.id} list={shotsOf(tc, to)} what={what} invite={invite} busy={uploading === to} onAdd={(f) => { setTarget(to); upload(f, to); }} onOpen={(id) => setView({ target: to, i: shotsOf(tc, to).findIndex((s) => s.id === id) })} onDelete={setRemove} />;
  const dropHere = (to: Target) => ({ onDragOver: (e: React.DragEvent) => { e.preventDefault(); setTarget(to); }, onDrop: (e: React.DragEvent) => { e.preventDefault(); e.stopPropagation(); setTarget(to); upload(images(e.dataTransfer), to); }, onClick: () => setTarget(to), onFocus: () => setTarget(to) });
  const context = ([['Preconditions', tc.preconditions], ['Test data', tc.testData], ['Scenario', tc.scenario]] as const).filter(([, v]) => v);
  const sh = view ? shown[view.i] : undefined;
  const where = view ? (view.target === 'tc' ? 'Evidence' : `Step ${tc.steps[view.target].number}`) : '';

  return <>
    <Modal opened onClose={onClose} size={980} title="Run test cases" closeOnEscape={!other} trapFocus={!other}>
      <div ref={top} style={{ display: 'grid', gap: 20, scrollMarginTop: 90 }} onDragOver={(e) => e.preventDefault()} onDrop={(e) => { e.preventDefault(); showError('Drop it onto a step', new Error('The screenshot belongs to the step you drop it on.')); }}>
        <Group justify="space-between">
          <Group gap={10}><SoftButton size="sm" icon={<IconArrowLeft size={16} />} disabled={at === 0} onClick={() => go(-1)} title="K">Previous</SoftButton><Text size="sm" fw={600} role="status">{at + 1} of {queue.length}</Text><SoftButton size="sm" disabled={at === queue.length - 1} onClick={() => go(1)} title="J">Next <IconArrowRight size={16} /></SoftButton></Group>
          <Group gap={10}><SoftButton size="sm" icon={<IconPencil size={16} />} onClick={() => onEdit(tc.number)}>Edit</SoftButton><SoftButton size="sm" icon={<IconFileTypeDocx size={16} />} onClick={() => download(suites.wordUrl(suite.id, tc.number))}>Word document</SoftButton></Group>
        </Group>
        <div>
          <Group gap={12}><span className="sc-eyebrow">Test case {tc.number}{tc.externalId ? ` · ID ${tc.externalId}` : ''}</span><Priority text={tc.priority} /><OutcomeBadge o={tc.status} /></Group>
          <h2 className="sc-h" style={{ margin: '6px 0 0', fontSize: 22, overflowWrap: 'anywhere' }}>{tc.title}</h2>
        </div>
        {context.length > 0 && <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(min(220px, 100%), 1fr))', gap: 12 }}>{context.map(([k, v]) => <div key={k} className="sc-well" style={{ padding: '12px 14px' }}><span className="sc-label">{k}</span><div style={{ marginTop: 6, whiteSpace: 'pre-wrap', overflowWrap: 'anywhere', fontSize: 14 }}>{v}</div></div>)}</div>}

        {tc.steps.length ? <ol aria-label="Steps" style={{ listStyle: 'none', margin: 0, padding: 0, display: 'grid', gap: 14 }}>
          {tc.steps.map((s, i) => (
            <li key={`${tc.number}-${i}`} aria-label={`Step ${s.number}`} className="sc-soft-sm" data-target={target === i || undefined} {...dropHere(i)} style={{ padding: 16, borderLeft: `4px solid var(--sc-${OUTCOME[s.outcome ?? 'NOT_RUN'].tone}-dot)`, outline: target === i ? '2px solid var(--sc-blue)' : undefined }}>
              <div style={{ display: 'flex', flexWrap: 'wrap', gap: 12, alignItems: 'flex-start' }}>
                <span className="sc-go-btn sc-chip-count" style={{ width: 28, height: 28 }}>{s.number}</span>
                <div style={{ flex: '1 1 260px', minWidth: 0 }}><div style={{ whiteSpace: 'pre-wrap', overflowWrap: 'anywhere' }}>{s.action}</div>{s.expected && <Text size="sm" mt={6} c="var(--sc-ink-2)" style={{ whiteSpace: 'pre-wrap', overflowWrap: 'anywhere' }}><b>Expected: </b>{s.expected}</Text>}</div>
                <Group gap={8} wrap="nowrap">
                  <SoftButton size="sm" pressed={s.outcome === 'PASS'} style={s.outcome === 'PASS' ? { background: 'var(--sc-pass-bg)', color: 'var(--sc-pass)' } : undefined} icon={<IconCheck size={16} />} aria-label={`Step ${s.number} passed`} onClick={() => step(i, 'PASS')}>Pass</SoftButton>
                  <SoftButton size="sm" pressed={s.outcome === 'FAIL'} style={s.outcome === 'FAIL' ? { background: 'var(--sc-fail-bg)', color: 'var(--sc-fail)' } : undefined} icon={<IconX size={16} />} aria-label={`Step ${s.number} failed`} onClick={() => step(i, 'FAIL')}>Fail</SoftButton>
                </Group>
              </div>
              {(s.outcome === 'FAIL' || s.comment) && <div style={{ marginTop: 12 }}><Note key={`${tc.number}-${i}`} value={s.comment ?? ''} autoFocus={typeof note === 'object' && note?.step === i} aria-label={`Comment for step ${s.number}`} placeholder="What went wrong in this step?" onSave={(comment) => save(tc.number, { steps: [{ index: i, comment }] })} /></div>}
              {shots(i, `step ${s.number}`, !!s.outcome && s.outcome !== 'NOT_RUN')}
            </li>
          ))}
        </ol> : <div className="sc-soft-sm" aria-label="Evidence" {...dropHere('tc')} style={{ padding: 16 }}><Text c="var(--sc-muted)">This test case has no steps. Add its evidence here.</Text>{shots('tc', 'this test case', true)}</div>}
        {tc.expectedResult && <div className="sc-well" style={{ padding: '12px 14px' }}><span className="sc-label">Expected result</span><div style={{ marginTop: 6, whiteSpace: 'pre-wrap', overflowWrap: 'anywhere' }}>{tc.expectedResult}</div></div>}

        <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(min(260px, 100%), 1fr))', gap: 16 }}>
          <Note key={`a${tc.number}`} id="run-actual" multiline label="Actual result" value={tc.actualResult ?? ''} onSave={(actualResult) => save(tc.number, { actualResult })} />
          <Note key={`c${tc.number}`} multiline label="Comment" value={tc.comment ?? ''} onSave={(comment) => save(tc.number, { comment })} />
        </div>
        <div className="sc-soft-sm" role="group" aria-label="Outcome of the test case" style={{ position: 'sticky', bottom: 0, zIndex: 2, padding: 14, display: 'flex', flexWrap: 'wrap', gap: 12, alignItems: 'center' }}>
          {SETTABLE.map((o) => <SoftButton key={o} size="sm" pressed={tc.status === o} style={tc.status === o ? { background: `var(--sc-${OUTCOME[o].tone}-bg)`, color: `var(--sc-${OUTCOME[o].tone})` } : undefined} onClick={() => mark(o)}>{OUTCOME[o].label}</SoftButton>)}
          <Text size="xs" c="var(--sc-muted)" style={{ flex: '1 1 200px' }} role="status">{tc.status === 'NOT_RUN' ? 'Not run yet. Mark the steps or choose an outcome; everything saves by itself.' : `${OUTCOME[tc.status].label}${tc.executedBy ? ` by ${tc.executedBy}` : ''}, ${fmtTime(tc.executedAt)}. Saved.`}</Text>
          <Text size="xs" c="var(--sc-muted)" visibleFrom="sm">Keys: P F B · J next · K back</Text>
        </div>
      </div>
    </Modal>

    <Modal opened={!!sh} onClose={() => setView(null)} size="xl" title={`${where} · screenshot ${(view?.i ?? 0) + 1} of ${shown.length}`} trapFocus={!remove}>
      {sh && view && <>
        <img src={suites.shotUrl(suite.id, sh.id)} alt={`${where}, screenshot ${view.i + 1}`} style={{ width: '100%', display: 'block', borderRadius: 12 }} />
        <Group justify="space-between" mt="md"><Text size="sm" c="var(--sc-muted)">{sh.addedBy ? `Added by ${sh.addedBy}, ` : ''}{fmtTime(sh.addedAt)}</Text>
          <Group gap={10}><SoftButton size="sm" disabled={view.i === 0} onClick={() => setView({ ...view, i: view.i - 1 })}>Previous</SoftButton><SoftButton size="sm" disabled={view.i === shown.length - 1} onClick={() => setView({ ...view, i: view.i + 1 })}>Next</SoftButton><SoftButton size="sm" icon={<IconTrash size={16} />} onClick={() => setRemove(sh.id)}>Delete</SoftButton><GoButton size="sm" onClick={() => setView(null)}>Close</GoButton></Group></Group>
      </>}
    </Modal>
    <ConfirmDialog opened={!!remove} onClose={() => setRemove(null)} title="Delete this screenshot?" text="It is also left out of the Word document." okLabel="Delete" onOk={async () => {
      const t = await suites.deleteShot(suite.id, tc.number, remove!);
      onCase(t);
      setRemove(null);
      if (view) { const left = shotsOf(t, view.target).length; setView(left ? { ...view, i: Math.min(view.i, left - 1) } : null); }
    }} />
  </>;
}
