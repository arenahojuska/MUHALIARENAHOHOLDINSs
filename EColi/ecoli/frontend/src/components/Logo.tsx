import { useId } from 'react';

/** StepCraft mark: a staircase that ends in a tick – one step at a time to a passed test. */
export function LogoMark({ size = 40, dot = true }: { size?: number; dot?: boolean }) {
  const id = useId().replace(/:/g, '');
  return (
    <svg width={size} height={size} viewBox="0 0 48 48" role="img" aria-label="StepCraft">
      <defs>
        <linearGradient id={`sc-g-${id}`} x1="0" y1="0" x2="1" y2="1">
          <stop offset="0" style={{ stopColor: 'var(--sc-logo-a)' }} />
          <stop offset="1" style={{ stopColor: 'var(--sc-logo-b)' }} />
        </linearGradient>
      </defs>
      <rect width="48" height="48" rx="13" fill={`url(#sc-g-${id})`} />
      <path d="M9 36H16.5V28.5H24V21H28.5L32.5 25L40 15" fill="none" style={{ stroke: 'var(--sc-surface)' }} strokeWidth="4" strokeLinecap="round" strokeLinejoin="round" />
      {dot && <circle cx="9" cy="36" r="2.6" style={{ fill: 'var(--sc-logo-dot)' }} />}
    </svg>
  );
}

/** Mark + two-tone wordmark. `onDark` for the navy sidebar. */
export function Logo({ onDark = false, subtitle }: { onDark?: boolean; subtitle?: string }) {
  return (
    <span style={{ display: 'inline-flex', alignItems: 'center', gap: 12 }}>
      <LogoMark size={40} />
      <span>
        <span className="sc-h" style={{ display: 'block', fontSize: 19, fontWeight: 700, letterSpacing: '-.3px', color: onDark ? 'var(--sc-surface)' : 'var(--sc-ink)' }}>
          Step<span style={{ color: onDark ? 'var(--sc-logo-craft-dark)' : 'var(--sc-blue)' }}>Craft</span>
        </span>
        {subtitle && <span style={{ display: 'block', fontSize: 12, color: onDark ? 'var(--sc-nav-text)' : 'var(--sc-muted)' }}>{subtitle}</span>}
      </span>
    </span>
  );
}
