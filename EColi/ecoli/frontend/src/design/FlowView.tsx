import { Group, Menu, Skeleton, Text } from '@mantine/core';
import { IconDownload, IconFocusCentered, IconMinus, IconPlus, IconX } from '@tabler/icons-react';
import { useCallback, useEffect, useLayoutEffect, useRef, useState, type PointerEvent, type ReactNode } from 'react';
import { messageOf } from '../api/client';
import type { FlowStep, Requirement } from '../api/testManagement';
import { FormError, showError } from '../components/Dialogs';
import { SoftButton } from '../components/Soft';
import { downloadBlob, safeName } from '../tm/model';
import { drawFlow, toPng } from './mermaid';

interface Place { x: number; y: number; k: number }
export interface LinkedCase { key: string; label: string; title: string; open?: () => void }

/** The process flow: zoom, move, fit, click a step to see its requirements and test cases, and save it as a picture. */
export function FlowView({ name, title, flow, actors, requirements, casesOf, pdf, onPicture }: {
  name: string; title: string; flow: FlowStep[]; actors: string[]; requirements: Requirement[]; casesOf: (requirementIds: string[]) => LinkedCase[];
  pdf?: (png: Blob) => Promise<Blob>; onPicture?: (png: Blob) => void;
}) {
  const [svg, setSvg] = useState<string>();
  const [error, setError] = useState<string>();
  const [chosen, setChosen] = useState<string | null>(null);
  const [at, setAt] = useState<Place>({ x: 0, y: 0, k: 1 });
  const box = useRef<HTMLDivElement>(null);
  const inner = useRef<HTMLDivElement>(null);
  const drag = useRef<{ x: number; y: number; from: Place; moved: boolean } | null>(null);
  const picture = useRef(onPicture);
  picture.current = onPicture;

  useEffect(() => {
    let live = true;
    setSvg(undefined); setError(undefined); setChosen(null);
    if (!flow.length) return;
    drawFlow(flow).then((s) => {
      if (!live) return;
      setSvg(s);
      if (picture.current) toPng(s).then((p) => live && picture.current?.(p)).catch(() => {}); // only for the Word document, which says so when it has no picture
    }).catch((e) => live && setError(`The diagram couldn't be drawn. ${messageOf(e)}`));
    return () => { live = false; };
  }, [flow]);

  const fit = useCallback(() => {
    const b = box.current, s = inner.current?.querySelector('svg');
    if (!b || !s) return;
    const w = s.viewBox.baseVal.width || 1, h = s.viewBox.baseVal.height || 1;
    const k = Math.min(1.4, (b.clientWidth - 32) / w, (b.clientHeight - 32) / h);
    setAt({ k, x: (b.clientWidth - w * k) / 2, y: (b.clientHeight - h * k) / 2 });
  }, []);
  // The picture goes in by hand: React must not put it back (and lose what's marked) on every move.
  useLayoutEffect(() => {
    if (!inner.current || !svg) return;
    inner.current.innerHTML = svg;
    const s = inner.current.querySelector('svg')!;
    s.setAttribute('width', String(s.viewBox.baseVal.width)); s.setAttribute('height', String(s.viewBox.baseVal.height));
    s.removeAttribute('role');
    inner.current.querySelectorAll<SVGGElement>('.node').forEach((n) => {
      const step = flow[Number(/-n(\d+)-/.exec(n.id)?.[1])];
      if (!step) return;
      n.dataset.step = step.id;
      n.setAttribute('role', 'button'); n.setAttribute('tabindex', '0'); n.setAttribute('aria-label', `${step.id}: ${step.label}`);
    });
    fit();
  }, [svg, flow, fit]);
  useEffect(() => { window.addEventListener('resize', fit); return () => window.removeEventListener('resize', fit); }, [fit]);
  useEffect(() => { inner.current?.querySelectorAll<SVGGElement>('.node').forEach((n) => { n.classList.toggle('is-chosen', n.dataset.step === chosen); n.setAttribute('aria-pressed', String(n.dataset.step === chosen)); }); }, [chosen, svg]);

  const zoom = useCallback((by: number, px?: number, py?: number) => setAt((a) => {
    const b = box.current!, cx = px ?? b.clientWidth / 2, cy = py ?? b.clientHeight / 2, k = Math.min(4, Math.max(0.1, a.k * by));
    return { k, x: cx - ((cx - a.x) * k) / a.k, y: cy - ((cy - a.y) * k) / a.k };
  }), []);
  useEffect(() => {
    const b = box.current;
    if (!b) return;
    // Ctrl + wheel zooms; a plain wheel keeps scrolling the page
    const wheel = (e: WheelEvent) => { if (!e.ctrlKey && !e.metaKey) return; e.preventDefault(); const r = b.getBoundingClientRect(); zoom(e.deltaY < 0 ? 1.15 : 1 / 1.15, e.clientX - r.left, e.clientY - r.top); };
    b.addEventListener('wheel', wheel, { passive: false });
    return () => b.removeEventListener('wheel', wheel);
  }, [zoom, svg]);

  const down = (e: PointerEvent) => { if (e.button === 0) drag.current = { x: e.clientX, y: e.clientY, from: at, moved: false }; };
  const move = (e: PointerEvent<HTMLDivElement>) => {
    const d = drag.current;
    if (!d) return;
    const dx = e.clientX - d.x, dy = e.clientY - d.y;
    if (!d.moved && Math.hypot(dx, dy) < 5) return;
    if (!d.moved) e.currentTarget.setPointerCapture(e.pointerId);
    d.moved = true;
    setAt({ ...d.from, x: d.from.x + dx, y: d.from.y + dy });
  };
  const stepAt = (t: EventTarget) => (t as Element).closest<SVGGElement>('.node')?.dataset.step ?? null;
  const up = (e: PointerEvent) => { const d = drag.current; drag.current = null; if (d && !d.moved) setChosen(stepAt(e.target)); };
  const key = (e: React.KeyboardEvent) => {
    const step = stepAt(e.target);
    const go: Record<string, [number, number]> = { ArrowLeft: [60, 0], ArrowRight: [-60, 0], ArrowUp: [0, 60], ArrowDown: [0, -60] };
    if (step && (e.key === 'Enter' || e.key === ' ')) { e.preventDefault(); setChosen(step); }
    else if (go[e.key]) { e.preventDefault(); setAt((a) => ({ ...a, x: a.x + go[e.key][0], y: a.y + go[e.key][1] })); }
    else if (e.key === '+' || e.key === '=') zoom(1.2); else if (e.key === '-') zoom(1 / 1.2); else if (e.key === '0') fit();
  };
  const file = `${safeName(name)} - Process flow`;
  const save = (kind: 'png' | 'svg' | 'pdf') => async () => {
    try {
      if (kind === 'svg') { downloadBlob(new Blob([svg!], { type: 'image/svg+xml' }), `${file}.svg`); return; }
      const png = await toPng(svg!);
      downloadBlob(kind === 'png' ? png : await pdf!(png), `${file}.${kind}`);
    } catch (e) { showError("The diagram wasn't saved", e); }
  };

  const byId = new Map(flow.map((s) => [s.id, s]));
  const step = chosen ? byId.get(chosen) : undefined;
  const reqs = (ids: string[]): ReactNode => ids.map((id) => <span key={id} className="sc-tag" title={requirements.find((r) => r.id === id)?.title}>{id}</span>);
  return (
    <div style={{ display: 'grid', gap: 24 }}>
      <section className="sc-soft" aria-label="Business process flow" style={{ padding: 'clamp(16px, 3vw, 24px)', minWidth: 0 }}>
        <Group justify="space-between" mb={16}>
          <div style={{ flex: '1 1 220px' }}><h2 className="sc-h" style={{ margin: 0, fontSize: 19, overflowWrap: 'anywhere' }}>{title}</h2>{actors.length > 0 && <Text size="sm" c="var(--sc-muted)" mt={4}>Who takes part: {actors.join(', ')}</Text>}</div>
          <Group gap={10}>
            <SoftButton size="sm" aria-label="Zoom out" icon={<IconMinus size={16} />} disabled={!svg} onClick={() => zoom(1 / 1.2)} />
            <SoftButton size="sm" aria-label="Zoom in" icon={<IconPlus size={16} />} disabled={!svg} onClick={() => zoom(1.2)} />
            <SoftButton size="sm" icon={<IconFocusCentered size={16} />} disabled={!svg} onClick={fit}>Fit</SoftButton>
            <Menu position="bottom-end"><Menu.Target><SoftButton size="sm" icon={<IconDownload size={16} />} disabled={!svg}>Download</SoftButton></Menu.Target>
              <Menu.Dropdown><Menu.Item onClick={save('png')}>Picture (PNG)</Menu.Item><Menu.Item onClick={save('svg')}>Drawing (SVG)</Menu.Item>{pdf && <Menu.Item onClick={save('pdf')}>PDF</Menu.Item>}</Menu.Dropdown></Menu>
          </Group>
        </Group>
        {error ? <FormError>{error}</FormError> : !flow.length ? <Text c="var(--sc-muted)">No process flow was drawn.</Text> : !svg ? <Skeleton height={360} radius={16} /> : (
          <div ref={box} className="sc-flowbox" role="group" aria-label="Process flow diagram. Arrow keys move it, plus and minus zoom." tabIndex={0} onPointerDown={down} onPointerMove={move} onPointerUp={up} onPointerCancel={() => { drag.current = null; }} onKeyDown={key}>
            <div ref={inner} style={{ transform: `translate(${at.x}px, ${at.y}px) scale(${at.k})` }} />
          </div>
        )}
        {svg && !step && <Text size="sm" c="var(--sc-muted)" mt={12}>Click a step to see its requirements and test cases. Drag to move, Ctrl + mouse wheel to zoom.</Text>}
        {step && (
          <div className="sc-well" role="region" aria-label={`Step ${step.id}`} aria-live="polite" style={{ marginTop: 16, padding: 16 }}>
            <Group justify="space-between" wrap="nowrap" align="flex-start"><div><span className="sc-eyebrow">{step.id}{step.actor ? ` · ${step.actor}` : ''}</span><Text fw={700} mt={2}>{step.label}</Text></div><button type="button" className="sc-icon-btn" aria-label="Close step" onClick={() => setChosen(null)}><IconX size={17} /></button></Group>
            {step.description && <Text size="sm" mt={6}>{step.description}</Text>}
            <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(min(260px, 100%), 1fr))', gap: 18, marginTop: 14 }}>
              <div><span className="sc-label">Requirements</span><ul className="sc-plain">{step.requirementIds.map((id) => <li key={id}><span className="sc-tag">{id}</span>{requirements.find((r) => r.id === id)?.title}</li>)}{!step.requirementIds.length && <li>None linked</li>}</ul></div>
              <div><span className="sc-label">Test cases</span><ul className="sc-plain">{casesOf(step.requirementIds).map((c) => <li key={c.key}>{c.open ? <button type="button" className="sc-tag" onClick={c.open}>{c.label}</button> : <span className="sc-tag">{c.label}</span>}{c.title}</li>)}{!casesOf(step.requirementIds).length && <li>None yet</li>}</ul></div>
            </div>
          </div>
        )}
      </section>
      {flow.length > 0 && <section className="sc-soft" aria-label="Process steps" style={{ padding: 'clamp(16px, 3vw, 24px)', minWidth: 0 }}>
        <h2 className="sc-h" style={{ margin: '0 0 12px', fontSize: 19 }}>Process steps</h2>
        <div className="sc-scroll" tabIndex={0} role="group" aria-label="Table of process steps"><table className="sc-grid" style={{ minWidth: 760 }}>
          <thead><tr><th>Step</th><th>Who</th><th>What happens</th><th>Next</th><th>Requirements</th></tr></thead>
          <tbody>{flow.map((s) => <tr key={s.id}><td><b>{s.id}</b></td><td>{s.actor}</td><td style={{ minWidth: 220 }}><b>{s.label}</b>{s.description && <Text size="sm" c="var(--sc-ink-2)">{s.description}</Text>}</td>
            <td>{s.next.map((l, i) => <div key={i}>{l.label ? `${l.label}: ` : ''}{l.to} {byId.get(l.to)?.label}</div>)}</td><td>{reqs(s.requirementIds)}</td></tr>)}</tbody>
        </table></div>
      </section>}
    </div>
  );
}
