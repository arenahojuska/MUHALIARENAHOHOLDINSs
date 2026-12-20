import { Menu, Text } from '@mantine/core';
import { IconBraces, IconFileUpload, IconPencil } from '@tabler/icons-react';
import { useState, type ReactNode } from 'react';
import { useNavigate } from 'react-router-dom';
import { automation } from '../api/automation';
import { useSession } from '../api/session';
import { NameDialog } from './Dialogs';
import { SoftIcon } from './Soft';

/** "Write it myself": asks for a name, creates the empty script and opens it. Put `dialog` somewhere on the page. */
export function useNewScript() {
  const nav = useNavigate();
  const { project } = useSession();
  const [opened, setOpened] = useState(false);
  const dialog = (
    <NameDialog opened={opened} onClose={() => setOpened(false)} title="New script" label="Script name" hint="Say what it tests, like Create a leave request" okLabel="Create script" max={120}
      onOk={async (name) => { if (project) nav(`/scripts/${(await automation.createScript(project.id, name)).id}`); }} />
  );
  return { ask: () => setOpened(true), dialog };
}

/** The 3 ways to create a script. "Write it myself" is first and the default. */
export function NewScriptMenu({ children }: { children: ReactNode }) {
  const nav = useNavigate();
  const { ask, dialog } = useNewScript();
  const item = (icon: ReactNode, title: string, text: string, go?: () => void, main = false) => (
    <Menu.Item onClick={go} disabled={!go} leftSection={<SoftIcon size={36} tone={main ? 'blue' : 'ink-2'}>{icon}</SoftIcon>} style={{ padding: 10 }}>
      <Text fw={700} size="sm" c={main ? 'var(--sc-blue-ink)' : undefined}>{title}{(main || !go) && <Text span size="xs" c="var(--sc-muted)" fw={500}> · {main ? 'default' : 'coming soon'}</Text>}</Text>
      <Text size="xs" c="var(--sc-muted)">{text}</Text>
    </Menu.Item>
  );
  return (
    <>
      <Menu position="bottom-end" width={330}>
        <Menu.Target>{children}</Menu.Target>
        <Menu.Dropdown>
          {item(<IconPencil size={18} />, 'Write it myself', 'Start empty and add actions by hand', ask, true)}
          <Menu.Divider />
          {item(<IconFileUpload size={18} />, 'Upload a report', 'From TestFlow Report Steps (PDF, JSON, HTML)', () => nav('/new'))}
          {item(<IconBraces size={18} />, 'Upload an API file', 'OpenAPI / Swagger JSON or YAML, Postman')}
        </Menu.Dropdown>
      </Menu>
      {dialog}
    </>
  );
}
