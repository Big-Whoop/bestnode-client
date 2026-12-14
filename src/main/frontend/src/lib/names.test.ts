import { describe, expect, it } from 'vitest';
import { displayNameProblem } from '@/lib/names';
import type { EngineView } from '@/lib/types';

const engine = (key: string, shownName: string): EngineView => ({
  key,
  displayName: null,
  shownName,
  collidesWith: null,
  enabled: true,
  command: '/usr/games/stockfish',
  arguments: [],
  workingDirectory: null,
  options: {},
  idName: shownName,
  idAuthor: null,
  games: 0,
  footprint: { state: 'missing', threads: null, memoryMb: null, measuredAt: null, estimated: false, failure: null },
});

describe('displayNameProblem', () => {
  const engines = [engine('k7m2q9xd', 'Stockfish 17.1'), engine('a1b2c3d4', 'Halogen 16.0.0')];

  it('accepts an empty name: the engine follows its UCI name', () => {
    expect(displayNameProblem('  ', null, engines)).toBeNull();
  });

  it('refuses a name another engine is shown under, ignoring case', () => {
    expect(displayNameProblem('stockfish 17.1', null, engines)).toBe('Another engine of this client is called stockfish 17.1.');
  });

  it('refuses the name a numbered engine shares, as the client does', () => {
    const twins = [
      { ...engine('one', 'X'), collidesWith: 'X' },
      { ...engine('two', 'X (2)'), collidesWith: 'X' },
    ];
    expect(displayNameProblem('x', 'two', twins)).toBe('Another engine of this client is called x.');
    expect(displayNameProblem('Y', 'two', twins)).toBeNull();
  });

  it('accepts the name the engine itself is shown under', () => {
    expect(displayNameProblem('Stockfish 17.1', 'k7m2q9xd', engines)).toBeNull();
  });

  it('refuses more than 40 characters and control characters', () => {
    expect(displayNameProblem('x'.repeat(41), null, engines)).toBe('At most 40 characters.');
    expect(displayNameProblem('x'.repeat(40), null, engines)).toBeNull();
    expect(displayNameProblem('a\tb', null, engines)).toBe('No control characters.');
  });
});
