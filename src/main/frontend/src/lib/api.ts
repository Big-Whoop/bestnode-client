import { language } from './i18n';
import type { AutoJoin, AutoJoinPick, CatalogueView, FilesView, LimitsImpact, LoginItem, LoweringWhen, OptionsView, Settings, SetupView, Share, UpdateView } from '@/lib/types';

/** An error the client answered, with its message. */
export class ApiError extends Error {
  constructor(
    readonly status: number,
    message: string,
    /** The answer's body, if it was JSON. */
    readonly body?: unknown,
  ) {
    super(message);
  }
}

/** A change of the limits the server did not take, with its fresh impact (F44). */
export interface RefusedLimits {
  message: string;
  lowering: boolean;
  impact: LimitsImpact;
}

/** The fresh impact of a refused change of the limits, if the error carries one (F44). */
export function refusedLimits(error: unknown): RefusedLimits | null {
  if (error instanceof ApiError && error.status === 409 && typeof error.body === 'object' && error.body !== null && 'impact' in error.body) {
    return error.body as RefusedLimits;
  }
  return null;
}

async function call<T>(method: string, path: string, body?: unknown): Promise<T> {
  const response = await fetch(path, {
    method,
    // the client answers its errors in the language of the page (F48)
    headers: body === undefined ? { 'Accept-Language': language() } : { 'Content-Type': 'application/json', 'Accept-Language': language() },
    body: body === undefined ? undefined : JSON.stringify(body),
    credentials: 'same-origin',
  });
  if (!response.ok) {
    let message = `${response.status} ${response.statusText}`;
    let problem: { error?: string; message?: string } | undefined;
    try {
      problem = (await response.json()) as { error?: string; message?: string };
      if (problem.error) {
        message = problem.error;
      } else if (problem.message) {
        message = problem.message;
      }
    } catch {
      // not JSON
    }
    throw new ApiError(response.status, message, problem);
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

export interface LimitsBody {
  threads: number | null;
  memoryGb: number | null;
  autoJoinPercent: number | null;
}

/**
 * The Play tab as it is saved (F22): all or nothing. While connected only the limits, with the owner's choice for a
 * lowering that does not fit (F44).
 */
export interface PlayBody {
  limits: LimitsBody;
  autoJoinPick?: AutoJoinPick;
  /** Every engine's key once, in the order they are listed and announced. */
  order?: string[];
  /** The auto-join criteria by engine key. */
  autoJoin?: Record<string, AutoJoin>;
  /** For a lowering that does not fit: when (F44). */
  when?: LoweringWhen;
  /** For a lowering now: the games the owner ticked (F44). */
  endGames?: string[];
  /** The impact the owner chose from (F44). */
  impact?: string;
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
  /** With files, a catalogue engine's downloaded files are deleted too (F25). */
  removeEngine: (key: string, files = false) =>
    call<Settings>('DELETE', `/api/engines/${enc(key)}${files ? '?files=true' : ''}`),
  enableEngine: (key: string, enabled: boolean) =>
    call<Settings>('POST', `/api/engines/${enc(key)}/enabled`, { enabled }),
  knownOptions: (key: string) => call<OptionsView | undefined>('GET', `/api/engines/${enc(key)}/options`),
  readOptions: (key: string) => call<OptionsView>('POST', `/api/engines/${enc(key)}/options/read`, {}),
  saveOptions: (key: string, options: Record<string, string>) =>
    call<OptionsView>('PUT', `/api/engines/${enc(key)}/options`, { options }),
  /** Saves the Play tab; it measures nothing (engines are measured when they are added or changed). */
  savePlay: (body: PlayBody) => call<Settings>('PUT', '/api/play', body),
  /** Measures every enabled engine again, also unchanged ones; answers 202 at once. */
  measureAgain: () => call<void>('POST', '/api/play/measure', {}),
  /** What lowering the limits to these costs now (F44); offline `lowering` is false. */
  checkLimits: (body: LimitsBody) => call<{ lowering: boolean; impact: LimitsImpact | null }>('POST', '/api/play/limits/check', body),
  /** Keeps the current limits: ends the pending lowering (F44). */
  keepLimits: () => call<Settings>('DELETE', '/api/play/lowering'),
  addServer: (body: ServerBody) => call<Settings>('POST', '/api/servers', body),
  changeServer: (id: string, body: ServerBody) => call<Settings>('PUT', `/api/servers/${enc(id)}`, body),
  removeServer: (id: string) => call<Settings>('DELETE', `/api/servers/${enc(id)}`),
  connect: (id: string) => call<void>('POST', `/api/servers/${enc(id)}/connect`, {}),
  authorize: (id: string) => call<void>('POST', `/api/servers/${enc(id)}/authorize`, {}),
  /** The setup wizard's sign-in (F25): the token is saved, the client stays offline with the account. */
  signIn: (id: string) => call<void>('POST', `/api/servers/${enc(id)}/sign-in`, {}),
  disconnect: (when: 'now' | 'after-games') => call<void>('POST', '/api/disconnect', { when }),
  /** Ends a seat held by a pause on the server (F24): its engine quits, the game continues later with a fresh one. */
  release: (gameId: string, color: 'white' | 'black') => call<void>('POST', `/api/games/${enc(gameId)}/${color}/release`, {}),
  /** The catalogue's engines as this machine sees them (F25). */
  catalogue: () => call<CatalogueView[]>('GET', '/api/catalogue'),
  catalogueSize: (id: string) => call<{ bytes: number }>('GET', `/api/catalogue/${enc(id)}/size`),
  /** Answers 202 at once; the progress comes as catalogue events. */
  install: (ids: string[]) => call<void>('POST', '/api/catalogue/install', { ids }),
  cancelInstalls: () => call<void>('POST', '/api/catalogue/cancel', {}),
  updateEngine: (key: string) => call<void>('POST', `/api/engines/${enc(key)}/update`, {}),
  previousEngine: (key: string) => call<void>('POST', `/api/engines/${enc(key)}/previous`, {}),
  setup: () => call<SetupView>('GET', '/api/setup'),
  saveShare: (share: Share) => call<Settings>('PUT', '/api/setup/share', { share }),
  savePlaySetup: (body: { autoJoin: string[]; connectAtStart: string | null; startAtLogin: boolean | null }) =>
    call<Settings>('PUT', '/api/setup/play', body),
  loginItem: (enabled: boolean) => call<LoginItem>('PUT', '/api/login-item', { enabled }),
  /** Shows the tray icon, or no longer (F29). */
  tray: (enabled: boolean) => call<Settings>('PUT', '/api/tray', { enabled }),
  /** Sets the language of the web UI and the tray menu, null for Automatic (F48). */
  language: (language: string | null) => call<Settings>('PUT', '/api/language', { language }),
  connectAtStart: (id: string, enabled: boolean) =>
    call<Settings>('PUT', `/api/servers/${enc(id)}/connect-at-start`, { enabled }),
  quit: () => call<void>('POST', '/api/quit', {}),
  /** Beyond loopback: forgets every browser the UI let in but this one. */
  forgetBrowsers: () => call<void>('POST', '/api/browsers/forget', {}),
  update: () => call<UpdateView>('GET', '/api/update'),
  checkUpdate: () => call<void>('POST', '/api/update/check', {}),
  installUpdate: () => call<void>('POST', '/api/update/install', {}),
  previousVersion: () => call<void>('POST', '/api/update/previous', {}),
  updateAutomatic: (enabled: boolean) => call<UpdateView>('PUT', '/api/update/automatic', { enabled }),
  files: (path: string | null, executables: boolean) =>
    call<FilesView>(
      'GET',
      `/api/files?${new URLSearchParams({ ...(path ? { path } : {}), executables: String(executables) })}`,
    ),
};
