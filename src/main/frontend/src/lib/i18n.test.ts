import { describe, expect, it } from 'vitest';
import { parseSync } from 'rolldown/utils';

// Every language file is complete and fits English (F48, server ADR 0064), and no user-visible text is left in a
// component:
// a new text goes into en.json and every other language file in the same pull request.
type Value = string | Partial<Record<Intl.LDMLPluralRule, string>>;
type File = Record<string, Value>;

const files = import.meta.glob<File>('@i18n/*.json', { import: 'default', eager: true });
const LANGUAGES = Object.fromEntries(
  Object.entries(files).map(([path, file]) => [path.replace(/^.*\/([^/]+)\.json$/, '$1'), file]),
);
const sources = import.meta.glob<string>(['/src/**/*.tsx', '!/src/**/*.test.tsx'], {
  query: '?raw',
  import: 'default',
  eager: true,
});

/** Texts a component may show as written: the product's name (also in two parts, for its colours) and examples of a path and an address. */
const AS_WRITTEN = new Set(['BestNode', 'Best', 'Node', '/usr/games/stockfish', 'https://']);

/** A text without the words a component may show as written. */
const withoutWritten = (text: string) =>
  text
    .split(/\s+/)
    .filter((word) => !AS_WRITTEN.has(word))
    .join(' ');

const placeholders = (text: string) => [...text.matchAll(/\{(\w+)\}/g)].map((m) => m[1]).sort();
const tags = (text: string) => [...text.matchAll(/<\/?(\w+)>/g)].map((m) => m[0]).sort();
const texts = (value: Value) => (typeof value === 'string' ? [value] : Object.values(value));
const isJavaKey = (key: string) => key.startsWith('client.');

/** The problems of a language file against English. */
function problems(language: string, file: File, english: File): string[] {
  const found: string[] = [];
  const keys = Object.keys(english).filter((key) => !key.startsWith('_'));
  for (const key of keys) {
    if (!(key in file)) {
      found.push(`${key} is missing`);
      continue;
    }
    const value = file[key];
    const source = english[key];
    if (typeof source === 'string') {
      if (typeof value !== 'string') {
        found.push(`${key} is a plural, English is not`);
        continue;
      }
    } else {
      if (typeof value === 'string') {
        found.push(`${key} is no plural, English is`);
        continue;
      }
      const type = key.endsWith('.ordinal') ? 'ordinal' : 'cardinal';
      const categories = [...new Intl.PluralRules(language, { type }).resolvedOptions().pluralCategories].sort();
      if (Object.keys(value).sort().join() !== categories.join()) {
        found.push(`${key} has the categories ${Object.keys(value).sort().join()}, ${language} has ${categories.join()}`);
      }
    }
    const want = texts(source).flatMap(placeholders);
    for (const text of texts(value)) {
      const own = placeholders(text);
      if (!own.every((name) => want.includes(name)) || (typeof value === 'string' && own.join() !== want.join())) {
        found.push(`${key} has the placeholders ${own.join()}, English ${[...new Set(want)].join()}`);
      }
      if (tags(text).join() !== tags(texts(source)[0]).join()) {
        found.push(`${key} has the tags ${tags(text).join()}, English ${tags(texts(source)[0]).join()}`);
      }
    }
  }
  for (const key of Object.keys(file)) {
    if (!key.startsWith('_') && !(key in english)) {
      found.push(`${key} is not in English`);
    }
  }
  if (typeof file._language !== 'string' || typeof file._locale !== 'string') {
    found.push('_language and _locale are needed');
  }
  if (language === 'de' && JSON.stringify(file).includes('ß')) {
    found.push('ß: German is written with "ss" (Swiss spelling)');
  }
  return found;
}

/** The texts of the client's Java side (tray, API errors): no plurals and no tags, since it fills placeholders only. */
function javaProblems(file: File): string[] {
  return Object.entries(file)
    .filter(([key]) => isJavaKey(key))
    .flatMap(([key, value]) =>
      typeof value !== 'string' ? [`${key} is a plural`] : tags(value).length > 0 ? [`${key} has tags`] : [],
    );
}

