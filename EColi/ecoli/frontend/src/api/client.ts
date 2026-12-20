import type { RawProblem } from './raw';

// One place for HTTP calls. In dev, Vite proxies /api to Spring Boot on :8080; in the jar it's the same server.

/** An error from the server, with the message it sent ({"error": "..."}) and the status. */
export class ApiError extends Error {
  constructor(message: string, public status: number, public body?: unknown) {
    super(message);
  }
}

/** Sent on window when a call answers 401, so the sign-in page comes back. */
export const SIGNED_OUT = 'stepcraft:signed-out';

/** The problems the server found in something we tried to save or run; empty for any other error. */
export const problemsOf = (e: unknown): RawProblem[] => (e instanceof ApiError ? (e.body as { problems?: RawProblem[] } | undefined)?.problems ?? [] : []);

/** What went wrong, in words for the user. */
export const messageOf = (e: unknown) => (e instanceof Error ? e.message : String(e));

export async function api<T>(path: string, init?: RequestInit): Promise<T> {
  const isForm = init?.body instanceof FormData;
  let res: Response;
  try {
    res = await fetch(`/api${path}`, {
      credentials: 'same-origin',
      ...init,
      headers: isForm ? init?.headers : { 'Content-Type': 'application/json', ...(init?.headers ?? {}) },
    });
  } catch {
    throw new ApiError("Can't reach StepCraft. Check that the app is running, then try again.", 0);
  }
  if (!res.ok) {
    const text = await res.text();
    let message = res.statusText || `Error ${res.status}`;
    let body: unknown;
    try {
      body = JSON.parse(text);
      const m = (body as { error?: string; message?: string }).error ?? (body as { message?: string }).message;
      if (m) message = m;
    } catch {
      if (text) message = text;
    }
    if (res.status === 401 && !path.startsWith('/auth/')) window.dispatchEvent(new Event(SIGNED_OUT));
    throw new ApiError(message, res.status, body);
  }
  if (res.status === 204) return undefined as T;
  const type = res.headers.get('Content-Type') ?? '';
  return (type.includes('json') ? res.json() : res.text()) as Promise<T>;
}

export const get = <T>(path: string) => api<T>(path);
export const post = <T>(path: string, body?: unknown) => api<T>(path, { method: 'POST', body: body === undefined ? undefined : body instanceof FormData ? body : JSON.stringify(body) });
export const put = <T>(path: string, body?: unknown) => api<T>(path, { method: 'PUT', body: JSON.stringify(body ?? {}) });
export const patch = <T>(path: string, body?: unknown) => api<T>(path, { method: 'PATCH', body: JSON.stringify(body ?? {}) });
export const del = <T>(path: string) => api<T>(path, { method: 'DELETE' });
export const enc = encodeURIComponent;
