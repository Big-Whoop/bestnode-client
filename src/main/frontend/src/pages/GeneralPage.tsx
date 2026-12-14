import { useEffect, useState } from 'react';
import { Card, CardContent, CardHeader } from '@/components/ui/card';
import { ErrorText } from '@/components/ui/field';
import { Switch } from '@/components/ui/switch';
import { api } from '@/lib/api';
import { machineText, memoryText } from '@/lib/footprint';
import { featureList, systemText } from '@/lib/setup';
import type { LoginItem, Settings } from '@/lib/types';

export function GeneralPage({ settings }: { settings: Settings }) {
  const { machine } = settings;
  const [loginItem, setLoginItem] = useState<LoginItem | null>(null);
  const [error, setError] = useState<string | null>(null);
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
          <ErrorText error={error} />
        </CardContent>
      </Card>
    </div>
  );
}
