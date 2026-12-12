import type { ConnectionState, Phase } from '@/lib/types';

const LABELS: Record<Phase, string> = {
  OFFLINE: 'Offline',
  CONNECTING: 'Connecting',
  CONNECTED: 'Connected',
  DISCONNECTING: 'Disconnecting after the running games',
  REFUSED: 'Refused',
  LOST: 'Connection lost',
};

/** The state in a few words, with the server. */
export function describe(state: ConnectionState): string {
  const label = LABELS[state.phase];
  if (state.server === null || state.phase === 'OFFLINE') {
    return label;
  }
  return `${label}: ${state.server}`;
}

/** The colour of the state's dot. */
export function tone(phase: Phase): 'success' | 'warning' | 'danger' | 'muted' {
  switch (phase) {
    case 'CONNECTED':
      return 'success';
    case 'CONNECTING':
    case 'DISCONNECTING':
      return 'warning';
    case 'REFUSED':
    case 'LOST':
      return 'danger';
    default:
      return 'muted';
  }
}

/** Whether the client is on, or on its way to or off, a server; then no other server can be connected. */
export function active(state: ConnectionState): boolean {
  return state.phase === 'CONNECTING' || state.phase === 'CONNECTED' || state.phase === 'DISCONNECTING';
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
