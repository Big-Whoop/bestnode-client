import { locale, t } from '@/lib/i18n';
import type { ConnectionState, MaintenanceNotice, UpdateView } from '@/lib/types';

const clockTime = (iso: string) => new Date(iso).toLocaleTimeString(locale(), { hour: '2-digit', minute: '2-digit' });

/** Compares two versions `MAJOR.MINOR.PATCH`, as the client's update does; a suffix is ignored. */
export function compareVersions(left: string, right: string): number {
  const parts = (version: string) => version.split(/[-+]/)[0].split('.').map((part) => Number.parseInt(part, 10) || 0);
  const [a, b] = [parts(left), parts(right)];
  for (let i = 0; i < Math.max(a.length, b.length); i++) {
    const difference = (a[i] ?? 0) - (b[i] ?? 0);
    if (difference !== 0) {
      return Math.sign(difference);
    }
  }
  return 0;
}

/** Whether the notice asks for a newer client than this one. */
export function needsNewer(notice: MaintenanceNotice | null, version: string | null | undefined): boolean {
  return notice !== null && notice.client !== null && !!version && compareVersions(notice.client, version) > 0;
}

/** Whether a server refused this client's protocol as too old (4002), so it needs an update (F27). */
export function refusedAsTooOld(connection: ConnectionState | null): boolean {
  return connection !== null && connection.phase === 'REFUSED' && connection.code === 4002;
}

/**
 * The yellow notice at the top centre (F27): the server's scheduled update, or a refusal of this client as too old;
 * null when there is nothing to say.
 */
export function maintenanceLine(
  notice: MaintenanceNotice | null,
  connection: ConnectionState | null,
  version: string | null | undefined,
  now: number = Date.now(),
  time: (iso: string) => string = clockTime,
): string | null {
  if (refusedAsTooOld(connection)) {
    const server = connection?.server ?? t('maintenance.theServer');
    return connection?.reason
      ? t('maintenance.tooOldReason', { server, reason: connection.reason })
      : t('maintenance.tooOld', { server });
  }
  if (notice === null || new Date(notice.reconnectAt).getTime() <= now) {
    return null;
  }
  const needs = needsNewer(notice, version) ? ` ${t('maintenance.needs', { version: notice.client })}` : '';
  if (notice.phase === 'update' || new Date(notice.at).getTime() <= now) {
    return t('maintenance.since', { at: time(notice.at), reconnect: time(notice.reconnectAt) }) + needs;
  }
  if (notice.phase === 'free') {
    return t('maintenance.free', { at: time(notice.at) }) + needs;
  }
  return t('maintenance.at', { at: time(notice.at) }) + needs;
}

/** What the notice offers: "Update now" for a ready version the server needs, "Updating…" while it installs. */
export function maintenanceAction(
  notice: MaintenanceNotice | null,
  connection: ConnectionState | null,
  update: UpdateView | null,
): 'update-now' | 'updating' | null {
  if (update === null || !(needsNewer(notice, update.version) || refusedAsTooOld(connection))) {
    return null;
  }
  if (update.state === 'installing' || update.state === 'downloading' || update.state === 'checking') {
    return 'updating';
  }
  return update.state === 'ready' && update.installable ? 'update-now' : null;
}
