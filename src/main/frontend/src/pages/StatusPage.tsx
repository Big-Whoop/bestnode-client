import { Fragment } from 'react';
import { PendingLowering } from '@/components/PendingLowering';
import { Button } from '@/components/ui/button';
import { Card, CardContent, CardHeader } from '@/components/ui/card';
import { api } from '@/lib/api';
import { clock, describe, heldText, reconnecting, timeControl } from '@/lib/connection';
import { footprintText, gameEngineText, memoryText } from '@/lib/footprint';
import type { Live } from '@/lib/live';
import type { Settings } from '@/lib/types';
import { updatedText } from '@/lib/update';
import { cn } from '@/lib/utils';

export function StatusPage({ live, settings }: { live: Live; settings: Settings }) {
  const { connection, games, load, log } = live;
  return (
    <div className="grid grid-cols-[minmax(0,1fr)] gap-3 lg:grid-cols-2">
      <Card>
        <CardHeader>
          <h2 className="font-semibold">Connection</h2>
          <a href="#/servers" className="text-link text-sm hover:underline">
            Servers
          </a>
        </CardHeader>
        <CardContent className="space-y-1 text-sm">
          {connection === null ? (
            <p className="text-muted-foreground">…</p>
          ) : (
            <>
              <p className="font-medium">{describe(connection)}</p>
              {updatedText(live.update) && <p className="text-muted-foreground">{updatedText(live.update)}</p>}
              {connection.software && (
                <p className="text-muted-foreground">
                  {connection.software}, protocol {connection.protocol}
                </p>
              )}
              {reconnecting(connection) && (
                <p className="text-muted-foreground">
                  {reconnecting(connection)}. The client keeps trying until it is signed in again or you disconnect on the{' '}
                  <a href="#/servers" className="text-link hover:underline">Servers</a> page.
                </p>
              )}
              {connection.reason && (
                <p className={connection.phase === 'REFUSED' || connection.phase === 'LOST' ? 'text-danger' : 'text-muted-foreground'}>
                  {connection.phase === 'RECONNECTING' ? 'Last error: ' : ''}
                  {connection.code ? `${connection.code}: ` : ''}
                  {connection.reason}
                </p>
              )}
              <p className="text-muted-foreground text-xs">since {new Date(connection.since).toLocaleString()}</p>
              {connection.phase === 'OFFLINE' && (
                <p className="text-muted-foreground">
                  The client connects only when you say so: choose a server on the <a href="#/servers" className="text-link hover:underline">Servers</a> page.
                </p>
              )}
            </>
          )}
        </CardContent>
      </Card>
      <Card>
        <CardHeader>
          <h2 className="font-semibold">Load</h2>
          <a href="#/play" className="text-link text-sm hover:underline">
            Limits
          </a>
        </CardHeader>
        <CardContent className="space-y-3 text-sm">
          <PendingLowering settings={settings} />
          <Meter label="Threads" value={load?.threads} max={load?.maxThreads} />
          <Meter label="of which auto-joined" value={load?.autoThreads} max={load?.shareThreads} small />
          <Meter label="Memory" value={load?.memoryMb} max={load?.maxMemoryMb} format={memoryText} />
          <Meter label="of which auto-joined" value={load?.autoMemoryMb} max={load?.shareMemoryMb} format={memoryText} small />
          <p className="text-muted-foreground text-xs">
            From the engines' measured footprints. A game starts only if its footprint still fits; auto-joined games also within the
            auto-join share.
          </p>
        </CardContent>
      </Card>
      <Card className="lg:col-span-2">
        <CardHeader>
          <h2 className="font-semibold">Games</h2>
          <span className={games.length > 0 ? 'rounded bg-info-strong px-1.5 text-sm font-semibold text-info-foreground' : 'text-muted-foreground text-sm'}>{games.length} running</span>
        </CardHeader>
        <CardContent className="overflow-x-auto p-0">
          {games.length === 0 ? (
            <p className="text-muted-foreground px-3 py-2 text-sm">No game is running.</p>
          ) : (
            <table className="w-full whitespace-nowrap text-sm">
              <thead className="text-muted-foreground text-left text-xs">
                <tr>
                  <th className="px-3 py-1.5">Engine</th>
                  <th className="px-3 py-1.5">Colour</th>
                  <th className="px-3 py-1.5">Opponent</th>
                  <th className="px-3 py-1.5">Tournament</th>
                  <th className="px-3 py-1.5">Footprint</th>
                  <th className="px-3 py-1.5">Time</th>
                  <th className="px-3 py-1.5">Move</th>
                  <th className="px-3 py-1.5">Clocks</th>
                  <th className="px-3 py-1.5" />
                </tr>
              </thead>
              <tbody className="divide-y divide-border">
                {games.map((game) => (
                  <Fragment key={`${game.gameId}/${game.color}`}>
                  <tr>
                    <td className="px-3 py-1.5 font-medium">
                      {gameEngineText(game, settings.engines)}
                    </td>
                    <td className="px-3 py-1.5">{game.color === 'white' ? 'White' : 'Black'}</td>
                    <td className="px-3 py-1.5">{game.opponent ?? '–'}</td>
                    <td className="px-3 py-1.5">
                      {game.tournament ?? '–'}
                      {game.round ? `, round ${game.round}` : ''}
                      {game.auto && (
                        <span className="text-muted-foreground border-border ml-1.5 rounded border px-1 text-xs" title="The engine joined this tournament by itself">
                          auto
                        </span>
                      )}
                    </td>
                    <td className="px-3 py-1.5 whitespace-nowrap">{game.footprint ? footprintText(game.footprint) : '–'}</td>
                    <td className="px-3 py-1.5">{timeControl(game.timeControl)}</td>
                    <td className="px-3 py-1.5 tabular-nums">{Math.floor(game.moves / 2) + 1}</td>
                    <td className="px-3 py-1.5 tabular-nums">
                      {clock(game.whiteMs)} / {clock(game.blackMs)}
                    </td>
                    <td className="px-3 py-1.5">
                      <a href={game.url} target="_blank" rel="noreferrer" className="text-link hover:underline">
                        Watch
                      </a>
                    </td>
                  </tr>
                  {game.heldSince && (
                    <tr data-held className="border-t-0">
                      <td colSpan={9} className="px-3 pb-2">
                        <span className="flex flex-wrap items-center gap-3">
                          <span className="text-warning">{heldText(game.heldSince)}</span>
                          <Button
                            variant="outline"
                            title="Unloads the engine; the game continues later with a fresh one"
                            onClick={() => void api.release(game.gameId, game.color).catch(() => undefined)}
                          >
                            Release
                          </Button>
                        </span>
                      </td>
                    </tr>
                  )}
                  </Fragment>
                ))}
              </tbody>
            </table>
          )}
        </CardContent>
      </Card>
      <Card className="lg:col-span-2">
        <CardHeader>
          <h2 className="font-semibold">Log</h2>
          <span className="text-muted-foreground text-sm">newest first</span>
        </CardHeader>
        <CardContent className="max-h-96 overflow-y-auto p-0">
          <ul className="divide-y divide-border font-mono text-xs">
            {[...log].reverse().map((line, index) => (
              <li key={`${line.time}-${index}`} className="flex gap-2 px-3 py-1">
                <span className="text-muted-foreground shrink-0">{new Date(line.time).toLocaleTimeString()}</span>
                <span
                  className={
                    line.level === 'ERROR' ? 'text-danger shrink-0' : line.level === 'WARN' ? 'text-warning shrink-0' : 'text-muted-foreground shrink-0'
                  }
                >
                  {line.level.padEnd(5)}
                </span>
                <span className="text-muted-foreground hidden shrink-0 sm:inline">{line.logger}</span>
                <span className="break-all">{line.message}</span>
              </li>
            ))}
          </ul>
        </CardContent>
      </Card>
    </div>
  );
}

/** A bar of what the running games use of a limit, in the running blue (F22). */
function Meter({
  label,
  value,
  max,
  small = false,
  format = String,
}: {
  label: string;
  value: number | undefined;
  max: number | undefined;
  small?: boolean;
  format?: (value: number) => string;
}) {
  const ratio = value !== undefined && max ? Math.min(1, value / max) : 0;
  return (
    <div className={cn('space-y-1', small && 'text-muted-foreground pl-4 text-xs')}>
      <div className="flex justify-between">
        <span>{label}</span>
        <span className="tabular-nums">
          {value === undefined ? '–' : format(value)} of {max === undefined ? '–' : format(max)}
        </span>
      </div>
      <div className={cn('bg-track rounded-full', small ? 'h-1.5' : 'h-2')}>
        <div className={cn('bg-info-strong rounded-full transition-all', small ? 'h-1.5' : 'h-2')} style={{ width: `${ratio * 100}%` }} />
      </div>
    </div>
  );
}
