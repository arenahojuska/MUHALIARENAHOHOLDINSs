import { Checkbox, Group, Radio, Skeleton, Text, TextInput } from '@mantine/core';
import { Dropzone } from '@mantine/dropzone';
import { notifications } from '@mantine/notifications';
import { IconCheck, IconChevronDown, IconChevronUp, IconFileUpload, IconLoader2, IconPencil, IconUpload } from '@tabler/icons-react';
import { useEffect, useMemo, useState } from 'react';
import { useNavigate, useParams } from 'react-router-dom';
import { automation } from '../api/automation';
import { messageOf, problemsOf } from '../api/client';
import type { ImportOptions, RawAction, RawBankItem, RawCatalog, RawImport, RawImportDraft, RawImportItem, RawImportStep, RawStep } from '../api/raw';
import { useSession } from '../api/session';
import { ConfirmDialog, FormError } from '../components/Dialogs';
import { GoButton, PageHeader, Pill, SoftButton } from '../components/Soft';
import { UnsavedGuard } from '../components/UnsavedGuard';
import { ActionCard } from '../editor/ActionCard';
import type { EditorContext } from '../editor/fields';
import { actionErrors, newActionId, problemLine, typeOf, type FieldErrors } from '../editor/model';
import { sentence } from '../editor/sentence';

const some = (n: number, one: string, many = `${one}s`) => `${n} ${n === 1 ? one : many}`;
const MAX = 20 * 1024 ** 2;
const KIND: Record<RawImportItem['kind'], { label: string; tone: string }> = {
  action: { label: 'Action', tone: 'pass' }, review: { label: 'Needs review', tone: 'warn' }, suggested: { label: 'Suggested check', tone: 'cat-mouse' }, skipped: { label: 'Skipped', tone: 'none' },
};

/* ---------- choose the file and the options ---------- */

function Upload({ projectId, scriptId, onStarted }: { projectId: string; scriptId: string | null; onStarted: (j: RawImport) => void }) {
  const [file, setFile] = useState<File | null>(null);
  const [o, setO] = useState<ImportOptions>({ oneStep: false, requestData: false, objectBank: false, suggestChecks: false });
  const [error, setError] = useState<string>();
  const [busy, setBusy] = useState(false);
  const start = async () => {
    if (!file) { setError('Choose the report file first.'); return; }
    setBusy(true);
    setError(undefined);
    try { onStarted(await automation.importReport(projectId, file, o, scriptId)); } catch (e) { setError(messageOf(e)); setBusy(false); }
  };
  const box = (key: keyof ImportOptions, label: string, description: string) => <Checkbox label={label} description={description} checked={o[key]} onChange={(e) => setO({ ...o, [key]: e.currentTarget.checked })} />;
  return (
    <section className="sc-soft" aria-label="Upload the report" style={{ padding: 'clamp(18px, 3vw, 28px)', display: 'grid', gap: 24 }}>
      <Dropzone onDrop={(f) => { setFile(f[0] ?? null); setError(undefined); }} multiple={false} maxSize={MAX} accept={['application/pdf', 'application/json', 'text/html']} radius="lg" className="sc-soft-in"
        onReject={(bad) => setError(bad[0].file.size > MAX ? `${bad[0].file.name} is bigger than 20 MB.` : `${bad[0].file.name} isn't a report. Use the PDF, JSON or HTML file from TestFlow Report Steps.`)}
        style={{ border: '2px dashed var(--sc-line-strong)', background: 'var(--sc-soft-in)', padding: 28 }}>
        <Group justify="center" gap={8}><IconUpload size={18} color="var(--sc-blue-ink)" /><Text fw={600} style={{ overflowWrap: 'anywhere' }}>{file ? file.name : 'Drop the report or browse'}</Text></Group>
        <Text ta="center" size="sm" c="var(--sc-muted)" mt={4}>{file ? 'Choose another file to change it' : 'PDF, JSON or HTML · up to 20 MB and 60 pages'}</Text>
      </Dropzone>
      <Radio.Group label="Steps" value={o.oneStep ? 'one' : 'page'} onChange={(v) => setO({ ...o, oneStep: v === 'one' })}>
        <div style={{ display: 'grid', gap: 12, marginTop: 10 }}>
          <Radio value="page" label="One step per page" description="Each page in the report becomes a step, named after the page." />
          <Radio value="one" label="Everything in one step" description="All the actions go into a single step." />
        </div>
      </Radio.Group>
      <div style={{ display: 'grid', gap: 14 }}>
        <span className="sc-label">Options</span>
        {box('requestData', 'Turn typed values into Request Data', 'Each typed or chosen value becomes a data column that the action uses.')}
        {box('objectBank', 'Save locators to the Object Bank', 'Each XPath becomes a named item. An item with the same locator is used again.')}
        {box('suggestChecks', 'Suggest checks', 'Egoli may suggest a few checks. They are shown unticked, each with its reason.')}
      </div>
      <FormError>{error}</FormError>
      <Group justify="flex-end"><GoButton size="lg" disabled={busy} onClick={start}>{busy ? 'Uploading…' : 'Read the report'}</GoButton></Group>
    </section>
  );
}

