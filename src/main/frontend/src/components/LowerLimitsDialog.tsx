import { useState, type ReactNode } from 'react';
import { Button } from '@/components/ui/button';
import { Dialog } from '@/components/ui/dialog';
import { ErrorText } from '@/components/ui/field';
import { footprintText } from '@/lib/footprint';
import { committedText, endsText, enough, meter, tournamentsText, withdrawText } from '@/lib/lowering';
import type { ImpactGame, LimitsImpact, LoweringWhen } from '@/lib/types';
import { cn } from '@/lib/utils';

/**
 * Asks how to lower the limits when what the client is committed to does not fit them (F44): now, choosing the
 * games that end; after the running games; or after the running tournaments, which loses nothing and is preselected.
 * "Lower now…" of a pending lowering offers only now.
 */
export function LowerLimitsDialog({
  impact,
  updated,
  onlyNow = false,
  busy,
  error,
  onLower,
  onClose,
}: {
  impact: LimitsImpact;
  /** Why the dialog shows a fresh impact, such as "Updated: the games changed meanwhile." */
  updated: string | null;
  onlyNow?: boolean;
  busy: boolean;
  error: string | null;
  onLower: (when: LoweringWhen, endGames: string[]) => void;
  onClose: () => void;
}) {
  const [when, setWhen] = useState<LoweringWhen>(onlyNow ? 'now' : 'after-tournaments');
  const [ticked, setTicked] = useState<Set<string>>(new Set());
  const now = impact.now;
  const afterGames = impact.afterGames;
  // a game that ended meanwhile is no longer offered
  const live = new Set((now?.games ?? []).map((game) => game.gameId));
  const chosen = new Set([...ticked].filter((id) => live.has(id)));
  const ready = when !== 'now' || (now != null && enough(now, chosen));
  const toggle = (game: ImpactGame, on: boolean) =>
    setTicked((was) => {
      const next = new Set(was);
      if (on) next.add(game.gameId);
      else next.delete(game.gameId);
      return next;
    });

  const nowCost = now ? withdrawText(now.entries) : null;
  const afterGamesCost = afterGames ? withdrawText(afterGames.entries, true) : null;
  const running = afterGames?.games.length ?? 0;

  return (
    <Dialog title={onlyNow ? 'Lower the limits now?' : 'Lower the limits while games run?'} onClose={onClose} wide>
      <div className="space-y-3 text-sm" data-lower-dialog>
        {updated && (
          <p className="text-warning font-medium" role="status" data-updated>
            {updated}
          </p>
        )}
        {committedText(impact).map((line) => (
          <p key={line}>{line}</p>
        ))}
        <div className="space-y-2" role="radiogroup" aria-label="When to lower the limits">
          <Choice value="now" when={when} setWhen={setWhen} title="Now">
            {nowCost ? <p className="text-danger">{nowCost}</p> : null}
            <p className={cn(nowCost ? 'text-muted-foreground' : 'text-danger')}>
              Tick the running games to end: a game with one engine here is lost by it, a game with both engines here is aborted and
              played again.
            </p>
            {when === 'now' && now && (
              <div className="mt-2 space-y-2">
                <div className="space-y-0.5" data-meter>
                  {meter(now, chosen).map((line) => (
                    <p key={line.text} className={cn('font-medium', line.ok ? 'text-success' : 'text-danger')}>
                      {line.text} {line.ok ? '✓' : ''}
                    </p>
                  ))}
                </div>
                <ul className="border-border divide-border divide-y rounded-md border">
                  {now.games.map((game) => {
                    const on = game.forced || chosen.has(game.gameId);
                    return (
                      <li key={game.gameId}>
                        <label className={cn('flex items-start gap-2 px-2 py-1.5', !game.forced && 'cursor-pointer')}>
                          <input
                            type="checkbox"
                            className="mt-0.5"
                            checked={on}
                            disabled={game.forced || busy}
                            onChange={(event) => toggle(game, event.target.checked)}
                          />
                          <span className="min-w-0 flex-1">
                            <span className="font-medium">
                              {game.white} – {game.black}
                            </span>
                            <span className="text-muted-foreground block text-xs">
                              {[game.tournament, game.round && `round ${game.round}`, game.started && `started ${new Date(game.started).toLocaleTimeString()}`]
                                .filter(Boolean)
                                .join(' · ')}
                            </span>
                          </span>
                          <span className="text-right text-xs whitespace-nowrap">
                            <span className="block">
                              {footprintText(game.cost)}
                              {game.autoCost.threads > 0 || game.autoCost.memoryMb > 0 ? ' · auto' : ''}
                            </span>
                            {on && <span className={cn('block', game.bothSeats && !game.forced ? 'text-warning' : 'text-danger')}>{endsText(game)}</span>}
                          </span>
                        </label>
                      </li>
                    );
                  })}
                </ul>
              </div>
            )}
          </Choice>
          {!onlyNow && (
            <>
              <Choice value="after-games" when={when} setWhen={setWhen} title="After the running games">
                <p>
                  Starts no new game beyond the new limits. The limits drop once the running games fit them ({running} running{' '}
                  {running === 1 ? 'game' : 'games'} now).
                </p>
                {afterGamesCost ? <p className="text-danger">{afterGamesCost}</p> : <p className="text-success">Nothing is lost.</p>}
              </Choice>
              <Choice value="after-tournaments" when={when} setWhen={setWhen} title="After the running tournaments">
                <p>
                  The running tournaments go on with the current limits: {tournamentsText(impact.afterTournaments)}. The limits drop when
                  they have ended. Until then this client enters no new tournament.
                </p>
                <p className="text-success">Nothing is lost.</p>
              </Choice>
            </>
          )}
        </div>
        <p className="text-muted-foreground">Lowering now or after the running games can cost games and tournaments.</p>
        <ErrorText error={error} />
        <div className="flex justify-end gap-2">
          <Button variant="outline" onClick={onClose}>
            Cancel
          </Button>
          <Button
            variant={when === 'after-tournaments' ? 'default' : 'danger'}
            disabled={busy || !ready}
            onClick={() => onLower(when, when === 'now' ? [...chosen] : [])}
          >
            Lower the limits
          </Button>
        </div>
      </div>
    </Dialog>
  );
}

function Choice({
  value,
  when,
  setWhen,
  title,
  children,
}: {
  value: LoweringWhen;
  when: LoweringWhen;
  setWhen: (when: LoweringWhen) => void;
  title: string;
  children: ReactNode;
}) {
  const selected = when === value;
  return (
    <div
      className={cn('rounded-md border p-2', selected ? 'border-primary ring-primary ring-1' : 'border-border')}
      data-choice={value}
      data-selected={selected || undefined}
    >
      <label className="flex cursor-pointer items-center gap-2 font-medium">
        <input type="radio" name="lowering-when" checked={selected} onChange={() => setWhen(value)} />
        {title}
      </label>
      <div className="mt-1 space-y-1 pl-6">{children}</div>
    </div>
  );
}
