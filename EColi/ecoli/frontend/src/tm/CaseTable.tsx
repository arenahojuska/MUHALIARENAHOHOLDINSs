import { Checkbox, Group, Menu, Text } from '@mantine/core';
import { IconArrowDown, IconArrowUp, IconColumns, IconDots } from '@tabler/icons-react';
import { useState, type PointerEvent, type ReactNode } from 'react';
import { useSession } from '../api/session';
import type { TestCase } from '../api/testManagement';
import { SoftButton } from '../components/Soft';
import { assignedTo, fmtTime, ORDER, priorityLevel } from './model';
import { OutcomeBadge, Priority } from './parts';

interface Col { key: string; label: string; width: number; min: number; sort: (t: TestCase) => string | number; needs?: (t: TestCase) => unknown; cell: (t: TestCase) => ReactNode }
const COLS: Col[] = [
  { key: 'status', label: 'Outcome', width: 152, min: 110, sort: (t) => ORDER.indexOf(t.status), cell: (t) => <OutcomeBadge o={t.status} /> },
  { key: 'number', label: 'Order', width: 84, min: 70, sort: (t) => t.number, cell: (t) => t.number },
  { key: 'externalId', label: 'Test case ID', width: 156, min: 100, sort: (t) => (t.externalId ?? '').toLowerCase(), cell: (t) => t.externalId || '–' },
  { key: 'priority', label: 'Priority', width: 130, min: 90, sort: (t) => -priorityLevel(t.priority), needs: (t) => t.priority, cell: (t) => <Priority text={t.priority} /> },
  { key: 'assigned', label: 'Tester', width: 160, min: 90, sort: (t) => (assignedTo(t) ?? '').toLowerCase(), needs: assignedTo, cell: assignedTo },
  { key: 'lastRun', label: 'Last run', width: 170, min: 110, sort: (t) => t.executedAt ?? '', cell: (t) => (t.executedAt ? <>{t.executedBy || 'No name given'}<Text size="xs" c="var(--sc-muted)">{fmtTime(t.executedAt)}</Text></> : <span style={{ color: 'var(--sc-muted)' }}>Not run yet</span>) },
];
const TITLE: Pick<Col, 'key' | 'label' | 'width' | 'min' | 'sort'> = { key: 'title', label: 'Title', width: 260, min: 200, sort: (t) => t.title.toLowerCase() };

export interface Layout { sort: { key: string; down: boolean } | null; hidden: string[]; widths: Record<string, number> }
const EMPTY: Layout = { sort: null, hidden: [], widths: {} };

/** Each user's own table layout, kept in this browser. */
export function useLayout(): [Layout, (l: Layout) => void] {
  const key = `stepcraft.table.${useSession().me.id}`;
  const [layout, setLayout] = useState<Layout>(() => { try { return { ...EMPTY, ...JSON.parse(localStorage.getItem(key) ?? '{}') }; } catch { return EMPTY; } });
  return [layout, (l) => { setLayout(l); try { localStorage.setItem(key, JSON.stringify(l)); } catch { /* not remembered */ } }];
}

export function sorted(list: TestCase[], layout: Layout) {
  const c = layout.sort && [TITLE, ...COLS].find((x) => x.key === layout.sort!.key);
  if (!c) return list;
  const way = layout.sort!.down ? -1 : 1;
  return [...list].sort((a, b) => { const x = c.sort(a), y = c.sort(b); return x < y ? -way : x > y ? way : a.number - b.number; });
}

