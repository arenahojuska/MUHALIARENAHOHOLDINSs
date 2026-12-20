import { Group, Menu, Modal, Text, TextInput, UnstyledButton } from '@mantine/core';
import { IconRoute, IconSearch } from '@tabler/icons-react';
import { useEffect, useState, type ReactElement } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { automation } from '../api/automation';
import { messageOf } from '../api/client';
import { runStatus } from '../api/map';
import { ago } from '../api/time';
import type { RawOverview } from '../api/raw';
import { FormError } from './Dialogs';
import { SoftIcon } from './Soft';
import { StatusBadge } from './StatusBadge';

/** Loads the overview each time `when` turns on, so the list is never old. */
function useOverview(when: boolean) {
  const [data, setData] = useState<RawOverview | null>(null);
  const [error, setError] = useState<string>();
  useEffect(() => {
    if (!when) return;
    let live = true;
    setError(undefined);
    automation.overview().then((o) => { if (live) setData(o); }).catch((e) => { if (live) setError(messageOf(e)); });
    return () => { live = false; };
  }, [when]);
  return { data, error };
}

/** Ctrl K: find a script in any project by its name. */
export function ScriptSearch({ opened, onClose }: { opened: boolean; onClose: () => void }) {
  const nav = useNavigate();
  const { data, error } = useOverview(opened);
  const [q, setQ] = useState('');
  useEffect(() => { if (opened) setQ(''); }, [opened]);
  const needle = q.trim().toLowerCase();
  const hits = (data?.projects ?? []).flatMap((p) => p.scripts.map((s) => ({ ...s, project: p.name }))).filter((s) => s.name.toLowerCase().includes(needle)).slice(0, 12);
  const open = (id: string) => { onClose(); nav(`/scripts/${id}`); };
  return (
    <Modal opened={opened} onClose={onClose} title="Search scripts" size={560}>
      <TextInput value={q} onChange={(e) => setQ(e.currentTarget.value)} aria-label="Script name" placeholder="Type part of a script's name" leftSection={<IconSearch size={16} />} data-autofocus
        onKeyDown={(e) => { if (e.key === 'Enter' && hits[0]) open(hits[0].id); }} />
      <div style={{ display: 'flex', flexDirection: 'column', gap: 10, marginTop: 18 }}>
        <FormError>{error}</FormError>
        {data && hits.length === 0 && <Text c="var(--sc-muted)" ta="center" py="md">{needle ? `No scripts match “${q}”.` : 'No scripts yet.'}</Text>}
        {hits.map((s) => (
          <UnstyledButton key={s.id} className="sc-soft-sm sc-card-hover" style={{ padding: '10px 14px' }} onClick={() => open(s.id)}>
            <Group gap={12} wrap="nowrap"><SoftIcon size={36}><IconRoute size={17} /></SoftIcon>
              <span style={{ minWidth: 0 }}><Text fw={600} size="sm" truncate>{s.name}</Text><Text size="xs" c="var(--sc-muted)" truncate>{s.project}</Text></span></Group>
          </UnstyledButton>
        ))}
      </div>
    </Modal>
  );
}

/** The bell: the 10 newest runs in every project. A click opens the run's results. */
export function LatestRuns({ children }: { children: ReactElement }) {
  const [opened, setOpened] = useState(false);
  const { data, error } = useOverview(opened);
  const runs = data?.recentRuns ?? [];
  return (
    <Menu position="bottom-end" width={340} opened={opened} onChange={setOpened} styles={{ dropdown: { maxHeight: '70vh', overflowY: 'auto' } }}>
      <Menu.Target>{children}</Menu.Target>
      <Menu.Dropdown>
        <Menu.Label>Latest runs</Menu.Label>
        {error && <FormError>{error}</FormError>}
        {data && runs.length === 0 && <Text size="sm" c="var(--sc-muted)" p="sm">Nothing has run yet.</Text>}
        {runs.map((r) => (
          <Menu.Item key={r.id} component={Link} to={`/scripts/${r.scriptId}/runs/${r.id}`} rightSection={<StatusBadge status={runStatus(r.status)} />}>
            <Text size="sm" fw={600} lineClamp={1}>{r.scriptName}</Text>
            <Text size="xs" c="var(--sc-muted)">{r.dryRun ? 'Dry run' : 'Run'} {r.number} · {ago(r.endedAt ?? r.startedAt ?? r.queuedAt)}</Text>
          </Menu.Item>
        ))}
      </Menu.Dropdown>
    </Menu>
  );
}
