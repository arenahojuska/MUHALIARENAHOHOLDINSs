import { Group, Menu, Text } from '@mantine/core';
import { IconAlertTriangle, IconChevronDown, IconDownload } from '@tabler/icons-react';
import { useState, type ReactNode } from 'react';
import type { RawGenCase, RawGeneration } from '../api/raw';
import { generations } from '../api/testManagement';
import { showError } from '../components/Dialogs';
import { Pill, PillTabs, SoftButton } from '../components/Soft';
import { FlowView } from '../design/FlowView';
import { toPng, drawFlow } from '../design/mermaid';
import { download, some } from '../tm/model';
import { ReqStatus } from '../tm/ProjectTabs';

const pad = { padding: 'clamp(16px, 3vw, 24px)', minWidth: 0 } as const;

/** The test cases of a requirement: its own links, or its scenario's when a test case has none. */
function casesOf(g: RawGeneration, id: string) {
  const inScenario = new Set(g.scenarios.filter((s) => s.requirementIds.includes(id)).map((s) => s.id));
  return g.testCases.filter((c) => c.requirementIds.includes(id) || (!c.requirementIds.length && inScenario.has(c.scenarioId)));
}
export const questionCount = (g: RawGeneration) => g.questions.length + g.testCases.filter((c) => c.notes).length;

function TableCard({ title, text, head, children, width = 700 }: { title: string; text: string; head: string[]; children: ReactNode; width?: number }) {
  return (
    <section className="sc-soft" aria-label={title} style={pad}><h2 className="sc-h" style={{ margin: 0, fontSize: 19 }}>{title}</h2><Text size="sm" c="var(--sc-muted)" mt={4} mb={12}>{text}</Text>
      <div className="sc-scroll" tabIndex={0} role="group" aria-label={`Table: ${title}`}><table className="sc-grid" style={{ minWidth: width }}><thead><tr>{head.map((h) => <th key={h}>{h}</th>)}</tr></thead><tbody>{children}</tbody></table></div></section>
  );
}

function Case({ g, c, onCase }: { g: RawGeneration; c: RawGenCase; onCase: (c: RawGenCase) => void }) {
  const auto = c.execution === 'Automation';
  const flip = async () => { try { onCase(await generations.setExecution(g.id, c.number, auto ? 'Manual' : 'Automation')); } catch (e) { showError("It wasn't changed", e); } };
  return (
    <li className="sc-soft-sm" style={{ padding: '4px 14px' }}>
      <div style={{ display: 'flex', gap: 12, alignItems: 'flex-start' }}>
        <details style={{ flex: 1, minWidth: 0 }}>
          <summary style={{ padding: '12px 0', cursor: 'pointer', overflowWrap: 'anywhere' }}><b>{c.number}. {c.title}</b> <Text span size="sm" c="var(--sc-muted)">{[c.category, c.priority, some(c.steps.length, 'step')].filter(Boolean).join(' · ')}</Text>{c.notes && <Pill tone="warn" outline={false} style={{ marginLeft: 8 }}>Question</Pill>}</summary>
          <div style={{ paddingBottom: 16, display: 'grid', gap: 10, fontSize: 14 }}>
            {c.notes && <div className="sc-notice" style={{ background: 'var(--sc-warn-bg)' }}><span><b>To ask the business analyst: </b>{c.notes}</span></div>}
            {c.preconditions && <div><b>Preconditions: </b>{c.preconditions}</div>}{c.testData && <div><b>Test data: </b>{c.testData}</div>}
            <div><b>{auto ? 'Automation' : 'Manual'}</b>{c.executionReason ? `: ${c.executionReason}` : ''}{c.requirementIds.length > 0 && <> · covers {c.requirementIds.map((r) => <span key={r} className="sc-tag" title={g.requirements.find((x) => x.id === r)?.title}>{r}</span>)}</>}</div>
            <div className="sc-scroll"><table className="sc-grid" style={{ minWidth: 480 }}><thead><tr><th style={{ width: 40 }}>#</th><th>Step</th><th>Expected result</th></tr></thead><tbody>{c.steps.map((s, i) => <tr key={i}><td>{i + 1}</td><td>{s.action}</td><td>{s.expected}</td></tr>)}</tbody></table></div>
          </div>
        </details>
        <SoftButton size="sm" style={{ margin: '8px 0', flexShrink: 0 }} aria-label={`Test ${c.number}: ${auto ? 'Automation' : 'Manual'}. Change to ${auto ? 'Manual' : 'Automation'}`} title={c.executionReason ?? undefined} onClick={flip}>{auto ? 'Automation' : 'Manual'}</SoftButton>
      </div>
    </li>
  );
}

