import { Group, Modal, Radio, Select, Text, TextInput } from '@mantine/core';
import { useEffect, useState, type FormEvent, type ReactNode } from 'react';
import { messageOf } from '../api/client';
import { useSession } from '../api/session';
import type { Outcome, TestCase } from '../api/testManagement';
import { FormError } from '../components/Dialogs';
import { GoButton, SoftButton } from '../components/Soft';
import { ORDER, OUTCOME, priorityLevel, type Stats } from './model';

const dot = (o: Outcome) => `var(--sc-${OUTCOME[o].tone}-dot)`;

export function OutcomeBadge({ o }: { o: Outcome }) {
  const s = OUTCOME[o] ?? OUTCOME.NOT_RUN;
  return <span className="sc-badge" style={{ background: `var(--sc-${s.tone}-bg)`, color: `var(--sc-${s.tone})` }}><span aria-hidden style={{ background: `var(--sc-${s.tone}-dot)` }} />{s.label}</span>;
}

/** Priority as signal bars; a value we don't know shows as text. */
export function Priority({ text }: { text?: string | null }) {
  const level = priorityLevel(text);
  if (!text) return null;
  return <span style={{ display: 'inline-flex', alignItems: 'center', gap: 8 }}>{level > 0 && <span className="sc-bars" aria-hidden>{[1, 2, 3, 4].map((i) => <i key={i} className={i <= level ? 'on' : undefined} />)}</span>}{text}</span>;
}

const spoken = (st: Stats) => ORDER.filter((k) => st.c[k]).map((k) => `${st.c[k]} ${OUTCOME[k].label.toLowerCase()}`).join(', ') || 'No test cases';

/** One bar, a segment per outcome, sized by count. */
export function OutcomeBar({ st, height = 12 }: { st: Stats; height?: number }) {
  return (
    <div className="sc-soft-in" role="img" aria-label={spoken(st)} style={{ display: 'flex', gap: 2, padding: 4, borderRadius: 999, minWidth: 80 }}>
      {st.total === 0 ? <span style={{ height, flex: 1 }} /> : ORDER.filter((k) => st.c[k]).map((k) => <span key={k} title={`${OUTCOME[k].label}: ${st.c[k]}`} style={{ flex: st.c[k], height, borderRadius: 999, background: dot(k) }} />)}
    </div>
  );
}

