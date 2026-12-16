import { useEffect, useState } from 'react';
import { Card, CardContent, CardHeader } from '@/components/ui/card';
import { ErrorText } from '@/components/ui/field';
import { Switch } from '@/components/ui/switch';
import { api } from '@/lib/api';
import { machineText, memoryText } from '@/lib/footprint';
import { featureList, systemText } from '@/lib/setup';
import { needsNewer } from '@/lib/maintenance';
import type { LoginItem, MaintenanceNotice, Settings, UpdateView } from '@/lib/types';
import { Button } from '@/components/ui/button';

export function GeneralPage({ settings, update, maintenance }: { settings: Settings; update: UpdateView | null; maintenance: MaintenanceNotice | null }) {
  const { machine } = settings;
  const [loginItem, setLoginItem] = useState<LoginItem | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [forgotten, setForgotten] = useState<string | null>(null);
  const forgetBrowsers = () =>
    api
      .forgetBrowsers()
      .then(() => setForgotten('Every other browser was forgotten and needs the key of a start again.'))
      .catch((e: Error) => setForgotten(e.message));
  useEffect(() => {
    api
      .setup()
      .then((setup) => setLoginItem(setup.loginItem))
      .catch(() => undefined);
  }, []);
  const switchLogin = (enabled: boolean) =>
    api
      .loginItem(enabled)
      .then((item) => {
        setLoginItem(item);
        setError(null);
      })
      .catch((e: Error) => setError(e.message));
  const features = featureList(machine).filter((feature) => feature.has).map((feature) => feature.name);
  return (
    <div className="grid grid-cols-[minmax(0,1fr)] gap-3 lg:grid-cols-2">
      <Card>
        <CardHeader>
          <h2 className="font-semibold">This client</h2>
        </CardHeader>
        <CardContent className="space-y-2 text-sm">
          <p>
            Settings file: <span className="font-mono break-all">{settings.file}</span>
          </p>
          <p className="text-muted-foreground">
            The web UI rewrites it on every save; comments written into it by hand are not kept.
          </p>
          <p>
            Web UI: <span className="font-mono">{settings.ui.address}:{settings.ui.port}</span>
            {!settings.ui.loopback && <span className="text-warning"> reachable from the network over plain HTTP</span>}
          </p>
          {!settings.ui.loopback && (
            <div className="flex flex-wrap items-center gap-2">
              <span className="text-muted-foreground">
                Browsers let in with a start&apos;s key are remembered across restarts until they have not opened the UI for 400 days.
              </span>
              <Button variant="outline" onClick={forgetBrowsers}>
                Forget other browsers
              </Button>
              {forgotten && <span className="text-muted-foreground">{forgotten}</span>}
            </div>
          )}
          <p>
            This machine: {machineText(machine)}
            {machine.memoryMb > 0 && `, ${memoryText(machine.memoryMb)} memory`}. The limits are on the{' '}
            <a href="#/play" className="text-link hover:underline">
              Play
            </a>{' '}
            tab.
          </p>
          <p>
            Processor: {machine.processor ?? 'not told by the system'} · {systemText(machine)}
            {features.length > 0 && ` · ${features.join(', ')}`}
          </p>
          {settings.limits.announced !== null && (
            <p>
              Announced engines: the first {settings.limits.announced} measured, enabled ones (bestnode.limits.announced in the settings file).
            </p>
          )}
        </CardContent>
      </Card>
      <Card>
        <CardHeader>
          <h2 className="font-semibold">Setup</h2>
        </CardHeader>
        <CardContent className="space-y-3 text-sm">
          <p>
            <a href="#/setup" className="text-link hover:underline">
              Run setup again
            </a>
            <span className="text-muted-foreground">: server, share of this computer, engines from the catalogue. It removes nothing.</span>
          </p>
          {loginItem && (
            <div>
              <Switch
                checked={loginItem.enabled}
                disabled={!loginItem.available}
                onCheckedChange={switchLogin}
                label="Start the client when I log in to this computer"
              />
              <p className="text-muted-foreground mt-1 ml-11">
                {loginItem.available ? `Written to ${loginItem.location}; the client then starts without opening the browser.` : `Not here: ${loginItem.reason}.`}
              </p>
            </div>
          )}
          {/* no tray in a container (F31) */}
          {!machine.container && (
            <div>
              <Switch
                checked={settings.tray ?? true}
                onCheckedChange={(enabled) =>
                  api
                    .tray(enabled)
                    .then(() => setError(null))
                    .catch((e: Error) => setError(e.message))
                }
                label="Show the BestNode icon in the tray or menu bar"
              />
              <p className="text-muted-foreground mt-1 ml-11">
                Its menu opens this page, connects, disconnects and quits the client. On Linux the panel must show status
                icons; GNOME needs the AppIndicator extension for it.
              </p>
            </div>
          )}
          <ErrorText error={error} />
        </CardContent>
      </Card>
      {update && <UpdatesCard update={update} maintenance={maintenance} container={machine.container === true} />}
    </div>
  );
}

