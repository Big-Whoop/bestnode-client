import type { EngineView, GameView, MachineView } from '@/lib/types';

/** Always shown where parallel games and the limits are set (F20, Peter 2026-12-13). */
export const HEAT_NOTICE =
  'Parallel games keep many cores busy for hours. This produces a lot of heat. You are responsible for cooling that can carry this load continuously; BestNode does not watch temperatures.';

/** The usual UCI defaults where an engine's configuration sets no `Threads` or `Hash`, as the client counts them. */
export const DEFAULT_THREADS = 1;
export const DEFAULT_HASH_MB = 16;

/** Hash above this share of the memory gets a warning. */
export const HASH_WARNING_SHARE = 0.75;

/** The configured value of a UCI option, by its name in any case; null when not set or not a whole number. */
export function optionValue(engine: EngineView, option: string): number | null {
  const entry = Object.entries(engine.options).find(([name]) => name.toLowerCase() === option.toLowerCase());
  if (!entry || !/^\s*\d+\s*$/.test(entry[1])) return null;
  return Number(entry[1]);
}

/** The value an engine plays with: configured, else its default once it was read; null when neither is known. */
export function effectiveValue(engine: EngineView, option: 'Threads' | 'Hash'): number | null {
  return optionValue(engine, option) ?? (option === 'Threads' ? engine.defaultThreads : engine.defaultHashMb) ?? null;
}

export interface Budget {
  /** Search threads at most: the smaller of busy × the largest Threads and the sum of parallel × Threads. */
  threads: number;
  /** Hash at most in MB, likewise. */
  hashMb: number;
  /** The largest Threads and Hash among the enabled engines, for the line. */
  largestThreads: number;
  largestHashMb: number;
}

/** What the enabled engines may use at once; the same rule as the client's `Budget`. */
export function budget(engines: EngineView[], busy: number): Budget {
  const enabled = engines.filter((engine) => engine.enabled);
  const at = (option: 'Threads' | 'Hash', fallback: number) => {
    let largest = 0;
    let sum = 0;
    for (const engine of enabled) {
      const value = effectiveValue(engine, option) ?? fallback;
      largest = Math.max(largest, value);
      sum += Math.min(engine.parallel ?? busy, busy) * value;
    }
    return { largest, total: Math.min(busy * largest, sum) };
  };
  const threads = at('Threads', DEFAULT_THREADS);
  const hash = at('Hash', DEFAULT_HASH_MB);
  return { threads: threads.total, hashMb: hash.total, largestThreads: threads.largest, largestHashMb: hash.largest };
}

/** Memory in MB as people say it: 512 MB, 2 GB, 1.5 GB. */
export function memoryText(mb: number): string {
  if (mb < 1024) return `${mb} MB`;
  const gb = mb / 1024;
  return `${Number(gb.toFixed(1))} GB`;
}

/** The machine's cores and threads: "16 cores / 32 threads", or "32 threads (cores unknown)". */
export function machineText(machine: MachineView): string {
  return machine.physicalCores === null
    ? `${machine.logicalCpus} threads (cores unknown)`
    : `${machine.physicalCores} cores / ${machine.logicalCpus} threads`;
}

/** The budget line under the engines and in the engine form. */
export function budgetLine(engines: EngineView[], machine: MachineView): string {
  const { busy } = machine;
  if (!engines.some((engine) => engine.enabled)) {
    return `No enabled engine. This machine: ${machineText(machine)}.`;
  }
  const b = budget(engines, busy);
  const threads =
    b.threads === busy * b.largestThreads
      ? `${busy} × ${b.largestThreads} = ${b.threads}`
      : String(b.threads);
  const hash =
    b.hashMb === busy * b.largestHashMb
      ? `${busy} × ${memoryText(b.largestHashMb)} = ${memoryText(b.hashMb)}`
      : memoryText(b.hashMb);
  const memory = machine.memoryMb > 0 ? ` of ${memoryText(machine.memoryMb)}` : '';
  return (
    `At most ${busy} ${busy === 1 ? 'engine searches' : 'engines search'} at once (busy). ` +
    `Search threads: up to ${threads} of ${machineText(machine)}. Hash: up to ${hash}${memory}.`
  );
}

/** Pondering is the tournament's choice; the line says what it does. */
export const PONDER_HINT = 'A tournament with pondering doubles the search threads.';

/** The warnings for the engines on this machine; the save still works. */
export function budgetWarnings(engines: EngineView[], machine: MachineView): string[] {
  const warnings: string[] = [];
  const b = budget(engines, machine.busy);
  if (machine.memoryMb > 0 && b.hashMb > machine.memoryMb * HASH_WARNING_SHARE) {
    warnings.push(`Up to ${memoryText(b.hashMb)} of hash on a machine with ${memoryText(machine.memoryMb)}.`);
  }
  for (const engine of engines.filter((candidate) => candidate.enabled)) {
    if (engine.parallel !== null && engine.parallel > machine.busy) {
      warnings.push(
        `${engine.shownName} may play ${engine.parallel} games at once, but the client lets only ${machine.busy} ${machine.busy === 1 ? 'engine search' : 'engines search'} at once (Limits).`,
      );
    }
    // an engine that was read and has no such option needs no warning: it counts the usual default
    const unknown =
      engine.idName === null
        ? (['Threads', 'Hash'] as const).filter((option) => effectiveValue(engine, option) === null)
        : [];
    if (unknown.length > 0) {
      warnings.push(
        `${engine.shownName} sets no ${unknown.join(' or ')}: it plays with the engine's default, counted here as ${unknown
          .map((option) => (option === 'Threads' ? `${DEFAULT_THREADS} thread` : `${DEFAULT_HASH_MB} MB hash`))
          .join(' and ')} until its options are read.`,
      );
    }
  }
  return warnings;
}

/** Engines that play with their own default Threads or Hash, which the budget uses: said, not warned. */
export function budgetNotes(engines: EngineView[]): string[] {
  return engines
    .filter((engine) => engine.enabled)
    .flatMap((engine) =>
      (['Threads', 'Hash'] as const)
        .filter((option) => optionValue(engine, option) === null && effectiveValue(engine, option) !== null)
        .map((option) => `${engine.shownName} uses the engine's default ${option} ${effectiveValue(engine, option)}.`),
    );
}

/** "Games at once" of an engine: its number, or "no own cap". */
export function parallelText(parallel: number | null): string {
  return parallel === null ? 'games at once: no own cap' : `${parallel} ${parallel === 1 ? 'game' : 'games'} at once`;
}

/** What is wrong with a "Games at once" entry, or null; empty means no cap of its own. */
export function parallelProblem(text: string): string | null {
  if (text.trim() === '') return null;
  const value = Number(text);
  return Number.isInteger(value) && value >= 1 && value <= 64 ? null : 'Games at once must be a whole number from 1 to 64, or empty.';
}

/**
 * The engine of a running game on the status page: its name, and while it plays several games "· 3 of 6 games"
 * (of its own cap, or of busy when it has none).
 */
export function gameEngineText(game: GameView, games: GameView[], engines: EngineView[], busy: number | undefined): string {
  const playing = new Set(games.filter((other) => other.engine === game.engine).map((other) => other.gameId)).size;
  const engine = engines.find((candidate) => candidate.key === game.engine);
  // the game names the engine by its key (F23); one removed since is shown by it
  const name = engine?.shownName ?? game.engine;
  if (playing < 2) return name;
  const cap = engine?.parallel ?? busy;
  return cap === undefined ? `${name} · ${playing} games` : `${name} · ${playing} of ${cap} games`;
}