/** Run %, a tile per outcome and a strip. With `cases` the tiles filter and each strip segment opens its test case. */
export function RunPanel({ st, cases, outcome, onOutcome, onOpen }: { st: Stats; cases?: TestCase[]; outcome?: Outcome | null; onOutcome?: (o: Outcome | null) => void; onOpen?: (n: number) => void }) {
  return (
    <section className="sc-soft" aria-label="Run progress" style={{ padding: 'clamp(16px, 3vw, 24px)', display: 'grid', gap: 18 }}>
      <div style={{ display: 'flex', flexWrap: 'wrap', gap: '18px 30px', alignItems: 'center' }}>
        <div style={{ flex: '0 1 190px' }}>
          <div className="sc-h" style={{ fontSize: 38, fontWeight: 700, lineHeight: 1 }}>{st.runPct}<span style={{ fontSize: 18 }}>% run</span></div>
          <Text size="sm" c="var(--sc-muted)" mt={6}>{st.run} of {st.total} executed{st.run ? `, ${st.passPct}% passed` : ''}</Text>
        </div>
        <div style={{ flex: '1 1 420px', display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(104px, 1fr))', gap: 12 }}>
          {ORDER.map((k) => {
            const inner: ReactNode = <><b className="sc-h" style={{ fontSize: 22, color: `var(--sc-${OUTCOME[k].tone})` }}>{st.c[k]}</b><span style={{ fontSize: 13 }}>{OUTCOME[k].label}</span></>;
            return onOutcome
              ? <button key={k} type="button" className="sc-soft-btn sc-tile" aria-pressed={outcome === k} title={`Show ${OUTCOME[k].label.toLowerCase()} test cases`} onClick={() => onOutcome(outcome === k ? null : k)}>{inner}</button>
              : <div key={k} className="sc-well sc-tile">{inner}</div>;
          })}
        </div>
      </div>
      {cases && onOpen ? cases.length > 0 && (
        <div>
          <div className="sc-strip" role="group" aria-label="Test cases by outcome">
            {cases.map((t) => <button key={t.number} type="button" style={{ background: dot(t.status) }} title={`${t.number}. ${t.title} (${OUTCOME[t.status].label})`} aria-label={`${t.number}. ${t.title}, ${OUTCOME[t.status].label}`} onClick={() => onOpen(t.number)} />)}
          </div>
          {cases.length > 1 && <Group justify="space-between" mt={6}><Text size="xs" c="var(--sc-muted)">Test {cases[0].number}</Text><Text size="xs" c="var(--sc-muted)">Test {cases[cases.length - 1].number}</Text></Group>}
        </div>
      ) : <OutcomeBar st={st} />}
    </section>
  );
}

/** A ring with a slice per outcome, the total in the middle and the count on each slice that has room for it. */
function Donut({ st }: { st: Stats }) {
  const r = 84, w = 40, round = 2 * Math.PI * r;
  const present = ORDER.filter((k) => st.c[k]);
  const gap = present.length > 1 ? 2 : 0;
  let at = 0;
  const slices = present.map((k) => { const len = (round * st.c[k]) / st.total, from = at; at += len; return { k, len, from }; });
  return (
    <svg viewBox="0 0 240 240" role="img" aria-label={`${st.total} test cases: ${spoken(st)}`} style={{ width: 'min(260px, 100%)', display: 'block', margin: '0 auto' }}>
      <g transform="rotate(-90 120 120)">
        {!st.total && <circle cx={120} cy={120} r={r} fill="none" stroke="var(--sc-line)" strokeWidth={w} />}
        {slices.map(({ k, len, from }) => <circle key={k} cx={120} cy={120} r={r} fill="none" stroke={dot(k)} strokeWidth={w} strokeDasharray={`${Math.max(0, len - gap)} ${round}`} strokeDashoffset={-from}>
          <title>{`${OUTCOME[k].label}: ${st.c[k]} of ${st.total} (${Math.round((st.c[k] * 100) / st.total)}%)`}</title></circle>)}
      </g>
      {slices.filter(({ k }) => st.c[k] / st.total >= 0.05).map(({ k, len, from }) => {
        const mid = ((from + len / 2) / round) * 2 * Math.PI - Math.PI / 2, x = 120 + r * Math.cos(mid), y = 120 + r * Math.sin(mid);
        // on a plain disc, so the number is readable on every colour
        return <g key={k}><circle cx={x} cy={y} r={14} fill="var(--sc-surface)" /><text x={x} y={y} textAnchor="middle" dominantBaseline="central" fontSize={13} fontWeight={700} fill="var(--sc-ink)">{st.c[k]}</text></g>;
      })}
      <text x={120} y={120} textAnchor="middle" dominantBaseline="central" fontSize={34} fontWeight={700} fill="var(--sc-ink)" className="sc-h">{st.total}</text>
    </svg>
  );
}

function Legend({ st }: { st: Stats }) {
  const keys = ORDER.filter((k) => st.c[k]);
  return <Group justify="center" gap="8px 18px" mt={18}>{(keys.length ? keys : (['NOT_RUN'] as Outcome[])).map((k) => <span key={k} style={{ display: 'inline-flex', alignItems: 'center', gap: 7, fontSize: 14 }}><span aria-hidden style={{ width: 11, height: 11, borderRadius: 4, background: dot(k) }} />{OUTCOME[k].label}</span>)}</Group>;
}

export function Charts({ name, st, children }: { name: string; st: Stats; children?: ReactNode }) {
  const pct = (n: number) => (st.total ? `${Math.round((n * 100) / st.total)}%` : '–');
  return (
    <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(min(320px, 100%), 1fr))', gap: 24 }}>
      <section className="sc-soft" aria-label="Chart" style={{ padding: 'clamp(16px, 3vw, 24px)' }}><h2 className="sc-h" style={{ margin: '0 0 16px', fontSize: 19, overflowWrap: 'anywhere' }}>{name}</h2><Donut st={st} /><Legend st={st} /></section>
      <section className="sc-soft" aria-label="Outcome summary" style={{ padding: 'clamp(16px, 3vw, 24px)' }}>
        <h2 className="sc-h" style={{ margin: '0 0 12px', fontSize: 19 }}>Outcome summary</h2>
        <table className="sc-grid" style={{ width: '100%' }}>
          <thead><tr><th>Outcome</th><th className="r">Test cases</th><th className="r">% of total</th></tr></thead>
          <tbody>{ORDER.map((k) => <tr key={k}><td><OutcomeBadge o={k} /></td><td className="r">{st.c[k]}</td><td className="r">{pct(st.c[k])}</td></tr>)}</tbody>
          <tfoot><tr><td><b>Total</b></td><td className="r"><b>{st.total}</b></td><td className="r">{st.total ? '100%' : '–'}</td></tr></tfoot>
        </table>
        <Group grow mt={18} gap={14}>
          <div className="sc-well" style={{ padding: '12px 16px' }}><span className="sc-eyebrow">Run</span><div className="sc-h" style={{ fontSize: 26, fontWeight: 700 }}>{st.runPct}%</div><Text size="xs" c="var(--sc-muted)">{st.run} of {st.total} executed</Text></div>
          <div className="sc-well" style={{ padding: '12px 16px' }}><span className="sc-eyebrow">Pass rate</span><div className="sc-h" style={{ fontSize: 26, fontWeight: 700 }}>{st.run ? `${st.passPct}%` : '–'}</div><Text size="xs" c="var(--sc-muted)">{st.c.PASS} passed of {st.run} run</Text></div>
        </Group>
      </section>
      {children}
    </div>
  );
}

