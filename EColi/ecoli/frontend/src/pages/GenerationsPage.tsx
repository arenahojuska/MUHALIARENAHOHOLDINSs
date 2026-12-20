// Test case generation: the form for a new test design, and the ones made before.
import { Group, Progress as Bar, Radio, Select, Skeleton, Switch, Text, Textarea, TextInput } from '@mantine/core';
import { IconFolderPlus, IconSparkles } from '@tabler/icons-react';
import { useCallback, useEffect, useState, type FormEvent } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { messageOf } from '../api/client';
import { useSession } from '../api/session';
import { generations, type GenerationSummary } from '../api/testManagement';
import { FormError, NameDialog } from '../components/Dialogs';
import { GoButton, PageHeader, Pill, SoftButton } from '../components/Soft';
import { Documents, tooBig } from '../gen/files';
import { generationStarted, isRunning } from '../gen/useGenerations';
import { fmtTime, some } from '../tm/model';

const STATUS: Record<string, [string, string]> = { DONE: ['pass', 'Ready'], FAILED: ['fail', 'Stopped'], PAUSED: ['warn', 'Paused'], RUNNING: ['run', 'Writing'], QUEUED: ['run', 'Starting'] };

function NewDesign({ projectId }: { projectId: string }) {
  const nav = useNavigate();
  const { projects } = useSession();
  const [name, setName] = useState('');
  const [files, setFiles] = useState<File[]>([]);
  const [notes, setNotes] = useState('');
  const [make, setMake] = useState(true);
  const [mode, setMode] = useState<'new' | 'existing'>('new');
  const [newName, setNewName] = useState('');
  const [target, setTarget] = useState<string | null>(projectId);
  const [error, setError] = useState<string>();
  const [busy, setBusy] = useState(false);
  useEffect(() => setTarget(projectId), [projectId]);
  const submit = async (e: FormEvent) => {
    e.preventDefault();
    const problem = !name.trim() ? 'Give the test design a name.' : !files.length && !notes.trim() ? 'Add at least one document, or paste the requirements as text.' : tooBig(files) ? 'The files add up to more than 25 MB. Remove some.' : make && mode === 'existing' && !target ? 'Choose the project to add the test cases to.' : undefined;
    setError(problem);
    if (problem) return;
    setBusy(true);
    try {
      const g = await generations.start({ projectId, name: name.trim(), notes: notes.trim(), files, createProject: make, projectMode: mode, targetProjectId: make && mode === 'existing' ? target! : undefined, projectName: make && mode === 'new' ? newName.trim() || undefined : undefined });
      generationStarted();
      nav(`/generation/${g.id}`);
    } catch (err) { setError(messageOf(err)); setBusy(false); }
  };
  return (
    <form className="sc-soft" aria-label="New test design" noValidate onSubmit={submit} style={{ padding: 'clamp(18px, 3vw, 28px)', display: 'grid', gap: 20 }}>
      <h2 className="sc-h" style={{ margin: 0, fontSize: 21 }}>New test design</h2>
      <TextInput label="Name" required maxLength={120} placeholder="Like Leave request" value={name} onChange={(e) => setName(e.currentTarget.value)} />
      <Documents files={files} setFiles={setFiles} disabled={busy} title="Drop the BRS, screens or API files here or browse" />
      <Textarea label="Your instructions for Egoli" description="Optional. Paste requirements here, or say what to focus on" autosize minRows={3} value={notes} onChange={(e) => setNotes(e.currentTarget.value)} />
      <div className="sc-well" style={{ padding: 18, display: 'grid', gap: 16 }}>
        <Switch checked={make} onChange={(e) => setMake(e.currentTarget.checked)} label="When it's done, create a project in Test management" description="With the test cases, requirements, process flow and traceability matrix" />
        {make && <Radio.Group aria-label="Where the test cases go" value={mode} onChange={(v) => setMode(v as 'new' | 'existing')}><div style={{ display: 'grid', gap: 12 }}>
          <Radio value="new" label="New project" />{mode === 'new' && <TextInput aria-label="Name of the new project" ml={32} maxLength={200} placeholder={name.trim() || 'Same name as the test design'} value={newName} onChange={(e) => setNewName(e.currentTarget.value)} />}
          <Radio value="existing" label="Add to an existing project" />{mode === 'existing' && <Select aria-label="Project to add to" ml={32} searchable allowDeselect={false} value={target} data={projects.map((p) => ({ value: p.id, label: p.name }))} onChange={setTarget} />}
        </div></Radio.Group>}
      </div>
      <FormError>{error}</FormError>
      <Group justify="space-between"><Text size="sm" c="var(--sc-muted)" style={{ flex: '1 1 260px' }}>It works in the background, so you can carry on with something else. Long documents take longer on the free plan.</Text>
        <GoButton type="submit" size="lg" icon={<IconSparkles size={18} />} disabled={busy}>{busy ? 'Starting…' : 'Generate test cases'}</GoButton></Group>
    </form>
  );
}

