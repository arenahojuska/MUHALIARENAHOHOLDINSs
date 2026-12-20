import { Group, Modal, TagsInput, Text, Textarea, TextInput } from '@mantine/core';
import { notifications } from '@mantine/notifications';
import { IconChevronDown, IconChevronUp, IconPlus, IconTrash } from '@tabler/icons-react';
import { useMemo, useRef, useState } from 'react';
import { messageOf } from '../api/client';
import { suites, type CaseBody, type Requirement, type Suite, type TestCase } from '../api/testManagement';
import { ConfirmDialog, FormError } from '../components/Dialogs';
import { GoButton, Pill, SoftButton } from '../components/Soft';
import { UnsavedGuard } from '../components/UnsavedGuard';
import { fmtTime, OUTCOME, requirementIds, some } from './model';

interface Step { key: number; from: number | null; action: string; expected: string }
type Draft = Omit<CaseBody, 'steps' | 'requirements' | 'sheet'> & { steps: Step[]; requirements: string[] };
let keys = 0;

/** The edit form of a test case, or an empty one for a new test case (`tc` null). */
export function CaseEditor({ suite, tc, group, requirements, onClose, onSaved }: {
  suite: Suite; tc: TestCase | null; group: { key: 'scenario' | 'sheet'; name: string } | null; requirements: Requirement[]; onClose: () => void; onSaved: (tc: TestCase, isNew: boolean) => void;
}) {
  const start = (): Draft => ({
    title: tc?.title ?? '', externalId: tc?.externalId ?? '', priority: tc?.priority ?? '', scenario: tc?.scenario ?? (group?.key === 'scenario' ? group.name : ''), preconditions: tc?.preconditions ?? '',
    testData: tc?.testData ?? '', expectedResult: tc?.expectedResult ?? '', requirements: tc ? requirementIds(tc) : [],
    steps: tc?.steps.length ? tc.steps.map((s, i) => ({ key: ++keys, from: i, action: s.action ?? '', expected: s.expected ?? '' })) : [{ key: ++keys, from: null, action: '', expected: '' }],
  });
  const [first, setFirst] = useState(start);
  const [d, setD] = useState(first);
  const [error, setError] = useState<string>();
  const [busy, setBusy] = useState(false);
  const [ask, setAsk] = useState<'discard' | number | null>(null);
  const [again, setAgain] = useState(0);
  const list = useRef<HTMLOListElement>(null);
  const dirty = d !== first;
  const next = useMemo(() => suite.testCases.reduce((m, t) => Math.max(m, t.number), 0) + 1, [suite]);
  const text = (key: 'title' | 'externalId' | 'priority' | 'scenario' | 'preconditions' | 'testData' | 'expectedResult') => ({ value: d[key] ?? '', onChange: (e: { currentTarget: { value: string } }) => { const v = e.currentTarget.value; setError(undefined); setD((x) => ({ ...x, [key]: v })); } });
  const steps = (change: (l: Step[]) => Step[]) => setD((x) => ({ ...x, steps: change(x.steps) }));
  const focusStep = (i: number) => setTimeout(() => list.current?.querySelectorAll<HTMLTextAreaElement>('textarea[data-action]')[i]?.focus(), 0);
  const close = () => (dirty ? setAsk('discard') : onClose());
  const drop = (i: number) => { steps((l) => l.filter((_, j) => j !== i)); setAsk(null); focusStep(Math.max(0, i - 1)); };
  const shots = (s: Step) => (s.from != null ? tc?.steps[s.from]?.screenshots?.length ?? 0 : 0);

  const save = async (another = false) => {
    if (!d.title.trim()) { setError('The test case needs a title.'); return; }
    setBusy(true);
    setError(undefined);
    const known = tc ? requirementIds(tc) : [];
    const links = d.requirements.map((r) => r.trim()).filter(Boolean);
    const body: CaseBody = { ...d, title: d.title.trim(), steps: d.steps.map(({ from, action, expected }) => ({ from, action, expected })), requirements: links.join() === known.join() ? null : links };
    try {
      const saved = tc ? await suites.editCase(suite.id, tc.number, body) : await suites.addCase(suite.id, { ...body, sheet: group?.key === 'sheet' ? group.name : null });
      onSaved(saved, !tc);
      notifications.show({ title: tc ? 'Saved' : 'Added', message: `Test case ${saved.number}: ${saved.title}`, color: 'tfblue' });
      if (another) { const empty = start(); setFirst(empty); setD(empty); setAgain((n) => n + 1); } else onClose();
    } catch (e) { setError(messageOf(e)); } finally { setBusy(false); }
  };

  return <>
    <Modal opened onClose={close} size={860} title={tc ? `Edit test case ${tc.number}` : 'New test case'} closeOnClickOutside={false}>
      <form key={again} onSubmit={(e) => { e.preventDefault(); save(); }} noValidate style={{ display: 'grid', gap: 18 }} onKeyDown={(e) => { if (e.key === 'Enter' && (e.ctrlKey || e.metaKey)) { e.preventDefault(); save(); } }}>
        <Text size="sm" c="var(--sc-muted)">{tc ? `${suite.name}${tc.editedBy ? ` · last edited by ${tc.editedBy}, ${fmtTime(tc.editedAt)}` : ''}` : `Test case ${next} in ${group ? `${group.name}, ` : ''}${suite.name}`}</Text>
        <Textarea label="Title" required autosize minRows={1} data-autofocus {...text('title')} />
        <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(min(200px, 100%), 1fr))', gap: 16 }}>
          <TextInput label="Test case ID" {...text('externalId')} /><TextInput label="Priority" placeholder="Critical, High, Medium or Low" {...text('priority')} /><TextInput label="Scenario" {...text('scenario')} />
        </div>
        <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(min(280px, 100%), 1fr))', gap: 16 }}>
          <Textarea label="Preconditions" autosize minRows={2} {...text('preconditions')} /><Textarea label="Test data" autosize minRows={2} {...text('testData')} />
        </div>
        {(requirements.length > 0 || d.requirements.length > 0) && <TagsInput label="Requirements it covers" description="It counts in the traceability matrix straight away" size="md" radius="md" placeholder="Choose or type an ID" value={d.requirements} clearable
          data={requirements.map((r) => r.id)} renderOption={({ option }) => <span><b>{option.value}</b> {requirements.find((r) => r.id === option.value)?.title}</span>} onChange={(v) => setD((x) => ({ ...x, requirements: v }))} />}
        <div>
          <h3 className="sc-h" style={{ margin: '0 0 10px', fontSize: 17 }}>Steps ({d.steps.length})</h3>
          <ol ref={list} style={{ listStyle: 'none', margin: 0, padding: 0, display: 'grid', gap: 14 }}>
            {d.steps.map((s, i) => {
              const old = s.from != null ? tc?.steps[s.from] : undefined;
              const set = (key: 'action' | 'expected', v: string) => steps((l) => l.map((x) => (x.key === s.key ? { ...x, [key]: v } : x)));
              const move = (by: number) => steps((l) => { const out = [...l]; out.splice(i + by, 0, ...out.splice(i, 1)); return out; });
              return (
                <li key={s.key} className="sc-soft-sm" style={{ padding: 14, display: 'grid', gridTemplateColumns: '30px minmax(0, 1fr) auto', gap: 12 }}>
                  <span className="sc-go-btn sc-chip-count" style={{ width: 28, height: 28, marginTop: 4 }}>{i + 1}</span>
                  <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(min(220px, 100%), 1fr))', gap: 12 }}>
                    <Textarea aria-label={`Step ${i + 1} action`} data-action placeholder="What the tester does" autosize minRows={1} value={s.action} onChange={(e) => set('action', e.currentTarget.value)} />
                    <Textarea aria-label={`Step ${i + 1} expected result`} placeholder="What should happen" autosize minRows={1} value={s.expected} onChange={(e) => set('expected', e.currentTarget.value)} />
                    {old && ((old.outcome && old.outcome !== 'NOT_RUN') || shots(s) > 0) && <Group gap={8}>{old.outcome && old.outcome !== 'NOT_RUN' && <Pill tone={OUTCOME[old.outcome].tone} outline={false}>{OUTCOME[old.outcome].label}</Pill>}{shots(s) > 0 && <Pill tone="none" outline={false}>{some(shots(s), 'screenshot')}</Pill>}</Group>}
                  </div>
                  <div style={{ display: 'flex', flexWrap: 'wrap', alignContent: 'flex-start', width: 34 }}>
                    <button type="button" className="sc-icon-btn" aria-label={`Move step ${i + 1} up`} disabled={i === 0} onClick={() => move(-1)}><IconChevronUp size={17} /></button>
                    <button type="button" className="sc-icon-btn" aria-label={`Move step ${i + 1} down`} disabled={i === d.steps.length - 1} onClick={() => move(1)}><IconChevronDown size={17} /></button>
                    <button type="button" className="sc-icon-btn sc-danger" aria-label={`Remove step ${i + 1}`} onClick={() => (shots(s) ? setAsk(i) : drop(i))}><IconTrash size={17} /></button>
                  </div>
                </li>
              );
            })}
          </ol>
          <SoftButton size="sm" style={{ marginTop: 14 }} icon={<IconPlus size={16} />} onClick={() => { steps((l) => [...l, { key: ++keys, from: null, action: '', expected: '' }]); focusStep(d.steps.length); }}>Add step</SoftButton>
        </div>
        <Textarea label="Expected result" description="For the whole test case; optional when the steps have their own" autosize minRows={2} {...text('expectedResult')} />
        <FormError>{error}</FormError>
        <Group justify="flex-end" gap={12}><SoftButton onClick={close}>Cancel</SoftButton>{!tc && <SoftButton disabled={busy} onClick={() => save(true)}>Add and write another</SoftButton>}<GoButton type="submit" disabled={busy}>{tc ? 'Save changes' : 'Add test case'}</GoButton></Group>
      </form>
    </Modal>
    <ConfirmDialog opened={ask === 'discard'} onClose={() => setAsk(null)} title="Discard your changes?" text="The test case stays as it was." okLabel="Discard" onOk={async () => onClose()} />
    <ConfirmDialog opened={typeof ask === 'number'} onClose={() => setAsk(null)} title={`Remove step ${Number(ask) + 1}?`} okLabel="Remove step" text={typeof ask === 'number' && d.steps[ask] ? `It has ${some(shots(d.steps[ask]), 'screenshot')}, deleted when you save.` : ''} onOk={async () => drop(ask as number)} />
    <UnsavedGuard dirty={dirty} name={d.title || 'the new test case'} />
  </>;
}
