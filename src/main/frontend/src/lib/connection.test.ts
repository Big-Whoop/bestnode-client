import { describe as group, expect, it } from 'vitest';
import { active, clock, connectTarget, describe, disconnectAction, heldGames, heldText, heldWarning, reconnecting, timeControl, tokenRefused, tone } from '@/lib/connection';
import type { ConnectionState } from '@/lib/types';

const state = (o: Partial<ConnectionState>): ConnectionState => ({
  server: 'homelab',
  phase: 'CONNECTED',
  since: '2026-12-12T13:00:00Z',
  software: null,
  protocol: null,
  code: null,
  reason: null,
  ...o,
});

group('the connection state', () => {
  it('names the server unless offline', () => {
    expect(describe(state({}))).toBe('Connected: homelab');
    expect(describe(state({ phase: 'OFFLINE' }))).toBe('Offline');
    expect(describe(state({ phase: 'REFUSED' }))).toBe('Refused: homelab');
  });

  it('names the account and waits while authorizing (F05)', () => {
    expect(describe(state({ account: 'peter/box' }))).toBe('Connected: homelab as peter/box');
    const authorizing = state({
      phase: 'AUTHORIZING',
      authorization: { userCode: 'ABCD-EFGH', verificationUri: 'u', verificationUriComplete: 'u?code=ABCD-EFGH', expiresAt: '2026-12-12T13:15:00Z' },
    });
    expect(describe(authorizing)).toBe('Waiting for approval: homelab');
    expect(active(authorizing)).toBe(true);
    expect(tone('AUTHORIZING')).toBe('warning');
    expect(tokenRefused(state({ phase: 'REFUSED', code: 4001 }), 'homelab')).toBe(true);
    expect(tokenRefused(state({ phase: 'REFUSED', code: 4004 }), 'homelab')).toBe(false);
    expect(tokenRefused(state({ phase: 'REFUSED', code: 4001 }), 'other')).toBe(false);
    expect(tokenRefused(null, 'homelab')).toBe(false);
  });

  it('connects the header switch to the server used last', () => {
    const servers = [{ id: 'homelab' }, { id: 'public' }, { id: 'third' }];
    expect(connectTarget(servers, state({ server: 'public', phase: 'OFFLINE' }), 'third', 'homelab')).toBe('public');
    expect(connectTarget(servers, state({ server: null, phase: 'OFFLINE' }), 'third', 'homelab')).toBe('third');
    expect(connectTarget(servers, null, 'removed', 'public')).toBe('public');
    expect(connectTarget(servers, null, null, null)).toBe('homelab');
    expect(connectTarget([], null, 'homelab', null)).toBeNull();
  });

  it('is active while connecting, connected and disconnecting', () => {
    expect(active(state({ phase: 'CONNECTING' }))).toBe(true);
    expect(active(state({ phase: 'DISCONNECTING' }))).toBe(true);
    expect(active(state({ phase: 'LOST' }))).toBe(false);
    expect(tone('LOST')).toBe('danger');
    expect(tone('CONNECTED')).toBe('success');
  });

  it('is active while reconnecting and names the attempt (F06)', () => {
    const waiting = state({ phase: 'RECONNECTING', attempt: 3, nextAttempt: '2026-12-12T13:00:04Z', reason: 'Connection refused' });
    expect(active(waiting)).toBe(true);
    expect(tone('RECONNECTING')).toBe('warning');
    expect(describe(waiting)).toBe('Reconnecting: homelab');
    expect(reconnecting(waiting, (iso) => iso.slice(11, 19))).toBe('Attempt 3 at 13:00:04');
    expect(reconnecting({ ...waiting, nextAttempt: null })).toBe('Attempt 3 running');
    expect(reconnecting(state({}))).toBeNull();
  });

  it('shows clocks and time controls', () => {
    expect(clock(61_500)).toBe('1:01');
    expect(clock(3_725_000)).toBe('1:02:05');
    expect(clock(null)).toBe('–');
    expect(timeControl({ initialMs: 60_000, incrementMs: 1_000 })).toBe('1+1');
    expect(timeControl({ initialMs: 20_000, incrementMs: 200 })).toBe('20s+0.2');
  });
});

group('disconnecting', () => {
  it('asks only while games run and the client does not wait for them yet', () => {
    expect(disconnectAction('CONNECTED', 0)).toBe('now');
    expect(disconnectAction('CONNECTED', 2)).toBe('ask');
    expect(disconnectAction('DISCONNECTING', 2)).toBe('now');
  });
});

group('held seats (F24)', () => {
  it('names a held seat and warns before a disconnect unloads it', () => {
    expect(heldText('2026-12-14T02:12:00Z', () => '03:12')).toBe('held: paused by the server since 03:12, engine kept loaded');
    expect(heldGames([{ heldSince: null }, { heldSince: '2026-12-14T02:12:00Z' }, {}])).toHaveLength(1);
    expect(heldWarning(0)).toBe('');
    expect(heldWarning(1)).toBe('1 engine is held for paused games. Disconnecting unloads it; its game continues later with a fresh engine.');
    expect(heldWarning(2)).toBe(
      '2 engines are held for paused games. Disconnecting unloads them; their games continue later with fresh engines.',
    );
  });
});
