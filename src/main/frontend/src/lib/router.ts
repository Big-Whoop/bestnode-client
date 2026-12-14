import { useEffect, useState } from 'react';

export type Page = 'status' | 'engines' | 'play' | 'servers' | 'general' | 'setup';

const PAGES: Page[] = ['status', 'engines', 'play', 'servers', 'general', 'setup'];

/** The page a location hash names; the status page by default. */
export function pageOf(hash: string): Page {
  const name = hash.replace(/^#\/?/, '').split('?')[0];
  return (PAGES as string[]).includes(name) ? (name as Page) : 'status';
}

/** A parameter of the hash, `#/setup?server=https://…` (F25). */
export function hashParam(hash: string, name: string): string | null {
  const query = hash.split('?')[1];
  return query === undefined ? null : new URLSearchParams(query).get(name);
}

export function usePage(): Page {
  const [page, setPage] = useState<Page>(() => pageOf(window.location.hash));
  useEffect(() => {
    const changed = () => setPage(pageOf(window.location.hash));
    window.addEventListener('hashchange', changed);
    return () => window.removeEventListener('hashchange', changed);
  }, []);
  return page;
}
