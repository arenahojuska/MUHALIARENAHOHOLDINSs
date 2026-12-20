import type { RunStatus, CreatedFrom } from '../api/types';

/** Each status: its words and the colour pair in styles.css (--sc-<tone>, --sc-<tone>-bg, --sc-<tone>-dot). */
const STATUS: Record<RunStatus, { label: string; tone: string }> = {
  PASSED: { label: 'Passed', tone: 'pass' },
  FAILED: { label: 'Failed', tone: 'fail' },
  RUNNING: { label: 'Running', tone: 'run' },
  QUEUED: { label: 'Queued', tone: 'run' },
  CANCELLED: { label: 'Stopped', tone: 'none' },
  SOFT_FAILED: { label: 'Soft-failed', tone: 'warn' },
  BLOCKED: { label: 'Blocked', tone: 'none' },
  SKIPPED: { label: 'Skipped', tone: 'none' },
  WAITING: { label: 'Waiting', tone: 'none' },
  NOT_RUN: { label: 'Not run yet', tone: 'none' },
};

export function statusLabel(s: RunStatus) { return STATUS[s].label; }
export function statusDot(s: RunStatus) { return `var(--sc-${STATUS[s].tone}-dot)`; }

export function StatusBadge({ status }: { status: RunStatus }) {
  const s = STATUS[status];
  return (
    <span style={{ display: 'inline-flex', alignItems: 'center', gap: 6, height: 26, padding: '0 11px', borderRadius: 999, background: `var(--sc-${s.tone}-bg)`, color: `var(--sc-${s.tone})`, fontSize: 13, fontWeight: 600, whiteSpace: 'nowrap' }}>
      <span className={status === 'RUNNING' ? 'sc-live' : undefined} style={{ width: 7, height: 7, borderRadius: 4, background: `var(--sc-${s.tone}-dot)` }} />
      {s.label}
    </span>
  );
}

/** How a script was made – a tag only; every script works the same afterwards. */
const ORIGIN: Record<CreatedFrom, { label: string; tone: string }> = {
  MANUAL: { label: 'Manual', tone: 'cat-mouse' },
  REPORT: { label: 'From report', tone: 'cat-forms' },
  API_FILE: { label: 'From API file', tone: 'cat-api' },
};

export function OriginTag({ from }: { from: CreatedFrom }) {
  const o = ORIGIN[from];
  return <span style={{ fontSize: 11, fontWeight: 700, letterSpacing: '.06em', textTransform: 'uppercase', color: `var(--sc-${o.tone})`, background: `var(--sc-${o.tone}-bg)`, borderRadius: 999, padding: '3px 10px', whiteSpace: 'nowrap' }}>{o.label}</span>;
}
