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
    <Dialog title="Disconnect while games run?" onClose={onClose}>
      <p className="text-sm">
        The client plays {games.length} {games.length === 1 ? 'game' : 'games'} now.
      </p>
      {held > 0 && (
        <p className="mt-2 text-sm text-warning" data-held-warning>
          {heldWarning(held)}
        </p>
      )}
      <div className="mt-4 flex flex-col gap-2">
        <Button onClick={() => onDisconnect('after-games')}>After the running games</Button>
        <p className="text-muted-foreground text-xs">New games are refused; the client disconnects when the last one ends.</p>
        <Button variant="danger" onClick={() => onDisconnect('now')}>
          Now
        </Button>
        <p className="text-muted-foreground text-xs">The running games are lost by abandonment.</p>
      </div>
    </Dialog>
  );
}
