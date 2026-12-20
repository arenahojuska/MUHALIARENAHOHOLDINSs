import { Group, RingProgress, Text, Title } from '@mantine/core';
import { IconAlertTriangle, IconCheck, IconFileSearch, IconFolderPlus, IconGitBranch, IconHourglassLow, IconListCheck, IconPlayerPlay, IconRefresh, IconSparkles, IconTable, IconTrash } from '@tabler/icons-react';
import type { ReactNode } from 'react';
import type { Progress } from '../api/testManagement';
import { GoButton, Pill, SoftButton } from '../components/Soft';
import { some } from '../tm/model';
import { isRunning, useSeconds } from './useGenerations';

const STAGES = [
  { label: 'Reading documents', detail: 'Finding requirements', Icon: IconFileSearch },
  { label: 'Business process flow', detail: 'Mapping the journey', Icon: IconGitBranch },
  { label: 'Traceability matrix', detail: 'Linking requirements', Icon: IconTable },
  { label: 'Test case designs', detail: 'Writing test cases', Icon: IconListCheck },
  { label: 'Test management project', detail: 'Creating the project', Icon: IconFolderPlus },
];

/** The five stages: done is green, the one it's on is blue and moving, the rest grey. Nothing moves while it's stopped. */
function Pipeline({ current, moving, failed }: { current: number; moving: boolean; failed: boolean }) {
  return (
    <ol className="sc-pipeline" aria-label="Stages" style={{ listStyle: 'none', margin: 0, padding: 0, display: 'grid', gridTemplateColumns: 'repeat(5, minmax(0, 1fr))', gap: 0 }}>
      {STAGES.map((s, i) => {
        const done = i < current, active = i === current, stopped = active && !moving;
        const colour = done ? 'var(--sc-pass-dot)' : stopped && failed ? 'var(--sc-fail-dot)' : 'var(--sc-blue)';
        return (
          <li key={s.label} className="sc-stage" aria-current={active ? 'step' : undefined} style={{ position: 'relative', display: 'flex', flexDirection: 'column', alignItems: 'center', textAlign: 'center', padding: '0 8px' }}>
            {i > 0 && <div aria-hidden className="sc-stage-line" style={{ position: 'absolute', top: 27, right: '50%', width: '100%', height: 4, borderRadius: 2, background: 'var(--sc-soft-in)', boxShadow: 'var(--sc-inset)', overflow: 'hidden' }}>
              <div className={active && moving ? 'sc-flow' : undefined} style={{ height: '100%', width: done || active ? '100%' : '0%', background: colour }} /></div>}
            <div className={active && moving ? 'sc-pulse' : undefined} style={{ position: 'relative', zIndex: 1, flexShrink: 0, width: 58, height: 58, borderRadius: 18, display: 'flex', alignItems: 'center', justifyContent: 'center', background: done || active ? colour : 'var(--sc-soft)', color: done || active ? 'var(--sc-on-accent)' : 'var(--sc-muted)', boxShadow: active && moving ? '0 10px 24px var(--sc-blue-glow)' : done || active ? 'none' : 'var(--sc-raise-sm)' }}>
              {done ? <IconCheck size={26} stroke={2.6} /> : <s.Icon size={26} stroke={1.8} />}
              {active && moving && <span className="sc-spin" aria-hidden style={{ position: 'absolute', inset: -6, borderRadius: 22, border: '2px solid transparent', borderTopColor: 'var(--sc-blue)', borderRightColor: 'var(--sc-blue)' }} />}
            </div>
            <div className="sc-stage-text"><Text fw={700} size="sm" mt={12} c={done || active ? 'var(--sc-ink)' : 'var(--sc-muted)'}>{s.label}</Text>
              <Text size="xs" c={active ? (failed ? 'var(--sc-fail)' : 'var(--sc-blue-ink)') : 'var(--sc-muted)'} fw={active ? 600 : 400}>{done ? 'Done' : !active ? 'Waiting' : failed ? 'Stopped here' : !moving ? 'Paused here' : `${s.detail}…`}</Text></div>
          </li>
        );
      })}
    </ol>
  );
}

function Stat({ label, value, sub }: { label: string; value: ReactNode; sub: string }) {
  return <div className="sc-well" style={{ padding: 16, minWidth: 0 }}><div className="sc-eyebrow">{label}</div><div className="sc-h" style={{ fontSize: 28, fontWeight: 700, lineHeight: 1.25 }}>{value}</div><Text size="xs" c="var(--sc-muted)">{sub}</Text></div>;
}

function Amber({ children }: { children: ReactNode }) {
  return <div role="status" style={{ marginTop: 12, display: 'inline-flex', alignItems: 'center', gap: 10, padding: '10px 14px', borderRadius: 14, background: 'var(--sc-warn-bg)', color: 'var(--sc-warn)', border: '1px solid var(--sc-warn-line)', fontSize: 14, fontWeight: 600 }}><IconHourglassLow size={18} style={{ flexShrink: 0 }} />{children}</div>;
}

