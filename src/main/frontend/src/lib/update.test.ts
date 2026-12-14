import { describe, expect, it } from 'vitest';
import type { UpdateView } from '@/lib/types';
import { updatedText, updateLine } from './update';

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

  it('says when this version was updated', () => {
    expect(updatedText({ ...base, updatedAt: '2026-12-14T04:12:00Z' }, 'en-GB')).toMatch(/^Updated to 0\.8\.0 at \d\d:\d\d$/);
    expect(updatedText(base)).toBeNull();
  });
});
