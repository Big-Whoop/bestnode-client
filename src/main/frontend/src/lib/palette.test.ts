import { describe, expect, it } from 'vitest';

// Every colour the UI uses is a named colour of the palette at the top of index.css (see its comment), never a
// literal somewhere else; the palette itself changes only as the comment on APPROVED below says.
const sources = import.meta.glob<string>(['/src/**/*.{ts,tsx,css}', '!/src/**/*.test.ts'], {
  query: '?raw',
  import: 'default',
  eager: true,
});

// The favicon and the repository's logo files (branding/) cannot use the palette's names.
const logoFiles = import.meta.glob<string>(['/public/*.svg', '../../../../../branding/*.svg'], {
  query: '?raw',
  import: 'default',
  eager: true,
});

const COLOUR_LITERAL = /#[0-9a-fA-F]{3,8}\b|\b(?:rgba?|hsla?|oklch|oklab|lab|lch|hwb)\(/g;
// Tailwind's own colour scales (bg-red-600, text-zinc-500, ...) and black and white bypass the palette.
const TAILWIND_COLOUR =
  /\b(?:bg|text|border|ring|outline|fill|stroke|from|via|to|accent|caret|decoration|divide|shadow)-(?:(?:slate|gray|zinc|neutral|stone|red|orange|amber|yellow|lime|green|emerald|teal|cyan|sky|blue|indigo|violet|purple|fuchsia|pink|rose)-\d{2,3}|black|white)\b/g;

// The palette as Peter approved it (the server's ADR 0036, client ADR 1004). Only Peter changes it: a new, changed
// or removed colour needs his consent to that one change, asked as a single explicit question and answered by
// him, never read from a mockup, a list of questions or a spec. With that consent, change this list in the same
// pull request, name the question there, and keep the server's palette in step.
const APPROVED: Record<string, string> = {
  'slate-20': '#0a152c',
  'slate-24': '#151f32',
  'slate-27': '#182645',
  'slate-33': '#243457',
  'slate-40': '#34476e',
  'slate-44': '#475369',
  'slate-80': '#b4bed2',
  'slate-84': '#c2cbdb',
  'slate-94': '#e7ebf3',
  'ice-86': '#c1d2ef', // Peter 2026-12-16: light theme B (ice-86/90/93 added, slate-88/92/96 removed), two card questions
  'ice-90': '#d0ddf5',
  'ice-93': '#dee8fb',
  'mist-99': '#f8faff',
  'graphite-24': '#1d1f23',
  'blue-48': '#3e5c96',
  'bright-blue-75': '#7fb0ff',
  'indigo-39': '#2727af',
  'indigo-50': '#4b4bd7',
  'indigo-68': '#7f8cf9',
  'green-53': '#00832e',
  'green-75': '#53ca6d',
  'amber-56': '#ae5c00',
  'amber-80': '#faab3f',
  'red-53': '#c51e21',
  'red-72': '#fd7468',
};

function paletteBlock(css: string): { start: number; end: number } {
  const start = css.indexOf(':root {');
  return { start, end: css.indexOf('}', start) };
}

describe('palette', () => {
  const css = sources['/src/index.css'];

  it('names every colour in one block at the top of index.css', () => {
    const { start, end } = paletteBlock(css);
    const block = css.slice(start, end);
    const literals = [...block.matchAll(COLOUR_LITERAL)];
    expect(literals.length).toBeGreaterThan(0);
    for (const line of block.split('\n').slice(1)) {
      if (line.trim()) {
        expect(line).toMatch(/^ {2}--[a-z]+(?:-[a-z]+)*(?:-\d+)?: \S.*;$/);
      }
    }
  });

  it('is the palette Peter approved', () => {
    const { start, end } = paletteBlock(css);
    const palette = Object.fromEntries(
      [...css.slice(start, end).matchAll(/^ {2}--([a-z0-9-]+): (.*);$/gm)].map((match) => [match[1], match[2]]),
    );
    expect(palette).toEqual(APPROVED);
  });

  it('has no colour literal outside the palette', () => {
    const { start, end } = paletteBlock(css);
    const strays: string[] = [];
    for (const [path, text] of Object.entries(sources)) {
      const outside = path === '/src/index.css' ? text.slice(0, start) + text.slice(end) : text;
      for (const match of outside.matchAll(COLOUR_LITERAL)) {
        strays.push(`${path}: ${match[0]}`);
      }
    }
    expect(strays).toEqual([]);
  });

  it('uses no Tailwind colour scale', () => {
    const strays: string[] = [];
    for (const [path, text] of Object.entries(sources)) {
      for (const match of text.matchAll(TAILWIND_COLOUR)) {
        strays.push(`${path}: ${match[0]}`);
      }
    }
    expect(strays).toEqual([]);
  });

  it('uses every named colour', () => {
    const { start, end } = paletteBlock(css);
    const names = [...css.slice(start, end).matchAll(/^ {2}(--[a-z0-9-]+):/gm)].map((match) => match[1]);
    const all = Object.values(sources).join('\n');
    const unused = names.filter((name) => !all.includes(`var(${name})`) && !all.includes(`'${name}'`));
    expect(unused).toEqual([]);
  });

  it('draws the logo files only in approved colours', () => {
    const approved = new Set(Object.values(APPROVED));
    const strays: string[] = [];
    for (const [path, text] of Object.entries(logoFiles)) {
      for (const match of text.matchAll(COLOUR_LITERAL)) {
        if (!approved.has(match[0])) {
          strays.push(`${path}: ${match[0]}`);
        }
      }
    }
    expect(Object.keys(logoFiles).length).toBeGreaterThan(4);
    expect(strays).toEqual([]);
  });
});
