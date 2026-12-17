import { t } from '@/lib/i18n';
import type { AutoJoin } from '@/lib/types';

/** Auto-join switched off with no criteria set: what an engine without `auto-join` in its settings has. */
export const AUTO_JOIN_OFF: AutoJoin = {
  enabled: false,
  variants: [],
  minSecondsPerSide: null,
  maxSecondsPerSide: null,
  maxMultiPv: null,
  ponder: null,
  formats: [],
  maxGames: null,
  owners: [],
  moveTime: null,
};

export const VARIANTS = [
  {
    value: 'standard',
    get label() {
      return t('variant.standard');
    },
  },
  {
    value: 'chess960',
    get label() {
      return t('variant.chess960');
    },
  },
];

export const FORMATS = [
  {
    value: 'round-robin',
    get label() {
      return t('format.round-robin');
    },
  },
  {
    value: 'gauntlet',
    get label() {
      return t('format.gauntlet');
    },
  },
  {
    value: 'swiss',
    get label() {
      return t('format.swiss');
    },
  },
];

/**
 * A list of variants or formats in the order of the check boxes, those this client does not know at the end, so that
 * ticking a box again gives the same list as before.
 */
export function ordered(field: 'variants' | 'formats', values: string[]): string[] {
  const known = (field === 'variants' ? VARIANTS : FORMATS).map((each) => each.value);
  return [...known.filter((each) => values.includes(each)), ...values.filter((each) => !known.includes(each))];
}

/** The criteria as the form edits them: numbers and times as typed text, owners as one comma-separated line. */
export interface AutoJoinForm {
  enabled: boolean;
  variants: string[];
  minTime: string;
  maxTime: string;
  maxMultiPv: string;
  ponder: 'any' | 'on' | 'off';
  formats: string[];
  maxGames: string;
  owners: string;
  /** Joins tournaments with a fixed time per move (F35); on by default. */
  moveTime: boolean;
}

/** Seconds as `m:ss`, or `h:mm:ss` from an hour on. */
export function formatTime(seconds: number | null): string {
  if (seconds === null) {
    return '';
  }
  const h = Math.floor(seconds / 3600);
  const m = Math.floor((seconds % 3600) / 60);
  const s = seconds % 60;
  const ss = String(s).padStart(2, '0');
  return h > 0 ? `${h}:${String(m).padStart(2, '0')}:${ss}` : `${m}:${ss}`;
}

/** `m:ss`, `h:mm:ss` or plain seconds as seconds; null when empty, NaN when it is not a time. */
export function parseTime(text: string): number | null {
  const trimmed = text.trim();
  if (trimmed === '') {
    return null;
  }
  if (!/^\d+(:\d{1,2}){0,2}$/.test(trimmed)) {
    return NaN;
  }
  const parts = trimmed.split(':').map(Number);
  if (parts.slice(1).some((part) => part > 59)) {
    return NaN;
  }
  return parts.reduce((total, part) => total * 60 + part, 0);
}

function parseCount(text: string): number | null {
  const trimmed = text.trim();
  if (trimmed === '') {
    return null;
  }
  return /^\d+$/.test(trimmed) ? Number(trimmed) : NaN;
}

export function formOf(autoJoin: AutoJoin | undefined): AutoJoinForm {
  const criteria = autoJoin ?? AUTO_JOIN_OFF;
  return {
    enabled: criteria.enabled,
    variants: criteria.variants,
    minTime: formatTime(criteria.minSecondsPerSide),
    maxTime: formatTime(criteria.maxSecondsPerSide),
    maxMultiPv: criteria.maxMultiPv === null ? '' : String(criteria.maxMultiPv),
    ponder: criteria.ponder ?? 'any',
    // no formats named means every format, also those added later: shown with every box ticked
    formats: criteria.formats.length === 0 ? FORMATS.map((format) => format.value) : criteria.formats,
    maxGames: criteria.maxGames === null ? '' : String(criteria.maxGames),
    owners: criteria.owners.join(', '),
    moveTime: criteria.moveTime !== false,
  };
}

