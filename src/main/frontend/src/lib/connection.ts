import { locale, t } from '@/lib/i18n';
import type { ConnectionState, Phase } from '@/lib/types';

const label = (phase: Phase): string => t(`phase.${phase}`);

/** The state in a few words, with the server. */
export function describe(state: ConnectionState): string {
  const text = label(state.phase);
  if (state.server === null || state.phase === 'OFFLINE') {
    return text;
  }
  return state.account && state.phase !== 'AUTHORIZING'
    ? t('connection.describeAs', { label: text, server: state.server, account: state.account })
    : t('connection.describe', { label: text, server: state.server });
}

/** Whether the server refused the client's token (4001), so that a new one must be authorized (F05). */
export function tokenRefused(state: ConnectionState | null, server: string): boolean {
  return state !== null && state.server === server && state.phase === 'REFUSED' && state.code === 4001;
}

/** The colour of the state's dot. */
export function tone(phase: Phase): 'success' | 'warning' | 'danger' | 'muted' {
  switch (phase) {
    case 'CONNECTED':
      return 'success';
    case 'AUTHORIZING':
    case 'CONNECTING':
    case 'DISCONNECTING':
    case 'RECONNECTING':
      return 'warning';
    case 'REFUSED':
    case 'LOST':
      return 'danger';
    default:
      return 'muted';
  }
}

/**
 * The server the header's switch connects to: the one used last (in this run, else as this browser remembers it),
 * else the one connected at start, else the first; null without any server.
 */
export function connectTarget(
  servers: { id: string }[],
  connection: ConnectionState | null,
  remembered: string | null,
  connectAtStart: string | null,
): string | null {
  const known = (id: string | null | undefined) => (id != null && servers.some((server) => server.id === id) ? id : null);
  return known(connection?.server) ?? known(remembered) ?? known(connectAtStart) ?? servers[0]?.id ?? null;
}

/** Whether the client is on, or on its way to or off, a server; then no other server can be connected. */
export function active(state: ConnectionState): boolean {
  return (
    state.phase === 'AUTHORIZING' || state.phase === 'CONNECTING' || state.phase === 'CONNECTED' || state.phase === 'DISCONNECTING' || state.phase === 'RECONNECTING'
  );
}

/** While reconnecting: the attempt and when the next one starts, e.g. "Attempt 3 at 14:02:07"; else null. */
export function reconnecting(state: ConnectionState, time: (iso: string) => string = (iso) => new Date(iso).toLocaleTimeString(locale())): string | null {
  if (state.phase !== 'RECONNECTING' || state.attempt == null) {
    return null;
  }
  return state.nextAttempt
    ? t('connection.attemptAt', { attempt: state.attempt, time: time(state.nextAttempt) })
    : t('connection.attemptRunning', { attempt: state.attempt });
}

/** Milliseconds as a clock, m:ss or h:mm:ss. */
export function clock(ms: number | null): string {
  if (ms === null) {
    return '–';
  }
  const total = Math.max(0, Math.floor(ms / 1000));
  const h = Math.floor(total / 3600);
  const m = Math.floor((total % 3600) / 60);
  const s = total % 60;
  const ss = String(s).padStart(2, '0');
  return h > 0 ? `${h}:${String(m).padStart(2, '0')}:${ss}` : `${m}:${ss}`;
}

/** A time control as minutes plus seconds, e.g. 1+1 or 0.5+0.2. */
export function timeControl(tc: { initialMs: number; incrementMs: number } | null): string {
  if (tc === null) {
    return '–';
  }
  // Whole minutes as usual (5+3); shorter games in seconds (20s+0.2), not as fractions of a minute.
  const initial = tc.initialMs % 60000 === 0 ? `${tc.initialMs / 60000}` : `${tc.initialMs / 1000}s`;
  return `${initial}+${tc.incrementMs / 1000}`;
}

/**
 * What the Disconnect button does: leave at once when no game runs or the client already waits for its games
 * (then it reads "Leave now"), otherwise ask whether to wait for the running games.
 */
export function disconnectAction(phase: Phase, runningGames: number): 'now' | 'ask' {
  return phase === 'DISCONNECTING' || runningGames === 0 ? 'now' : 'ask';
}

/** The games held by a pause on the server (F24): their engines stay loaded until the game goes on. */
export function heldGames<T extends { heldSince?: string | null }>(games: T[]): T[] {
  return games.filter((game) => game.heldSince != null);
}

/** What a held seat shows on the Status tab (F24). */
export function heldText(
  heldSince: string,
  time: (iso: string) => string = (iso) => new Date(iso).toLocaleTimeString(locale(), { hour: '2-digit', minute: '2-digit' }),
): string {
  return t('connection.held', { time: time(heldSince) });
}

/** What the disconnect dialog says about held engines (F24); empty without any. */
export function heldWarning(held: number): string {
  if (held === 0) {
    return '';
  }
  return t('connection.heldWarning', { count: held });
}
