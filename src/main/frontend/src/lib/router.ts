import { useEffect, useState } from 'react';

export type Page = 'status' | 'engines' | 'play' | 'servers' | 'general';

const PAGES: Page[] = ['status', 'engines', 'play', 'servers', 'general'];

/** The page a location hash names; the status page by default. */
export function pageOf(hash: string): Page {
  const name = hash.replace(/^#\/?/, '');
  return (PAGES as string[]).includes(name) ? (name as Page) : 'status';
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
