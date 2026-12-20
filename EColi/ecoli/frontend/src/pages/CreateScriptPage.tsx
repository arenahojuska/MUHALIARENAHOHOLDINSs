import { Group, Text, UnstyledButton } from '@mantine/core';
import { Dropzone } from '@mantine/dropzone';
import { IconPencil, IconFileUpload, IconBraces, IconArrowRight, IconArrowLeft, IconCheck, IconUpload } from '@tabler/icons-react';
import { useEffect, useState, type ReactNode } from 'react';
import { automation } from '../api/automation';
import { messageOf } from '../api/client';
import { useSession } from '../api/session';
import { FormError } from '../components/Dialogs';
import { useNewScript } from '../components/NewScriptMenu';
import { Link, Navigate, useNavigate } from 'react-router-dom';
import { GoButton, Pill, SoftIcon } from '../components/Soft';

function Option({ icon, tone, title, text, tag, children, primary, disabled }: { icon: ReactNode; tone: string; title: string; text: string; tag: ReactNode; children: ReactNode; primary?: boolean; disabled?: boolean }) {
  return (
    <section className={`sc-soft${primary ? ' sc-selected' : ''}`} aria-disabled={disabled || undefined}
      style={{ padding: 'clamp(20px, 3vw, 28px)', display: 'flex', flexDirection: 'column', gap: 18 }}>
      <Group justify="space-between" align="flex-start">
        <SoftIcon size={58} tone={tone}>{icon}</SoftIcon>
        {tag}
      </Group>
      <div>
        <h2 className="sc-h" style={{ margin: 0, fontSize: 22 }}>{title}</h2>
        <Text c="var(--sc-ink-2)" mt={8} lh={1.6}>{text}</Text>
      </div>
      <div style={{ marginTop: 'auto' }}>{children}</div>
    </section>
  );
}

const MAX = 20 * 1024 ** 2;

function Drop({ accept, title, hint, disabled, onFile, onReject }: { accept: string[]; title: string; hint: string; disabled?: boolean; onFile?: (f: File) => void; onReject?: (why: string) => void }) {
  return (
    <Dropzone onDrop={(files) => files[0] && onFile?.(files[0])} multiple={false}
      onReject={(bad) => onReject?.(bad.length > 1 ? 'Choose one report at a time.' : bad[0].file.size > MAX ? `${bad[0].file.name} is bigger than 20 MB.` : `${bad[0].file.name} isn't a report. Use the PDF, JSON or HTML file from TestFlow Report Steps.`)}
      accept={accept} maxSize={MAX} disabled={disabled} radius="lg" className="sc-soft-in"
      style={{ border: '2px dashed var(--sc-line-strong)', background: 'var(--sc-soft-in)', cursor: disabled ? 'not-allowed' : 'pointer' }}>
      <Group justify="center" gap={8} wrap="nowrap"><IconUpload size={18} color="var(--sc-blue-ink)" /><Text fw={600} size="sm">{title}</Text></Group>
      <Text ta="center" size="xs" c="var(--sc-muted)" mt={4}>{hint}</Text>
    </Dropzone>
  );
}

/** "How do you want to create your first script?" – after naming a project, when it has no scripts, and from "+ New script". */
export function CreateScriptPage() {
  const nav = useNavigate();
  const { project } = useSession();
  const { ask, dialog } = useNewScript();
  const [first, setFirst] = useState(false);
  const [reading, setReading] = useState<string | null>(null);
  const [error, setError] = useState<string>();
  const projectId = project?.id;
  useEffect(() => {
    if (!projectId) return;
    let live = true;
    // only decides the wording, so a failure here can stay quiet
    automation.scripts(projectId).then((l) => { if (live) setFirst(l.length === 0); }).catch(() => {});
    return () => { live = false; };
  }, [projectId]);
  if (!project) return <Navigate to="/scripts" replace />;

  const upload = async (file: File) => {
    setError(undefined);
    setReading(file.name);
    try {
      const job = await automation.importReport(project.id, file);
      nav(`/import/${job.id}`);
    } catch (e) { setError(messageOf(e)); setReading(null); }
  };
  return (
    <div style={{ maxWidth: 1180, margin: '0 auto', display: 'flex', flexDirection: 'column', gap: 30 }}>
      <Group gap={10} aria-label="Progress">
        <Pill tone="pass" outline={false} icon={<IconCheck size={13} />}>Project: {project.name}</Pill>
        <span aria-hidden style={{ width: 32, height: 2, background: 'var(--sc-line-strong)' }} />
        <Pill tone="cat-mouse" outline={false}>2 · Create {first ? 'your first' : 'a'} script</Pill>
      </Group>
      <div>
        <h1 className="sc-h" style={{ margin: 0, fontSize: 'clamp(28px, 4vw, 40px)', letterSpacing: '-.02em', lineHeight: 1.15 }}>How do you want to create {first ? 'your first' : 'your'} script?</h1>
        <Text size="lg" c="var(--sc-ink-2)" mt={10}>Every script works the same afterwards – edit, run and report on it, whichever way you start.</Text>
      </div>
      <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(min(300px, 100%), 1fr))', gap: 26 }}>
        <Option primary tag={<Pill tone="cat-mouse">DEFAULT</Pill>} icon={<IconPencil size={26} />} tone="blue" title="Write it myself"
          text="Build the script step by step: choose what to do, then how to find the element. Full control over every action.">
          <GoButton size="lg" style={{ width: '100%' }} onClick={ask} autoFocus>Start an empty script <IconArrowRight size={18} /></GoButton>
        </Option>
        <Option tag={<Pill tone="cat-forms">UI SCRIPT</Pill>} icon={<IconFileUpload size={26} />} tone="cat-forms" title="Upload a report"
          text="Recorded the flow with TestFlow Report Steps? Upload its report and review the script before saving.">
          <Drop accept={['application/pdf', 'application/json', 'text/html']} disabled={!!reading} onFile={upload} onReject={setError}
            title={reading ? `Uploading ${reading}…` : 'Drop the report or browse'} hint="PDF, JSON or HTML · up to 20 MB" />
          {error && <div style={{ marginTop: 12 }}><FormError>{error}</FormError></div>}
          <Text size="xs" c="var(--sc-muted)" mt={10}>Each page becomes a step. <Link className="sc-link" style={{ fontSize: 13 }} to="/import/new">Choose other options</Link></Text>
        </Option>
        <Option disabled tag={<Pill tone="none">COMING SOON</Pill>} icon={<IconBraces size={26} />} tone="cat-api" title="Upload an API file"
          text="Upload your API description and choose the endpoints. Requests, checks and data are created for you.">
          <Drop disabled accept={['application/json', 'application/x-yaml', 'text/yaml']} title="Not available yet" hint="OpenAPI / Swagger JSON or YAML, Postman" />
        </Option>
      </div>
      {dialog}
      <Group justify="space-between">
        <UnstyledButton onClick={() => nav(-1)} className="sc-link" style={{ display: 'inline-flex', alignItems: 'center', gap: 6 }}><IconArrowLeft size={16} />Back</UnstyledButton>
        <UnstyledButton onClick={() => nav('/scripts')} c="var(--sc-muted)" fw={600}>Skip – I'll decide later</UnstyledButton>
      </Group>
    </div>
  );
}