/** Downloads. The Word document and the zip hold a picture of the flow, so it is sent first when the server has none. */
export function Downloads({ g, onPicture }: { g: RawGeneration; onPicture: () => void }) {
  const get = (what: 'all' | 'testcases' | 'traceability' | 'flow') => async () => {
    if ((what === 'all' || what === 'flow') && !g.hasFlowImage && g.flow.length) {
      try { await generations.saveFlowImage(g.id, await toPng(await drawFlow(g.flow))); onPicture(); } catch { /* the document then says where to see the diagram */ }
    }
    download(generations.downloadUrl(g.id, what));
  };
  return <Menu position="bottom-end"><Menu.Target><SoftButton icon={<IconDownload size={17} />}>Download <IconChevronDown size={16} /></SoftButton></Menu.Target><Menu.Dropdown>
    <Menu.Item onClick={get('all')}>Everything (zip)</Menu.Item><Menu.Divider /><Menu.Item onClick={get('testcases')}>Test cases (Excel)</Menu.Item><Menu.Item onClick={get('traceability')}>Traceability matrix (Excel)</Menu.Item><Menu.Item onClick={get('flow')}>Process flow (Word)</Menu.Item>
  </Menu.Dropdown></Menu>;
}

/** The finished test design: numbers, then the flow, matrix, test cases, requirements and questions. */
export function Result({ g, setG }: { g: RawGeneration; setG: (change: (g: RawGeneration) => RawGeneration) => void }) {
  const asking = questionCount(g);
  const TABS = { cases: 'Test cases', flow: 'Process flow', matrix: 'Traceability', reqs: 'Requirements', questions: `Questions (${asking})` };
  const [tab, setTab] = useState<keyof typeof TABS>('cases');
  const live = g.requirements.filter((r) => r.status !== 'Not applicable'), covered = live.filter((r) => casesOf(g, r.id).length).length;
  const pct = live.length ? Math.round((covered * 100) / live.length) : 0, updated = g.requirements.filter((r) => r.status).length;
  const tiles: [ReactNode, string, string?][] = [[g.testCases.length, 'test cases'], [g.scenarios.length, 'scenarios'], [live.length, updated ? `requirements, ${updated} updated` : 'requirements'], [`${pct}%`, `covered, ${covered} of ${live.length}`, pct === 100 ? 'pass' : 'warn'],
    [asking, 'questions to ask', asking ? 'warn' : undefined], [g.testCases.filter((c) => c.execution === 'Automation').length, 'worth automating']];
  const onCase = (c: RawGenCase) => setG((x) => ({ ...x, testCases: x.testCases.map((t) => (t.number === c.number ? { ...t, ...c } : t)) }));
  const tag = (id: string) => <span key={id} className="sc-tag" title={g.requirements.find((r) => r.id === id)?.title}>{id}</span>;
  return <>
    <section className="sc-soft" aria-label="Test design" style={{ ...pad, display: 'grid', gap: 16 }}>
      {g.summary && <Text c="var(--sc-ink-2)" maw={900}>{g.summary}</Text>}
      <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(130px, 1fr))', gap: 12 }}>{tiles.map(([v, label, tone]) => <div key={label} className="sc-well sc-tile"><b className="sc-h" style={{ fontSize: 24, color: tone ? `var(--sc-${tone})` : undefined }}>{v}</b><span style={{ fontSize: 13 }}>{label}</span></div>)}</div>
      {g.warnings.length > 0 && <ul className="sc-plain" aria-label="Worth knowing">{g.warnings.map((w) => <li key={w} style={{ display: 'flex', gap: 8 }}><IconAlertTriangle size={17} color="var(--sc-warn)" style={{ flexShrink: 0, marginTop: 2 }} /><span>{w}</span></li>)}</ul>}
    </section>
    <PillTabs label="Test design" tabs={Object.values(TABS)} value={TABS[tab]} onChange={(t) => setTab((Object.keys(TABS) as (keyof typeof TABS)[]).find((k) => TABS[k] === t)!)} />

    {tab === 'cases' && g.scenarios.map((s) => { const list = g.testCases.filter((c) => c.scenarioId === s.id); return (
      <section key={s.id} className="sc-soft" aria-label={s.name} style={pad}><h2 className="sc-h" style={{ margin: 0, fontSize: 18, overflowWrap: 'anywhere' }}>{s.name}</h2><Text size="sm" c="var(--sc-muted)" mt={4} mb={14}>{[s.id, s.priority, some(list.length, 'test case'), s.requirementIds.join(', ')].filter(Boolean).join(' · ')}</Text>
        {list.length ? <ul style={{ listStyle: 'none', margin: 0, padding: 0, display: 'grid', gap: 12 }}>{list.map((c) => <Case key={c.number} g={g} c={c} onCase={onCase} />)}</ul> : <Text c="var(--sc-muted)">No test cases for this scenario.</Text>}</section>); })}
    {tab === 'flow' && <FlowView name={g.name} title={g.processName || g.name} flow={g.flow} actors={g.actors} requirements={g.requirements} casesOf={(ids) => [...new Map(ids.flatMap((id) => casesOf(g, id)).map((c) => [c.number, c])).values()].map((c) => ({ key: String(c.number), label: `Test ${c.number}`, title: c.title }))}
      onPicture={g.hasFlowImage ? undefined : (png) => { generations.saveFlowImage(g.id, png).then(() => setG((x) => ({ ...x, hasFlowImage: true }))).catch(() => {}); }} />}
    {tab === 'matrix' && <TableCard title="Traceability matrix" text="Each requirement, the process steps it belongs to, and what tests it" head={['Requirement', 'Process steps', 'Scenarios', 'Test cases', 'Coverage']} width={860}>{g.requirements.map((r) => { const cases = casesOf(g, r.id), off = r.status === 'Not applicable'; return (
      <tr key={r.id}><td style={{ minWidth: 220 }}><ReqStatus status={r.status} note={r.changeNote} /><b>{r.id}</b> {r.title}</td><td>{g.flow.filter((s) => s.requirementIds.includes(r.id)).map((s) => <span key={s.id} className="sc-tag" title={s.label}>{s.id}</span>)}</td><td>{g.scenarios.filter((s) => s.requirementIds.includes(r.id)).map((s) => <div key={s.id}>{s.name}</div>)}</td>
        <td>{cases.map((c) => <span key={c.number} className="sc-tag" title={c.title}>Test {c.number}</span>)}</td><td>{off ? <Pill tone="none" outline={false}>Not applicable</Pill> : cases.length ? <Pill tone="pass" outline={false}>Covered</Pill> : <Pill tone="fail" outline={false}>Not covered</Pill>}</td></tr>); })}</TableCard>}
    {tab === 'reqs' && <TableCard title="Requirements found in your documents" text="New, changed and no longer applicable requirements are marked after an update" head={['ID', 'Requirement', 'Type', 'Where it comes from']}>{g.requirements.map((r) => (
      <tr key={r.id}><td><b>{r.id}</b></td><td><ReqStatus status={r.status} note={r.changeNote} /><b>{r.title}</b><Text size="sm" c="var(--sc-ink-2)">{r.description}</Text>{r.changeNote && <Text size="sm" c="var(--sc-warn)">{r.changeNote}</Text>}</td><td>{r.type}</td><td>{r.source}</td></tr>))}</TableCard>}
    {tab === 'questions' && (asking ? <TableCard title="Questions for the business analyst" text="What the documents leave out, leave unclear or contradict. Egoli didn't guess these." head={['ID', 'Kind', 'Question', 'Where', 'Requirements']} width={820}>
      {g.questions.map((q) => <tr key={q.id}><td><b>{q.id}</b></td><td>{q.kind}</td><td style={{ minWidth: 240 }}>{q.question}</td><td>{q.source}</td><td>{q.requirementIds.map(tag)}</td></tr>)}
      {g.testCases.filter((c) => c.notes).map((c) => <tr key={`t${c.number}`}><td><b>Test {c.number}</b></td><td>Test case</td><td>{c.notes}</td><td>{c.title}</td><td>{c.requirementIds.map(tag)}</td></tr>)}
    </TableCard> : <section className="sc-soft" style={pad}><Text>No open questions. The documents covered everything that was tested.</Text></section>)}
    {tab === 'cases' && !g.testCases.length && <Group><Text c="var(--sc-muted)">No test cases were written.</Text></Group>}
  </>;
}