export function autoJoinOf(form: AutoJoinForm): AutoJoin {
  return {
    enabled: form.enabled,
    variants: form.variants,
    minSecondsPerSide: parseTime(form.minTime),
    maxSecondsPerSide: parseTime(form.maxTime),
    maxMultiPv: parseCount(form.maxMultiPv),
    ponder: form.ponder === 'any' ? null : form.ponder,
    // every box ticked is saved as no formats named, so that a format added later is joined as well
    formats:
      form.formats.length === FORMATS.length && FORMATS.every((format) => form.formats.includes(format.value)) ? [] : form.formats,
    maxGames: parseCount(form.maxGames),
    owners: form.owners
      .split(',')
      .map((owner) => owner.trim())
      .filter((owner) => owner !== ''),
    moveTime: form.moveTime ? null : false,
  };
}

const outside = (value: number | null, min: number, max: number) =>
  value !== null && (Number.isNaN(value) || value < min || value > max);

/** What is wrong with the form, field by field, the same bounds as the client and the server check (F21). */
export function problems(form: AutoJoinForm): Partial<Record<keyof AutoJoinForm, string>> {
  const criteria = autoJoinOf(form);
  const found: Partial<Record<keyof AutoJoinForm, string>> = {};
  if (outside(criteria.minSecondsPerSide, 1, 86_400)) {
    found.minTime = t('autoJoin.minTime');
  }
  if (outside(criteria.maxSecondsPerSide, 1, 86_400)) {
    found.maxTime = t('autoJoin.maxTime');
  } else if (
    criteria.minSecondsPerSide !== null &&
    criteria.maxSecondsPerSide !== null &&
    !found.minTime &&
    criteria.minSecondsPerSide > criteria.maxSecondsPerSide
  ) {
    found.maxTime = t('autoJoin.atLeastShortest');
  }
  if (outside(criteria.maxMultiPv, 1, 8)) {
    found.maxMultiPv = t('autoJoin.multiPv');
  }
  if (outside(criteria.maxGames, 1, 100_000)) {
    found.maxGames = t('autoJoin.maxGames');
  }
  if (form.formats.length === 0) {
    found.formats = t('autoJoin.formats');
  }
  if (criteria.owners.length > 32) {
    found.owners = t('autoJoin.owners');
  }
  return found;
}

/** One line for the engines list: what the engine joins by itself, or that it does not. */
export function summary(autoJoin: AutoJoin | undefined): string {
  if (!autoJoin || !autoJoin.enabled) {
    return t('autoJoin.off');
  }
  const parts: string[] = [];
  if (autoJoin.variants.length > 0) {
    parts.push(autoJoin.variants.map((v) => VARIANTS.find((each) => each.value === v)?.label ?? v).join(', '));
  }
  const min = autoJoin.minSecondsPerSide;
  const max = autoJoin.maxSecondsPerSide;
  if (min !== null || max !== null) {
    parts.push(
      min !== null && max !== null
        ? t('autoJoin.range', { min: formatTime(min), max: formatTime(max) })
        : min !== null
          ? t('autoJoin.from', { min: formatTime(min) })
          : t('autoJoin.upTo', { max: formatTime(max) }),
    );
  }
  if (autoJoin.moveTime === false) {
    parts.push(t('autoJoin.noMoveTime'));
  }
  if (autoJoin.maxMultiPv !== null) {
    parts.push(t('autoJoin.maxMultiPv', { max: autoJoin.maxMultiPv }));
  }
  if (autoJoin.ponder === 'on') {
    parts.push(t('autoJoin.ponderOn'));
  } else if (autoJoin.ponder === 'off') {
    parts.push(t('autoJoin.ponderOff'));
  }
  if (autoJoin.formats.length > 0) {
    parts.push(autoJoin.formats.map((f) => FORMATS.find((each) => each.value === f)?.label ?? f).join(', '));
  }
  if (autoJoin.maxGames !== null) {
    parts.push(t('autoJoin.games', { max: autoJoin.maxGames }));
  }
  if (autoJoin.owners.length > 0) {
    parts.push(t('autoJoin.by', { owners: autoJoin.owners.join(', ') }));
  }
  return parts.length === 0 ? t('autoJoin.any') : t('autoJoin.summary', { parts: parts.join(' · ') });
}
