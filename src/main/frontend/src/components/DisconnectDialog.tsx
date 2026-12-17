import { t } from '@/lib/i18n';
import { Button } from '@/components/ui/button';
import { Dialog } from '@/components/ui/dialog';
import { heldGames, heldWarning } from '@/lib/connection';
import type { GameView } from '@/lib/types';

/** Asks how to disconnect while games run: after them, or now. */
export function DisconnectDialog({
  games,
  onDisconnect,
  onClose,
}: {
  games: GameView[];
  onDisconnect: (when: 'now' | 'after-games') => void;
  onClose: () => void;
}) {
  const held = heldGames(games).length;
  return (
    <Dialog title={t('disconnect.title')} onClose={onClose}>
      <p className="text-sm">{t('disconnect.plays', { count: games.length })}</p>
      {held > 0 && (
        <p className="mt-2 text-sm text-warning" data-held-warning>
          {heldWarning(held)}
        </p>
      )}
      <div className="mt-4 flex flex-col gap-2">
        <Button onClick={() => onDisconnect('after-games')}>{t('disconnect.afterGames')}</Button>
        <p className="text-muted-foreground text-xs">{t('disconnect.afterGamesText')}</p>
        <Button variant="danger" onClick={() => onDisconnect('now')}>
          {t('disconnect.now')}
        </Button>
        <p className="text-muted-foreground text-xs">{t('disconnect.nowText')}</p>
      </div>
    </Dialog>
  );
}
