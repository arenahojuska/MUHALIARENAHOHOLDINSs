// What generation made for a project: its requirements, process flow, traceability matrix and source documents.
import { Group, Select, Skeleton, Text, TextInput } from '@mantine/core';
import { IconDownload, IconFileText, IconSearch } from '@tabler/icons-react';
import { useCallback, useEffect, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { ApiError, messageOf } from '../api/client';
import { projects, type Design, type DesignVersion, type Matrix, type MatrixCase, type MatrixRow } from '../api/testManagement';
import { FormError, showError } from '../components/Dialogs';
import { GoButton, Pill, SoftButton } from '../components/Soft';
import { FlowView } from '../design/FlowView';
import { download, fmtDateTime, some } from './model';

const TONE: Record<string, string> = { PASS: 'pass', FAIL: 'fail', BLOCKED: 'warn', NOT_APPLICABLE: 'none', NOT_RUN: 'run' };
const WORD: Record<string, string> = { PASS: 'Passed', FAIL: 'Failed', BLOCKED: 'Blocked', NOT_APPLICABLE: 'Not applicable', NOT_RUN: 'Not run' };
const pad = { padding: 'clamp(16px, 3vw, 24px)', minWidth: 0 } as const;

/** One requirement's status after an update: New, Changed or Not applicable. */
export function ReqStatus({ status, note }: { status?: string | null; note?: string | null }) {
  return status ? <span title={note ?? undefined}><Pill outline={false} tone={status === 'New' ? 'pass' : status === 'Changed' ? 'warn' : 'none'} style={{ margin: '0 8px 4px 0' }}>{status}</Pill></span> : null;
}

function Requirements({ v, matrix }: { v: DesignVersion; matrix: Matrix | null }) {
  const [find, setFind] = useState('');
  const rows = new Map(matrix?.rows.map((r) => [r.requirementId, r]));
  const q = find.trim().toLowerCase();
  const list = v.requirements.filter((r) => !q || [r.id, r.title, r.description, r.source].some((x) => x?.toLowerCase().includes(q)));
  return (
    <section className="sc-soft" aria-label="Requirements" style={pad}>
      <Group justify="space-between" mb={14}><h2 className="sc-h" style={{ margin: 0, fontSize: 19 }}>Requirements ({v.requirements.length})</h2><TextInput aria-label="Search requirements" placeholder="Search" leftSection={<IconSearch size={16} />} value={find} onChange={(e) => setFind(e.currentTarget.value)} /></Group>
      <div className="sc-scroll" tabIndex={0} role="group" aria-label="Table of requirements"><table className="sc-grid" style={{ minWidth: 640 }}>
        <thead><tr><th>ID</th><th>Requirement</th><th>Where it comes from</th><th className="r">Test cases</th></tr></thead>
        <tbody>{list.map((r) => {
          const n = rows.get(r.id)?.testCases.length;
          return <tr key={r.id}><td><b>{r.id}</b></td><td><ReqStatus status={r.status} note={r.changeNote} /><b>{r.title}</b><Text size="sm" c="var(--sc-ink-2)">{r.description}</Text>{r.changeNote && <Text size="sm" c="var(--sc-warn)">{r.changeNote}</Text>}</td><td>{r.source}</td>
            <td className="r">{n === 0 && r.status !== 'Not applicable' ? <Pill tone="fail" outline={false}>None</Pill> : n ?? '–'}</td></tr>;
        })}</tbody>
      </table></div>
      {!list.length && <Text c="var(--sc-muted)" mt={14}>No requirement matches “{find}”.</Text>}
    </section>
  );
}

const SHOW = [{ value: 'all', label: 'All requirements' }, { value: 'uncovered', label: 'Not covered' }, { value: 'PASS', label: 'With passed tests' }, { value: 'FAIL', label: 'With failed tests' }, { value: 'NOT_RUN', label: 'With tests not run' }];

function MatrixTable({ projectId, m }: { projectId: string; m: Matrix }) {
  const nav = useNavigate();
  const [find, setFind] = useState('');
  const [show, setShow] = useState('all');
  const q = find.trim().toLowerCase();
  const hit = (r: MatrixRow) => !q || [r.requirementId, r.title, r.description].some((x) => x?.toLowerCase().includes(q));
  const caseHit = (c: MatrixCase) => `${c.id ?? ''} ${c.title}`.toLowerCase().includes(q);
  const rows = m.rows.filter((r) => (hit(r) || r.testCases.some(caseHit)) && (show === 'all' || (show === 'uncovered' ? !r.testCases.length && !r.notApplicable : r.testCases.some((c) => c.status === show))));
  const good = m.coveragePercent === 100;
  return (
    <section className="sc-soft" aria-label="Traceability matrix" style={pad}>
      <Group justify="space-between" align="flex-start" mb={18}>
        <div><h2 className="sc-h" style={{ margin: 0, fontSize: 19 }}>Traceability matrix</h2>
          <Group gap={12} mt={10}><b className="sc-h" style={{ fontSize: 34, lineHeight: 1, color: `var(--sc-${good ? 'pass' : 'warn'})` }}>{m.coveragePercent}%</b><Text size="sm" c="var(--sc-ink-2)">covered: {m.covered} of {some(m.requirements, 'requirement')} {m.covered === 1 ? 'has' : 'have'} a test case</Text></Group></div>
        <Group gap={10}><SoftButton size="sm" icon={<IconDownload size={16} />} onClick={() => download(projects.matrixUrl(projectId, 'xlsx'))}>Excel</SoftButton><SoftButton size="sm" icon={<IconDownload size={16} />} onClick={() => download(projects.matrixUrl(projectId, 'pdf'))}>PDF</SoftButton></Group>
      </Group>
      <Group gap={12} mb={14}><TextInput style={{ flex: '1 1 220px' }} aria-label="Search the matrix" placeholder="Search requirements and test cases" leftSection={<IconSearch size={16} />} value={find} onChange={(e) => setFind(e.currentTarget.value)} />
        <Select aria-label="Show" allowDeselect={false} data={SHOW} value={show} onChange={(v) => setShow(v ?? 'all')} /></Group>
      <div className="sc-scroll" tabIndex={0} role="group" aria-label="Table of requirements and test cases"><table className="sc-grid" style={{ minWidth: 640 }}>
        <thead><tr><th style={{ width: '42%' }}>Requirement</th><th>Test cases and their latest result</th></tr></thead>
        <tbody>{rows.map((r) => {
          const missing = !r.testCases.length && !r.notApplicable;
          return <tr key={r.requirementId} style={missing ? { background: 'var(--sc-fail-bg)' } : undefined}><td><b>{r.requirementId}</b> {r.title}{r.notApplicable && <Text size="sm" c="var(--sc-muted)">Not applicable any more</Text>}</td>
            <td>{missing && <b style={{ color: 'var(--sc-fail)' }}>Not covered</b>}
              {r.testCases.filter((c) => !q || hit(r) || caseHit(c)).map((c) => <button key={`${c.suiteId}-${c.number}`} type="button" className="sc-tag" style={{ background: `var(--sc-${TONE[c.status] ?? 'run'}-bg)`, color: `var(--sc-${TONE[c.status] ?? 'run'})`, textAlign: 'left' }}
                title={`Open: ${c.title}`} aria-label={`${c.id || `Test ${c.number}`}, ${WORD[c.status] ?? c.status}: ${c.title}. Open it`} onClick={() => nav(`/test-management/suites/${c.suiteId}?case=${c.number}`)}>{c.id || `Test ${c.number}`} · {WORD[c.status] ?? c.status}</button>)}</td></tr>;
        })}</tbody>
      </table></div>
      {!rows.length && <Text c="var(--sc-muted)" mt={14}>Nothing matches. Change the search or the filter.</Text>}
    </section>
  );
}

function Source({ projectId, v }: { projectId: string; v: DesignVersion }) {
  return (
    <section className="sc-soft" aria-label="Source" style={pad}>
      <h2 className="sc-h" style={{ margin: '0 0 16px', fontSize: 19 }}>Source documents</h2>
      {v.sources.length ? <div style={{ display: 'flex', flexWrap: 'wrap', gap: 12 }}>{v.sources.map((s) => <SoftButton key={s} icon={<IconFileText size={18} />} style={{ height: 'auto', minHeight: 44, overflowWrap: 'anywhere' }} onClick={() => download(projects.sourceUrl(projectId, v.number, s))}>{s}</SoftButton>)}</div> : <Text c="var(--sc-muted)">No documents were kept{v.sourceLine ? `. It was made from: ${v.sourceLine}` : ''}.</Text>}
      <dl className="sc-facts" style={{ marginTop: 22 }}>
        <dt>Generated</dt><dd>{fmtDateTime(v.at)}{v.by ? ` by ${v.by}` : ''}</dd>
        {v.generationName && <><dt>Test design</dt><dd>{v.generationId ? <Link className="sc-link" to={`/generation/${v.generationId}`}>{v.generationName}</Link> : v.generationName}</dd></>}
        {v.model && <><dt>Model</dt><dd>{v.model}</dd></>}
        <dt>Test cases</dt><dd>{v.testCases}{v.partial ? ' (partial: generation had not finished)' : ''}</dd>
      </dl>
    </section>
  );
}

const EMPTY: Record<string, string> = {
  requirements: "This project has no requirements yet", flow: 'This project has no process flow yet', matrix: 'This project has no traceability matrix yet', source: 'This project has no source documents',
};

/** The Requirements, Process flow, Traceability and Source tabs. */
export function DesignTab({ projectId, name, tab }: { projectId: string; name: string; tab: 'requirements' | 'flow' | 'matrix' | 'source' }) {
  const nav = useNavigate();
  const [design, setDesign] = useState<Design | null>();
  const [matrix, setMatrix] = useState<Matrix | null>(null);
  const [old, setOld] = useState<DesignVersion | null>(null);
  const [error, setError] = useState<string>();
  const load = useCallback(() => {
    let live = true;
    setDesign(undefined); setError(undefined); setOld(null); setMatrix(null);
    (async () => {
      try {
        const d = await projects.design(projectId);
        const m = await projects.matrix(projectId);
        if (live) { setDesign(d); setMatrix(m); }
      } catch (e) { if (!live) return; if (e instanceof ApiError && e.status === 404) setDesign(null); else setError(messageOf(e)); }
    })();
    return () => { live = false; };
  }, [projectId]);
  useEffect(load, [load]);

  if (error) return <Group><FormError>{error}</FormError><SoftButton onClick={load}>Try again</SoftButton></Group>;
  if (design === undefined) return <Skeleton height={320} radius={22} aria-label="Loading" />;
  if (design === null) return (
    <div className="sc-dashed" style={{ padding: 'clamp(24px, 5vw, 44px)', textAlign: 'center', display: 'grid', justifyItems: 'center', gap: 12 }}>
      <h2 className="sc-h" style={{ margin: 0, fontSize: 20 }}>{EMPTY[tab]}</h2>
      <Text c="var(--sc-ink-2)" maw={560}>Let Egoli read your BRS in Test case generation and choose “Add to an existing project”, then “{name}”. Its requirements, process flow and matrix show here.</Text>
      <GoButton onClick={() => nav('/generation')}>Open Test case generation</GoButton>
    </div>
  );
  const v = old ?? design.latest;
  const pick = async (n: string | null) => {
    if (!n) return;
    if (Number(n) === design.latest.number) { setOld(null); return; }
    try { setOld(await projects.designVersion(projectId, Number(n))); } catch (e) { showError("That version didn't open", e); }
  };
  const casesOf = (ids: string[]) => [...new Map((matrix?.rows ?? []).filter((r) => ids.includes(r.requirementId)).flatMap((r) => r.testCases).map((c) => [`${c.suiteId}-${c.number}`, c])).entries()]
    .map(([key, c]) => ({ key, label: c.id || `Test ${c.number}`, title: c.title, open: () => nav(`/test-management/suites/${c.suiteId}?case=${c.number}`) }));
  const about = design.versions.find((x) => x.number === v.number);
  return (
    <div style={{ display: 'grid', gap: 20, minWidth: 0 }}>
      {tab !== 'matrix' && (design.versions.length > 1 || v.partial) && (
        <div className="sc-notice">
          <Select aria-label="Version" allowDeselect={false} w={290} maw="100%" value={String(v.number)} data={[...design.versions].sort((a, b) => b.number - a.number).map((x) => ({ value: String(x.number), label: `Version ${x.number} – ${fmtDateTime(x.at)}` }))} onChange={pick} />
          {v.partial && <Pill tone="warn">Partial</Pill>}
          <Text size="sm" style={{ flex: '1 1 260px' }}>{about?.changes || (v.number === 1 ? 'The first version.' : 'No changes noted.')}{old ? ' You are looking at an older version; the matrix and test case counts are always the latest.' : ''}</Text>
        </div>
      )}
      {tab === 'requirements' && <Requirements v={v} matrix={old ? null : matrix} />}
      {tab === 'flow' && <FlowView name={name} title={v.processName || name} flow={v.flow} actors={v.actors} requirements={v.requirements} casesOf={casesOf} pdf={(png) => projects.flowPdf(projectId, png)} />}
      {tab === 'matrix' && matrix && <MatrixTable projectId={projectId} m={matrix} />}
      {tab === 'source' && <Source projectId={projectId} v={v} />}
    </div>
  );
}