export function CaseTable({ list, scope, layout, setLayout, chosen, setChosen, showScenario, onOpen, menu }: {
  list: TestCase[]; scope: TestCase[]; layout: Layout; setLayout: (l: Layout) => void; chosen: Set<number>; setChosen: (s: Set<number>) => void; showScenario: boolean; onOpen: (n: number) => void; menu: (t: TestCase) => ReactNode;
}) {
  const [dragging, setDragging] = useState<{ key: string; w: number } | null>(null);
  const usable = COLS.filter((c) => !c.needs || scope.some(c.needs));
  const cols = usable.filter((c) => !layout.hidden.includes(c.key));
  const width = (c: { key: string; width: number }) => (dragging?.key === c.key ? dragging.w : layout.widths[c.key] ?? c.width);
  const all = list.length > 0 && list.every((t) => chosen.has(t.number)), any = list.some((t) => chosen.has(t.number));
  const flip = (numbers: number[], on: boolean) => { const s = new Set(chosen); numbers.forEach((n) => (on ? s.add(n) : s.delete(n))); setChosen(s); };
  // up, then down, then back to the order of the file
  const sort = (key: string) => setLayout({ ...layout, sort: layout.sort?.key !== key ? { key, down: false } : layout.sort.down ? null : { key, down: true } });
  const resize = (c: { key: string; width: number; min: number }) => (e: PointerEvent<HTMLElement>) => {
    e.preventDefault();
    const at = e.clientX, from = width(c), el = e.currentTarget;
    let w = from;
    el.setPointerCapture(e.pointerId);
    const move = (ev: globalThis.PointerEvent) => { w = Math.max(c.min, Math.round(from + ev.clientX - at)); setDragging({ key: c.key, w }); };
    const up = () => { el.removeEventListener('pointermove', move); setDragging(null); setLayout({ ...layout, widths: { ...layout.widths, [c.key]: w } }); };
    el.addEventListener('pointermove', move);
    el.addEventListener('pointerup', up, { once: true });
  };
  const head = (c: typeof TITLE) => {
    const s = layout.sort?.key === c.key ? layout.sort : null;
    return (
      <th key={c.key} aria-sort={s ? (s.down ? 'descending' : 'ascending') : 'none'}>
        <button type="button" className="sc-th" onClick={() => sort(c.key)} title={`Sort by ${c.label.toLowerCase()}`}>{c.label}{s && (s.down ? <IconArrowDown size={14} /> : <IconArrowUp size={14} />)}</button>
        <span className="sc-resize" aria-hidden title="Drag to resize, double-click to reset" onPointerDown={resize(c)} onDoubleClick={() => { const { [c.key]: _, ...widths } = layout.widths; setLayout({ ...layout, widths }); }} />
      </th>
    );
  };
  return <>
    <Group justify="flex-end" mb={8}>
      <Menu closeOnItemClick={false} position="bottom-end"><Menu.Target><SoftButton size="sm" icon={<IconColumns size={16} />}>Columns</SoftButton></Menu.Target>
        <Menu.Dropdown>
          {usable.map((c) => <Menu.Item key={c.key} role="menuitemcheckbox" aria-checked={!layout.hidden.includes(c.key)} leftSection={<Checkbox tabIndex={-1} aria-hidden readOnly size="xs" radius="sm" checked={!layout.hidden.includes(c.key)} style={{ pointerEvents: 'none' }} />} onClick={() => setLayout({ ...layout, hidden: layout.hidden.includes(c.key) ? layout.hidden.filter((k) => k !== c.key) : [...layout.hidden, c.key] })}>{c.label}</Menu.Item>)}
          <Menu.Divider /><Menu.Item onClick={() => setLayout(EMPTY)}>Reset the table</Menu.Item>
        </Menu.Dropdown></Menu>
    </Group>
    <div className="sc-scroll" tabIndex={0} role="group" aria-label="Table of test cases">
      <table className="sc-grid is-fixed" style={{ minWidth: 96 + width(TITLE) + cols.reduce((n, c) => n + width(c), 0) }}>
        <colgroup><col style={{ width: 44 }} /><col style={{ width: layout.widths.title || dragging?.key === 'title' ? width(TITLE) : undefined }} /><col style={{ width: 52 }} />{cols.map((c) => <col key={c.key} style={{ width: width(c) }} />)}</colgroup>
        <thead><tr><th><Checkbox size="sm" aria-label="Select all" checked={all} indeterminate={any && !all} onChange={(e) => flip(list.map((t) => t.number), e.currentTarget.checked)} /></th>{head(TITLE)}<th><span className="sc-sr-only">Actions</span></th>{cols.map(head)}</tr></thead>
        <tbody>{list.map((t) => (
          <tr key={t.number} className={chosen.has(t.number) ? 'is-chosen' : undefined}>
            <td><Checkbox size="sm" aria-label={`Select test case ${t.number}`} checked={chosen.has(t.number)} onChange={(e) => flip([t.number], e.currentTarget.checked)} /></td>
            <td><button type="button" className="sc-row-link" onClick={() => onOpen(t.number)}>{t.title}</button>{showScenario && t.scenario && <Text size="xs" c="var(--sc-muted)" mt={2}>{t.scenario}</Text>}</td>
            <td><Menu position="bottom-end"><Menu.Target><button type="button" className="sc-icon-btn" aria-label={`Actions for test case ${t.number}`}><IconDots size={18} /></button></Menu.Target><Menu.Dropdown>{menu(t)}</Menu.Dropdown></Menu></td>
            {cols.map((c) => <td key={c.key}>{c.cell(t)}</td>)}
          </tr>
        ))}</tbody>
      </table>
    </div>
  </>;
}
