import { locale, t } from '@/lib/i18n';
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
    <Dialog title={onlyNow ? t('lower.titleNow') : t('lower.title')} onClose={onClose} wide>
      <div className="space-y-3 text-sm" data-lower-dialog>
        {updated && (
          <p className="text-warning font-medium" role="status" data-updated>
            {updated}
          </p>
        )}
        {committedText(impact).map((line) => (
          <p key={line}>{line}</p>
        ))}
        <div className="space-y-2" role="radiogroup" aria-label={t('lower.whenLabel')}>
          <Choice value="now" when={when} setWhen={setWhen} title={t('lower.now')}>
            {nowCost ? <p className="text-danger">{nowCost}</p> : null}
            <p className={cn(nowCost ? 'text-muted-foreground' : 'text-danger')}>
              {t('lower.tick')}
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
                              {[
                                game.tournament,
                                game.round && t('lower.round', { round: game.round }),
                                game.started && t('lower.started', { time: new Date(game.started).toLocaleTimeString(locale()) }),
                              ]
                                .filter(Boolean)
                                .join(' · ')}
                            </span>
                          </span>
                          <span className="text-right text-xs whitespace-nowrap">
                            <span className="block">
                              {footprintText(game.cost)}
                              {game.autoCost.threads > 0 || game.autoCost.memoryMb > 0 ? ` ${t('lower.auto')}` : ''}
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
              <Choice value="after-games" when={when} setWhen={setWhen} title={t('lower.afterGames')}>
                <p>{t('lower.afterGamesText', { count: running })}</p>
                {afterGamesCost ? <p className="text-danger">{afterGamesCost}</p> : <p className="text-success">{t('lower.nothingLost')}</p>}
              </Choice>
              <Choice value="after-tournaments" when={when} setWhen={setWhen} title={t('lower.afterTournaments')}>
                <p>{t('lower.afterTournamentsText', { tournaments: tournamentsText(impact.afterTournaments) })}</p>
                <p className="text-success">{t('lower.nothingLost')}</p>
              </Choice>
            </>
          )}
        </div>
        <p className="text-muted-foreground">{t('lower.cost')}</p>
        <ErrorText error={error} />
        <div className="flex justify-end gap-2">
          <Button variant="outline" onClick={onClose}>
            {t('common.cancel')}
          </Button>
          <Button
            variant={when === 'after-tournaments' ? 'default' : 'danger'}
            disabled={busy || !ready}
            onClick={() => onLower(when, when === 'now' ? [...chosen] : [])}
          >
            {t('lower.button')}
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
