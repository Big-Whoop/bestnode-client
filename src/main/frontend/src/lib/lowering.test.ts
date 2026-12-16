import { describe, expect, it } from 'vitest';
import { amount, committedText, endsText, enough, meter, pendingText, withdrawText } from '@/lib/lowering';
import type { ImpactChoice, ImpactGame, LimitsImpact } from '@/lib/types';

function game(id: string, threads: number, memoryMb: number, extra: Partial<ImpactGame> = {}): ImpactGame {
  return {
    gameId: id,
    tournamentId: 't',
    tournament: 'Cup A',
    round: '4',
    white: 'stockfish',
    black: 'berserk',
    started: null,
    cost: { threads, memoryMb },
    autoCost: { threads: 0, memoryMb: 0 },
    bothSeats: false,
    forced: false,
    ...extra,
  };
}

const NOW: ImpactChoice = {
  games: [game('a', 4, 4198), game('b', 2, 1024), game('c', 1, 512, { forced: true })],
  entries: [],
  tournaments: [],
  free: { threads: 4, memoryMb: 2458 },
  autoFree: null,
};

describe('lowering now', () => {
  it('is enough only once the ticked games and the forced ones free threads and memory, at the boundary exactly', () => {
    expect(enough(NOW, new Set())).toBe(false);
    expect(enough(NOW, new Set(['b']))).toBe(false);
    // b (2, 1024) + forced c (1, 512) = 3 threads: one short
    expect(enough(NOW, new Set(['a']))).toBe(true);
    const exact: ImpactChoice = { ...NOW, free: { threads: 3, memoryMb: 1536 } };
    expect(enough(exact, new Set(['b']))).toBe(true);
    expect(enough({ ...exact, free: { threads: 3, memoryMb: 1537 } }, new Set(['b']))).toBe(false);
  });

  it('checks the auto-join share where it is lowered', () => {
    const auto: ImpactChoice = {
      games: [game('a', 4, 4096, { autoCost: { threads: 4, memoryMb: 4096 } }), game('b', 4, 4096)],
      entries: [],
      tournaments: [],
      free: { threads: 0, memoryMb: 0 },
      autoFree: { threads: 2, memoryMb: 0 },
    };
    expect(enough(auto, new Set(['b']))).toBe(false);
    expect(enough(auto, new Set(['a']))).toBe(true);
    expect(meter(auto, new Set(['b']))).toEqual([{ text: 'Of auto-joined games, free at least 2 threads: ticked nothing', ok: false }]);
  });

  it('words the meter in the limits', () => {
    expect(meter(NOW, new Set(['a']))).toEqual([{ text: 'Free at least 4 threads and 2.4 GB: ticked 5 threads and 4.6 GB', ok: true }]);
  });

  it('says what a ticked game does', () => {
    expect(endsText(game('a', 1, 1))).toBe('ends and is lost');
    expect(endsText(game('a', 1, 1, { bothSeats: true }))).toBe('aborted and played again');
    expect(endsText(game('a', 1, 1, { forced: true }))).toBe('ends with its withdrawn entry');
  });
});

describe('texts', () => {
  it('names the committed numbers and the new limits', () => {
    const impact: LimitsImpact = {
      requestId: 'r',
      limits: { threads: 8, memoryMb: 16384, autoJoinPercent: 50 },
      lowering: true,
      committed: {
        inUse: { threads: 10, memoryMb: 16384 },
        reserved: { threads: 2, memoryMb: 2458 },
        autoInUse: { threads: 0, memoryMb: 0 },
        autoReserved: { threads: 0, memoryMb: 0 },
        games: 5,
        reservations: 2,
      },
    };
    expect(committedText(impact)).toEqual([
      'This client is committed to 12 threads and 18.4 GB now (5 running games and 2 reserved for tournament entries). The new limits are 8 threads and 16 GB.',
    ]);
  });

  it('names the withdrawn entries and their games', () => {
    const entry = { tournamentId: 't', tournament: 'Cup B', engine: 'obsidian-16', gamesLeft: 6 };
    expect(withdrawText([entry])).toBe('Withdraws 1 entry and loses its remaining 6 games: obsidian-16 in Cup B.');
    expect(withdrawText([entry], true)).toBe('Withdraws 1 entry when its game ends: obsidian-16 in Cup B.');
    expect(withdrawText([])).toBeNull();
  });

  it('describes a pending lowering', () => {
    const limits = { threads: 8, memoryMb: 16384, autoJoinPercent: 50 };
    expect(pendingText({ limits, when: 'after-tournaments', tournaments: ['Cup A', 'Cup B'], from: limits })).toBe(
      'Lowering to 8 threads and 16 GB after the running tournaments: Cup A, Cup B.',
    );
    expect(amount({ threads: 1, memoryMb: 0 })).toBe('1 thread');
  });
});
