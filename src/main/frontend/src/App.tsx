import { useEffect, useRef, useState } from 'react';
import { Button } from '@/components/ui/button';
import { api } from '@/lib/api';
import { describe, heldGames, heldWarning, tone } from '@/lib/connection';
import { useLive } from '@/lib/live';
import { announcedSnapshot } from '@/lib/reconnect';
import { usePage, type Page } from '@/lib/router';
import { cn } from '@/lib/utils';
import { EnginesPage } from '@/pages/EnginesPage';
import { GeneralPage } from '@/pages/GeneralPage';
import { ServersPage } from '@/pages/ServersPage';
import { StatusPage } from '@/pages/StatusPage';

const TONES = { success: 'bg-success', warning: 'bg-warning', danger: 'bg-danger', muted: 'bg-muted-foreground' };

export function App() {
  const page = usePage();
  const [live, replaceSettings] = useLive();
  const { settings, connection, games } = live;

  // what the server was told at the connect; a change since then is announced only at the next connect
  const announced = useRef<string | null>(null);
  const [reconnectTo, setReconnectTo] = useState<string | null>(null);
  useEffect(() => {
    if (connection?.phase === 'CONNECTED' && announced.current === null && settings) {
      announced.current = announcedSnapshot(settings);
    }
    if (connection && connection.phase !== 'CONNECTED' && connection.phase !== 'DISCONNECTING') {
      announced.current = null;
    }
    if (connection?.phase === 'OFFLINE' && reconnectTo !== null) {
      const id = reconnectTo;
      setReconnectTo(null);
      api.connect(id).catch(() => undefined);
    }
  }, [connection, settings, reconnectTo]);
  const changedSinceConnect =
    connection?.phase === 'CONNECTED' && settings !== null && announced.current !== null && announced.current !== announcedSnapshot(settings);

  if (live.locked) {
    return (
      <div className="mx-auto max-w-xl p-6">
        <h1 className="mb-2 text-lg font-bold">BestNode client</h1>
        <p>
          This browser has not been let in. The client listens beyond this machine, so open the address with the key that it wrote to its log at startup, or start
          the client again on its machine: it opens the UI in the default browser.
        </p>
      </div>
    );
  }

  const link = (target: Page, label: string) => (
    <a href={`#/${target}`} className={page === target ? 'font-semibold' : 'text-muted-foreground hover:text-foreground'}>
      {label}
    </a>
  );
  return (
    <div className="mx-auto max-w-6xl p-3 sm:p-4">
      <header className="mb-3 flex flex-wrap items-center gap-x-4 gap-y-2">
        <a href="#/status" className="text-lg font-bold tracking-tight">
          BestNode client
        </a>
        <nav className="flex gap-3 text-sm">
          {link('status', 'Status')}
          {link('engines', 'Engines')}
          {link('servers', 'Servers')}
          {link('general', 'General')}
        </nav>
        <div className="ml-auto flex items-center gap-2 text-sm">
          <span className={cn('inline-block h-2.5 w-2.5 rounded-full', TONES[connection ? tone(connection.phase) : 'muted'])} />
          <span>{connection ? describe(connection) : '…'}</span>
          {!live.online && <span className="text-danger">· client not reachable</span>}
        </div>
      </header>
      {changedSinceConnect && connection?.server && heldGames(games).length > 0 && (
        <div className="border-warning mb-3 rounded-md border px-3 py-2 text-sm">
          Engines or limits changed since the client connected. Reconnect once the pause on the server is over:{' '}
          {heldWarning(heldGames(games).length)}
        </div>
      )}
      {changedSinceConnect && connection?.server && heldGames(games).length === 0 && (
        <div className="border-warning mb-3 flex flex-wrap items-center gap-3 rounded-md border px-3 py-2 text-sm">
          <span className="flex-1">
            Engines or limits changed since the client connected. The server learns about them when the client connects again.
          </span>
          <Button
            variant="outline"
            disabled={reconnectTo !== null}
            onClick={() => {
              setReconnectTo(connection.server);
              api.disconnect(games.length > 0 ? 'after-games' : 'now').catch(() => setReconnectTo(null));
            }}
          >
            {reconnectTo !== null ? 'Reconnecting after the running games…' : 'Reconnect to announce the changes'}
          </Button>
        </div>
      )}
      <main>
        {settings === null ? (
          <p className="text-muted-foreground">Loading…</p>
        ) : page === 'engines' ? (
          <EnginesPage settings={settings} onSaved={replaceSettings} />
        ) : page === 'servers' ? (
          <ServersPage settings={settings} connection={connection} games={games} onSaved={replaceSettings} />
        ) : page === 'general' ? (
          <GeneralPage settings={settings} onSaved={replaceSettings} />
        ) : (
          <StatusPage live={live} settings={settings} />
        )}
      </main>
    </div>
  );
}
