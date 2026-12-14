import { describe, expect, it } from 'vitest';
import {
  automatic,
  effective,
  footprintText,
  gamesThatFit,
  limitsBody,
  limitsProblems,
  machineText,
  memoryText,
} from '@/lib/footprint';
import type { MachineView } from '@/lib/types';

const MACHINE: MachineView = {
  physicalCores: 16,
  logicalCpus: 32,
  memoryMb: 64 * 1024,
  threads: 16,
  limitMemoryMb: 48 * 1024,
  autoJoinPercent: 50,
  autoJoinPick: 'first',
  shareThreads: 8,
  shareMemoryMb: 24 * 1024,
};

const EMPTY = { threads: '', memoryGb: '', autoJoinPercent: '' };

describe('the hard limits (F22)', () => {
  it('are the physical cores, 75 % of the memory and half for auto-join where empty', () => {
    expect(automatic(MACHINE)).toEqual({ threads: 16, memoryGb: 48, percent: 50 });
    expect(automatic({ ...MACHINE, physicalCores: null, memoryMb: 1000 })).toEqual({ threads: 32, memoryGb: 1, percent: 50 });
    expect(effective(EMPTY, MACHINE)).toEqual({ threads: 16, memoryMb: 48 * 1024, percent: 50, shareThreads: 8, shareMemoryMb: 24 * 1024 });
  });

  it('round the auto-join share down, as the client does', () => {
    expect(effective({ threads: '7', memoryGb: '10.5', autoJoinPercent: '25' }, MACHINE)).toEqual({
      threads: 7,
      memoryMb: 10752,
      percent: 25,
      shareThreads: 1,
      shareMemoryMb: 2688,
    });
  });

  it('refuse values beyond the machine or out of range', () => {
    expect(limitsProblems({ threads: '33', memoryGb: '65', autoJoinPercent: '101' }, MACHINE)).toEqual({
      threads: 'More than this machine has (32 threads).',
      memoryGb: 'More than this machine has (64 GB).',
      autoJoinPercent: 'A whole number from 0 to 100, or empty.',
    });
    expect(limitsProblems({ threads: '0', memoryGb: '0.5', autoJoinPercent: '' }, MACHINE)).toEqual({
      threads: 'A whole number of at least 1, or empty.',
      memoryGb: 'At least 1 GB, or empty.',
    });
    expect(limitsProblems({ threads: '32', memoryGb: '64', autoJoinPercent: '0' }, MACHINE)).toEqual({});
    expect(limitsBody({ threads: '8', memoryGb: '12,5', autoJoinPercent: '' })).toEqual({ threads: 8, memoryGb: 12.5, autoJoinPercent: null });
  });
});

describe('footprints', () => {
  it('say what one game uses and how many fit', () => {
    expect(footprintText({ threads: 1, memoryMb: 290 })).toBe('1 thread · 290 MB');
    expect(footprintText({ threads: 8, memoryMb: 2048 })).toBe('8 threads · 2 GB');
    expect(memoryText(1536)).toBe('1.5 GB');
    expect(gamesThatFit({ threads: 1, memoryMb: 290 }, 16, 48 * 1024)).toBe(16);
    expect(gamesThatFit({ threads: 4, memoryMb: 1000 }, 16, 2500)).toBe(2);
    expect(gamesThatFit({ threads: 32, memoryMb: 1000 }, 16, 2500)).toBe(0);
  });

  it('takes a container for the machine (F31)', () => {
    const container = { ...MACHINE, physicalCores: 16, logicalCpus: 2, memoryMb: 4096, container: true };
    expect(machineText(container)).toBe('a container with 2 CPUs (the host has 16 cores)');
    expect(machineText({ ...container, physicalCores: 2 })).toBe('a container with 2 CPUs');
    expect(automatic(container)).toEqual({ threads: 2, memoryGb: 3, percent: 50 });
    // a small container: all but 1 GB
    expect(automatic({ ...container, memoryMb: 3072 })).toEqual({ threads: 2, memoryGb: 2, percent: 50 });
    expect(limitsProblems({ threads: '3', memoryGb: '4.1', autoJoinPercent: '' }, container)).toEqual({
      threads: 'More than the container allows (2 CPUs).',
      memoryGb: 'More than the container allows (4 GB).',
    });
  });
});
