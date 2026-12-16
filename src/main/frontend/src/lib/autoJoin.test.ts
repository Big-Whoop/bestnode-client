import { describe, expect, it } from 'vitest';
import { AUTO_JOIN_OFF, autoJoinOf, formOf, formatTime, ordered, parseTime, problems, summary } from '@/lib/autoJoin';

describe('times per side', () => {
  it('reads minutes, hours and plain seconds', () => {
    expect(parseTime('1:00')).toBe(60);
    expect(parseTime('4:20')).toBe(260);
    expect(parseTime('1:02:03')).toBe(3723);
    expect(parseTime('90')).toBe(90);
    expect(parseTime(' ')).toBeNull();
    expect(parseTime('1:75')).toBeNaN();
    expect(parseTime('abc')).toBeNaN();
  });

  it('writes them back', () => {
    expect(formatTime(60)).toBe('1:00');
    expect(formatTime(604)).toBe('10:04');
    expect(formatTime(3723)).toBe('1:02:03');
    expect(formatTime(null)).toBe('');
  });
});

describe('the auto-join form', () => {
  const criteria = {
    ...AUTO_JOIN_OFF,
    enabled: true,
    variants: ['standard'],
    minSecondsPerSide: 60,
    maxSecondsPerSide: 604,
    maxMultiPv: 3,
    ponder: 'off' as const,
    owners: ['peter', 'anna'],
  };

  it('round-trips the criteria', () => {
    expect(autoJoinOf(formOf(criteria))).toEqual(criteria);
    expect(autoJoinOf(formOf(undefined))).toEqual(AUTO_JOIN_OFF);
  });

  it('shows no formats named as every format ticked and saves every format ticked as none named', () => {
    expect(formOf({ ...criteria, formats: [] }).formats).toEqual(['round-robin', 'gauntlet', 'swiss']);
    expect(autoJoinOf({ ...formOf(criteria), formats: ['swiss', 'round-robin', 'gauntlet'] }).formats).toEqual([]);
    expect(autoJoinOf({ ...formOf(criteria), formats: ['round-robin', 'gauntlet'] }).formats).toEqual(['round-robin', 'gauntlet']);
  });

  it('keeps the order of the check boxes, so that ticking a box again changes nothing', () => {
    expect(ordered('formats', ['round-robin', 'swiss', 'gauntlet'])).toEqual(['round-robin', 'gauntlet', 'swiss']);
    expect(ordered('variants', ['chess960', 'standard'])).toEqual(['standard', 'chess960']);
    expect(ordered('formats', ['later', 'swiss'])).toEqual(['swiss', 'later']);
  });

  it('asks for at least one format', () => {
    expect(problems({ ...formOf(criteria), formats: [] }).formats).toBeDefined();
  });

  it('finds values out of range', () => {
    const form = { ...formOf(criteria), minTime: '5:00', maxTime: '1:00', maxMultiPv: '9', maxGames: '0' };
    expect(problems(form)).toEqual({
      maxTime: 'At least the shortest time.',
      maxMultiPv: 'A whole number from 1 to 8.',
      maxGames: 'A whole number from 1 to 100000.',
    });
    expect(problems(formOf(criteria))).toEqual({});
    expect(problems({ ...formOf(criteria), minTime: 'soon' }).minTime).toBeDefined();
  });

  it('sums the criteria up in one line', () => {
    expect(summary(undefined)).toBe('Auto-join off');
    expect(summary(criteria)).toBe(
      'Auto-join: Standard · 1:00–10:04 per side · MultiPV ≤ 3 · only without pondering · by peter, anna',
    );
    expect(summary({ ...AUTO_JOIN_OFF, enabled: true })).toBe('Auto-join: any tournament');
  });
});
