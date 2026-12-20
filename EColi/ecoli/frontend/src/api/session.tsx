// Who is signed in, their projects and the chosen project – shared by every screen.
import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState, type ReactNode, type RefObject } from 'react';
import { ApiError, SIGNED_OUT } from './client';
import { auth, projects as projectApi } from './testManagement';
import type { RawMe, RawProject } from './raw';

interface Session {
  me: RawMe;
  setMe: (me: RawMe) => void;
  projects: RawProject[];
  /** The chosen project; null only when there are no projects yet. */
  project: RawProject | null;
  chooseProject: (id: string) => void;
  createProject: (name: string) => Promise<RawProject>;
  reloadProjects: (choose?: string) => Promise<void>;
  signOut: () => Promise<void>;
  /** The open script's name, for the "You are here" line. */
  crumb: string | null;
  setCrumb: (c: string | null) => void;
  /** True while the editor has changes that aren't saved; asked about before signing out. */
  unsaved: RefObject<boolean>;
}

interface Gate {
  state: 'loading' | 'out' | 'in' | 'error';
  message?: string;
  retry: () => void;
  signedIn: (me: RawMe) => void;
  me: RawMe | null;
}

const SessionContext = createContext<Session | null>(null);
const GateContext = createContext<Gate | null>(null);

const rememberKey = (userId: string) => `stepcraft.project.${userId}`;
// The browser can refuse storage (private window): the choice is then just not remembered.
function remember(userId: string, projectId: string) { try { localStorage.setItem(rememberKey(userId), projectId); } catch { /* not remembered */ } }
function remembered(userId: string) { try { return localStorage.getItem(rememberKey(userId)); } catch { return null; } }

export function SessionProvider({ children }: { children: ReactNode }) {
  const [state, setState] = useState<Gate['state']>('loading');
  const [message, setMessage] = useState<string>();
  const [me, setMe] = useState<RawMe | null>(null);
  const [projects, setProjects] = useState<RawProject[]>([]);
  const [projectId, setProjectId] = useState<string | null>(null);
  const [crumb, setCrumb] = useState<string | null>(null);

  const unsaved = useRef(false);
  const signedInNow = useRef(false);
  signedInNow.current = me !== null;

  const enter = useCallback(async (user: RawMe) => {
    setMe(user);
    if (!user.mustChangePassword) {
      const list = await projectApi.list();
      const last = remembered(user.id);
      setProjects(list);
      setProjectId(list.find((p) => p.id === last)?.id ?? list[0]?.id ?? null);
    }
    setMessage(undefined);
    setState('in');
  }, []);

  const fail = useCallback((e: unknown) => {
    if (e instanceof ApiError && e.status === 401) { setMe(null); setState('out'); return; }
    setMessage(e instanceof Error ? e.message : String(e));
    setState('error');
  }, []);

  const start = useCallback(() => {
    setState('loading');
    auth.me().then(enter).catch(fail);
  }, [enter, fail]);

  useEffect(start, [start]);

  // Any call that answers "Please sign in." brings back the sign-in page.
  useEffect(() => {
    const onOut = () => {
      if (!signedInNow.current) return; // a late answer after signing out
      setMe(null); setMessage('Your session has ended. Please sign in again.'); setState('out');
    };
    window.addEventListener(SIGNED_OUT, onOut);
    return () => window.removeEventListener(SIGNED_OUT, onOut);
  }, []);

  const gate = useMemo<Gate>(() => ({ state, message, me, retry: start, signedIn: (u) => { enter(u).catch(fail); } }), [state, message, me, start, enter, fail]);

  const session = useMemo<Session | null>(() => {
    if (!me) return null;
    const chooseProject = (id: string) => { setProjectId(id); remember(me.id, id); };
    return {
      me, setMe, projects, crumb, setCrumb, unsaved, chooseProject,
      project: projects.find((p) => p.id === projectId) ?? null,
      createProject: async (name) => {
        const p = await projectApi.create(name);
        setProjects((list) => [...list, p]);
        chooseProject(p.id);
        return p;
      },
      reloadProjects: async (choose) => {
        const list = await projectApi.list();
        setProjects(list);
        // a deleted project can't stay chosen
        if (choose) chooseProject(choose); else if (!list.some((p) => p.id === projectId)) setProjectId(list[0]?.id ?? null);
      },
      signOut: async () => {
        await auth.logout().catch((e) => { if (!(e instanceof ApiError && e.status === 401)) throw e; });
        setMe(null); setProjects([]); setProjectId(null); setMessage("You've signed out."); setState('out');
      },
    };
  }, [me, projects, projectId, crumb]);

  return <GateContext.Provider value={gate}><SessionContext.Provider value={session}>{children}</SessionContext.Provider></GateContext.Provider>;
}

export function useGate(): Gate {
  const g = useContext(GateContext);
  if (!g) throw new Error('SessionProvider is missing');
  return g;
}

export function useSession(): Session {
  const s = useContext(SessionContext);
  if (!s) throw new Error('Nobody is signed in');
  return s;
}