/* ---------- reading ---------- */

function Reading({ job }: { job: RawImport }) {
  return (
    <section className="sc-soft" aria-label="Reading the report" style={{ padding: 'clamp(18px, 3vw, 28px)' }}>
      <h2 className="sc-h" style={{ margin: 0, fontSize: 19, overflowWrap: 'anywhere' }}>{job.fileName}</h2>
      <ol aria-live="polite" style={{ listStyle: 'none', margin: '16px 0 0', padding: 0, display: 'grid', gap: 10 }}>
        {job.done.map((t) => <li key={t} style={{ display: 'flex', gap: 10, alignItems: 'center' }}><IconCheck size={18} color="var(--sc-pass)" />{t}</li>)}
        {job.status === 'RUNNING' && <li style={{ display: 'flex', gap: 10, alignItems: 'center', fontWeight: 600 }}><IconLoader2 size={18} className="sc-spin" color="var(--sc-blue)" />{job.stage}</li>}
      </ol>
    </section>
  );
}

/* ---------- review ---------- */

function Row({ it, n, last, open, ctx, errors, onOpen, onInclude, onMove, onAction, onDelete, onCopy }: {
  it: RawImportItem; n: number; last: boolean; open: boolean; ctx: EditorContext; errors: FieldErrors; onOpen: () => void; onInclude: (v: boolean) => void; onMove: (by: number) => void;
  onAction: (a: RawAction) => void; onDelete: () => void; onCopy: () => void;
}) {
  const a = it.action ?? null;
  const name = it.reportStep != null ? `report step ${it.reportStep}` : 'the added action';
  const note = it.reason ?? it.warning;
  const selector = a?.locator ? (a.locator.type === 'object_bank' ? ctx.bank.find((b) => b.id === a.locator?.bankId)?.describe : a.locator.value) : null;
  return (
    <div role="listitem" data-kind={it.kind} className="sc-result" style={{ padding: '14px 0' }}>
      <div style={{ display: 'flex', alignItems: 'flex-start', gap: 12, flexWrap: 'wrap' }}>
        <Checkbox mt={4} aria-label={`Include ${name}`} disabled={!a} checked={!!a && it.include} onChange={(e) => onInclude(e.currentTarget.checked)} />
        <Text size="sm" c="var(--sc-muted)" fw={600} w={38} pt={3}>{it.reportStep != null ? `#${it.reportStep}` : '+'}</Text>
        <div style={{ flex: '1 1 220px', minWidth: 0 }}>
          <Text fw={700}>{a ? typeOf(a, ctx.catalog)?.name ?? 'Choose an action' : KIND[it.kind].label}</Text>
          {a && <Text size="sm" fs="italic" c="var(--sc-ink-2)" style={{ overflowWrap: 'anywhere' }}>{sentence(a, ctx.catalog, ctx.step, ctx.bank)}</Text>}
          {selector && <code className="sc-chip" style={{ marginTop: 6 }}>{selector}</code>}
          {note && <Text size="sm" mt={6} c={it.kind === 'review' ? 'var(--sc-warn)' : 'var(--sc-ink-2)'}>{it.kind === 'suggested' ? `Suggested: ${note}` : note}</Text>}
          {it.kind !== 'action' && it.reportText && <details style={{ marginTop: 6 }}><summary className="sc-link" style={{ cursor: 'pointer' }}>What the report says</summary><pre className="sc-mono" style={{ fontSize: 12.5, whiteSpace: 'pre-wrap', overflowWrap: 'anywhere' }}>{it.reportText}</pre></details>}
        </div>
        {it.kind !== 'action' && <Pill tone={KIND[it.kind].tone} outline={false}>{KIND[it.kind].label}</Pill>}
        <Group gap={2} wrap="nowrap">
          <button type="button" className="sc-icon-btn" aria-label={`Move up ${name}`} disabled={n === 0} style={{ opacity: n === 0 ? 0.35 : 1 }} onClick={() => onMove(-1)}><IconChevronUp size={17} /></button>
          <button type="button" className="sc-icon-btn" aria-label={`Move down ${name}`} disabled={last} style={{ opacity: last ? 0.35 : 1 }} onClick={() => onMove(1)}><IconChevronDown size={17} /></button>
          {a && <button type="button" className="sc-icon-btn" aria-label={`Edit ${name}`} aria-expanded={open} onClick={onOpen}><IconPencil size={17} /></button>}
        </Group>
      </div>
      {open && a && <div style={{ marginTop: 14 }}><ActionCard a={a} n={1} count={1} open ctx={ctx} errors={errors} onOpen={onOpen} onChange={onAction} alone
        onOp={(op) => { if (op === 'delete') onDelete(); else if (op === 'duplicate') onCopy(); else if (op === 'disable') onAction({ ...a, enabled: !a.enabled }); }} /></div>}
    </div>
  );
}