/** Texts written into a component: JSX text with letters, or a literal aria-label, title, placeholder or alt. */
function writtenTexts(name: string, source: string): string[] {
  const { program, errors } = parseSync(name, source, { lang: 'tsx' });
  if (errors.length > 0) {
    return [`${name} cannot be parsed: ${errors[0].message}`];
  }
  const found: string[] = [];
  const walk = (node: unknown) => {
    if (!node || typeof node !== 'object') {
      return;
    }
    if (Array.isArray(node)) {
      node.forEach(walk);
      return;
    }
    const n = node as { type?: string; value?: unknown; name?: { name?: string }; start: number };
    if (n.type === 'JSXText' && /\p{L}{2}/u.test(withoutWritten(String(n.value)))) {
      found.push(`${name}: "${String(n.value).trim()}"`);
    }
    const literal = String((n.value as { value?: unknown } | undefined)?.value);
    if (
      n.type === 'JSXAttribute' &&
      ['aria-label', 'title', 'placeholder', 'alt'].includes(String(n.name?.name)) &&
      (n.value as { type?: string })?.type === 'Literal' &&
      /\p{L}{2}/u.test(withoutWritten(literal))
    ) {
      found.push(`${name}: ${n.name?.name}="${String((n.value as { value?: unknown }).value)}"`);
    }
    for (const [key, child] of Object.entries(node)) {
      if (key !== 'parent') {
        walk(child);
      }
    }
  };
  walk(program);
  return found;
}

describe('the language files', () => {
  it('are English and at least German', () => {
    expect(Object.keys(LANGUAGES)).toEqual(expect.arrayContaining(['en', 'de']));
  });

  for (const [language, file] of Object.entries(LANGUAGES)) {
    it(`${language} is complete and fits English`, () => {
      expect(problems(language, file, LANGUAGES.en)).toEqual([]);
    });
  }

  it("keep the Java side's texts to placeholders", () => {
    expect(Object.values(LANGUAGES).flatMap(javaProblems)).toEqual([]);
  });

  it('give every plural of English the categories of English', () => {
    expect(problems('en', LANGUAGES.en, LANGUAGES.en)).toEqual([]);
  });
});

describe('the components', () => {
  it('show no text that is not in the language files', () => {
    expect(Object.entries(sources).flatMap(([name, source]) => writtenTexts(name, source))).toEqual([]);
  });
});

describe('the checks', () => {
  const english: File = {
    _language: 'English',
    _locale: 'en-GB',
    'a.title': 'Games of {name}',
    'a.link': 'See <link>the rules</link>',
    'a.games': { one: '{count} game', other: '{count} games' },
    'client.x': 'at most {max}',
  };
  const german: File = {
    _language: 'Deutsch',
    _locale: 'de-CH',
    'a.title': 'Partien von {name}',
    'a.link': 'Siehe <link>die Regeln</link>',
    'a.games': { one: '{count} Partie', other: '{count} Partien' },
    'client.x': 'höchstens {max}',
  };

  it('pass a file that fits', () => {
    expect(problems('de', german, english)).toEqual([]);
  });

  it('find a missing key', () => {
    const { ['a.title']: _, ...missing } = german;
    expect(problems('de', missing, english)).toEqual(['a.title is missing']);
  });

  it('find a placeholder that does not match', () => {
    expect(problems('de', { ...german, 'a.title': 'Partien von {user}' }, english)).toEqual([
      'a.title has the placeholders user, English name',
    ]);
  });

  it('find a plural category the language does not have', () => {
    expect(problems('de', { ...german, 'a.games': { one: '{count} Partie', few: '{count} Partien' } }, english)).toEqual(
      ['a.games has the categories few,one, de has one,other'],
    );
  });

  it('find an ß in German', () => {
    expect(problems('de', { ...german, 'a.title': 'Grösse und Grüße von {name}' }, english)).toEqual([
      'ß: German is written with "ss" (Swiss spelling)',
    ]);
  });

  it('find a plural or a tag in a text of the Java side', () => {
    expect(javaProblems({ 'client.x': { one: 'one', other: 'many' }, 'client.y': 'see <b>this</b>' })).toEqual([
      'client.x is a plural',
      'client.y has tags',
    ]);
  });

  it('find a text written into a component', () => {
    expect(writtenTexts('A.tsx', 'export const A = () => <p title="Close">Hello world {name}</p>;')).toEqual([
      'A.tsx: title="Close"',
      'A.tsx: "Hello world"',
    ]);
    expect(writtenTexts('B.tsx', "export const B = () => <p title={t('x')}>{t('y')} · BestNode</p>;")).toEqual([]);
  });
});
