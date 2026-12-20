import { notifications } from '@mantine/notifications';
import { useCallback, useEffect, useRef, useState } from 'react';
import { automation } from './automation';
import { messageOf } from './client';
import { isBusy, lastRuns, toSummary } from './map';
import type { ScriptSummary } from './types';

const POLL_MS = 2000;
const busy = (s: ScriptSummary) => isBusy(s.lastRuns[s.lastRuns.length - 1]?.status);

/** A project's scripts with their last 10 runs. Scripts that are running are checked every 2 seconds until they finish. */
export function useScripts(projectId?: string) {
  const [scripts, setScripts] = useState<ScriptSummary[] | null>(null);
  const [error, setError] = useState<string>();
  const turn = useRef(0);
  /** Runs started on this page: run id → script name, to say how they ended. */
  const started = useRef(new Map<string, string>());

  const reload = useCallback(async () => {
    const mine = ++turn.current;
    if (!projectId) { setScripts([]); return; }
    try {
      const list = await automation.scripts(projectId);
      const runs = await Promise.all(list.map((s) => automation.runs(s.id)));
      if (mine !== turn.current) return; // another project was chosen meanwhile
      setScripts(list.map((s, i) => toSummary(s, runs[i].runs)));
      setError(undefined);
    } catch (e) {
      if (mine === turn.current) setError(messageOf(e));
    }
  }, [projectId]);

  useEffect(() => {
    setScripts(null);
    setError(undefined);
    reload();
    const onFocus = () => reload(); // something may have changed in another tab
    window.addEventListener('focus', onFocus);
    return () => { turn.current++; window.removeEventListener('focus', onFocus); };
  }, [reload]);

  const refreshRuns = useCallback(async (id: string) => {
    const { runs } = await automation.runs(id);
    for (const r of runs) {
      const name = started.current.get(r.id);
      if (!name || isBusy(r.status)) continue;
      started.current.delete(r.id);
      const ok = r.status === 'PASSED';
      notifications.show({ title: ok ? 'Passed' : r.status === 'FAILED' ? 'Failed' : 'Stopped', message: `${name} – run ${r.number}`, color: ok ? 'scpass' : 'scfail' });
    }
    setScripts((list) => list?.map((s) => (s.id === id ? { ...s, lastRuns: lastRuns(runs) } : s)) ?? null);
  }, []);

  const busyIds = scripts?.filter(busy).map((s) => s.id).join(' ') ?? '';
  useEffect(() => {
    if (!busyIds) return;
    let timer: ReturnType<typeof setTimeout>;
    let live = true;
    const tick = async () => {
      // one missed check doesn't matter: the next one tries again
      await Promise.allSettled(busyIds.split(' ').map(refreshRuns));
      if (live) timer = setTimeout(tick, POLL_MS);
    };
    timer = setTimeout(tick, POLL_MS);
    return () => { live = false; clearTimeout(timer); };
  }, [busyIds, refreshRuns]);

  const run = useCallback(async (s: ScriptSummary) => {
    const { id } = await automation.run(s.id);
    started.current.set(id, s.name);
    await refreshRuns(s.id);
  }, [refreshRuns]);

  return { scripts, error, reload, run };
}

export { busy as isScriptBusy };
