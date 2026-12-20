import { Tooltip } from '@mantine/core';
import type { RunInfo } from '../api/types';
import { isBusy } from '../api/map';
import { ago } from '../api/time';
import { statusDot, statusLabel } from './StatusBadge';

/** Last 10 runs, oldest left. Empty slots are light bars. Each bar names its result (hover, and for screen readers). */
export function RunBars({ runs }: { runs: RunInfo[] }) {
  const last = runs.slice(-10);
  const slots: (RunInfo | null)[] = [...Array(10 - last.length).fill(null), ...last];
  const passed = last.filter((r) => r.status === 'PASSED').length;
  return (
    <div>
      <div style={{ display: 'flex', alignItems: 'baseline', justifyContent: 'space-between', marginBottom: 8 }}>
        <span className="sc-eyebrow">Last 10 runs</span>
        <span style={{ fontSize: 13, color: 'var(--sc-muted)' }}>{last.length ? `${passed}/${last.length} passed` : 'No runs yet'}</span>
      </div>
      <div className="sc-soft-in" role="img" aria-label={last.length ? `Last ${last.length} run${last.length === 1 ? '' : 's'}: ${last.map((r) => statusLabel(r.status)).join(', ').toLowerCase()}` : 'No runs yet'}
        style={{ display: 'grid', gridTemplateColumns: 'repeat(10, 1fr)', gap: 4, padding: 6, borderRadius: 12 }}>
        {slots.map((r, i) => (
          <Tooltip key={i} label={r ? `Run ${r.number}: ${statusLabel(r.status)}${r.at ? ` · ${ago(r.at)}` : ''}` : 'No run'} disabled={!r}>
            <span className={isBusy(r?.status) ? 'sc-shimmer' : undefined} style={{ height: 22, borderRadius: 5, background: r ? isBusy(r.status) ? undefined : statusDot(r.status) : 'var(--sc-none-bg)' }} />
          </Tooltip>
        ))}
      </div>
    </div>
  );
}
