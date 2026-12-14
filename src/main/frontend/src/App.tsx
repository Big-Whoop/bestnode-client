import { useEffect, useState } from 'react';
import { DisconnectDialog } from '@/components/DisconnectDialog';
import { Logo } from '@/components/Logo';
import { Button } from '@/components/ui/button';
import { Dialog } from '@/components/ui/dialog';
import { Switch } from '@/components/ui/switch';
import { api } from '@/lib/api';
import { maintenanceAction, maintenanceLine } from '@/lib/maintenance';
import { updateLine } from '@/lib/update';
import type { ConnectionState, MaintenanceNotice, UpdateView } from '@/lib/types';
import { active, connectTarget, describe, disconnectAction, tokenRefused, tone } from '@/lib/connection';
import { useLive } from '@/lib/live';
import { hashParam, usePage, type Page } from '@/lib/router';
import { cn } from '@/lib/utils';
import { EnginesPage } from '@/pages/EnginesPage';
import { GeneralPage } from '@/pages/GeneralPage';
import { PlayPage } from '@/pages/PlayPage';
import { ServersPage } from '@/pages/ServersPage';
import { SetupWizard } from '@/pages/SetupWizard';
import { StatusPage } from '@/pages/StatusPage';

/** Where this browser keeps the server connected last, for the header's switch after a restart of the client. */
const LAST_SERVER = 'bestnode-last-server';

function remembered(): string | null {
  try {
    return window.localStorage.getItem(LAST_SERVER);
  } catch {
    return null;
  }
}

const TONES = { success: 'bg-success', warning: 'bg-warning', danger: 'bg-danger', muted: 'bg-muted-foreground' };

/** The line about a new version under the header (F25): "BestNode client 0.9.0 is ready · What's new · Update now". */
function UpdateBanner({ update }: { update: UpdateView | null }) {
  const [error, setError] = useState<string | null>(null);
  const line = updateLine(update);
  if (update === null || line === null) {
    return null;
  }
  const tone = update.state === 'undone' || update.state === 'failed' ? 'text-danger' : update.state === 'installing' ? 'text-info-foreground' : '';
  return (
    <div className="bg-card mb-3 flex flex-wrap items-center gap-x-2 gap-y-1 rounded-md border border-border px-3 py-2 text-sm">
      <span className={tone}>{line}</span>
      {update.notes && update.state !== 'undone' && (
        <>
          <span className="text-muted-foreground">·</span>
          <a href={update.notes} target="_blank" rel="noreferrer" className="text-link hover:underline">
            What&apos;s new
          </a>
        </>
      )}
      {update.state === 'ready' && update.installable && (
        <>
          <span className="text-muted-foreground">·</span>
          <button type="button" className="text-link hover:underline" onClick={() => api.installUpdate().catch((e: Error) => setError(e.message))}>
            Update now
          </button>
        </>
      )}
      {update.state === 'needs-installer' && update.installers && (
        <>
          <span className="text-muted-foreground">·</span>
          <a href={update.installers} target="_blank" rel="noreferrer" className="text-link hover:underline">
            Download the installer
          </a>
        </>
      )}
      {update.state === 'undone' && update.undone && <span className="text-muted-foreground">: {update.undone.reason}</span>}
      {error && <span className="text-danger">{error}</span>}
    </div>
  );
}

/** The yellow notice at the top centre (F27): a server's scheduled update, or a refusal of this client as too old. */
function MaintenanceBanner({ notice, connection, update }: { notice: MaintenanceNotice | null; connection: ConnectionState | null; update: UpdateView | null }) {
  const [error, setError] = useState<string | null>(null);
  const [, setTick] = useState(0);
  useEffect(() => {
    // the line changes at T and disappears at reconnectAt
    const timer = window.setInterval(() => setTick((tick) => tick + 1), 15_000);
    return () => window.clearInterval(timer);
  }, []);
  const line = maintenanceLine(notice, connection, update?.version);
  if (line === null) {
    return null;
  }
  const action = maintenanceAction(notice, connection, update);
  return (
    <div className="mb-3 flex justify-center" data-maintenance>
      <div role="status" className="rounded-md bg-warning px-3 py-1.5 text-center text-sm font-medium text-card">
        {line}
        {action === 'update-now' && (
          <>
            {' · '}
            <button type="button" className="underline" onClick={() => api.installUpdate().catch((e: Error) => setError(e.message))}>
              Update now
            </button>
          </>
        )}
        {action === 'updating' && ' · Updating…'}
        {error && ` · ${error}`}
      </div>
    </div>
  );
}

