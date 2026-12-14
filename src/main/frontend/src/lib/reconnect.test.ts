import { describe, expect, it } from 'vitest';
import { announcedSnapshot } from '@/lib/reconnect';
import type { Settings } from '@/lib/types';

const settings: Settings = {
  file: '/home/peter/.bestnode/client.yaml',
  engines: [
    { key: 'sf', displayName: null, shownName: 'sf', collidesWith: null, enabled: true, command: '/usr/games/stockfish', arguments: [], workingDirectory: null, options: {}, idName: null, idAuthor: null, parallel: null, games: 0 },
    { key: 'old', displayName: null, shownName: 'old', collidesWith: null, enabled: false, command: '/opt/old', arguments: [], workingDirectory: null, options: {}, idName: null, idAuthor: null, parallel: null, games: 0 },
  ],
  limits: { announced: null, loaded: 2, busy: 1 },
  servers: [],
  ui: { port: 8357, address: '127.0.0.1', loopback: true },
  machine: { physicalCores: 8, logicalCpus: 16, memoryMb: 32768, loaded: 2, busy: 1 },
};

describe('what the server learns at connect', () => {
  it('changes with an engine, its options, enabling and the limits', () => {
    const before = announcedSnapshot(settings);
    expect(announcedSnapshot({ ...settings, limits: { ...settings.limits, loaded: 3 } })).not.toBe(before);
    expect(announcedSnapshot({ ...settings, engines: [{ ...settings.engines[0], options: { Hash: '64' } }, settings.engines[1]] })).not.toBe(before);
    expect(announcedSnapshot({ ...settings, engines: [{ ...settings.engines[0], parallel: 4 }, settings.engines[1]] })).not.toBe(before);
    expect(announcedSnapshot({ ...settings, engines: [settings.engines[0], { ...settings.engines[1], enabled: true }] })).not.toBe(before);
  });

  it('does not change with a disabled engine or what was read from an engine', () => {
    const before = announcedSnapshot(settings);
    expect(announcedSnapshot({ ...settings, engines: [{ ...settings.engines[0], idName: 'Stockfish 18' }, { ...settings.engines[1], command: '/x' }] })).toBe(before);
    expect(announcedSnapshot({ ...settings, servers: [{ id: 'a', url: 'ws://a', name: 'n', tokenSet: false, connectTimeout: '10s' }] })).toBe(before);
  });
});