const clock = (s: number) => `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`;

/** The live screen of a generation that's running, paused or stopped. */
export function LiveProgress({ p, busy, onContinue, onStartOver, onDelete, onPartial }: { p: Progress; busy: boolean; onContinue: () => void; onStartOver: () => void; onDelete: () => void; onPartial: () => void }) {
  const running = isRunning(p), failed = p.status === 'FAILED', moving = running && !p.pausing;
  const wait = useSeconds(p.waitSeconds, -1, running && p.waitSeconds > 0, p);
  const elapsed = useSeconds(p.elapsedSeconds, 1, running, p);
  const tone = running ? 'pass' : failed ? 'fail' : 'none';
  const retry = p.retryAttempt > 0 && running
    ? `Retrying${p.retryPart ? ` part ${p.retryPart}` : ''}${p.retrySmaller ? ' in smaller pieces' : ''} (attempt ${p.retryAttempt} of ${p.retryOf})` : null;
  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 24 }}>
      <section className="sc-soft" aria-label="Progress" style={{ padding: 'clamp(18px, 3vw, 28px)', display: 'flex', flexDirection: 'column', gap: 30, overflow: 'hidden', position: 'relative' }}>
        {moving && <div aria-hidden className="sc-sheen" />}
        <div style={{ display: 'flex', flexWrap: 'wrap', gap: 28, alignItems: 'center' }}>
          <RingProgress size={150} thickness={12} roundCaps aria-label={`${p.percent}% done`} sections={[{ value: p.percent, color: failed ? 'var(--sc-fail-dot)' : 'tfblue' }]}
            label={<div style={{ textAlign: 'center' }}><Text className="sc-h" style={{ fontSize: 34, fontWeight: 700, lineHeight: 1 }}>{p.percent}%</Text><Text size="xs" c="var(--sc-muted)" mt={4}>{failed ? 'Stopped' : !running ? 'Paused' : p.pausing ? 'Pausing' : 'Working'}</Text></div>} />
          <div style={{ flex: '1 1 340px', minWidth: 0 }}>
            <Group gap={8} mb={6}>
              <span aria-hidden className={moving ? 'sc-live' : undefined} style={{ width: 10, height: 10, borderRadius: 5, background: `var(--sc-${tone}-dot)` }} />
              <Text fw={700} size="sm" c={running ? 'var(--sc-pass)' : failed ? 'var(--sc-fail)' : 'var(--sc-muted)'}>{running ? 'Live' : failed ? 'It stopped' : 'Paused – your work so far is kept'}</Text>
            </Group>
            <Title order={2} style={{ lineHeight: 1.3, overflowWrap: 'anywhere' }} aria-live="polite">
              {failed ? 'The generation stopped' : p.pausing ? 'Pausing after this step' : p.scenario ? <>Writing test cases for <span style={{ color: 'var(--sc-blue-ink)' }}>“{p.scenario}”</span></> : running ? p.doing || 'Starting' : STAGES[Math.min(p.stage, 4)].label}
              {moving && <span className="sc-dots" aria-hidden><span>.</span><span>.</span><span>.</span></span>}
            </Title>
            {failed && <p className="sc-error" role="alert" style={{ marginTop: 12 }}>{p.error || 'Something went wrong.'}{p.requirements > 0 ? `${/\bkept\b/.test(p.error ?? '') ? '' : " What's done so far is kept."} Continue generating carries on from there.` : ''}</p>}
            {p.status === 'PAUSED' && p.message && <Text c="var(--sc-ink-2)" mt={10}>{p.message}</Text>}
            {wait > 0 && <Amber>{p.waitForLimit ? `Pausing ${wait}s for Egoli's free-plan limit – it carries on by itself` : `Egoli is busy. Trying again in ${wait}s`}</Amber>}
            {retry && wait <= 0 && <Amber>{retry}</Amber>}
            {running && wait <= 0 && !retry && <Text c="var(--sc-ink-2)" mt={10}>It carries on in the background – you can leave this page and come back.</Text>}
            {!running && <Group gap={12} mt={18}>
              <GoButton icon={<IconPlayerPlay size={16} />} disabled={busy} onClick={onContinue}>Continue generating</GoButton>
              {p.testCases > 0 && !p.tmProjectId && <SoftButton icon={<IconFolderPlus size={17} />} disabled={busy} onClick={onPartial}>Create the project from what's done so far</SoftButton>}
              <SoftButton icon={<IconRefresh size={16} />} disabled={busy || !p.hasInputs} title={p.hasInputs ? undefined : 'The uploaded documents are no longer here'} onClick={onStartOver}>Start over</SoftButton>
              <SoftButton className="sc-danger" icon={<IconTrash size={16} />} disabled={busy} onClick={onDelete}>Delete</SoftButton>
            </Group>}
          </div>
          <div className="sc-stats" style={{ flex: '1 1 360px', display: 'grid', gridTemplateColumns: 'repeat(3, minmax(0,1fr))', gap: 12 }}>
            <Stat label="Requirements" value={p.requirements} sub={p.documents ? `found in ${some(p.documents, 'document')}` : 'found in your text'} />
            <Stat label="Scenarios" value={p.scenarios.length ? `${p.scenariosFinished}/${p.scenarios.length}` : '–'} sub="finished" />
            <Stat label="Test cases" value={p.testCases} sub={`elapsed ${clock(elapsed)}`} />
          </div>
        </div>
        <Pipeline current={p.stage} moving={moving} failed={failed} />
      </section>
      {p.tmMessage && <ProjectNote p={p} onRetry={onPartial} busy={busy} />}

      {p.scenarios.length > 0 && <section className="sc-soft" aria-label="Test cases so far" style={{ padding: 'clamp(16px, 3vw, 24px)' }}>
        <Group justify="space-between" mb={16}>
          <Group gap={10}><IconSparkles size={20} color="var(--sc-blue)" /><Title order={3}>{running ? 'Being written right now' : 'Written so far'}</Title></Group>
          {running && <Text size="sm" c="var(--sc-muted)">New test cases appear here as soon as they're ready</Text>}
        </Group>
        <ol style={{ listStyle: 'none', margin: 0, padding: 0, display: 'grid', gridTemplateColumns: 'repeat(auto-fill, minmax(min(300px, 100%), 1fr))', gap: 14 }}>
          {p.scenarios.map((s, i) => {
            const active = s.state === 'active' && running;
            return (
              <li key={s.id} className={active ? 'sc-soft-sm sc-selected' : 'sc-soft-in'} style={{ padding: 16 }}>
                <Group justify="space-between" wrap="nowrap" align="flex-start" mb={10}>
                  <Text fw={700} size="sm" c={s.state === 'queued' ? 'var(--sc-muted)' : undefined} style={{ overflowWrap: 'anywhere' }}>{i + 1}. {s.name}</Text>
                  {s.state === 'done' ? <Pill tone="pass" outline={false} icon={<IconCheck size={12} aria-label="Finished" />}>{s.testCases.length}</Pill> : active ? <Pill tone="run" outline={false}>Writing</Pill> : <Pill tone="none" outline={false}>Queued</Pill>}
                </Group>
                <div style={{ display: 'flex', flexDirection: 'column', gap: 6 }}>
                  {s.testCases.map((c, j) => <Text key={j} size="sm" className="sc-pop" style={{ display: 'flex', gap: 8 }}><IconCheck size={14} color="var(--sc-pass-dot)" style={{ flexShrink: 0, marginTop: 4 }} /><span style={{ minWidth: 0, overflowWrap: 'anywhere' }}>{c}</span></Text>)}
                  {active && <><div className={moving ? 'sc-shimmer' : undefined} aria-hidden style={{ height: 18, borderRadius: 6 }} /><div aria-hidden style={{ height: 18, borderRadius: 6, background: 'var(--sc-line)', width: '80%' }} /></>}
                  {s.state === 'queued' && [72, 88].map((w) => <div key={w} aria-hidden style={{ height: 18, borderRadius: 6, background: 'var(--sc-line)', width: `${w - ((i * 7) % 20)}%` }} />)}
                </div>
              </li>
            );
          })}
        </ol>
      </section>}
    </div>
  );
}