export function App() {
  const page = usePage();
  const [live, replaceSettings] = useLive();
  const { settings, connection, games } = live;
  const [quitting, setQuitting] = useState<'ask' | 'done' | null>(null);
  const [disconnecting, setDisconnecting] = useState(false);
  const [connectError, setConnectError] = useState<string | null>(null);
  const [connecting, setConnecting] = useState(false);
  // Quit or Disconnect in the tray icon's menu while games run opens the UI with the question (F29); the games come with the live data
  useEffect(() => {
    const ask = hashParam(window.location.hash, 'ask');
    if (ask === 'quit') {
      window.history.replaceState(null, '', '#/status');
      setQuitting('ask');
    } else if (ask === 'disconnect') {
      window.history.replaceState(null, '', '#/servers');
      setDisconnecting(true);
    }
  }, []);
  const phase = connection?.phase ?? null;
  // an error of the header's switch stands until the connection moves on
  useEffect(() => setConnectError(null), [phase]);
  const busy = connection !== null && active(connection);
  const usedServer = busy ? connection.server : null;
  useEffect(() => {
    if (usedServer !== null) {
      try {
        window.localStorage.setItem(LAST_SERVER, usedServer);
      } catch {
        // the switch then falls back to the server connected at start, or the first
      }
    }
  }, [usedServer]);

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

  if (quitting === 'done') {
    return (
      <div className="mx-auto max-w-xl p-6">
        <h1 className="mb-2 text-lg font-bold">BestNode client</h1>
        <p>The client has quit. Start it again from its icon; this page can be closed.</p>
      </div>
    );
  }

  const quit = () =>
    api
      .quit()
      .then(() => setQuitting('done'))
      .catch(() => setQuitting(null));

  if (page === 'setup') {
    return (
      <div className="mx-auto max-w-4xl p-3 sm:p-4">
        <header className="mb-3 flex items-center gap-4">
          <span className="flex items-center gap-1.5 text-lg font-bold tracking-tight">
            <Logo className="-my-2 h-15 w-15" />
            <span>
              Best<span className="text-brand">Node</span> client
            </span>
          </span>
          <span className="text-muted-foreground text-sm">Setup</span>
          <a
            className="text-link ml-auto text-sm hover:underline"
            href="#/status"
            onClick={() => {
              // leaving the setup cancels its downloads (F25)
              api.cancelInstalls().catch(() => undefined);
            }}
          >
            Leave setup
          </a>
        </header>
        <SetupWizard live={live} />
      </div>
    );
  }

  const disconnect = () => {
    if (disconnectAction(connection?.phase ?? 'OFFLINE', games.length) === 'now') {
      api.disconnect('now').then(() => setConnectError(null)).catch((e: Error) => setConnectError(e.message));
    } else {
      setDisconnecting(true);
    }
  };
  const target = settings === null ? null : connectTarget(settings.servers, connection, remembered(), settings.connectAtStart);
  // the header's switch never ends running games without asking, also not while it waits for them
  const switchOff = () => (games.length > 0 ? setDisconnecting(true) : disconnect());
  const connect = (id: string) => {
    setConnecting(true);
    (tokenRefused(connection, id) ? api.authorize(id) : api.connect(id))
      .then(() => setConnectError(null))
      .catch((e: Error) => setConnectError(e.message))
      .finally(() => setConnecting(false));
  };
  const measuring = settings !== null && settings.measuring !== null;
  const link = (target: Page, label: string) => (
    <a href={`#/${target}`} className={page === target ? 'font-semibold' : 'text-muted-foreground hover:text-foreground'}>
      {label}
    </a>
  );
  return (
    // every tab as wide as the Play tab's matrix needs, so that nothing moves when the tab changes
    <div className="mx-auto max-w-[96rem] p-3 sm:p-4">
      <header className="mb-3 flex flex-wrap items-center gap-x-4 gap-y-2">
        <a href="#/status" className="flex items-center gap-1.5 text-lg font-bold tracking-tight">
          <Logo className="-my-2 h-15 w-15" />
          <span>
            Best<span className="text-brand">Node</span> client
          </span>
        </a>
        <nav className="flex gap-3 text-sm">
          {link('status', 'Status')}
          {link('engines', 'Engines')}
          {link('play', 'Play')}
          {link('servers', 'Servers')}
          {link('general', 'General')}
        </nav>
        <div className="ml-auto flex items-center gap-2 text-sm">
          {connectError && <span className="text-danger">{connectError} ·</span>}
          {busy ? (
            <Switch
              checked
              label=""
              title={connection.phase === 'AUTHORIZING' ? 'Cancel' : `Disconnect from ${connection.server}`}
              onCheckedChange={switchOff}
            />
          ) : target !== null ? (
            <Switch
              checked={false}
              label=""
              disabled={connecting || measuring}
              title={measuring ? 'The engines are being measured; connect when that has ended' : `Connect to ${target}`}
              onCheckedChange={() => connect(target)}
            />
          ) : (
            settings !== null && (
              <a href="#/servers" className="text-link hover:underline">
                Add a server
              </a>
            )
          )}
          <span className={cn('inline-block h-2.5 w-2.5 rounded-full', TONES[connection ? tone(connection.phase) : 'muted'])} />
          <span>
            {connection ? describe(connection) : '…'}
            {!busy && target !== null && phase === 'OFFLINE' && <span className="text-muted-foreground"> · {target}</span>}
            {phase === 'AUTHORIZING' && page !== 'servers' && (
              <>
                {' · '}
                <a href="#/servers" className="text-link hover:underline">
                  Approve
                </a>
              </>
            )}
          </span>
          {!live.online && <span className="text-danger">· client not reachable</span>}
          <Button variant="outline" className="ml-2" onClick={() => (games.length > 0 ? setQuitting('ask') : quit())}>
            Quit client
          </Button>
        </div>
      </header>
      <MaintenanceBanner notice={live.maintenance} connection={connection} update={live.update} />
      <UpdateBanner update={live.update} />
      <main>
        {settings === null ? (
          <p className="text-muted-foreground">Loading…</p>
        ) : page === 'engines' ? (
          <EnginesPage settings={settings} server={connection?.server ?? null} catalogue={live.catalogue} onSaved={replaceSettings} />
        ) : page === 'play' ? (
          <PlayPage settings={settings} server={connection?.server ?? null} onSaved={replaceSettings} />
        ) : page === 'servers' ? (
          <ServersPage settings={settings} connection={connection} onDisconnect={disconnect} onSaved={replaceSettings} />
        ) : page === 'general' ? (
          <GeneralPage settings={settings} update={live.update} maintenance={live.maintenance} />
        ) : (
          <StatusPage live={live} settings={settings} />
        )}
      </main>
      {disconnecting && (
        <DisconnectDialog
          games={games}
          onClose={() => setDisconnecting(false)}
          onDisconnect={(when) => {
            api.disconnect(when).then(() => setConnectError(null)).catch((e: Error) => setConnectError(e.message));
            setDisconnecting(false);
          }}
        />
      )}
      {quitting === 'ask' && (
        <Dialog title="Quit the client?" onClose={() => setQuitting(null)}>
          <p className="text-sm">
            {games.length === 1 ? 'A game runs' : `${games.length} games run`} on this client. Quitting ends its engines now; the server
            decides what becomes of the games, as when the connection is lost.
          </p>
          <div className="mt-4 flex justify-end gap-2">
            <Button variant="outline" onClick={() => setQuitting(null)}>
              Cancel
            </Button>
            <Button variant="danger" onClick={quit}>
              Quit client
            </Button>
          </div>
        </Dialog>
      )}
    </div>
  );
}
