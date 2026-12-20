import { notifications } from '@mantine/notifications';
import { useEffect, useRef, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { generations, type Progress } from '../api/testManagement';

const STARTED = 'stepcraft:generating';
/** Tell the app that a generation started (or carried on), so it can say when it ends. */
export const generationStarted = () => window.dispatchEvent(new Event(STARTED));
export const isRunning = (g?: { status: string } | null) => g?.status === 'QUEUED' || g?.status === 'RUNNING';

/** The progress of one generation, asked for every two seconds while it runs. `again` asks now (after Pause or Continue). */
export function useProgress(id: string) {
  const [progress, setProgress] = useState<Progress | null>(null);
  const [error, setError] = useState<unknown>(null);
  const [round, setRound] = useState(0);
  useEffect(() => {
    let live = true, timer: ReturnType<typeof setTimeout>;
    const ask = async () => {
      let more = true;
      try { const p = await generations.progress(id); if (!live) return; setProgress(p); setError(null); more = isRunning(p); } catch (e) { if (!live) return; setError(e); }
      if (more) timer = setTimeout(ask, 2000); // after an error too: the app may just be restarting
    };
    ask();
    return () => { live = false; clearTimeout(timer); };
  }, [id, round]);
  return { progress: progress?.id === id ? progress : null, error, again: () => setRound((n) => n + 1) };
}

/** Counts a number of seconds down between two answers from the server, so it moves every second. */
export function useSeconds(from: number, step: 1 | -1, running: boolean, stamp: unknown) {
  const [n, setN] = useState(from);
  useEffect(() => {
    setN(from);
    if (!running) return;
    const t = setInterval(() => setN((x) => Math.max(0, x + step)), 1000);
    return () => clearInterval(t);
  }, [from, step, running, stamp]);
  return n;
}

/** Says when a generation ends, whatever page is open. Only asks the server while one is running. */
export function useFinishedNotice() {
  const nav = useNavigate();
  const go = useRef(nav);
  go.current = nav;
  useEffect(() => {
    let live = true, timer: ReturnType<typeof setTimeout>;
    let running = new Map<string, string>();
    const tell = (p: Progress) => {
      const open = () => { notifications.hide(p.id); go.current(p.status === 'DONE' && p.tmProjectId && p.task === 'generate' ? '/test-management' : `/generation/${p.id}`, p.tmProjectId && p.status === 'DONE' && p.task === 'generate' ? { state: { project: p.tmProjectId } } : undefined); };
      const [title, message, color] = p.status === 'PAUSED' ? [`${p.name} is paused`, 'Your work so far is kept. Open it and choose Continue generating.', 'tfblue']
        : p.status === 'FAILED' ? [`${p.name} stopped`, p.error || 'Open it to see why.', 'scfail']
        : p.task === 'refine' ? [`${p.name}: your change is finished`, 'Open it to see what changed.', 'tfblue']
        : p.tmError ? [`${p.name} is ready, but the project wasn't made`, p.tmError, 'scfail'] : [`${p.name} is ready`, p.tmMessage || `${p.testCases} test cases`, 'tfblue'];
      notifications.show({ id: p.id, title, message, color, autoClose: 12000, onClick: open, style: { cursor: 'pointer' } });
    };
    const look = async () => {
      clearTimeout(timer);
      try {
        const now = new Map((await generations.list()).filter(isRunning).map((g) => [g.id, g.name]));
        for (const id of running.keys()) if (!now.has(id)) { const p = await generations.progress(id).catch(() => null); if (live && p && !isRunning(p)) tell(p); } // gone = deleted: nothing to say
        running = now;
      } catch { /* signed out or restarting: look again later */ }
      if (live && running.size) timer = setTimeout(look, 4000);
    };
    look();
    window.addEventListener(STARTED, look);
    return () => { live = false; clearTimeout(timer); window.removeEventListener(STARTED, look); };
  }, []);
}
