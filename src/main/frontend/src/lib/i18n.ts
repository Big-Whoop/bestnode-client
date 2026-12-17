import { useSyncExternalStore } from 'react';
import en from '@i18n/en.json';

/**
 * The texts of the web UI in the user's language (F48, server ADR 0064). Each language is one file
 * `src/main/resources/i18n/<language>.json`, found here by its name; English is the source and the fallback.
 *
 * A value is a text with `{name}` placeholders, or for counts an object with one text per plural category of
 * `Intl.PluralRules` (`{"one": "{count} game", "other": "{count} games"}`), or a text with `<tag>...</tag>` marks for
 * {@link Rich} to turn into elements.
 */
export type MessageKey = Exclude<keyof typeof en, '_language' | '_locale'>;

type Plural = Partial<Record<Intl.LDMLPluralRule, string>>;
type Messages = Record<string, string | Plural>;
type Params = Record<string, string | number | null | undefined>;

const files = import.meta.glob<Messages>('@i18n/*.json', { import: 'default', eager: true });

/** Every language with a file, by its subtag (`de`), with its own name (`Deutsch`) and its formatting locale. */
export const LANGUAGES: Record<string, { name: string; locale: string; messages: Messages }> = Object.fromEntries(
  Object.entries(files).map(([path, messages]) => {
    const code = path.replace(/^.*\/([^/]+)\.json$/, '$1');
    return [code, { name: String(messages._language), locale: String(messages._locale), messages }];
  }),
);

/** The language of the first of the browser's languages that has a file, else English. */
export function detect(preferred: readonly string[]): string {
  for (const tag of preferred) {
    const code = tag.toLowerCase().split('-')[0];
    if (code in LANGUAGES) {
      return code;
    }
  }
  return 'en';
}

function browserLanguages(): readonly string[] {
  return typeof navigator === 'undefined' ? [] : (navigator.languages ?? [navigator.language]);
}

let current = 'en';
let formatting = 'en-GB';
const listeners = new Set<() => void>();

/**
 * Chooses the language: the client's setting when it has one, else the browser's. Formatting uses the browser's own
 * locale where it is of that language (de-CH shows 1'024), else the file's.
 */
export function chooseLanguage(setting: string | null | undefined, preferred: readonly string[] = browserLanguages()) {
  const language = setting && setting in LANGUAGES ? setting : detect(preferred);
  const own = preferred.find((tag) => tag.toLowerCase().split('-')[0] === language && tag.includes('-'));
  const locale = own ?? LANGUAGES[language].locale;
  if (language === current && locale === formatting) {
    return;
  }
  current = language;
  formatting = locale;
  if (typeof document !== 'undefined') {
    document.documentElement.lang = language;
  }
  listeners.forEach((listener) => listener());
}

/** The chosen language's subtag. */
export function language(): string {
  return current;
}

/** The locale for `Intl` and `toLocale...String`. */
export function locale(): string {
  return formatting;
}

/** The chosen language, re-rendering the component when it changes. */
export function useLanguage(): string {
  return useSyncExternalStore(
    (listener) => {
      listeners.add(listener);
      return () => listeners.delete(listener);
    },
    () => current,
  );
}

function lookup(key: string): string | Plural {
  return LANGUAGES[current]?.messages[key] ?? (en as Messages)[key] ?? key;
}

/** Fills `{name}` placeholders; a number is written in the chosen locale. */
export function fill(text: string, params: Params = {}): string {
  return text.replace(/\{(\w+)\}/g, (match, name: string) => {
    const value = params[name];
    if (value == null) {
      return name in params ? '' : match;
    }
    return typeof value === 'number' ? new Intl.NumberFormat(formatting).format(value) : value;
  });
}

/**
 * The text of `key` in the chosen language; for a plural text `params.count` picks the form. A key ending in
 * `.ordinal` has the ordinal forms of the language (1st, 2nd, 3rd; 1., 2., 3.).
 */
export function t(key: MessageKey, params?: Params): string {
  const value = lookup(key);
  if (typeof value === 'string') {
    return fill(value, params);
  }
  const count = Number(params?.count ?? 0);
  const category = new Intl.PluralRules(current, { type: key.endsWith('.ordinal') ? 'ordinal' : 'cardinal' }).select(count);
  // a number is formatted in the locale (1'024); a count given as text stays as it is
  return fill(value[category] ?? value.other ?? '', { ...params, count: params?.count ?? count });
}

/** Whether a key has a text, for keys made from values the API sends (`state.${engine.state}`). */
export function has(key: string): key is MessageKey {
  return key in (en as Messages);
}
