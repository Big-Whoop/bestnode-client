import { memoryText } from '@/lib/footprint';
import type { Footprint, ImpactChoice, ImpactEntry, ImpactGame, LimitsImpact, PendingLowering, ResolvedLimits } from '@/lib/types';

/** Lowering the limits while connected (F44, ADR 0060 of bestnode-server). */

const NONE: Footprint = { threads: 0, memoryMb: 0 };

function plus(a: Footprint, b: Footprint): Footprint {
  return { threads: a.threads + b.threads, memoryMb: a.memoryMb + b.memoryMb };
}

function threads(count: number): string {
  return `${count} ${count === 1 ? 'thread' : 'threads'}`;
}

/** "4 threads and 4.1 GB", or one of them when the other is nothing. */
export function amount(footprint: Footprint): string {
  if (footprint.threads === 0 && footprint.memoryMb === 0) return 'nothing';
  if (footprint.memoryMb === 0) return threads(footprint.threads);
  if (footprint.threads === 0) return memoryText(footprint.memoryMb);
  return `${threads(footprint.threads)} and ${memoryText(footprint.memoryMb)}`;
}

/** The share of the limits auto-joined games may use. */
export function share(limits: ResolvedLimits): Footprint {
  return {
    threads: Math.floor((limits.threads * limits.autoJoinPercent) / 100),
    memoryMb: Math.floor((limits.memoryMb * limits.autoJoinPercent) / 100),
  };
}

/** The games that end with a lowering now: the ones the owner ticked and those whose entry is withdrawn. */
export function ending(games: ImpactGame[], ticked: Set<string>): ImpactGame[] {
  return games.filter((game) => game.forced || ticked.has(game.gameId));
}

/** What the games that end free, all and of the auto-join share. */
export function freed(games: ImpactGame[], ticked: Set<string>): { all: Footprint; auto: Footprint } {
  return ending(games, ticked).reduce(
    (sum, game) => ({ all: plus(sum.all, game.cost), auto: plus(sum.auto, game.autoCost) }),
    { all: NONE, auto: NONE },
  );
}

function covers(have: Footprint, need: Footprint | null | undefined): boolean {
  return need == null || (have.threads >= need.threads && have.memoryMb >= need.memoryMb);
}

/** Whether the games that end free enough for the new limits: in use and, where it is lowered, the share. */
export function enough(now: ImpactChoice, ticked: Set<string>): boolean {
  const sum = freed(now.games, ticked);
  return covers(sum.all, now.free) && covers(sum.auto, now.autoFree);
}

/** "Free at least 4 threads and 2.4 GB: ticked 4 threads and 4.1 GB" and the same for the share, with whether each is enough. */
export function meter(now: ImpactChoice, ticked: Set<string>): { text: string; ok: boolean }[] {
  const sum = freed(now.games, ticked);
  const lines: { text: string; ok: boolean }[] = [];
  const need = now.free ?? NONE;
  if (need.threads > 0 || need.memoryMb > 0) {
    lines.push({ text: `Free at least ${amount(need)}: ticked ${amount(sum.all)}`, ok: covers(sum.all, need) });
  }
  const autoNeed = now.autoFree ?? NONE;
  if (autoNeed.threads > 0 || autoNeed.memoryMb > 0) {
    lines.push({ text: `Of auto-joined games, free at least ${amount(autoNeed)}: ticked ${amount(sum.auto)}`, ok: covers(sum.auto, autoNeed) });
  }
  return lines;
}

/** "This client is committed to 12 threads and 18.4 GB now (5 running games and 2 reserved for tournament entries). The new limits are …" */
export function committedText(impact: LimitsImpact): string[] {
  const committed = impact.committed;
  if (!committed) return [];
  const all = plus(committed.inUse, committed.reserved);
  const games = `${committed.games} running ${committed.games === 1 ? 'game' : 'games'}`;
  const reserved = `${committed.reservations} reserved for tournament ${committed.reservations === 1 ? 'entry' : 'entries'}`;
  const lines = [
    `This client is committed to ${amount(all)} now (${games} and ${reserved}). The new limits are ${amount({
      threads: impact.limits.threads,
      memoryMb: impact.limits.memoryMb,
    })}.`,
  ];
  const auto = plus(committed.autoInUse, committed.autoReserved);
  if (auto.threads > 0 || auto.memoryMb > 0) {
    lines.push(`Its auto-joined games are committed to ${amount(auto)}. The new auto-join share is ${amount(share(impact.limits))}.`);
  }
  return lines;
}

function entryText(entry: ImpactEntry): string {
  return `${entry.engine} in ${entry.tournament}`;
}

/** "Withdraws 1 entry and loses its remaining 6 games: obsidian-16 in Cup B." or null when no entry is withdrawn. */
export function withdrawText(entries: ImpactEntry[], afterTheirGame = false): string | null {
  if (entries.length === 0) return null;
  const left = entries.reduce((sum, entry) => sum + entry.gamesLeft, 0);
  const count = `${entries.length} ${entries.length === 1 ? 'entry' : 'entries'}`;
  const names = entries.map(entryText).join(', ');
  if (afterTheirGame) {
    return `Withdraws ${count} when ${entries.length === 1 ? 'its game ends' : 'their games end'}: ${names}.`;
  }
  return `Withdraws ${count} and loses ${entries.length === 1 ? 'its' : 'their'} remaining ${left} ${left === 1 ? 'game' : 'games'}: ${names}.`;
}

/** What a game does when it is ticked. */
export function endsText(game: ImpactGame): string {
  if (game.forced) return 'ends with its withdrawn entry';
  return game.bothSeats ? 'aborted and played again' : 'ends and is lost';
}

/** The tournaments a lowering after the running tournaments waits for, or the words for none. */
export function tournamentsText(choice: ImpactChoice | null | undefined): string {
  const names = (choice?.tournaments ?? []).map((tournament) => tournament.name);
  return names.length === 0 ? 'none runs now' : names.join(', ');
}

/** "Lowering to 8 threads and 16 GB after the running tournaments: Cup A, Cup B." */
export function pendingText(lowering: PendingLowering): string {
  const to = `Lowering to ${amount({ threads: lowering.limits.threads, memoryMb: lowering.limits.memoryMb })}`;
  if (lowering.when === 'after-games') {
    return `${to} once the running games fit them; no new game starts beyond them.`;
  }
  return lowering.tournaments.length === 0
    ? `${to} after the running tournaments.`
    : `${to} after the running tournaments: ${lowering.tournaments.join(', ')}.`;
}
