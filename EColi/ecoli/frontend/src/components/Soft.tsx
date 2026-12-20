import { Collapse, UnstyledButton } from '@mantine/core';
import { IconChevronDown, IconChevronUp } from '@tabler/icons-react';
import type { ButtonHTMLAttributes, CSSProperties, ReactNode } from 'react';

/*
 * The soft building blocks every page uses. Colours come from styles.css only.
 */

type BtnProps = { icon?: ReactNode; size?: 'sm' | 'md' | 'lg'; pressed?: boolean } & ButtonHTMLAttributes<HTMLButtonElement>;
const HEIGHT = { sm: 34, md: 44, lg: 48 } as const;

/** A raised, pill-shaped secondary button. Icon only when it has no text (give it an aria-label). */
export function SoftButton({ children, icon, size = 'md', pressed, style, className, ...rest }: BtnProps) {
  const h = HEIGHT[size];
  return (
    <button type="button" aria-pressed={pressed} {...rest} className={`sc-soft-btn${className ? ' ' + className : ''}`}
      style={{ height: children ? undefined : h, minHeight: h, padding: children ? `4px ${size === 'sm' ? 14 : 20}px` : 0, width: children ? undefined : h, display: 'inline-flex', alignItems: 'center', justifyContent: 'center', gap: 8, fontSize: size === 'sm' ? 13 : 15, ...style }}>
      {icon}{children}
    </button>
  );
}

/** The blue gradient pill for the main action on a screen (Run, Create, Start). */
export function GoButton({ children, icon, size = 'md', style, className, ...rest }: BtnProps) {
  const h = HEIGHT[size];
  return (
    <button type="button" {...rest} className={`sc-go-btn${className ? ' ' + className : ''}`}
      style={{ minHeight: h, padding: `4px ${size === 'lg' ? 28 : size === 'sm' ? 14 : 22}px`, display: 'inline-flex', alignItems: 'center', justifyContent: 'center', gap: 8, fontSize: size === 'sm' ? 13 : 15, ...style }}>
      {icon}{children}
    </button>
  );
}

/** Pill tabs: the chosen one sinks in and gets a blue dot. */
export function PillTabs({ tabs, value, onChange, label }: { tabs: string[]; value: string; onChange: (v: string) => void; label: string }) {
  return (
    <div className="sc-soft-sm sc-tabs" role="tablist" aria-label={label}>
      {tabs.map((t) => (
        <button key={t} role="tab" type="button" className="sc-tab" aria-selected={value === t} onClick={() => onChange(t)}>
          {t}{value === t && <span className="sc-tab-dot" aria-hidden />}
        </button>
      ))}
    </div>
  );
}

/** A small rounded label. `tone` is the name of a colour pair in styles.css, e.g. "pass" → --sc-pass / --sc-pass-bg. */
export function Pill({ tone, children, outline = true, icon, style }: { tone: string; children: ReactNode; outline?: boolean; icon?: ReactNode; style?: CSSProperties }) {
  return (
    <span className={`sc-pill${outline ? '' : ' sc-pill-plain'}`} style={{ color: `var(--sc-${tone})`, background: `var(--sc-${tone}-bg)`, ...style }}>
      {icon}{children}
    </span>
  );
}

/** Round, raised icon holder used in headers and cards. */
export function SoftIcon({ children, size = 52, tone = 'blue' }: { children: ReactNode; size?: number; tone?: string }) {
  return (
    <span className="sc-soft-sm" aria-hidden style={{ width: size, height: size, borderRadius: size / 2, flexShrink: 0, display: 'inline-flex', alignItems: 'center', justifyContent: 'center', color: `var(--sc-${tone === 'blue' ? 'blue' : tone})` }}>
      {children}
    </span>
  );
}

/** A numbered section that opens and closes (Overview, Browser, Actions). */
export function SoftSection({ n, title, icon, badge, open, onToggle, children }: { n: number; title: string; icon: ReactNode; badge?: number; open: boolean; onToggle: () => void; children: ReactNode }) {
  return (
    <div className="sc-soft" style={{ padding: '6px clamp(14px, 3vw, 22px)' }}>
      <UnstyledButton onClick={onToggle} aria-expanded={open} style={{ width: '100%', display: 'flex', alignItems: 'center', gap: 14, padding: '16px 0' }}>
        <span className="sc-go-btn sc-chip-count" style={{ width: 30, height: 30, borderRadius: 15, fontSize: 13 }}>{n}</span>
        <span style={{ color: 'var(--sc-blue-ink)', display: 'inline-flex' }}>{icon}</span>
        <span className="sc-label" style={{ flex: 1, color: 'var(--sc-blue-ink)', fontSize: 14 }}>{title}</span>
        {badge !== undefined && <span className="sc-go-btn sc-chip-count" aria-label={`${badge} items`}>{badge}</span>}
        <span className="sc-soft-sm" style={{ width: 34, height: 34, borderRadius: 17, display: 'inline-flex', alignItems: 'center', justifyContent: 'center', color: 'var(--sc-blue-ink)' }}>{open ? <IconChevronUp size={18} /> : <IconChevronDown size={18} />}</span>
      </UnstyledButton>
      <Collapse expanded={open}><div style={{ padding: '6px 0 22px' }}>{children}</div></Collapse>
    </div>
  );
}

/** The raised header card at the top of a page: icon, title, a line under it, and buttons on the right. */
export function PageHeader({ icon, eyebrow, title, extra, sub, actions }: { icon: ReactNode; eyebrow?: string; title: ReactNode; extra?: ReactNode; sub?: ReactNode; actions?: ReactNode }) {
  return (
    <div className="sc-soft" style={{ padding: 'clamp(18px, 3vw, 24px) clamp(18px, 3vw, 28px)', display: 'flex', flexWrap: 'wrap', alignItems: 'center', gap: 20 }}>
      <SoftIcon size={66}>{icon}</SoftIcon>
      <div style={{ flex: '1 1 300px', minWidth: 0 }}>
        {eyebrow && <div className="sc-eyebrow" style={{ marginBottom: 4 }}>{eyebrow}</div>}
        <div style={{ display: 'flex', flexWrap: 'wrap', alignItems: 'center', gap: 12 }}>
          <h1 className="sc-h" style={{ margin: 0, fontSize: 'clamp(24px, 3vw, 30px)', fontWeight: 700, letterSpacing: '-.5px', lineHeight: 1.2 }}>{title}</h1>
          {extra}
        </div>
        {sub && <div style={{ marginTop: 10 }}>{sub}</div>}
      </div>
      {actions && <div style={{ display: 'flex', flexWrap: 'wrap', gap: 12 }}>{actions}</div>}
    </div>
  );
}
