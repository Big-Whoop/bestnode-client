import type { EngineView, Footprint, GameView, Limits, MachineView } from '@/lib/types';

/** Always shown where the limits are set (F20, Peter 2026-12-13). */
export const HEAT_NOTICE =
  'Parallel games keep many cores busy for hours. This produces a lot of heat. You are responsible for cooling that can carry this load continuously; BestNode does not watch temperatures.';

/** The automatic auto-join share, in percent, as the client takes it. */
export const AUTOMATIC_PERCENT = 50;

/** Memory in MB as people say it: 512 MB, 2 GB, 1.5 GB. */
export function memoryText(mb: number): string {
  if (mb < 1024) return `${mb} MB`;
  return `${Number((mb / 1024).toFixed(1))} GB`;
}

/** The machine's cores and threads: "16 cores / 32 threads", or "32 threads (cores unknown)". */
export function machineText(machine: MachineView): string {
  if (machine.container) {
    // F31: what the container may use, beside what the host has
    const cpus = `a container with ${machine.logicalCpus} ${machine.logicalCpus === 1 ? 'CPU' : 'CPUs'}`;
    return machine.physicalCores === null || machine.physicalCores <= machine.logicalCpus
      ? cpus
      : `${cpus} (the host has ${machine.physicalCores} cores)`;
  }
  return machine.physicalCores === null
    ? `${machine.logicalCpus} threads (cores unknown)`
    : `${machine.physicalCores} cores / ${machine.logicalCpus} threads`;
}

/** "1 thread · 290 MB". */
export function footprintText(footprint: Footprint): string {
  return `${footprint.threads} ${footprint.threads === 1 ? 'thread' : 'threads'} · ${memoryText(footprint.memoryMb)}`;
}

/** The engine's footprint as the server learns it, when it is measured for its configuration. */
export function measured(engine: EngineView): Footprint | null {
  const view = engine.footprint;
  return view.state === 'measured' && view.threads !== null && view.memoryMb !== null
    ? { threads: view.threads, memoryMb: view.memoryMb }
    : null;
}

/** How many games of one engine alone fit these threads and this memory. */
export function gamesThatFit(footprint: Footprint, threads: number, memoryMb: number): number {
  return Math.max(0, Math.min(Math.floor(threads / footprint.threads), Math.floor(memoryMb / footprint.memoryMb)));
}

/** The limits as the Play tab edits them: as typed, empty for automatic. */
export interface LimitsForm {
  threads: string;
  memoryGb: string;
  autoJoinPercent: string;
}

export function limitsFormOf(limits: Limits): LimitsForm {
  return {
    threads: limits.threads === null ? '' : String(limits.threads),
    memoryGb: limits.memoryGb === null ? '' : String(limits.memoryGb),
    autoJoinPercent: limits.autoJoinPercent === null ? '' : String(limits.autoJoinPercent),
  };
}

/**
 * What the client takes where a limit is empty: the physical cores, the smaller of 75 % of the memory and all but
 * 1 GB in whole GB (at least 1), 50 %.
 */
export function automatic(machine: MachineView): { threads: number; memoryGb: number; percent: number } {
  return {
    // fewer CPUs than cores where a container or a control group limits them (F31)
    threads: Math.min(machine.physicalCores ?? machine.logicalCpus, machine.logicalCpus),
    memoryGb: Math.max(1, Math.floor(Math.min(machine.memoryMb * 0.75, machine.memoryMb - 1024) / 1024)),
    percent: AUTOMATIC_PERCENT,
  };
}

const number = (text: string) => (text.trim() === '' ? null : Number(text.trim().replace(',', '.')));

/** The limits as typed, empty ones automatic: all games, and the auto-join share (rounded down, as the client). */
export function effective(form: LimitsForm, machine: MachineView) {
  const auto = automatic(machine);
  const valid = limitsProblems(form, machine);
  const threads = valid.threads || number(form.threads) === null ? auto.threads : (number(form.threads) as number);
  const memoryGb = valid.memoryGb || number(form.memoryGb) === null ? auto.memoryGb : Math.round((number(form.memoryGb) as number) * 10) / 10;
  const percent =
    valid.autoJoinPercent || number(form.autoJoinPercent) === null ? auto.percent : (number(form.autoJoinPercent) as number);
  const memoryMb = Math.round(memoryGb * 1024);
  return {
    threads,
    memoryMb,
    percent,
    shareThreads: Math.floor((threads * percent) / 100),
    shareMemoryMb: Math.floor((memoryMb * percent) / 100),
  };
}

/** What is wrong with the typed limits, field by field; the same ranges as the client checks. */
export function limitsProblems(form: LimitsForm, machine: MachineView): Partial<Record<keyof LimitsForm, string>> {
  const found: Partial<Record<keyof LimitsForm, string>> = {};
  const threads = number(form.threads);
  if (threads !== null) {
    if (!Number.isInteger(threads) || threads < 1) found.threads = 'A whole number of at least 1, or empty.';
    else if (threads > machine.logicalCpus)
      found.threads = machine.container
        ? `More than the container allows (${machine.logicalCpus} CPUs).`
        : `More than this machine has (${machine.logicalCpus} threads).`;
  }
  const memoryGb = number(form.memoryGb);
  if (memoryGb !== null) {
    if (Number.isNaN(memoryGb) || memoryGb < 1) found.memoryGb = 'At least 1 GB, or empty.';
    else if (machine.memoryMb > 0 && Math.round(Math.round(memoryGb * 10) / 10 * 1024) > machine.memoryMb)
      found.memoryGb = machine.container
        ? `More than the container allows (${memoryText(machine.memoryMb)}).`
        : `More than this machine has (${memoryText(machine.memoryMb)}).`;
  }
  const percent = number(form.autoJoinPercent);
  if (percent !== null && (!Number.isInteger(percent) || percent < 0 || percent > 100)) {
    found.autoJoinPercent = 'A whole number from 0 to 100, or empty.';
  }
  return found;
}

/** The limits as the API takes them. */
export function limitsBody(form: LimitsForm) {
  return { threads: number(form.threads), memoryGb: number(form.memoryGb), autoJoinPercent: number(form.autoJoinPercent) };
}

/** The engine of a running game on the status page, by the name it is shown under (F23). */
export function gameEngineText(game: GameView, engines: EngineView[]): string {
  return engines.find((candidate) => candidate.key === game.engine)?.shownName ?? game.engine;
}
