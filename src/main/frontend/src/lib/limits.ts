/** What is wrong with the limits loaded and busy, or null (F09: loaded at least 1, busy from 1 to loaded). */
export function limitsProblem(loaded: number, busy: number): string | null {
  if (!Number.isInteger(loaded) || loaded < 1) {
    return 'Loaded engines must be a whole number of at least 1.';
  }
  if (!Number.isInteger(busy) || busy < 1) {
    return 'Busy engines must be a whole number of at least 1.';
  }
  if (busy > loaded) {
    return 'Busy engines can be at most as many as loaded engines.';
  }
  return null;
}
