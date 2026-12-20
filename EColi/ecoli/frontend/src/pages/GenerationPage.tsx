// One test design: the live progress screen while it's being written, then the result.
import { Group, Menu, Modal, Skeleton, Text, TextInput, Title } from '@mantine/core';
import { notifications } from '@mantine/notifications';
import { IconArrowLeft, IconDeviceFloppy, IconDots, IconFileText, IconPlayerPause, IconRefresh, IconTrash } from '@tabler/icons-react';
import { useEffect, useRef, useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { ApiError, messageOf } from '../api/client';
import type { RawGeneration } from '../api/raw';
import { useSession } from '../api/session';
import { generations } from '../api/testManagement';
import { ConfirmDialog, FormError, showError } from '../components/Dialogs';
import { GoButton, Pill, SoftButton } from '../components/Soft';
import { ChangeCard } from '../gen/ChangeCard';
import { LiveProgress, ProjectNote } from '../gen/LiveProgress';
import { Downloads, Result } from '../gen/Result';
import { generationStarted, isRunning, useProgress } from '../gen/useGenerations';
import { fmtTime } from '../tm/model';

export function GenerationPage() {
  const { id = '' } = useParams();
  const nav = useNavigate();
  const { projects, chooseProject, reloadProjects, setCrumb } = useSession();
  const { progress, error, again } = useProgress(id);
  const [g, setG] = useState<RawGeneration | null>(null);
  const [busy, setBusy] = useState(false);
  const [ask, setAsk] = useState<'delete' | 'over' | 'save' | null>(null);
  const [name, setName] = useState('');
  const known = useRef<string | null>(null);
  const status = progress?.status;

  // The whole test design is big, so it's only fetched when it opens and when it changes state.
  useEffect(() => {
    if (!status) return;
    let live = true;
    generations.get(id).then((x) => {
      if (!live) return;
      setG(x); setCrumb(x.name);
      if (known.current !== id) { known.current = id; chooseProject(x.projectId); }
      if (x.status === 'DONE' && x.tmProjectId && !projects.some((p) => p.id === x.tmProjectId)) reloadProjects().catch(() => {}); // the new project shows in the menu
    }).catch((e) => live && showError("The test design didn't open", e));
    return () => { live = false; };
  }, [id, status]);
  useEffect(() => () => setCrumb(null), [id]);

  if (!progress || !g || g.id !== id) {
    if (error) return <div style={{ display: 'grid', gap: 18, justifyItems: 'start' }}><FormError>{error instanceof ApiError && error.status === 404 ? "This test design isn't here. It may have been deleted." : messageOf(error)}</FormError><Link className="sc-link" to="/generation">All test designs</Link></div>;
    return <Skeleton height={420} radius={22} aria-label="Loading" />;
  }
  const act = async (call: () => Promise<RawGeneration>, title = "That didn't work") => {
    setBusy(true);
    try { setG(await call()); again(); generationStarted(); return true; } catch (e) { showError(title, e); return false; } finally { setBusy(false); }
  };
  const makeProject = async () => { if (await act(() => generations.makeProject(id), "The project wasn't made")) reloadProjects().catch(() => {}); };
  const openProject = () => nav('/test-management', { state: { project: g.tmProjectId } });
  const finished = progress.status === 'DONE' || progress.task === 'refine';
  const running = isRunning(progress);

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 24 }}>
      <Link className="sc-link sc-icon-link" style={{ alignSelf: 'flex-start' }} to="/generation"><IconArrowLeft size={16} />All test designs</Link>
      <Group justify="space-between" align="flex-end">
        <div style={{ flex: '1 1 320px', minWidth: 0 }}>
          <span className="sc-eyebrow">Test case generation · {projects.find((p) => p.id === g.projectId)?.name}</span>
          <Title order={1} mt={6} style={{ overflowWrap: 'anywhere' }}>{g.name}</Title>
          <Group gap={10} mt={8}>{g.sources.map((s) => <Pill key={s.name} tone="run" outline={false} icon={<IconFileText size={14} style={{ flexShrink: 0 }} />} style={{ letterSpacing: 0, whiteSpace: 'normal', overflowWrap: 'anywhere' }}>{s.name}</Pill>)}<Text size="sm" c="var(--sc-muted)">Started by {g.createdBy || 'someone'} · {fmtTime(g.createdAt)}</Text></Group>
        </div>
        {!finished && running && <SoftButton icon={<IconPlayerPause size={16} />} disabled={busy || progress.pausing} onClick={() => act(() => generations.pause(id))}>{progress.pausing ? 'Pausing…' : 'Pause'}</SoftButton>}
        {finished && <Group gap={12}>
          <Downloads g={g} onPicture={() => setG((x) => x && { ...x, hasFlowImage: true })} />
          <Menu position="bottom-end"><Menu.Target><SoftButton icon={<IconDots size={18} />} aria-label="More for this test design" disabled={running} /></Menu.Target><Menu.Dropdown>
            <Menu.Item leftSection={<IconDeviceFloppy size={16} />} onClick={() => { setName(g.name); setAsk('save'); }}>Save as one suite</Menu.Item>
            <Menu.Item leftSection={<IconRefresh size={16} />} disabled={!progress.hasInputs} onClick={() => setAsk('over')}>Start over</Menu.Item><Menu.Divider />
            <Menu.Item leftSection={<IconTrash size={16} />} className="sc-danger" onClick={() => setAsk('delete')}>Delete</Menu.Item>
          </Menu.Dropdown></Menu></Group>}
      </Group>
      {error ? <FormError>{messageOf(error)} Trying again…</FormError> : null}

      {finished ? <>
        {g.tmMessage || g.tmError ? <ProjectNote p={g} busy={busy || running} onRetry={makeProject} onOpen={openProject} />
          : g.testCases.length > 0 && <div className="sc-notice"><div style={{ flex: '1 1 260px' }}>These test cases aren't in Test management yet.</div><GoButton disabled={busy || running} onClick={makeProject}>Create the project</GoButton></div>}
        <Result g={g} setG={(change) => setG((x) => x && change(x))} />
        <ChangeCard g={g} p={progress} onChanged={(x) => { setG(x); again(); generationStarted(); }} />
      </> : <LiveProgress p={progress} busy={busy} onContinue={() => act(() => generations.continueRun(id))} onStartOver={() => setAsk('over')} onDelete={() => setAsk('delete')} onPartial={makeProject} />}

      <ConfirmDialog opened={ask === 'over'} onClose={() => setAsk(null)} title="Start over?" okLabel="Start over" text="Everything written so far is replaced, and Egoli reads the documents again." onOk={async () => { setG(await generations.retry(id)); setAsk(null); again(); generationStarted(); }} />
      <ConfirmDialog opened={ask === 'delete'} onClose={() => setAsk(null)} title={`Delete “${g.name}”?`} okLabel="Delete" text={g.tmProjectId || g.suiteId ? 'The test design is deleted. The test cases already in Test management stay.' : "The test design and everything in it is deleted. This can't be undone."} onOk={async () => { await generations.remove(id); nav('/generation', { replace: true }); }} />
      <Modal opened={ask === 'save'} onClose={() => setAsk(null)} title="Save as one suite">
        <form style={{ display: 'grid', gap: 18 }} onSubmit={async (e) => {
          e.preventDefault();
          if (!name.trim()) return;
          setBusy(true);
          try { const s = await generations.save(id, name.trim()); notifications.show({ title: 'Saved', message: s.name, color: 'tfblue' }); nav(`/test-management/suites/${s.id}`); } catch (err) { showError("It wasn't saved", err); } finally { setBusy(false); }
        }}>
          <Text c="var(--sc-ink-2)">All {g.testCases.length} test cases go into one suite in “{projects.find((p) => p.id === g.projectId)?.name}”, ready to run.</Text>
          <TextInput label="Suite name" data-autofocus maxLength={200} value={name} onChange={(e) => setName(e.currentTarget.value)} />
          <Group justify="flex-end" gap={12}><SoftButton onClick={() => setAsk(null)}>Cancel</SoftButton><GoButton type="submit" disabled={busy || !name.trim()}>Save</GoButton></Group>
        </form>
      </Modal>
    </div>
  );
}