/** General's updates (F25): automatic installation, the versions, the last check, Check now, Use previous version. */
function UpdatesCard({
  update,
  maintenance,
  container,
}: {
  update: UpdateView;
  maintenance: MaintenanceNotice | null;
  container: boolean;
}) {
  const [error, setError] = useState<string | null>(null);
  const run = (action: () => Promise<unknown>) =>
    action()
      .then(() => setError(null))
      .catch((e: Error) => setError(e.message));
  return (
    <Card>
      <CardHeader>
        <h2 className="font-semibold">Updates</h2>
      </CardHeader>
      <CardContent className="space-y-3 text-sm">
        <p>
          This is BestNode client {update.version}
          {update.latest ? `; the newest is ${update.latest}` : update.checking === null && update.lastCheck ? ', the newest' : ''}.
          {update.lastCheck && (
            <span className="text-muted-foreground"> Last checked {new Date(update.lastCheck).toLocaleString()}.</span>
          )}
        </p>
        {maintenance && needsNewer(maintenance, update.version) && new Date(maintenance.reconnectAt).getTime() > Date.now() && (
          <p className="text-warning" data-maintenance-needs>
            Server {maintenance.server} needs {maintenance.client} from {new Date(maintenance.at).toLocaleString()}.
          </p>
        )}
        {update.checking !== null && <p className="text-muted-foreground">Not checking: {update.checking}.</p>}
        {container && (
          <p className="text-muted-foreground" data-container-updates>
            In a container, updates are installed into the volume{update.previous ? ', where this version runs from' : ''}; a
            newer image always wins over them. With <span className="font-mono">BESTNODE_UPDATE_CHECK=false</span> the image
            is exactly what runs.
          </p>
        )}
        {!update.installable && (
          <p className="text-muted-foreground">
            This client runs without the installation&apos;s launcher (the plain jar), so it only shows new versions; install them by hand.
          </p>
        )}
        <div>
          <Switch
            checked={update.automatic}
            disabled={!update.installable}
            onCheckedChange={(on) => run(() => api.updateAutomatic(on))}
            label="Install updates automatically"
          />
          <p className="text-muted-foreground mt-1 ml-11">Between games, at most once a day. Otherwise the header offers Update now.</p>
        </div>
        <div className="flex flex-wrap gap-2">
          <Button variant="outline" disabled={update.checking !== null || update.state === 'checking'} onClick={() => run(api.checkUpdate)}>
            Check now
          </Button>
          {update.previous && (
            <Button variant="outline" onClick={() => run(api.previousVersion)}>
              Use previous version{update.previous === 'bundled' ? '' : ` (${update.previous})`}
            </Button>
          )}
        </div>
        {update.state === 'failed' && update.failure && <p className="text-danger">{update.failure}</p>}
        <ErrorText error={error} />
      </CardContent>
    </Card>
  );
}
