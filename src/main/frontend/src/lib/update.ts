import { t } from '@/lib/i18n';
import type { UpdateView } from '@/lib/types';

/** The header's line about a new version (F25), null when there is nothing to say. */
export function updateLine(update: UpdateView | null): string | null {
  if (update === null || update.latest === null) {
    return update?.state === 'undone' && update.undone ? t('update.undone', { version: update.undone.version }) : null;
  }
  switch (update.state) {
    case 'ready':
      return t('update.ready', { version: update.latest });
    case 'installing':
      return update.runningGames > 0
        ? t('update.installingAfter', { version: update.latest, count: update.runningGames })
        : t('update.installing', { version: update.latest });
    case 'downloading':
      return t('update.downloadingVersion', { version: update.latest });
    case 'available':
      return t('update.available', { version: update.latest });
    case 'needs-installer':
      // no installers in a container (F31): the new image brings the newer Java
      return update.installers === null
        ? t('update.needsImage', { version: update.latest })
        : t('update.needsInstaller', { version: update.latest });
    case 'next-start':
      return t('update.nextStart', { version: update.latest });
    case 'undone':
      return t('update.undone', { version: update.latest });
    default:
      return null;
  }
}

/** The header's line about an installation whose own Java lacks security fixes (server ADR 0069), null when it is current. */
export function javaLine(update: UpdateView | null): string | null {
  if (!update?.java || update.state === 'needs-installer' || update.state === 'next-start') {
    return null;
  }
  const versions = { running: update.java.running, latest: update.java.latest };
  if (update.java.nextStart) {
    return t('update.javaNextStart', versions);
  }
  return update.installers === null ? t('update.javaImage', versions) : t('update.javaInstaller', versions);
}

/** The Status tab's note after an update, such as "Updated to 0.9.0 at 04:12". */
export function updatedText(update: UpdateView | null, locale?: string): string | null {
  if (update === null || update.updatedAt === null) {
    return null;
  }
  const at = new Date(update.updatedAt).toLocaleTimeString(locale, { hour: '2-digit', minute: '2-digit' });
  return t('update.updated', { version: update.version, time: at });
}
