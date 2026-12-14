import { describe, expect, it } from 'vitest';
import { busy, downloaded, featureList, installText, serverAddress, serverEndpoint, shareText, siteOf } from '@/lib/setup';
import type { InstallView, MachineView } from '@/lib/types';

const MACHINE: MachineView = {
  physicalCores: 16,
  logicalCpus: 32,
  memoryMb: 65536,
  threads: 16,
  limitMemoryMb: 49152,
  autoJoinPercent: 50,
  autoJoinPick: 'first',
  shareThreads: 8,
  shareMemoryMb: 24576,
  processor: 'AMD Ryzen 9 7950X',
  os: 'linux',
  arch: 'x86-64',
  features: ['x86-64-v2', 'x86-64-v3', 'x86-64-v4', 'avx512-vnni'],
};

const job = (change: Partial<InstallView>): InstallView => ({
  order: 1,
  id: 'stockfish',
  kind: 'install',
  state: 'queued',
  build: null,
  bytes: 0,
  total: 0,
  key: null,
  failure: null,
  ...change,
});

describe('the server step', () => {
  it('derives the client endpoint from the site', () => {
    expect(serverAddress('https://bestnode.example.org')).toEqual({
      id: 'bestnode.example.org',
      url: 'wss://bestnode.example.org/ws/client',
      host: 'bestnode.example.org',
    });
    expect(serverAddress('http://ryzen:8080/').url).toBe('ws://ryzen:8080/ws/client');
    expect(serverAddress('bestnode.example.org').url).toBe('wss://bestnode.example.org/ws/client');
    expect(serverAddress('wss://x.org/ws/client').url).toBe('wss://x.org/ws/client');
    expect(() => serverAddress('ftp://x.org')).toThrow('https://');
    expect(siteOf('wss://x.org/ws/client')).toBe('https://x.org');
  });

  it('completes an address on the Servers page to the client endpoint', () => {
    expect(serverEndpoint('wss://play.bestnode.org')).toBe('wss://play.bestnode.org/ws/client');
    expect(serverEndpoint(' wss://play.bestnode.org/ ')).toBe('wss://play.bestnode.org/ws/client');
    expect(serverEndpoint('https://play.bestnode.org')).toBe('wss://play.bestnode.org/ws/client');
    expect(serverEndpoint('play.bestnode.org')).toBe('wss://play.bestnode.org/ws/client');
    expect(serverEndpoint('ws://ryzen:8080/ws/client')).toBe('ws://ryzen:8080/ws/client');
    expect(serverEndpoint('wss://x.org/bestnode/ws/client')).toBe('wss://x.org/bestnode/ws/client');
    expect(() => serverEndpoint('ftp://x.org')).toThrow('https://');
    expect(() => serverEndpoint('wss:/x.org')).toThrow('address');
    expect(serverEndpoint('ryzen:8080')).toBe('wss://ryzen:8080/ws/client');
  });
});

describe('the engines step', () => {
  it('tells where an install stands', () => {
    expect(installText(job({ state: 'downloading', bytes: 22 * 1048576, total: 77 * 1048576 }))).toBe('Downloading 22 MB of 77 MB');
    expect(downloaded(job({ state: 'downloading', bytes: 50, total: 100 }))).toBe(0.5);
    expect(downloaded(job({ state: 'testing' }))).toBeNull();
    expect(installText(job({ state: 'failed', failure: 'did not match its checksum' }))).toBe('did not match its checksum');
    expect(busy(job({ state: 'testing' }))).toBe(true);
    expect(busy(job({ state: 'done' }))).toBe(false);
    expect(busy(null)).toBe(false);
  });
});

describe('the machine step', () => {
  it('lists the instruction sets', () => {
    expect(featureList(MACHINE).filter((f) => f.has).map((f) => f.name)).toEqual(['SSE4.2', 'AVX2', 'AVX-512', 'VNNI']);
    expect(featureList({ ...MACHINE, arch: 'arm64', features: ['arm64', 'arm64-dotprod'] })).toEqual([{ name: 'DotProd', has: true }]);
  });

  it('gives each choice its numbers', () => {
    expect(shareText({ threads: 4, memoryGb: 8 }, MACHINE)).toBe('4 threads, 8 GB');
    expect(shareText({ threads: 16, memoryGb: null }, MACHINE)).toBe('16 threads, 48 GB');
  });
});
