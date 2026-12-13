import { useEffect, useState } from 'react';
import { Button } from '@/components/ui/button';
import { Card, CardContent, CardHeader } from '@/components/ui/card';
import { ErrorText, Field, Input } from '@/components/ui/field';
import { api } from '@/lib/api';
import { HEAT_NOTICE, machineText, memoryText } from '@/lib/budget';
import { limitsProblem, limitValue } from '@/lib/limits';
import type { Settings } from '@/lib/types';

export function GeneralPage({ settings, onSaved }: { settings: Settings; onSaved: (settings: Settings) => void }) {
  const [loaded, setLoaded] = useState(String(settings.limits.loaded ?? ''));
  const [busy, setBusy] = useState(String(settings.limits.busy ?? ''));
  const [error, setError] = useState<string | null>(null);
  const [saved, setSaved] = useState(false);
  useEffect(() => {
    setLoaded(String(settings.limits.loaded ?? ''));
    setBusy(String(settings.limits.busy ?? ''));
  }, [settings.limits.loaded, settings.limits.busy]);
  const problem = limitsProblem(limitValue(loaded), limitValue(busy));
  const changed = limitValue(loaded) !== settings.limits.loaded || limitValue(busy) !== settings.limits.busy;
  const { machine } = settings;
  return (
    <div className="grid grid-cols-[minmax(0,1fr)] gap-3 lg:grid-cols-2">
      <Card>
        <CardHeader>
          <h2 className="font-semibold">Engines at once</h2>
        </CardHeader>
        <CardContent>
          <form
            className="space-y-3"
            onSubmit={(event) => {
              event.preventDefault();
              api
                .changeLimits(limitValue(loaded), limitValue(busy))
                .then((next) => {
                  onSaved(next);
                  setError(null);
                  setSaved(true);
                })
                .catch((e: Error) => setError(e.message));
            }}
          >
            <p className="text-sm">This machine: {machineText(machine)}{machine.memoryMb > 0 && `, ${memoryText(machine.memoryMb)} memory`}.</p>
            <Field
              label="Loaded engines"
              hint="How many engine processes may run on this machine at the same time; every game process counts. Empty: one more than busy."
            >
              <Input
                type="number"
                min={1}
                value={loaded}
                placeholder={`auto: ${machine.loaded}`}
                onChange={(event) => (setLoaded(event.target.value), setSaved(false))}
              />
            </Field>
            <Field
              label="Busy engines"
              hint="How many engines may search or ponder at the same time, at most as many as loaded; an engine never plays more games at once than this. Empty: half the physical cores, 1 to 4."
            >
              <Input
                type="number"
                min={1}
                value={busy}
                placeholder={`auto: ${machine.busy}`}
                onChange={(event) => (setBusy(event.target.value), setSaved(false))}
              />
            </Field>
            <p className="text-warning text-sm" role="note">
              {HEAT_NOTICE}
            </p>
            <ErrorText error={problem ?? error} />
            <div className="flex items-center gap-3">
              <Button type="submit" disabled={problem !== null || !changed}>
                Save
              </Button>
              {saved && <span className="text-success text-sm">Saved. The server learns the new limits at the next connect.</span>}
            </div>
          </form>
        </CardContent>
      </Card>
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
          {settings.limits.announced !== null && (
            <p>
              Announced engines: the first {settings.limits.announced} enabled ones (bestnode.limits.announced in the settings file).
            </p>
          )}
        </CardContent>
      </Card>
    </div>
  );
}
