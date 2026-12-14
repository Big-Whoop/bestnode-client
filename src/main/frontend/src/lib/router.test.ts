import { describe, expect, it } from 'vitest';
import { hashParam, pageOf } from '@/lib/router';

describe('the pages', () => {
  it('are named by the hash', () => {
    expect(pageOf('#/engines')).toBe('engines');
    expect(pageOf('#servers')).toBe('servers');
    expect(pageOf('#/play')).toBe('play');
    expect(pageOf('')).toBe('status');
    expect(pageOf('#/nonsense')).toBe('status');
  });

  it('take parameters after the page (F25)', () => {
    expect(pageOf('#/setup?server=https%3A%2F%2Fexample.org')).toBe('setup');
    expect(hashParam('#/setup?server=https%3A%2F%2Fexample.org', 'server')).toBe('https://example.org');
    expect(hashParam('#/setup?server=https://example.org', 'server')).toBe('https://example.org');
    expect(hashParam('#/setup', 'server')).toBeNull();
  });
});
