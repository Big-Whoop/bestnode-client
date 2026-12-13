/**
 * What is wrong with the limits loaded and busy, or null (F09: loaded at least 1, busy from 1 to loaded). An empty
 * value (null) is automatic (F20): busy half the physical cores from 1 to 4, loaded busy + 1.
 */
export function limitsProblem(loaded: number | null, busy: number | null): string | null {
  if (loaded !== null && (!Number.isInteger(loaded) || loaded < 1)) {
    return 'Loaded engines must be a whole number of at least 1, or empty for automatic.';
  }
  if (busy !== null && (!Number.isInteger(busy) || busy < 1)) {
    return 'Busy engines must be a whole number of at least 1, or empty for automatic.';
  }
  if (loaded !== null && busy !== null && busy > loaded) {
    return 'Busy engines can be at most as many as loaded engines.';
  }
  return null;
}

/** A limit field's text as the API takes it: empty is automatic (null). */
export function limitValue(text: string): number | null {
  return text.trim() === '' ? null : Number(text);
}
