// Draws a business process flow with Mermaid (kept in /vendor, loaded only when a flow is opened).
import type { FlowStep } from '../api/testManagement';

interface Mermaid { initialize: (o: unknown) => void; render: (id: string, text: string) => Promise<{ svg: string }> }
declare global { interface Window { mermaid?: Mermaid } }

/** Mermaid and the canvas can't read CSS variables, so the values in styles.css are read here. */
const colour = (name: string) => getComputedStyle(document.documentElement).getPropertyValue(`--sc-${name}`).trim();

let loading: Promise<Mermaid> | null = null;
function load(): Promise<Mermaid> {
  loading ??= new Promise<Mermaid>((resolve, reject) => {
    const s = document.createElement('script');
    s.src = '/vendor/mermaid-10.9.1.min.js';
    s.onload = () => {
      window.mermaid!.initialize({
        startOnLoad: false, securityLevel: 'strict', theme: 'base',
        themeVariables: {
          primaryColor: colour('blue-wash'), primaryBorderColor: colour('blue'), primaryTextColor: colour('ink'), lineColor: colour('blue-ink'), secondaryColor: colour('surface'),
          tertiaryColor: colour('soft'), clusterBkg: colour('soft'), clusterBorder: colour('line-strong'), edgeLabelBackground: colour('surface'), fontFamily: 'Arial, Helvetica, sans-serif', fontSize: '14px',
        },
        flowchart: { htmlLabels: false, curve: 'basis', useMaxWidth: false, padding: 10 },
      });
      resolve(window.mermaid!);
    };
    s.onerror = () => { loading = null; s.remove(); reject(new Error("The diagram library didn't load.")); };
    document.head.append(s);
  });
  return loading;
}

const clean = (t?: string | null) => (t ?? '').replace(/["`]/g, "'").replace(/[<>{}[\]|#;]/g, ' ').replace(/\s+/g, ' ').trim();
function wrap(t: string) {
  const lines: string[] = [];
  let line = '';
  for (const w of clean(t).split(' ')) { if (line && `${line} ${w}`.length > 24) { lines.push(line); line = w; } else line = `${line} ${w}`.trim(); }
  if (line) lines.push(line);
  return lines.join('<br/>');
}

/** One lane per actor, decisions as diamonds. Step number i is called n<i>, so any step id is safe. */
function flowText(flow: FlowStep[]) {
  const name = new Map(flow.map((s, i) => [s.id, `n${i}`]));
  const node = (s: FlowStep) => { const t = `"${wrap(s.label) || s.id}"`, n = name.get(s.id); return s.type === 'decision' ? `${n}{${t}}` : s.type === 'start' || s.type === 'end' ? `${n}([${t}])` : `${n}[${t}]`; };
  const actors = [...new Set(flow.map((s) => s.actor).filter((a): a is string => !!a))];
  const out = ['flowchart TD'];
  if (actors.length >= 2 && actors.length <= 6) {
    actors.forEach((a, i) => out.push(`subgraph lane${i}["${clean(a)}"]`, ...flow.filter((s) => s.actor === a).map(node), 'end'));
    out.push(...flow.filter((s) => !s.actor).map(node));
  } else out.push(...flow.map(node));
  flow.forEach((s) => s.next.filter((l) => name.has(l.to)).forEach((l) => out.push(`${name.get(s.id)} -->${clean(l.label) ? `|"${clean(l.label)}"|` : ''} ${name.get(l.to)}`)));
  out.push(`classDef startc fill:${colour('blue-ink')},stroke:${colour('blue-ink')},color:${colour('on-accent')}`, `classDef endc fill:${colour('nav')},stroke:${colour('nav')},color:${colour('on-accent')}`,
    `classDef decision fill:${colour('surface')},stroke:${colour('blue')},stroke-width:2px,color:${colour('ink')}`);
  for (const [type, cls] of [['start', 'startc'], ['end', 'endc'], ['decision', 'decision']]) { const ids = flow.filter((s) => s.type === type).map((s) => name.get(s.id)); if (ids.length) out.push(`class ${ids.join(',')} ${cls}`); }
  return out.join('\n');
}

let drawn = 0;
export async function drawFlow(flow: FlowStep[]) {
  const m = await load();
  return (await m.render(`scflow${++drawn}`, flowText(flow))).svg;
}

/** The diagram as a picture: white behind it, twice the size so it stays sharp. */
export function toPng(svg: string): Promise<Blob> {
  return new Promise((resolve, reject) => {
    const root = new DOMParser().parseFromString(svg, 'image/svg+xml').documentElement;
    const [, , vw, vh] = (root.getAttribute('viewBox') ?? '0 0 800 600').split(/[\s,]+/).map(Number);
    const w = Math.max(1, Math.round(vw)), h = Math.max(1, Math.round(vh));
    root.setAttribute('width', String(w)); root.setAttribute('height', String(h)); root.removeAttribute('style');
    const img = new Image();
    img.onload = () => {
      const scale = Math.min(2, 4000 / Math.max(w, h)), c = document.createElement('canvas');
      c.width = Math.round(w * scale); c.height = Math.round(h * scale);
      const ctx = c.getContext('2d')!;
      ctx.fillStyle = colour('surface');
      ctx.fillRect(0, 0, c.width, c.height);
      ctx.drawImage(img, 0, 0, c.width, c.height);
      c.toBlob((b) => (b ? resolve(b) : reject(new Error("The diagram couldn't be turned into a picture."))), 'image/png');
    };
    img.onerror = () => reject(new Error("The diagram couldn't be turned into a picture."));
    img.src = `data:image/svg+xml;charset=utf-8,${encodeURIComponent(new XMLSerializer().serializeToString(root))}`;
  });
}
