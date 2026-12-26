import { chooseLanguage, t, useLanguage } from '@/lib/i18n';
import { useEffect, useState } from 'react';
import { DisconnectDialog } from '@/components/DisconnectDialog';
import { Logo } from '@/components/Logo';
import { Button } from '@/components/ui/button';
import { Dialog } from '@/components/ui/dialog';
import { Switch } from '@/components/ui/switch';
import { api } from '@/lib/api';
import { maintenanceAction, maintenanceLine } from '@/lib/maintenance';
import { javaLine, updateLine } from '@/lib/update';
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
            {t('update.whatsNew')}
          </a>
        </>
      )}
      {update.state === 'ready' && update.installable && (
        <>
          <span className="text-muted-foreground">·</span>
          <button type="button" className="text-link hover:underline" onClick={() => api.installUpdate().catch((e: Error) => setError(e.message))}>
            {t('update.now')}
          </button>
        </>
      )}
      {update.state === 'needs-installer' && update.installers && (
        <>
          <span className="text-muted-foreground">·</span>
          <a href={update.installers} target="_blank" rel="noreferrer" className="text-link hover:underline">
            {t('update.installer')}
          </a>
        </>
      )}
      {update.state === 'undone' && update.undone && <span className="text-muted-foreground">: {update.undone.reason}</span>}
      {error && <span className="text-danger">{error}</span>}
    </div>
  );
}

/** The line about an installation whose own Java is outdated, with the installer's link where there is one. */
function JavaBanner({ update }: { update: UpdateView | null }) {
  const line = javaLine(update);
  if (update === null || line === null) {
    return null;
  }
  return (
    <div role="status" className="bg-card mb-3 flex flex-wrap items-center gap-x-2 gap-y-1 rounded-md border border-border px-3 py-2 text-sm">
      <span className="text-warning">{line}</span>
      {update.installers && !update.java?.nextStart && (
        <>
          <span className="text-muted-foreground">·</span>
          <a href={update.installers} target="_blank" rel="noreferrer" className="text-link hover:underline">
            {t('update.installer')}
          </a>
        </>
      )}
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
              {t('update.now')}
            </button>
          </>
        )}
        {action === 'updating' && ` · ${t('update.updating')}`}
        {error && ` · ${error}`}
      </div>
    </div>
  );
}

export function App() {
  const page = usePage();
  const [live, replaceSettings] = useLive();
  const { settings, connection, games } = live;
  // the page in the language set on General, else the browser's (F48); a change re-renders every text
  useLanguage();
  const chosenLanguage = settings?.language ?? null;
  useEffect(() => chooseLanguage(chosenLanguage), [chosenLanguage]);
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
        <h1 className="mb-2 text-lg font-bold">{t('app.name')}</h1>
        <p>
          {t('app.locked')}
        </p>
      </div>
    );
  }

  if (quitting === 'done') {
    return (
      <div className="mx-auto max-w-xl p-6">
        <h1 className="mb-2 text-lg font-bold">{t('app.name')}</h1>
        <p>{t('app.quit')}</p>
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
              Best<span className="text-brand">Node</span> {t('app.client')}
            </span>
          </span>
          <span className="text-muted-foreground text-sm">{t('app.setup')}</span>
          <a
            className="text-link ml-auto text-sm hover:underline"
            href="#/status"
            onClick={() => {
              // leaving the setup cancels its downloads (F25)
              api.cancelInstalls().catch(() => undefined);
            }}
          >
            {t('app.leaveSetup')}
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
            Best<span className="text-brand">Node</span> {t('app.client')}
          </span>
        </a>
        <nav className="flex gap-3 text-sm">
          {link('status', t('app.nav.status'))}
          {link('engines', t('app.nav.engines'))}
          {link('play', t('app.nav.play'))}
          {link('servers', t('app.nav.servers'))}
          {link('general', t('app.nav.general'))}
        </nav>
        <div className="ml-auto flex items-center gap-2 text-sm">
          {connectError && <span className="text-danger">{connectError} ·</span>}
          {busy ? (
            <Switch
              checked
              label=""
              title={connection.phase === 'AUTHORIZING' ? t('common.cancel') : t('app.disconnectFrom', { server: connection.server })}
              onCheckedChange={switchOff}
            />
          ) : target !== null ? (
            <Switch
              checked={false}
              label=""
              disabled={connecting || measuring}
              title={measuring ? t('app.measuring') : t('app.connectTo', { server: target })}
              onCheckedChange={() => connect(target)}
            />
          ) : (
            settings !== null && (
              <a href="#/servers" className="text-link hover:underline">
                {t('app.addServer')}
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
                  {t('app.approve')}
                </a>
              </>
            )}
          </span>
          {!live.online && <span className="text-danger">{t('app.unreachable')}</span>}
          <Button variant="outline" className="ml-2" onClick={() => (games.length > 0 ? setQuitting('ask') : quit())}>
            {t('app.quitClient')}
          </Button>
        </div>
      </header>
      <MaintenanceBanner notice={live.maintenance} connection={connection} update={live.update} />
      <UpdateBanner update={live.update} />
      <JavaBanner update={live.update} />
      <main>
        {settings === null ? (
          <p className="text-muted-foreground">{t('common.loading')}</p>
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
        <Dialog title={t('app.quitTitle')} onClose={() => setQuitting(null)}>
          <p className="text-sm">{t('app.quitText', { count: games.length })}</p>
          <div className="mt-4 flex justify-end gap-2">
            <Button variant="outline" onClick={() => setQuitting(null)}>
              {t('common.cancel')}
            </Button>
            <Button variant="danger" onClick={quit}>
              {t('app.quitClient')}
            </Button>
          </div>
        </Dialog>
      )}
    </div>
  );
}