/** The report doesn't say everything: what it leaves out gets the same default the server gives it, so nothing looks empty. */
function withDefaults(d: RawImportDraft, catalog: RawCatalog): RawImportDraft {
  const fill = (a: RawAction): RawAction => {
    const missing = (typeOf(a, catalog)?.fields ?? []).filter((f) => a.fields[f.key] == null && f.defaultValue != null);
    return missing.length ? { ...a, fields: { ...a.fields, ...Object.fromEntries(missing.map((f) => [f.key, f.defaultValue])) } } : a;
  };
  return { ...d, steps: d.steps.map((s) => ({ ...s, items: s.items.map((i) => (i.action ? { ...i, action: fill(i.action) } : i)) })) };
}

function Review({ job, catalog, bank, target, reloadBank, onCancel }: { job: RawImport; catalog: RawCatalog; bank: RawBankItem[]; target: string | null; reloadBank: () => Promise<void>; onCancel: () => Promise<void> }) {
  const nav = useNavigate();
  const { unsaved } = useSession();
  const [first] = useState(() => withDefaults(job.draft!, catalog));
  const [d, setD] = useState(first);
  const [open, setOpen] = useState<string | null>(null);
  const [errors, setErrors] = useState<string[]>([]);
  const [checked, setChecked] = useState(false);
  const [busy, setBusy] = useState(false);
  const [ask, setAsk] = useState(false);

  const setItems = (key: string, change: (items: RawImportItem[]) => RawImportItem[]) => setD((x) => ({ ...x, steps: x.steps.map((s) => (s.key === key ? { ...s, items: change(s.items) } : s)) }));
  const put = (key: string, id: string, p: Partial<RawImportItem>) => setItems(key, (l) => l.map((i) => (i.id === id ? { ...i, ...p } : i)));
  const all = d.steps.flatMap((s) => s.items);
  const of = (k: RawImportItem['kind']) => all.filter((i) => i.kind === k).length;
  const ticked = all.filter((i) => i.include && i.action).length;
  const summary = [`${some(new Set(all.filter((i) => i.reportStep != null).map((i) => i.reportStep)).size, 'report step')} → ${some(of('action'), 'action')}`, `${of('skipped')} skipped`,
    some(of('review'), 'needs review', 'need review'), of('suggested') ? some(of('suggested'), 'suggested check') : '', `${ticked} ticked`].filter(Boolean).join(' · ');

  /** "Test locator" first does every ticked action before this one, from the first step. */
  const test = (a: RawAction, field?: string) => {
    const before: RawAction[] = [];
    for (const s of d.steps) for (const i of s.items) {
      if (!i.action || (!i.include && i.action.id !== a.id)) continue;
      before.push(i.action);
      if (i.action.id === a.id) {
        const step: RawStep = { id: 'import', name: s.name, enabled: true, setup: false, stopOnFailure: false, browser: { type: 'chromium', width: 1280, height: 800, headless: true, options: {} }, actions: before };
        return automation.testImportLocator(job.id, step, before.length - 1, field);
      }
    }
    return Promise.reject(new Error('This action is no longer in the list.'));
  };
  const contextOf = (s: RawImportStep): EditorContext => ({
    scriptId: '', projectId: job.projectId, catalog, bank, files: [], reloadBank, test, variables: () => [],
    step: { id: s.key, name: s.name, actions: s.items.flatMap((i) => (i.action ? [i.action] : [])) } as unknown as RawStep,
  });

  const create = async () => {
    const wrong = [
      ...(target || d.scriptName?.trim() ? [] : ['Give the script a name.']), ...(ticked ? [] : ['Tick at least one action.']),
      ...d.steps.flatMap((s, i) => (s.name.trim() ? [] : [`Step ${i + 1}: give the step a name.`])),
      ...d.steps.flatMap((s) => s.items.filter((i) => i.include && i.action).flatMap((i) => Object.values(actionErrors(i.action!, catalog)).map((m) => `${i.reportStep != null ? `Report step ${i.reportStep}` : 'Added action'} (${typeOf(i.action!, catalog)?.name ?? 'no type'}): ${m}`))),
    ];
    setErrors(wrong);
    setChecked(true);
    if (wrong.length) { window.scrollTo({ top: 0 }); return; }
    setBusy(true);
    try {
      const r = await automation.createFromImport(job.id, d);
      unsaved.current = false;
      notifications.show({ title: target ? 'The steps were added' : 'The script is ready', message: [`Made from ${job.fileName}.`, ...r.messages].join(' '), color: 'tfblue' });
      nav(`/scripts/${r.scriptId}`);
    } catch (e) {
      const l = problemsOf(e).map(problemLine);
      setErrors(l.length ? l : [messageOf(e)]);
      window.scrollTo({ top: 0 });
      setBusy(false);
    }
  };

  return <>
    {job.banner && <div className="sc-notice" role="status">{job.banner}</div>}
    {job.notes.map((n) => <div key={n} className="sc-notice">{n}</div>)}
    {errors.length > 0 && <div className="sc-error" role="alert"><b>{some(errors.length, 'thing')} to fix first</b><ul style={{ margin: '6px 0 0', paddingLeft: 18 }}>{errors.slice(0, 12).map((m, i) => <li key={i}>{m}</li>)}</ul></div>}
    <section className="sc-soft" aria-label="Review" style={{ padding: 'clamp(18px, 3vw, 26px)', display: 'grid', gap: 14 }}>
      <Text fw={700} className="sc-h" size="lg">{summary}</Text>
      <Text size="sm" c="var(--sc-muted)" style={{ overflowWrap: 'anywhere' }}>From {job.fileName}. Untick anything you don't want. Nothing is saved until you press {target ? 'Add the steps' : 'Create script'}.</Text>
      {target ? <Text>These steps go at the end of “{target}”.</Text>
        : <TextInput label="Script name" maxLength={120} maw={520} value={d.scriptName ?? ''} onChange={(e) => { const scriptName = e.currentTarget.value; setD((x) => ({ ...x, scriptName })); }} />}
    </section>
    {d.steps.map((s, si) => {
      const ctx = contextOf(s);
      return (
        <section key={s.key} className="sc-soft" aria-label={`Step ${si + 1}`} style={{ padding: 'clamp(16px, 3vw, 24px)' }}>
          <Group gap={12} wrap="nowrap"><span className="sc-go-btn sc-chip-count" style={{ width: 32, height: 32, borderRadius: 16, fontSize: 14, flexShrink: 0 }}>{si + 1}</span>
            <TextInput aria-label={`Name of step ${si + 1}`} maxLength={120} style={{ flex: 1 }} value={s.name} onChange={(e) => { const name = e.currentTarget.value; setD((x) => ({ ...x, steps: x.steps.map((y) => (y.key === s.key ? { ...y, name } : y)) })); }} /></Group>
          {s.pageUrl && <Text size="xs" c="var(--sc-muted)" mt={8} style={{ overflowWrap: 'anywhere' }}>{s.pageUrl}</Text>}
          <div role="list" aria-label={`Actions of step ${si + 1}`} style={{ marginTop: 8 }}>
            {s.items.map((it, i) => (
              <Row key={it.id} it={it} n={i} last={i === s.items.length - 1} open={open === it.id} ctx={ctx} errors={checked && it.include && it.action ? actionErrors(it.action, catalog) : {}}
                onOpen={() => setOpen(open === it.id ? null : it.id)} onInclude={(include) => put(s.key, it.id, { include })} onAction={(action) => put(s.key, it.id, { action })}
                onMove={(by) => setItems(s.key, (l) => { const out = [...l]; out.splice(i + by, 0, ...out.splice(i, 1)); return out; })}
                onDelete={() => { put(s.key, it.id, { include: false }); setOpen(null); }}
                onCopy={() => { const id = newActionId(); setItems(s.key, (l) => l.flatMap((x) => (x.id === it.id ? [x, { id, reportStep: null, kind: 'action', include: true, action: { ...structuredClone(x.action!), id } }] : [x]))); }} />
            ))}
          </div>
        </section>
      );
    })}
    <div className="sc-soft" style={{ position: 'sticky', bottom: 14, zIndex: 5, padding: '14px 20px', display: 'flex', flexWrap: 'wrap', alignItems: 'center', justifyContent: 'flex-end', gap: 12 }}>
      <Text size="sm" c="var(--sc-ink-2)" style={{ flex: '1 1 200px' }}>{some(ticked, 'action')} ticked</Text>
      <SoftButton onClick={() => setAsk(true)}>Cancel</SoftButton>
      <GoButton disabled={busy} onClick={create}>{target ? 'Add the steps' : 'Create script'}</GoButton>
    </div>
    <ConfirmDialog opened={ask} onClose={() => setAsk(false)} title="Cancel the import?" text="Nothing is saved." okLabel="Cancel import" onOk={onCancel} />
    <UnsavedGuard dirty={d !== first} name={job.fileName} />
  </>;
}

