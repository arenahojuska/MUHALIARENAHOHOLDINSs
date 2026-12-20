import { Group, Menu, Text, TextInput, UnstyledButton } from '@mantine/core';
import { IconAppWindow, IconClockHour4, IconDownload, IconGitBranch, IconMathFunction, IconPlayerStop, IconPlus, IconPointer, IconRepeat, IconSearch, IconShieldCheck, IconStack2, IconTable, IconWorld, IconX } from '@tabler/icons-react';
import { useState, type RefObject } from 'react';
import type { RawActionType, RawCatalog } from '../api/raw';
import { SoftButton, SoftIcon } from '../components/Soft';
import { groupOf } from './model';

const PALETTE: { label: string; text: string; Icon: typeof IconWorld; tone: string }[] = [
  { label: 'Go to a page', text: 'Open a URL, go back or forward', Icon: IconWorld, tone: 'cat-pages' },
  { label: 'Interact with something', text: 'Click, type, pick options or scroll', Icon: IconPointer, tone: 'cat-mouse' },
  { label: 'Check something', text: 'Verify – hard (stop) or soft (continue)', Icon: IconShieldCheck, tone: 'cat-assert' },
  { label: 'Get data', text: 'Read text or values from the page', Icon: IconDownload, tone: 'cat-forms' },
  { label: 'Tables', text: 'Read cells, rows and columns', Icon: IconTable, tone: 'cat-tables' },
  { label: 'Handle popups', text: 'Alerts, popups, tabs and frames', Icon: IconAppWindow, tone: 'cat-popups' },
  { label: 'Wait & more', text: 'Pause, upload files, run advanced steps', Icon: IconClockHour4, tone: 'cat-waits' },
  { label: 'Data & math', text: 'Regex, numbers and calculations', Icon: IconMathFunction, tone: 'cat-waits' },
  { label: 'Stop & exit', text: 'Leave a loop or end the test early', Icon: IconPlayerStop, tone: 'fail' },
  { label: 'If / Else if / Else', text: 'Branch on what the page shows', Icon: IconGitBranch, tone: 'cat-flow' },
  { label: 'For each element', text: 'Repeat for every matching element', Icon: IconStack2, tone: 'cat-assert' },
  { label: 'While', text: 'Retry, poll or scroll until done', Icon: IconRepeat, tone: 'cat-tables' },
];

/** The 12 groups and the search. Groups the server has no actions for yet say "Coming soon". `after`: where the next action goes. */
export function AddActionPalette({ catalog, after, onEnd, onAdd, searchRef }: { catalog: RawCatalog; after?: number; onEnd: () => void; onAdd: (t: RawActionType) => void; searchRef: RefObject<HTMLInputElement | null> }) {
  const [q, setQ] = useState('');
  const needle = q.trim().toLowerCase();
  const matches = needle ? catalog.types.filter((t) => t.name.toLowerCase().includes(needle) || t.help.toLowerCase().includes(needle))
    .sort((a, b) => Number(b.name.toLowerCase().startsWith(needle)) - Number(a.name.toLowerCase().startsWith(needle)) || Number(b.name.toLowerCase().includes(needle)) - Number(a.name.toLowerCase().includes(needle))).slice(0, 14) : [];
  const groups = PALETTE.filter((p) => !needle || (p.label + p.text).toLowerCase().includes(needle));
  const add = (t: RawActionType) => { onAdd(t); setQ(''); };
  return (
    <div className="sc-soft" role="region" aria-label="Add an action" style={{ padding: 'clamp(16px, 3vw, 22px)', display: 'flex', flexDirection: 'column', gap: 18 }}>
      <Group gap={16} wrap="wrap">
        <Text fw={700} c="var(--sc-ink-2)" className="sc-h">+ Add an action</Text>
        {after !== undefined && <button type="button" className="sc-link sc-icon-link" onClick={onEnd}>after action {after} <IconX size={14} aria-label="– add at the end instead" /></button>}
        <TextInput ref={searchRef} value={q} onChange={(e) => setQ(e.currentTarget.value)} placeholder="Search actions, e.g. click, type, visible…" leftSection={<IconSearch size={17} />} radius="xl" style={{ flex: '1 1 300px' }} aria-label="Search actions"
          onKeyDown={(e) => { if (e.key === 'Enter' && matches[0]) { e.preventDefault(); add(matches[0]); } }} />
      </Group>
      {matches.length > 0 && (
        <Group gap={10} role="group" aria-label="Matching actions">
          {matches.map((m) => <SoftButton key={m.id} size="sm" icon={<IconPlus size={14} />} title={m.help} onClick={() => add(m)}>{m.name}</SoftButton>)}
        </Group>
      )}
      {needle && matches.length === 0 && <Text size="sm" c="var(--sc-muted)">No action matches “{q}”.</Text>}
      <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fill, minmax(min(250px, 100%), 1fr))', gap: 16 }}>
        {groups.map((p) => {
          const items = catalog.types.filter((t) => groupOf(t) === p.label);
          const soon = items.length === 0;
          return (
            <Menu key={p.label} position="bottom-start" width={300} disabled={soon} styles={{ dropdown: { maxHeight: 'min(420px, 60vh)', overflowY: 'auto' } }}>
              <Menu.Target>
                <UnstyledButton className={`sc-soft-sm${soon ? '' : ' sc-card-hover'}`} aria-disabled={soon || undefined} aria-label={soon ? `${p.label} – coming soon` : p.label}
                  style={{ display: 'flex', alignItems: 'center', gap: 14, padding: '14px 16px', borderRadius: 16, opacity: soon ? 0.62 : 1, cursor: soon ? 'not-allowed' : 'pointer' }}>
                  <SoftIcon size={42} tone={p.tone}><p.Icon size={20} /></SoftIcon>
                  <span style={{ flex: 1, minWidth: 0 }}><Text fw={700} size="sm">{p.label}</Text><Text size="xs" c="var(--sc-muted)" lineClamp={1}>{soon ? 'Coming soon' : p.text}</Text></span>
                  {!soon && <IconPlus size={16} color="var(--sc-muted)" />}
                </UnstyledButton>
              </Menu.Target>
              <Menu.Dropdown>
                <Menu.Label>{p.label}</Menu.Label>
                {items.map((t) => <Menu.Item key={t.id} onClick={() => add(t)} title={t.help}>{t.name}</Menu.Item>)}
              </Menu.Dropdown>
            </Menu>
          );
        })}
      </div>
    </div>
  );
}
