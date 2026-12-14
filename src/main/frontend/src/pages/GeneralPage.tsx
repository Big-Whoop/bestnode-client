import { Card, CardContent, CardHeader } from '@/components/ui/card';
import { machineText, memoryText } from '@/lib/footprint';
import type { Settings } from '@/lib/types';

export function GeneralPage({ settings }: { settings: Settings }) {
  const { machine } = settings;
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
          {settings.limits.announced !== null && (
            <p>
              Announced engines: the first {settings.limits.announced} measured, enabled ones (bestnode.limits.announced in the settings file).
            </p>
          )}
        </CardContent>
      </Card>
    </div>
  );
}