/* ---------- page ---------- */

/** /import/new chooses a report; /import/<id> reads it and shows the review. */
export function ImportPage() {
  const { id = 'new' } = useParams();
  const nav = useNavigate();
  const { project, chooseProject, unsaved } = useSession();
  const [job, setJob] = useState<RawImport | null>(null);
  const [error, setError] = useState<string>();
  const [catalog, setCatalog] = useState<RawCatalog | null>(null);
  const [bank, setBank] = useState<RawBankItem[]>([]);
  const [target, setTarget] = useState<string | null>(null);
  const scriptId = job?.scriptId ?? null;
  const reloadBank = useMemo(() => async () => { if (job) setBank(await automation.objectBank(job.projectId)); }, [job?.projectId]);

  useEffect(() => {
    setJob(null);
    setError(undefined);
    if (id === 'new') return;
    let live = true, timer: ReturnType<typeof setTimeout>;
    const look = () => automation.importJob(id).then((j) => {
      if (!live) return;
      setJob(j);
      if (j.status === 'RUNNING') timer = setTimeout(look, 700);
    }).catch((e) => { if (live) setError(messageOf(e)); });
    look();
    return () => { live = false; clearTimeout(timer); };
  }, [id]);
  useEffect(() => {
    if (!job) return;
    if (job.projectId !== project?.id) chooseProject(job.projectId);
    Promise.all([automation.catalog(), automation.objectBank(job.projectId)]).then(([c, b]) => { setCatalog(c); setBank(b); }).catch((e) => setError(messageOf(e)));
  }, [job?.projectId]);
  useEffect(() => {
    if (!scriptId) { setTarget(null); return; }
    automation.script(scriptId).then((s) => { setTarget(s.name); if (s.projectId !== project?.id) chooseProject(s.projectId); }).catch((e) => setError(messageOf(e)));
  }, [scriptId]);

  const back = () => nav(scriptId ? `/scripts/${scriptId}` : '/new');
  const cancel = async () => {
    if (job) await automation.cancelImport(job.id).catch(() => {}); // already gone is fine
    unsaved.current = false;
    back();
  };
  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 24 }}>
      <PageHeader icon={<IconFileUpload size={28} />} eyebrow={`Project · ${project?.name ?? ''}`} title={job?.status === 'READY' ? 'Review before saving' : 'Import from a report'}
        sub={<Text c="var(--sc-ink-2)">{scriptId ? `The report's steps go at the end of “${target ?? '…'}”.` : 'A new script is made from a TestFlow Report Steps report.'}</Text>}
        actions={job?.status !== 'READY' && <SoftButton onClick={cancel}>{job?.status === 'RUNNING' ? 'Cancel' : 'Back'}</SoftButton>} />
      {error && <><FormError>{error}</FormError><Group><GoButton onClick={() => nav('/import/new')}>Choose a report</GoButton></Group></>}
      {!error && id === 'new' && project && <Upload projectId={project.id} scriptId={scriptId} onStarted={(j) => nav(`/import/${j.id}`, { replace: true })} />}
      {!error && id !== 'new' && !job && <Skeleton height={200} radius={22} />}
      {!error && job && job.status !== 'READY' && <Reading job={job} />}
      {!error && job?.status === 'FAILED' && <><FormError>{job.error}</FormError><Group gap={12}><Text c="var(--sc-muted)">Nothing was saved.</Text><GoButton onClick={() => nav(`/import/new${scriptId ? `?script=${scriptId}` : ''}`)}>Try again</GoButton></Group></>}
      {!error && job?.status === 'READY' && job.draft && catalog && <Review key={job.id} job={job} catalog={catalog} bank={bank} target={scriptId ? target ?? 'this script' : null} reloadBank={reloadBank} onCancel={cancel} />}
    </div>
  );
}
