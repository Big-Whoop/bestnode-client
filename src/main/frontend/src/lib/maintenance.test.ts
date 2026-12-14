import { describe, expect, it } from 'vitest';
import { compareVersions, maintenanceAction, maintenanceLine, needsNewer } from '@/lib/maintenance';
import type { ConnectionState, MaintenanceNotice, UpdateView } from '@/lib/types';

const time = (iso: string) => iso.substring(11, 16);
const T = Date.parse('2026-12-20T02:00:00Z');
const notice = (phase: MaintenanceNotice['phase'], client: string | null = '0.10.0'): MaintenanceNotice => ({
  server: 'play',
  phase,
  at: '2026-12-20T02:00:00Z',
  client,
  reconnectAt: '2026-12-20T02:02:00Z',
});
const refused: ConnectionState = {
  server: 'play',
  phase: 'REFUSED',
  since: '2026-12-20T02:03:00Z',
  software: null,
  protocol: null,
  code: 4002,
  reason: 'update the client: this server needs protocol 0.15',
};
const update = (state: UpdateView['state'], version = '0.9.4'): UpdateView => ({ version, state, installable: true }) as UpdateView;

describe('maintenance', () => {
  it('compares versions', () => {
    expect(compareVersions('0.10.0', '0.9.4')).toBe(1);
    expect(compareVersions('0.9.4', '0.9.4')).toBe(0);
    expect(compareVersions('0.9.4-rc1', '0.9.5')).toBe(-1);
    expect(needsNewer(notice('free'), '0.9.4')).toBe(true);
    expect(needsNewer(notice('free'), '0.10.0')).toBe(false);
    expect(needsNewer(notice('free', null), '0.9.4')).toBe(false);
  });

  it('says what the server told, before T, at T and until reconnectAt', () => {
    expect(maintenanceLine(notice('scheduled', null), null, '0.9.4', T - 3_600_000, time)).toBe(
      'Server update at 02:00; games that would not end before it start afterwards.',
    );
    expect(maintenanceLine(notice('free'), null, '0.9.4', T - 60_000, time)).toBe(
      'Server update at 02:00. No more games before it. The server needs client 0.10.0.',
    );
    expect(maintenanceLine(notice('free'), null, '0.10.0', T + 1_000, time)).toBe('Server update since 02:00 · reconnecting from 02:02.');
    expect(maintenanceLine(notice('update'), null, '0.10.0', T + 120_000, time)).toBeNull();
    expect(maintenanceLine(null, null, '0.9.4', T, time)).toBeNull();
  });

  it('names a refusal of this client as too old', () => {
    expect(maintenanceLine(null, refused, '0.9.4', T, time)).toBe('play needs a newer client (update the client: this server needs protocol 0.15).');
  });

  it('offers Update now for a ready version the server needs', () => {
    expect(maintenanceAction(notice('update'), null, update('ready'))).toBe('update-now');
    expect(maintenanceAction(notice('update'), null, update('installing'))).toBe('updating');
    expect(maintenanceAction(notice('update'), null, update('ready', '0.10.0'))).toBeNull();
    expect(maintenanceAction(null, refused, update('ready'))).toBe('update-now');
    expect(maintenanceAction(notice('scheduled', null), null, update('ready'))).toBeNull();
  });
});