/** Asks which project something goes in: one you have, or a new one. With askName it asks for a suite name too. */
export function PlaceDialog({ opened, onClose, title, text, okLabel, askName, exclude, onOk }: {
  opened: boolean; onClose: () => void; title: string; text?: string; okLabel: string; askName?: boolean; exclude?: string; onOk: (place: { projectId: string; name: string }) => Promise<void>;
}) {
  const { projects, project, createProject } = useSession();
  const options = projects.filter((p) => p.id !== exclude);
  const [name, setName] = useState('');
  const [mode, setMode] = useState('have');
  const [chosen, setChosen] = useState<string | null>(null);
  const [newName, setNewName] = useState('');
  const [error, setError] = useState<string>();
  const [busy, setBusy] = useState(false);
  useEffect(() => {
    if (!opened) return;
    setName(''); setNewName(''); setError(undefined);
    setMode(options.length ? 'have' : 'new');
    setChosen(options.find((p) => p.id === project?.id)?.id ?? options[0]?.id ?? null);
  }, [opened]);
  const submit = async (e: FormEvent) => {
    e.preventDefault();
    if (askName && !name.trim()) { setError('Give the suite a name.'); return; }
    if (mode === 'new' && !newName.trim()) { setError('Give the new project a name.'); return; }
    if (mode === 'have' && !chosen) { setError('Choose a project.'); return; }
    setBusy(true);
    setError(undefined);
    try {
      let projectId = chosen!;
      if (mode === 'new') {
        projectId = (await createProject(newName.trim())).id;
        setMode('have'); setChosen(projectId); // if the next part fails, trying again doesn't make the project twice
      }
      await onOk({ projectId, name: name.trim() });
    } catch (err) { setError(messageOf(err)); } finally { setBusy(false); }
  };
  return (
    <Modal opened={opened} onClose={onClose} title={title}>
      <form onSubmit={submit} noValidate style={{ display: 'grid', gap: 18 }}>
        {text && <Text c="var(--sc-ink-2)" style={{ overflowWrap: 'anywhere' }}>{text}</Text>}
        {askName && <TextInput label="Suite name" maxLength={200} value={name} data-autofocus onChange={(e) => setName(e.currentTarget.value)} />}
        <Radio.Group aria-label="Project" value={mode} onChange={setMode}>
          <div style={{ display: 'grid', gap: 12 }}>
            {options.length > 0 && <><Radio value="have" label="A project I have" /><Select aria-label="Project to use" ml={32} searchable allowDeselect={false} value={chosen} data={options.map((p) => ({ value: p.id, label: p.name }))} onChange={(v) => { setChosen(v); setMode('have'); }} /></>}
            <Radio value="new" label="A new project" /><TextInput aria-label="New project name" ml={32} maxLength={200} placeholder="Project name" value={newName} onFocus={() => setMode('new')} onChange={(e) => setNewName(e.currentTarget.value)} />
          </div>
        </Radio.Group>
        <FormError>{error}</FormError>
        <Group justify="flex-end" gap={12}><SoftButton onClick={onClose}>Cancel</SoftButton><GoButton type="submit" disabled={busy}>{okLabel}</GoButton></Group>
      </form>
    </Modal>
  );
}
