import { describe, expect, it } from 'vitest';
import { limitsProblem, limitValue } from '@/lib/limits';

describe('the limits', () => {
  it('accepts the defaults and more', () => {
    expect(limitsProblem(2, 1)).toBeNull();
    expect(limitsProblem(4, 4)).toBeNull();
  });

  it('refuses busy above loaded, zero and fractions', () => {
    expect(limitsProblem(2, 3)).toMatch(/at most/);
    expect(limitsProblem(0, 1)).toMatch(/Loaded/);
    expect(limitsProblem(2, 0)).toMatch(/Busy/);
    expect(limitsProblem(1.5, 1)).toMatch(/Loaded/);
  });

  it('takes empty values as automatic', () => {
    expect(limitsProblem(null, null)).toBeNull();
    expect(limitsProblem(null, 6)).toBeNull();
    expect(limitsProblem(2, null)).toBeNull();
    expect(limitValue('')).toBeNull();
    expect(limitValue(' 4 ')).toBe(4);
  });
});
