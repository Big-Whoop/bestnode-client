import type { AutoJoin, FilesView, OptionsView, Settings } from '@/lib/types';

/** An error the client answered, with its message. */
export class ApiError extends Error {
  constructor(
    readonly status: number,
    message: string,
  ) {
    super(message);
  }
}

async function call<T>(method: string, path: string, body?: unknown): Promise<T> {
  const response = await fetch(path, {
    method,
    headers: body === undefined ? {} : { 'Content-Type': 'application/json' },
    body: body === undefined ? undefined : JSON.stringify(body),
    credentials: 'same-origin',
  });
  if (!response.ok) {
    let message = `${response.status} ${response.statusText}`;
    try {
      const problem = (await response.json()) as { error?: string };
      if (problem.error) {
        message = problem.error;
      }
    } catch {
      // not JSON
    }
    throw new ApiError(response.status, message);
  }
  if (response.status === 204 || response.status === 202) {
    return undefined as T;
  }
  return (await response.json()) as T;
}

export interface EngineBody {
  name: string;
  command: string;
  arguments: string[];
  workingDirectory: string | null;
  enabled?: boolean;
  /** Games at once (F20); null for no cap of its own. */
  parallel: number | null;
}

export interface ServerBody {
  id: string;
  url: string;
  name: string | null;
  token: string | null;
  clearToken?: boolean;
  connectTimeout: string;
}

const enc = encodeURIComponent;

export const api = {
  settings: () => call<Settings>('GET', '/api/settings'),
  addEngine: (body: EngineBody) => call<Settings>('POST', '/api/engines', body),
  changeEngine: (name: string, body: EngineBody) => call<Settings>('PUT', `/api/engines/${enc(name)}`, body),
  removeEngine: (name: string) => call<Settings>('DELETE', `/api/engines/${enc(name)}`),
  enableEngine: (name: string, enabled: boolean) =>
    call<Settings>('POST', `/api/engines/${enc(name)}/enabled`, { enabled }),
  knownOptions: (name: string) => call<OptionsView | undefined>('GET', `/api/engines/${enc(name)}/options`),
  readOptions: (name: string) => call<OptionsView>('POST', `/api/engines/${enc(name)}/options/read`, {}),
  saveOptions: (name: string, options: Record<string, string>) =>
    call<OptionsView>('PUT', `/api/engines/${enc(name)}/options`, { options }),
  saveAutoJoin: (name: string, body: AutoJoin) => call<Settings>('PUT', `/api/engines/${enc(name)}/auto-join`, body),
  addServer: (body: ServerBody) => call<Settings>('POST', '/api/servers', body),
  changeServer: (id: string, body: ServerBody) => call<Settings>('PUT', `/api/servers/${enc(id)}`, body),
  removeServer: (id: string) => call<Settings>('DELETE', `/api/servers/${enc(id)}`),
  connect: (id: string) => call<void>('POST', `/api/servers/${enc(id)}/connect`, {}),
  authorize: (id: string) => call<void>('POST', `/api/servers/${enc(id)}/authorize`, {}),
  disconnect: (when: 'now' | 'after-games') => call<void>('POST', '/api/disconnect', { when }),
  changeLimits: (loaded: number | null, busy: number | null) => call<Settings>('PUT', '/api/limits', { loaded, busy }),
  files: (path: string | null, executables: boolean) =>
    call<FilesView>(
      'GET',
      `/api/files?${new URLSearchParams({ ...(path ? { path } : {}), executables: String(executables) })}`,
    ),
};
