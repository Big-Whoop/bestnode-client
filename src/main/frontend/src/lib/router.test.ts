import { describe, expect, it } from 'vitest';
import { pageOf } from '@/lib/router';

describe('the pages', () => {
  it('are named by the hash', () => {
    expect(pageOf('#/engines')).toBe('engines');
    expect(pageOf('#servers')).toBe('servers');
    expect(pageOf('#/play')).toBe('play');
    expect(pageOf('')).toBe('status');
    expect(pageOf('#/nonsense')).toBe('status');
  });
});
