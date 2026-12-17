import { t } from '@/lib/i18n';
import type { EngineView } from '@/lib/types';

/** The longest name an engine is shown under (F23), as the server accepts it. */
export const MAX_DISPLAY_NAME = 40;

/**
 * What is wrong with a display name typed in the engine dialog (F23), or null: at most 40 characters, no control
 * characters, and no name another engine of this client is shown under, ignoring case. Empty is fine: the engine is
 * then shown under its UCI name.
 *
 * @param key the engine's key, null for a new engine
 */
export function displayNameProblem(name: string, key: string | null, engines: EngineView[]): string | null {
  const trimmed = name.trim();
  if (trimmed === '') {
    return null;
  }
  if (trimmed.length > MAX_DISPLAY_NAME) {
    return t('names.tooLong', { max: MAX_DISPLAY_NAME });
  }
  // eslint-disable-next-line no-control-regex
  if (/[\u0000-\u001f\u007f-\u009f]/.test(trimmed)) {
    return t('names.control');
  }
  // as the client checks it: against the names the others are shown under without this engine, so a numbered default
  // name counts by the name it shares
  const lower = trimmed.toLowerCase();
  const other = engines.find(
    (engine) =>
      engine.key !== key &&
      (engine.shownName.toLowerCase() === lower ||
        (engine.displayName === null && engine.collidesWith?.toLowerCase() === lower)),
  );
  return other ? t('names.taken', { name: trimmed }) : null;
}
