import { AppShell, Burger, Group, Text, UnstyledButton, Avatar, Kbd, Menu } from '@mantine/core';
import { useDisclosure } from '@mantine/hooks';
import { NavLink as RouterLink, useLocation, useNavigate } from 'react-router-dom';
import { IconChecklist, IconSparkles, IconRoute, IconSearch, IconBell, IconChevronDown, IconLayoutGrid, IconChartBar, IconDatabase, IconFiles, IconSettings, IconTarget, IconCheck, IconPlus, IconLogout, IconUser } from '@tabler/icons-react';
import { useEffect, useState, type ReactNode } from 'react';
import { useSession } from '../api/session';
import { useFinishedNotice } from '../gen/useGenerations';
import { AccountDialog, NameDialog, showError } from './Dialogs';
import { LatestRuns, ScriptSearch } from './ScriptSearch';
import { Logo } from './Logo';

function SideLink({ to, icon, label, end }: { to: string; icon: ReactNode; label: string; end?: boolean }) {
  return <RouterLink to={to} end={end} className="sc-nav-link">{icon}{label}</RouterLink>;
}

function Section({ title, children }: { title: string; children: ReactNode }) {
  return (
    <nav aria-label={title.toLowerCase()} style={{ display: 'flex', flexDirection: 'column', gap: 2 }}>
      <div className="sc-nav-title">{title}</div>
      {children}
    </nav>
  );
}

/** Where the user is, in words, for the line under the greeting. */
function crumbsFor(pathname: string, project: string, script: string | null) {
  if (pathname.startsWith('/scripts/')) return ['Automation', project, 'Scripts', ...(script ? [script] : [])];
  if (pathname.startsWith('/new')) return ['Automation', project, 'New script'];
  if (pathname.startsWith('/import')) return ['Automation', project, 'Import from a report'];
  if (pathname.startsWith('/generation')) return ['Test case generation', project, ...(script ? [script] : [])];
  if (pathname.startsWith('/test-management')) return ['Test management', project, ...(script ? [script] : [])];
  const page = pathname.replace('/', '').replace('-', ' ');
  return ['Automation', project, page ? page[0].toUpperCase() + page.slice(1) : 'Scripts'];
}

