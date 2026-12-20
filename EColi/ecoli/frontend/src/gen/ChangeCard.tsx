import { Group, Progress as Bar, Select, Text, Textarea } from '@mantine/core';
import { IconArrowBackUp, IconSparkles } from '@tabler/icons-react';
import { useState } from 'react';
import type { RawGeneration, RawPrompt } from '../api/raw';
import { generations, type Progress } from '../api/testManagement';
import { showError } from '../components/Dialogs';
import { GoButton, Pill, PillTabs, SoftButton } from '../components/Soft';
import { fmtTime, some } from '../tm/model';
import { Documents, tooBig } from './files';

const IDEAS = ['Add negative test cases for each validation', 'Add boundary values for the limits in the requirements', 'Make the steps more detailed for a new tester', 'Merge test cases that only differ by test data', 'Mark API and calculation checks as Automation'];
const MODES = ['Tell Egoli', 'Requirements changed'];

function Entry({ p }: { p: RawPrompt }) {
  const changed = p.kind === 'requirements';
  const meta = [p.by, fmtTime(p.at), changed ? null : p.scenarioId ?? 'all test cases',
    changed && p.status === 'DONE' ? `requirements: ${p.requirementsNew} new, ${p.requirementsChanged} changed, ${p.requirementsNotApplicable} not applicable` : null,
    p.status === 'DONE' ? `test cases: ${p.added} added, ${p.changed} changed, ${p.removed} removed` : null].filter(Boolean).join(' · ');
  return (
    <li className="sc-soft-in" style={{ padding: 14 }}>
      <Group gap={10} align="flex-start" wrap="nowrap"><Pill outline={false} tone={p.status === 'DONE' ? 'pass' : p.status === 'FAILED' ? 'fail' : p.status === 'UNDONE' ? 'none' : 'run'}>{p.status === 'DONE' ? 'Done' : p.status === 'FAILED' ? 'Nothing changed' : p.status === 'UNDONE' ? 'Undone' : 'Working'}</Pill>
        <div style={{ minWidth: 0 }}><Text fw={600} size="sm" lineClamp={4} style={{ overflowWrap: 'anywhere', whiteSpace: 'pre-wrap' }}>{changed ? 'Requirements changed: ' : ''}{p.text || p.files.join(', ')}</Text><Text size="xs" c="var(--sc-muted)" mt={4}>{meta}</Text>{(p.error || p.reply) && <Text size="sm" mt={6} c={p.error ? 'var(--sc-fail)' : undefined} style={{ overflowWrap: 'anywhere' }}>{p.error || p.reply}</Text>}</div></Group>
    </li>
  );
}

/** After the test cases are written: say what to change, or give the changed requirements. Nothing changes unless it all works. */
export function ChangeCard({ g, p, onChanged }: { g: RawGeneration; p: Progress | null; onChanged: (g: RawGeneration) => void }) {
  const [mode, setMode] = useState(MODES[0]);
  const [prompt, setPrompt] = useState('');
  const [scope, setScope] = useState('');
  const [text, setText] = useState('');
  const [files, setFiles] = useState<File[]>([]);
  const [sending, setSending] = useState(false);
  const running = g.status === 'QUEUED' || g.status === 'RUNNING', busy = running || sending;
  const send = async (call: () => Promise<RawGeneration>, after?: () => void) => { setSending(true); try { onChanged(await call()); after?.(); } catch (e) { showError("That didn't work", e); } finally { setSending(false); } };
  const undo = g.undoCases && <SoftButton icon={<IconArrowBackUp size={16} />} disabled={busy} onClick={() => send(() => generations.undo(g.id))}>Undo last change</SoftButton>;
  const history = [...g.prompts].reverse();
  return (
    <section className="sc-soft" aria-label="Change the test cases" style={{ padding: 'clamp(16px, 3vw, 24px)', display: 'grid', gap: 18 }}>
      <Group justify="space-between"><h2 className="sc-h" style={{ margin: 0, fontSize: 19 }}>Change the test cases</h2><PillTabs label="How to change them" tabs={MODES} value={mode} onChange={setMode} /></Group>
      {running && <div role="status"><Bar value={Math.max(4, p?.percent ?? g.progress)} animated aria-label="Progress" /><Text size="sm" mt={8}>{p?.message || g.stage || 'Working…'}</Text></div>}
      {mode === MODES[0] ? <>
        <Textarea label="What should Egoli add, change or remove?" description="It keeps to the requirements, and you can undo the last change" autosize minRows={3} maxLength={4000} disabled={busy} value={prompt} placeholder="Like: add a test for an expired policy, or split test 4 into one per user role" onChange={(e) => setPrompt(e.currentTarget.value)} />
        <Group gap={10}>{IDEAS.map((t) => <SoftButton key={t} size="sm" disabled={busy} style={{ height: 'auto', minHeight: 34, fontWeight: 500 }} onClick={() => setPrompt((x) => (x.trim() ? `${x.trim()}\n${t}` : t))}>{t}</SoftButton>)}</Group>
        <Group justify="space-between" align="flex-end"><Select label="Apply to" disabled={busy} allowDeselect={false} style={{ flex: '1 1 240px', maxWidth: 420 }} value={scope} data={[{ value: '', label: 'All test cases' }, ...g.scenarios.map((s) => ({ value: s.id, label: `${s.id} ${s.name}` }))]} onChange={(v) => setScope(v ?? '')} />
          <Group gap={12}>{undo}<GoButton icon={<IconSparkles size={17} />} disabled={busy || !prompt.trim()} onClick={() => send(() => generations.prompt(g.id, prompt.trim(), scope || null), () => setPrompt(''))}>Change test cases</GoButton></Group></Group>
      </> : <>
        <Text c="var(--sc-ink-2)" size="sm">Add the new version of the BRS, or paste just the changes. Egoli marks each requirement as new, changed or not applicable, then updates only the test cases they affect.</Text>
        <Documents files={files} setFiles={setFiles} disabled={busy} title="Drop the updated requirements here or browse" />
        <Textarea label="Or paste the changes" autosize minRows={3} maxLength={60000} disabled={busy} value={text} placeholder="Like: 3.2 Claims over R80 000 now need approval (was R50 000)" onChange={(e) => setText(e.currentTarget.value)} />
        <Group justify="flex-end" gap={12}>{undo}<GoButton icon={<IconSparkles size={17} />} disabled={busy || tooBig(files) || (!text.trim() && !files.length)} onClick={() => send(() => generations.changeRequirements(g.id, text.trim(), files), () => { setText(''); setFiles([]); })}>Update requirements and test cases</GoButton></Group>
      </>}
      {history.length > 0 && <details open={Date.now() - new Date(history[0].at).getTime() < 600_000}><summary className="sc-link">{some(history.length, 'change')} so far</summary><ol style={{ listStyle: 'none', margin: '14px 0 0', padding: 0, display: 'grid', gap: 12 }}>{history.map((h) => <Entry key={h.id} p={h} />)}</ol></details>}
    </section>
  );
}
