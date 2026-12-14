import { describe, expect, it } from 'vitest';
import {
  budget,
  budgetLine,
  budgetNotes,
  budgetWarnings,
  gameEngineText,
  HEAT_NOTICE,
  machineText,
  parallelProblem,
  parallelText,
} from '@/lib/budget';
import type { EngineView, GameView, MachineView } from '@/lib/types';

const engine = (name: string, parallel: number | null, options: Record<string, string>, enabled = true): EngineView => ({
  key: name,
  displayName: null,
  shownName: name,
  collidesWith: null,
  enabled,
  command: '/usr/games/stockfish',
  arguments: [],
  workingDirectory: null,
  options,
  idName: null,
  idAuthor: null,
  parallel,
  games: 0,
});

const ryzen: MachineView = { physicalCores: 16, logicalCpus: 32, memoryMb: 65536, loaded: 9, busy: 8 };

describe('the budget of search threads and hash (F20)', () => {
  it('is the smaller of busy times the largest and the sum over the enabled engines', () => {
    const sf = engine('stockfish-17', 6, { Threads: '1', Hash: '256' });
    expect(budget([sf], 8)).toMatchObject({ threads: 6, hashMb: 1536 });
    expect(budget([sf, engine('lc0', 1, { Threads: '2', Hash: '16' })], 8)).toMatchObject({ threads: 8, hashMb: 1552 });
    expect(budget([sf, engine('off', 64, { Threads: '64' }, false)], 2)).toMatchObject({ threads: 2, hashMb: 512 });
  });

  it('says it in one line against the machine', () => {
    const sf = engine('stockfish-17', null, { Threads: '1', Hash: '256' });
    expect(budgetLine([sf], ryzen)).toBe(
      'At most 8 engines search at once (busy). Search threads: up to 8 × 1 = 8 of 16 cores / 32 threads. Hash: up to 8 × 256 MB = 2 GB of 64 GB.',
    );
    expect(budgetLine([engine('sf', 3, { Threads: '2', Hash: '1024' })], ryzen)).toContain(
      'Search threads: up to 6 of 16 cores / 32 threads. Hash: up to 3 GB of 64 GB.',
    );
  });

  it('says when the cores are unknown', () => {
    const unknown: MachineView = { ...ryzen, physicalCores: null };
    expect(machineText(unknown)).toBe('32 threads (cores unknown)');
    expect(budgetLine([engine('sf', 1, { Threads: '1', Hash: '16' })], unknown)).toContain('of 32 threads (cores unknown)');
    expect(budgetLine([], unknown)).toBe('No enabled engine. This machine: 32 threads (cores unknown).');
  });

  it('warns exactly when hash passes 75 % of the memory', () => {
    const small: MachineView = { ...ryzen, memoryMb: 4096 };
    const at = (hash: string) => budgetWarnings([engine('sf', 1, { Threads: '1', Hash: hash })], small);
    expect(at('3072')).toEqual([]);
    expect(at('3073')).toEqual(['Up to 3 GB of hash on a machine with 4 GB.']);
  });

  it('warns exactly when an engine may play more games than busy lets search', () => {
    const one: MachineView = { ...ryzen, loaded: 2, busy: 1 };
    const options = { Threads: '1', Hash: '16' };
    expect(budgetWarnings([engine('stockfish-17', 1, options)], one)).toEqual([]);
    expect(budgetWarnings([engine('stockfish-17', 6, options)], one)).toEqual([
      'stockfish-17 may play 6 games at once, but the client lets only 1 engine search at once (Limits).',
    ]);
    expect(budgetWarnings([engine('stockfish-17', 6, options, false)], one)).toEqual([]);
  });

  it('warns exactly when Threads or Hash is not configured', () => {
    expect(budgetWarnings([engine('sf', 1, { Threads: '1', Hash: '64' })], ryzen)).toEqual([]);
    expect(budgetWarnings([engine('sf', 1, { Hash: '64' })], ryzen)).toEqual([
      "sf sets no Threads: it plays with the engine's default, counted here as 1 thread until its options are read.",
    ]);
    expect(budgetWarnings([engine('sf', 1, {})], ryzen)[0]).toContain('sets no Threads or Hash');
    // once read, the engine's own defaults count and are said, not warned
    const read = { ...engine('sf', 2, {}), defaultThreads: 1, defaultHashMb: 16 };
    expect(budgetWarnings([read], ryzen)).toEqual([]);
    expect(budgetNotes([read])).toEqual(["sf uses the engine's default Threads 1.", "sf uses the engine's default Hash 16."]);
    expect(budget([{ ...read, defaultThreads: 4 }], 8).threads).toBe(8);
    // read, but without a Threads option (many single-threaded engines): no warning
    expect(budgetWarnings([{ ...read, idName: 'Simple 1.0', defaultThreads: null }], ryzen)).toEqual([]);
  });

  it('has the heat notice in Peter’s words', () => {
    expect(HEAT_NOTICE).toBe(
      'Parallel games keep many cores busy for hours. This produces a lot of heat. You are responsible for cooling that can carry this load continuously; BestNode does not watch temperatures.',
    );
  });

  it('checks the games at once and names them', () => {
    expect(parallelProblem('')).toBeNull();
    expect(parallelProblem('6')).toBeNull();
    expect(parallelProblem('0')).not.toBeNull();
    expect(parallelProblem('65')).not.toBeNull();
    expect(parallelProblem('1.5')).not.toBeNull();
    expect(parallelText(null)).toBe('games at once: no own cap');
    expect(parallelText(6)).toBe('6 games at once');
  });

  it('shows on the status page how many games an engine plays of how many', () => {
    const game = (gameId: string, name: string): GameView => ({
      gameId,
      color: 'white',
      engine: name,
      opponent: null,
      tournament: null,
      round: null,
      timeControl: null,
      since: '',
      moves: 0,
      whiteMs: null,
      blackMs: null,
      url: '',
    });
    const games = [game('a', 'stockfish-17'), game('b', 'stockfish-17'), game('c', 'stockfish-17'), game('d', 'lc0')];
    const engines = [engine('stockfish-17', 6, {}), engine('lc0', null, {})];
    expect(gameEngineText(games[0], games, engines, 8)).toBe('stockfish-17 · 3 of 6 games');
    expect(gameEngineText(games[3], games, engines, 8)).toBe('lc0');
    expect(gameEngineText(games[0], games, [engine('stockfish-17', null, {})], 4)).toBe('stockfish-17 · 3 of 4 games');
  });
});