export function AppLayout({ children }: { children: ReactNode }) {
  const [opened, { toggle, close }] = useDisclosure();
  const { me, projects, project: chosen, chooseProject, createProject, signOut, crumb, unsaved } = useSession();
  const project = chosen?.name ?? 'No project yet';
  const [dialog, setDialog] = useState<'project' | 'account' | 'search' | null>(null);
  const nav = useNavigate();
  const { pathname, state } = useLocation();
  useEffect(close, [pathname, close]); // on phones the menu closes after picking a page
  const hour = new Date().getHours();
  const greeting = hour < 12 ? 'Good morning' : hour < 18 ? 'Good afternoon' : 'Good evening';
  const crumbs = crumbsFor(pathname, project, crumb);
  useEffect(() => { document.title = `${crumb ?? crumbs[crumbs.length - 1]} · StepCraft`; });
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => { if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'k') { e.preventDefault(); setDialog('search'); } };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, []);
  useFinishedNotice();
  // A script, suite or test design belongs to one project, so changing the project goes back to its list.
  const pick = (id: string) => { if (id === chosen?.id) return; const list = ['/scripts', '/test-management', '/generation'].find((p) => pathname.startsWith(`${p}/`)); if (list) nav(list, { state: { project: id } }); else chooseProject(id); };
  // The project only changes once the editor has let us leave (it may have unsaved changes).
  const wanted = (state as { project?: string } | null)?.project;
  useEffect(() => { if (wanted) { chooseProject(wanted); nav(pathname, { replace: true, state: null }); } }, [wanted]);
  const leave = () => {
    if (unsaved.current && !window.confirm("You have changes that aren't saved. Sign out anyway?")) return;
    unsaved.current = false;
    signOut().then(() => nav('/scripts')).catch((e) => showError("Couldn't sign out", e));
  };

  return (
    <AppShell layout="alt" navbar={{ width: 272, breakpoint: 'md', collapsed: { mobile: !opened } }} header={{ height: 76 }} padding={0}>
      <AppShell.Header style={{ background: 'var(--sc-header-bg)', backdropFilter: 'blur(10px)', borderBottom: 'none' }}>
        <Group h="100%" px="clamp(14px, 3vw, 32px)" gap="md" wrap="nowrap">
          <Burger opened={opened} onClick={toggle} hiddenFrom="md" size="sm" aria-label={opened ? 'Close menu' : 'Open menu'} />
          <div style={{ flex: 1, minWidth: 0 }}>
            <Text className="sc-h" fw={700} size="lg" truncate>{greeting}, {me.name.split(' ')[0]}</Text>
            <Text size="xs" c="var(--sc-muted)" truncate aria-label="You are here">{crumbs.join('  ›  ')}</Text>
          </div>
          <UnstyledButton visibleFrom="sm" className="sc-soft-in" aria-label="Search scripts (Ctrl K)" onClick={() => setDialog('search')}
            style={{ display: 'flex', alignItems: 'center', gap: 10, height: 42, width: 'min(320px, 30vw)', padding: '0 14px', borderRadius: 999, color: 'var(--sc-muted)', fontSize: 14 }}>
            <IconSearch size={16} /> <span style={{ flex: 1, textAlign: 'left', whiteSpace: 'nowrap', overflow: 'hidden', textOverflow: 'ellipsis' }}>Search scripts</span> <Kbd size="xs">Ctrl K</Kbd>
          </UnstyledButton>
          <LatestRuns><button type="button" className="sc-soft-btn" aria-label="Latest runs" style={{ width: 42, height: 42, flexShrink: 0, display: 'inline-flex', alignItems: 'center', justifyContent: 'center' }}><IconBell size={18} /></button></LatestRuns>
          <Menu position="bottom-end" width={220}>
            <Menu.Target>
              <UnstyledButton aria-label="Your account"><Avatar color="tfblue" variant="filled" radius="xl" size={40}>{me.initials}</Avatar></UnstyledButton>
            </Menu.Target>
            <Menu.Dropdown>
              <Menu.Label>{me.name}</Menu.Label>
              <Menu.Item leftSection={<IconUser size={16} />} onClick={() => setDialog('account')}>My account</Menu.Item>
              <Menu.Item leftSection={<IconLogout size={16} />} onClick={leave}>Sign out</Menu.Item>
            </Menu.Dropdown>
          </Menu>
        </Group>
      </AppShell.Header>

      <AppShell.Navbar style={{ background: 'var(--sc-nav)', borderRight: 'none', padding: '20px 14px', display: 'flex', flexDirection: 'column', gap: 24, overflowY: 'auto' }}>
        <div style={{ padding: '0 8px' }}><Logo onDark subtitle="AJM Holdings" /></div>

        <Section title="WORKSPACE">
          <SideLink to="/test-management" icon={<IconChecklist size={18} />} label="Test management" />
          <SideLink to="/generation" icon={<IconSparkles size={18} />} label="Test case generation" />
          <SideLink to="/scripts" icon={<IconRoute size={18} />} label="Automation" />
        </Section>

        <Section title="PROJECT">
          <Menu position="bottom-start" width={236} styles={{ dropdown: { maxHeight: '60vh', overflowY: 'auto' } }}>
            <Menu.Target>
              <UnstyledButton aria-label={`Project: ${project}. Change project`} style={{ display: 'flex', alignItems: 'center', gap: 10, padding: '10px 12px', margin: '0 0 6px', borderRadius: 12, background: 'var(--sc-nav-2)', color: 'var(--sc-on-accent)' }}>
                <span className="sc-project-tile" aria-hidden>{project[0].toUpperCase()}</span>
                <span style={{ flex: 1, fontWeight: 600, fontSize: 14, minWidth: 0, overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>{project}</span>
                <IconChevronDown size={16} color="var(--sc-nav-text)" />
              </UnstyledButton>
            </Menu.Target>
            <Menu.Dropdown>
              {projects.map((p) => (
                <Menu.Item key={p.id} onClick={() => pick(p.id)} rightSection={p.id === chosen?.id ? <IconCheck size={16} color="var(--sc-blue)" aria-label="chosen" /> : null}>{p.name}</Menu.Item>
              ))}
              <Menu.Divider />
              <Menu.Item leftSection={<IconPlus size={16} />} onClick={() => setDialog('project')}>New project</Menu.Item>
            </Menu.Dropdown>
          </Menu>
          <SideLink to="/scripts" end icon={<IconLayoutGrid size={18} />} label="Scripts" />
          <SideLink to="/overview" icon={<IconChartBar size={18} />} label="Overview" />
          <SideLink to="/object-bank" icon={<IconTarget size={18} />} label="Object Bank" />
          <SideLink to="/data" icon={<IconDatabase size={18} />} label="Data" />
          <SideLink to="/files" icon={<IconFiles size={18} />} label="Test files" />
          <SideLink to="/settings" icon={<IconSettings size={18} />} label="Settings" />
        </Section>

        <div className="sc-nav-card" style={{ marginTop: 'auto' }}>
          <b>Every action waits up to 1 min</b>
          Add extra wait on an action only when a page is really slow.
        </div>
      </AppShell.Navbar>

      <AppShell.Main style={{ background: 'var(--sc-bg)' }}>
        <div style={{ maxWidth: 1320, margin: '0 auto', padding: 'clamp(16px, 3vw, 32px) clamp(14px, 3vw, 32px) 64px' }}>{children}</div>
      </AppShell.Main>

      <NameDialog opened={dialog === 'project'} onClose={() => setDialog(null)} title="New project" label="Project name" hint="Usually the system you test, like Leave portal" okLabel="Create project" max={200}
        onOk={async (name) => { await createProject(name); setDialog(null); nav('/new'); }} />
      <AccountDialog opened={dialog === 'account'} onClose={() => setDialog(null)} />
      <ScriptSearch opened={dialog === 'search'} onClose={() => setDialog(null)} />
    </AppShell>
  );
}