/** "Project created in Test management – 21 test cases in 9 suites", or why it wasn't made. */
export function ProjectNote({ p, onRetry, onOpen, busy }: { p: Pick<Progress, 'tmProjectId' | 'tmMessage' | 'tmError' | 'tmChanges'>; onRetry: () => void; onOpen?: () => void; busy: boolean }) {
  if (p.tmError) return (
    <div className="sc-notice" role="alert" style={{ background: 'var(--sc-fail-bg)', color: 'var(--sc-fail)' }}><IconAlertTriangle size={22} /><div style={{ flex: '1 1 260px' }}><b>The project in Test management wasn't made.</b> {p.tmError} Your test design is safe.</div><SoftButton icon={<IconRefresh size={16} />} disabled={busy} onClick={onRetry}>Try again</SoftButton></div>
  );
  if (!p.tmMessage) return null;
  return <div className="sc-notice" role="status" style={{ background: 'var(--sc-pass-bg)', color: 'var(--sc-pass)' }}><IconCheck size={22} /><div style={{ flex: '1 1 260px' }}><b>{p.tmMessage}</b>{p.tmChanges && <Text size="sm">{p.tmChanges}</Text>}</div>{onOpen && p.tmProjectId && <GoButton onClick={onOpen}>Open in Test management</GoButton>}</div>;
}
