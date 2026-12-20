/** "just now", "18 min ago", "2 h ago", "3 days ago", then the date. */
export function ago(iso?: string | null): string | undefined {
  if (!iso) return undefined;
  const then = new Date(iso);
  const min = Math.floor((Date.now() - then.getTime()) / 60_000);
  if (Number.isNaN(min)) return undefined;
  if (min < 1) return 'just now';
  if (min < 60) return `${min} min ago`;
  if (min < 24 * 60) return `${Math.floor(min / 60)} h ago`;
  const days = Math.floor(min / (24 * 60));
  if (days < 7) return `${days} day${days === 1 ? '' : 's'} ago`;
  return then.toLocaleDateString('en-ZA', { day: 'numeric', month: 'short', year: 'numeric' });
}

/** "820 ms", "4.2 s", "1 min 5 s"; nothing for an action that didn't run. */
export function duration(ms?: number | null) {
  if (ms == null) return '';
  if (ms < 1000) return `${ms} ms`;
  if (ms < 60_000) return `${(ms / 1000).toFixed(1)} s`;
  return `${Math.floor(ms / 60_000)} min ${Math.round((ms % 60_000) / 1000)} s`;
}
