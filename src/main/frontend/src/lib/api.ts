import type { AutoJoin, AutoJoinPick, FilesView, OptionsView, Settings } from '@/lib/types';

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
  /** Empty or null: shown under its UCI name (F23). */
  displayName: string | null;
  command: string;
  arguments: string[];
  workingDirectory: string | null;
  enabled?: boolean;
}

/** The Play tab as it is saved (F22): all or nothing; the client then measures the engines that changed since they were measured. */
export interface PlayBody {
  limits: { threads: number | null; memoryGb: number | null; autoJoinPercent: number | null };
  autoJoinPick: AutoJoinPick;
  /** Every engine's key once, in the order they are listed and announced. */
  order: string[];
  /** The auto-join criteria by engine key. */
  autoJoin: Record<string, AutoJoin>;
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
  /** Answers with the key the new engine was given (F23). */
  addEngine: (body: EngineBody) => call<{ key: string; settings: Settings }>('POST', '/api/engines', body),
  changeEngine: (key: string, body: EngineBody) => call<Settings>('PUT', `/api/engines/${enc(key)}`, body),
  removeEngine: (key: string) => call<Settings>('DELETE', `/api/engines/${enc(key)}`),
  enableEngine: (key: string, enabled: boolean) =>
    call<Settings>('POST', `/api/engines/${enc(key)}/enabled`, { enabled }),
  knownOptions: (key: string) => call<OptionsView | undefined>('GET', `/api/engines/${enc(key)}/options`),
  readOptions: (key: string) => call<OptionsView>('POST', `/api/engines/${enc(key)}/options/read`, {}),
  saveOptions: (key: string, options: Record<string, string>) =>
    call<OptionsView>('PUT', `/api/engines/${enc(key)}/options`, { options }),
  /** Answers 202 at once; the measurement's progress comes as settings events. */
  savePlay: (body: PlayBody) => call<void>('PUT', '/api/play', body),
  /** Measures every enabled engine again, also unchanged ones; answers 202 at once. */
  measureAgain: () => call<void>('POST', '/api/play/measure', {}),
  addServer: (body: ServerBody) => call<Settings>('POST', '/api/servers', body),
  changeServer: (id: string, body: ServerBody) => call<Settings>('PUT', `/api/servers/${enc(id)}`, body),
  removeServer: (id: string) => call<Settings>('DELETE', `/api/servers/${enc(id)}`),
  connect: (id: string) => call<void>('POST', `/api/servers/${enc(id)}/connect`, {}),
  authorize: (id: string) => call<void>('POST', `/api/servers/${enc(id)}/authorize`, {}),
  disconnect: (when: 'now' | 'after-games') => call<void>('POST', '/api/disconnect', { when }),
  /** Ends a seat held by a pause on the server (F24): its engine quits, the game continues later with a fresh one. */
  release: (gameId: string, color: 'white' | 'black') => call<void>('POST', `/api/games/${enc(gameId)}/${color}/release`, {}),
  files: (path: string | null, executables: boolean) =>
    call<FilesView>(
      'GET',
      `/api/files?${new URLSearchParams({ ...(path ? { path } : {}), executables: String(executables) })}`,
    ),
};
