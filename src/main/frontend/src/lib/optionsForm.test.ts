import { describe, expect, it } from 'vitest';
import { editable, hasProblems, initialValues, isDefault, namesAFile, problem, valuesToSave } from '@/lib/optionsForm';
import type { OptionView, OptionsView } from '@/lib/types';

const option = (o: Partial<OptionView> & Pick<OptionView, 'name' | 'type'>): OptionView => ({
  defaultValue: null,
  min: null,
  max: null,
  vars: [],
  tournament: false,
  ...o,
});

const view: OptionsView = {
  idName: 'Stockfish 18',
  idAuthor: 'the Stockfish developers',
  options: [
    option({ name: 'Threads', type: 'spin', defaultValue: '1', min: 1, max: 1024 }),
    option({ name: 'Hash', type: 'spin', defaultValue: '16', min: 1, max: 33554432 }),
    option({ name: 'Clear Hash', type: 'button' }),
    option({ name: 'Ponder', type: 'check', defaultValue: 'false', tournament: true }),
    option({ name: 'MultiPV', type: 'spin', defaultValue: '1', min: 1, max: 256, tournament: true }),
    option({ name: 'UCI_LimitStrength', type: 'check', defaultValue: 'false' }),
    option({ name: 'Analysis Contempt', type: 'combo', defaultValue: 'Both', vars: ['Off', 'White', 'Black', 'Both'] }),
    option({ name: 'EvalFile', type: 'string', defaultValue: 'nn-1.nnue' }),
    option({ name: 'SyzygyPath', type: 'string', defaultValue: '' }),
  ],
  configured: { hash: '256' },
  unknown: [],
};

describe('the options form', () => {
  it('drops a configured option the engine does not report', () => {
    const stale: OptionsView = { ...view, configured: { hash: '256', 'Old Option': '3' }, unknown: ['Old Option'] };
    expect(valuesToSave(stale, initialValues(stale))).toEqual({ Hash: '256' });
  });

  it('starts with the configured values, in any case, and the defaults elsewhere', () => {
    const values = initialValues(view);
    expect(values.Hash).toBe('256');
    expect(values.Threads).toBe('1');
    expect(values.SyzygyPath).toBe('');
    expect(values['Analysis Contempt']).toBe('Both');
  });

  it('leaves out buttons and the options the tournament sets', () => {
    const values = initialValues(view);
    expect(values).not.toHaveProperty('Clear Hash');
    expect(values).not.toHaveProperty('Ponder');
    expect(values).not.toHaveProperty('MultiPV');
    expect(editable(view.options[3])).toBe(false);
  });

  it('saves only values that differ from the defaults', () => {
    const values = { ...initialValues(view), Threads: '4', UCI_LimitStrength: 'true', 'Analysis Contempt': 'both' };
    expect(valuesToSave(view, values)).toEqual({ Threads: '4', Hash: '256', UCI_LimitStrength: 'true' });
  });

  it('resetting to the default drops the value', () => {
    const values = { ...initialValues(view), Hash: '16' };
    expect(valuesToSave(view, values)).toEqual({});
  });

  it('checks spins against their bounds', () => {
    const threads = view.options[0];
    expect(problem(threads, '0')).toBe('at least 1');
    expect(problem(threads, '2000')).toBe('at most 1024');
    expect(problem(threads, 'two')).toBe('a whole number');
    expect(problem(threads, '8')).toBeNull();
    expect(hasProblems(view, { ...initialValues(view), Threads: '0' })).toBe(true);
    expect(hasProblems(view, initialValues(view))).toBe(false);
  });

  it('compares spins as numbers', () => {
    expect(isDefault(view.options[0], '01')).toBe(true);
    expect(valuesToSave(view, { ...initialValues(view), Threads: '04' })).toEqual({ Threads: '4', Hash: '256' });
  });

  it('offers a file selector for files, paths and folders', () => {
    expect(namesAFile(view.options[7])).toBe(true);
    expect(namesAFile(view.options[8])).toBe(true);
    expect(namesAFile(view.options[6])).toBe(false);
  });
});
