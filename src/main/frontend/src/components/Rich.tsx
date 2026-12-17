import { Fragment, type ReactNode } from 'react';
import { t, type MessageKey } from '@/lib/i18n';

/**
 * A text of the language files with marks such as `<link>privacy page</link>`, each turned into an element by the
 * function of the same name; placeholders as in {@link t}.
 */
export function Rich({
  k,
  params,
  tags,
}: {
  k: MessageKey;
  params?: Record<string, string | number | null | undefined>;
  tags: Record<string, (children: ReactNode) => ReactNode>;
}) {
  return <>{rich(t(k, params), tags)}</>;
}

/** Splits a text at its `<tag>...</tag>` marks (not nested) and renders each by its function. */
export function rich(text: string, tags: Record<string, (children: ReactNode) => ReactNode>): ReactNode[] {
  const parts: ReactNode[] = [];
  const mark = /<(\w+)>(.*?)<\/\1>/gs;
  let last = 0;
  for (const match of text.matchAll(mark)) {
    parts.push(text.slice(last, match.index));
    const render = tags[match[1]];
    parts.push(<Fragment key={match.index}>{render ? render(match[2]) : match[2]}</Fragment>);
    last = match.index + match[0].length;
  }
  parts.push(text.slice(last));
  return parts;
}
