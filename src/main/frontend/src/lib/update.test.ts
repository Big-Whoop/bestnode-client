import { describe, expect, it } from 'vitest';
import type { UpdateView } from '@/lib/types';
import { javaLine, updatedText, updateLine } from './update';

const base: UpdateView = {
  version: '0.8.0',
  installable: true,
  checking: null,
  lastCheck: null,
  latest: '0.9.0',
  notes: null,
  state: 'ready',
  failure: null,
  runningGames: 0,
  automatic: true,
  previous: null,
  undone: null,
  updatedAt: null,
  installers: 'https://example.org/releases',
  bytes: 0,
  total: 0,
  java: null,
};

describe('the update line', () => {
  it('says a version is ready and what an install waits for', () => {
    expect(updateLine(base)).toBe('BestNode client 0.9.0 is ready');
    expect(updateLine({ ...base, state: 'installing', runningGames: 2 })).toBe('Installing 0.9.0 after 2 running games');
    expect(updateLine({ ...base, state: 'needs-installer' })).toBe('0.9.0 needs a new installation');
    expect(updateLine({ ...base, state: 'needs-installer', installers: null })).toBe(
      '0.9.0 needs the new image: pull it and start the container again',
    );
  });

  it('says when an update was undone and nothing when current', () => {
    expect(updateLine({ ...base, latest: null, state: 'undone', undone: { version: '0.9.0', reason: 'x' } })).toBe(
      'Update to 0.9.0 failed and was undone',
    );
    expect(updateLine({ ...base, latest: null, state: 'current' })).toBeNull();
    expect(updateLine(null)).toBeNull();
  });

  it('says when the Java of the installation is outdated, unless the update asks for the installer anyway', () => {
    const java = { running: '25.0.5', latest: '25.0.5.1', nextStart: false };
    expect(javaLine(base)).toBeNull();
    expect(javaLine({ ...base, java })).toContain('Java 25.0.5 ');
    expect(javaLine({ ...base, java, installers: null })).toContain('image');
    expect(javaLine({ ...base, java: { ...java, nextStart: true } })).toContain('next start');
    expect(javaLine({ ...base, java, state: 'needs-installer' })).toBeNull();
  });

  it('says when this version was updated', () => {
    expect(updatedText({ ...base, updatedAt: '2026-12-14T04:12:00Z' }, 'en-GB')).toMatch(/^Updated to 0\.8\.0 at \d\d:\d\d$/);
    expect(updatedText(base)).toBeNull();
  });
});
