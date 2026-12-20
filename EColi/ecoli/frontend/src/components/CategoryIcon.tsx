import { IconPointer, IconForms, IconKeyboard, IconCircleCheck, IconWorldWww, IconApi, IconClockHour4, IconAppWindow, IconTable, IconFileText, IconDownload } from '@tabler/icons-react';
import type { ActionCategory } from '../api/types';

/** Action categories: words, icon and the colour pair in styles.css (--sc-cat-…). Always shown with their text. */
export const CATEGORY: Record<ActionCategory, { label: string; tone: string; Icon: typeof IconPointer }> = {
  MOUSE: { label: 'Mouse', tone: 'cat-mouse', Icon: IconPointer },
  FORMS: { label: 'Forms', tone: 'cat-forms', Icon: IconForms },
  TYPING: { label: 'Typing & keys', tone: 'cat-typing', Icon: IconKeyboard },
  ASSERT: { label: 'Assertion', tone: 'cat-assert', Icon: IconCircleCheck },
  PAGES: { label: 'Pages & URLs', tone: 'cat-pages', Icon: IconWorldWww },
  API: { label: 'API', tone: 'cat-api', Icon: IconApi },
  WAITS: { label: 'Waits', tone: 'cat-waits', Icon: IconClockHour4 },
  POPUPS: { label: 'Popups & tabs', tone: 'cat-popups', Icon: IconAppWindow },
  TABLES: { label: 'Tables', tone: 'cat-tables', Icon: IconTable },
  DATA: { label: 'Get data', tone: 'cat-forms', Icon: IconFileText },
  DOWNLOADS: { label: 'Downloads', tone: 'cat-waits', Icon: IconDownload },
};

export function CategoryTile({ category, size = 36 }: { category: ActionCategory; size?: number }) {
  const c = CATEGORY[category];
  return (
    <span aria-hidden style={{ width: size, height: size, borderRadius: 10, background: `var(--sc-${c.tone}-bg)`, color: `var(--sc-${c.tone})`, display: 'inline-flex', alignItems: 'center', justifyContent: 'center', flexShrink: 0 }}>
      <c.Icon size={size * 0.5} stroke={1.8} />
    </span>
  );
}

export function CategoryPill({ category }: { category: ActionCategory }) {
  const c = CATEGORY[category];
  return (
    <span className="sc-pill" style={{ color: `var(--sc-${c.tone})`, background: `var(--sc-${c.tone}-bg)`, fontSize: 12.5, fontWeight: 600, letterSpacing: 0, padding: '4px 12px' }}>
      <c.Icon size={14} stroke={2} />{c.label}
    </span>
  );
}