export function GenerationsPage() {
  const { project, createProject } = useSession();
  const [list, setList] = useState<GenerationSummary[] | null>(null);
  const [error, setError] = useState<string>();
  const [naming, setNaming] = useState(false);
  const projectId = project?.id;
  const load = useCallback(async () => { if (!projectId) return []; const l = await generations.list(projectId); setList(l); setError(undefined); return l; }, [projectId]);
  useEffect(() => {
    let live = true, timer: ReturnType<typeof setTimeout>;
    setList(null);
    const look = async () => { try { const l = await load(); if (live && l.some(isRunning)) timer = setTimeout(look, 3000); } catch (e) { if (live) setError(messageOf(e)); } };
    look();
    return () => { live = false; clearTimeout(timer); };
  }, [load]);
  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 24 }}>
      <PageHeader icon={<IconSparkles size={28} />} eyebrow={`Test case generation · ${project?.name ?? ''}`} title="Generate test cases" sub={<Text c="var(--sc-ink-2)" maw={720}>Give Egoli the BRS, screen pictures or API files. It finds the requirements, draws the process flow, links them in a matrix, then writes the test cases.</Text>} />
      {!project ? (
        <div className="sc-dashed" style={{ padding: 40, textAlign: 'center', display: 'grid', justifyItems: 'center', gap: 14 }}><h2 className="sc-h" style={{ margin: 0, fontSize: 21 }}>Start with a project</h2><Text c="var(--sc-ink-2)" maw={480}>Test designs belong to a project, so their test cases have a place to go.</Text><GoButton icon={<IconFolderPlus size={18} />} onClick={() => setNaming(true)}>Create a project</GoButton></div>
      ) : <>
        <NewDesign projectId={project.id} />
        <section className="sc-soft" aria-label="Test designs" style={{ padding: 'clamp(16px, 3vw, 24px)', minWidth: 0 }}>
          <h2 className="sc-h" style={{ margin: '0 0 12px', fontSize: 19 }}>Test designs in {project.name}</h2>
          {error && <Group><FormError>{error}</FormError><SoftButton onClick={() => load().catch((e) => setError(messageOf(e)))}>Try again</SoftButton></Group>}
          {!list && !error && <Skeleton height={120} radius={16} />}
          {list?.length === 0 && <Text c="var(--sc-muted)">Nothing generated in this project yet.</Text>}
          {list && list.length > 0 && <div className="sc-scroll" tabIndex={0} role="group" aria-label="Table of test designs"><table className="sc-grid" style={{ minWidth: 620 }}><thead><tr><th>Name</th><th>Status</th><th>What's in it</th><th>Created</th></tr></thead><tbody>{list.map((g) => (
            <tr key={g.id}><td><Link className="sc-link" to={`/generation/${g.id}`}>{g.name}</Link></td><td style={{ minWidth: 130 }}><Pill tone={STATUS[g.status][0]} outline={false}>{STATUS[g.status][1]}{g.status === 'DONE' || g.status === 'QUEUED' ? '' : ` ${g.progress}%`}</Pill>{isRunning(g) && <Bar value={g.progress} size="sm" mt={8} aria-label={`${g.name} progress`} />}</td>
              <td>{g.status === 'FAILED' ? g.error : isRunning(g) || g.status === 'PAUSED' ? g.stage : `${some(g.testCases, 'test case')}, ${some(g.scenarios, 'scenario')}, ${some(g.requirements, 'requirement')}`}</td><td>{g.createdBy}<Text size="xs" c="var(--sc-muted)">{fmtTime(g.createdAt)}</Text></td></tr>))}</tbody></table></div>}
        </section>
      </>}
      <NameDialog opened={naming} onClose={() => setNaming(false)} title="New project" label="Project name" hint="Usually the system you test, like Leave portal" okLabel="Create project" max={200} onOk={async (n) => { await createProject(n); setNaming(false); }} />
    </div>
  );
}
