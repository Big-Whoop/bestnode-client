import type { UpdateView } from '@/lib/types';

/** The header's line about a new version (F25), null when there is nothing to say. */
export function updateLine(update: UpdateView | null): string | null {
  if (update === null || update.latest === null) {
    return update?.state === 'undone' && update.undone ? `Update to ${update.undone.version} failed and was undone` : null;
  }
  switch (update.state) {
    case 'ready':
      return `BestNode client ${update.latest} is ready`;
    case 'installing':
      return update.runningGames > 0
        ? `Installing ${update.latest} after ${update.runningGames} running ${update.runningGames === 1 ? 'game' : 'games'}`
        : `Installing ${update.latest}…`;
    case 'downloading':
      return `Downloading BestNode client ${update.latest}`;
    case 'available':
      return `BestNode client ${update.latest} is available`;
    case 'needs-installer':
      // no installers in a container (F31): the new image brings the newer Java
      return update.installers === null
        ? `${update.latest} needs the new image: pull it and start the container again`
        : `${update.latest} needs a new installation`;
    case 'next-start':
      return `BestNode client ${update.latest} runs from the next start`;
    case 'undone':
      return `Update to ${update.latest} failed and was undone`;
    default:
      return null;
  }
}

/** The Status tab's note after an update, such as "Updated to 0.9.0 at 04:12". */
export function updatedText(update: UpdateView | null, locale?: string): string | null {
  if (update === null || update.updatedAt === null) {
    return null;
  }
  const at = new Date(update.updatedAt).toLocaleTimeString(locale, { hour: '2-digit', minute: '2-digit' });
  return `Updated to ${update.version} at ${at}`;
}
