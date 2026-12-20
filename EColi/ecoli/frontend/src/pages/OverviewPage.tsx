import { Group, Skeleton, Text } from '@mantine/core';
import { IconArrowRight, IconChartBar } from '@tabler/icons-react';
import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { automation } from '../api/automation';
import { isBusy, runStatus } from '../api/map';
import type { RawRunSummary } from '../api/raw';
import { useSession } from '../api/session';
import { ago, duration } from '../api/time';
import { useScripts } from '../api/useScripts';
import { FormError, showError } from '../components/Dialogs';
import { RunBars } from '../components/RunBars';
import { PageHeader, SoftButton } from '../components/Soft';
import { StatusBadge } from '../components/StatusBadge';

function Number_({ value, label, tone }: { value: string | number; label: string; tone?: string }) {
  return <div className="sc-soft" style={{ padding: 20 }}><div className="sc-h" style={{ fontSize: 32, fontWeight: 700, lineHeight: 1.1, color: tone ? `var(--sc-${tone})` : undefined }}>{value}</div><Text size="sm" c="var(--sc-muted)" mt={4}>{label}</Text></div>;
}

/** The chosen project at a glance: how its scripts are doing, and the newest runs. */
export function OverviewPage() {
  const { project } = useSession();
  const { scripts, error, reload } = useScripts(project?.id);
  const [recent, setRecent] = useState<RawRunSummary[]>([]);
  const last = (scripts ?? []).map((s) => { const r = s.lastRuns[s.lastRuns.length - 1]; return r ? `${r.id}:${r.status}` : ''; }).join(' '); // also when a run ends
  useEffect(() => { automation.overview().then((o) => setRecent(o.recentRuns.filter((r) => r.projectId === project?.id))).catch((e) => showError("The latest runs didn't load", e)); }, [project?.id, last]);
  const list = scripts ?? [];
  const lastOf = (s: (typeof list)[number]) => s.lastRuns[s.lastRuns.length - 1];
  const count = (status: string) => list.filter((s) => lastOf(s)?.status === status).length;
  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 26 }}>
      <PageHeader icon={<IconChartBar size={28} />} eyebrow={`Project · ${project?.name ?? ''}`} title="Overview" sub={<Text c="var(--sc-ink-2)">How the scripts did in their last run, and what ran lately.</Text>} />
      {error && <Group><FormError>{error}</FormError><SoftButton onClick={reload}>Try again</SoftButton></Group>}
      {!scripts && !error ? <Skeleton height={110} radius={22} /> : <>
        <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(150px, 1fr))', gap: 20 }}>
          <Number_ value={list.length} label={list.length === 1 ? 'script' : 'scripts'} />
          <Number_ value={count('PASSED')} label="passed last time" tone="pass" />
          <Number_ value={count('FAILED')} label="failed last time" tone="fail" />
          <Number_ value={list.filter((s) => isBusy(lastOf(s)?.status)).length} label="running now" tone="run" />
          <Number_ value={list.filter((s) => !lastOf(s)).length} label="not run yet" />
        </div>
        <section className="sc-soft" aria-label="Scripts" style={{ padding: 'clamp(16px, 3vw, 24px)', display: 'grid', gap: 14 }}>
          <h2 className="sc-h" style={{ margin: 0, fontSize: 20 }}>Scripts</h2>
          {list.length === 0 && <Text c="var(--sc-muted)">This project has no scripts yet. <Link className="sc-link" to="/new">Create one</Link></Text>}
          {list.map((s) => (
            <Link key={s.id} to={`/scripts/${s.id}`} className="sc-soft-sm sc-card-hover" style={{ padding: '14px 18px', display: 'flex', flexWrap: 'wrap', alignItems: 'center', gap: '12px 20px', color: 'inherit', textDecoration: 'none' }}>
              <span style={{ flex: '1 1 200px', minWidth: 0 }}><Text fw={700} style={{ overflowWrap: 'anywhere' }}>{s.name}</Text><Text size="xs" c="var(--sc-muted)">{s.steps} step{s.steps === 1 ? '' : 's'} · {s.actions} action{s.actions === 1 ? '' : 's'}</Text></span>
              <span style={{ flex: '1 1 220px', maxWidth: 320 }}><RunBars runs={s.lastRuns} /></span>
              <StatusBadge status={lastOf(s)?.status ?? 'NOT_RUN'} />
            </Link>
          ))}
        </section>
        <section className="sc-soft" aria-label="Latest runs" style={{ padding: 'clamp(16px, 3vw, 24px)', display: 'grid', gap: 12 }}>
          <h2 className="sc-h" style={{ margin: 0, fontSize: 20 }}>Latest runs</h2>
          {recent.length === 0 && <Text c="var(--sc-muted)">Nothing has run in this project lately.</Text>}
          {recent.map((r) => (
            <Link key={r.id} to={`/scripts/${r.scriptId}/runs/${r.id}`} className="sc-soft-sm sc-card-hover" style={{ padding: '12px 18px', display: 'flex', flexWrap: 'wrap', alignItems: 'center', gap: 14, color: 'inherit', textDecoration: 'none' }}>
              <span style={{ flex: '1 1 200px', minWidth: 0 }}><Text fw={600} style={{ overflowWrap: 'anywhere' }}>{r.scriptName}</Text><Text size="xs" c="var(--sc-muted)">{r.dryRun ? 'Dry run' : 'Run'} {r.number} · {ago(r.endedAt ?? r.startedAt ?? r.queuedAt)}</Text></span>
              <Text size="sm" c="var(--sc-muted)">{duration(r.durationMs)}{r.passRate != null ? ` · ${r.passRate}% passed` : ''}</Text>
              <StatusBadge status={runStatus(r.status)} /><IconArrowRight size={16} color="var(--sc-blue-ink)" />
            </Link>
          ))}
        </section>
      </>}
    </div>
  );
}
