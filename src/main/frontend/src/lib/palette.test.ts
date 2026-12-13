import { describe, expect, it } from 'vitest';

// Every colour the UI uses is a named colour of the palette at the top of index.css (see its comment). A colour
// outside the palette needs a reason in its pull request and an entry there, not a literal somewhere else.
const sources = import.meta.glob<string>(['/src/**/*.{ts,tsx,css}', '!/src/**/*.test.ts'], {
  query: '?raw',
  import: 'default',
  eager: true,
});

const COLOUR_LITERAL = /#[0-9a-fA-F]{3,8}\b|\b(?:rgba?|hsla?|oklch|oklab|lab|lch|hwb)\(/g;
// Tailwind's own colour scales (bg-red-600, text-zinc-500, ...) and black and white bypass the palette.
const TAILWIND_COLOUR =
  /\b(?:bg|text|border|ring|outline|fill|stroke|from|via|to|accent|caret|decoration|divide|shadow)-(?:(?:slate|gray|zinc|neutral|stone|red|orange|amber|yellow|lime|green|emerald|teal|cyan|sky|blue|indigo|violet|purple|fuchsia|pink|rose)-\d{2,3}|black|white)\b/g;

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
});
