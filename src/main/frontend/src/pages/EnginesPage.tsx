import { useState } from 'react';
import { EngineDialog } from '@/components/EngineDialog';
import { Button } from '@/components/ui/button';
import { Card, CardContent, CardHeader } from '@/components/ui/card';
import { Dialog } from '@/components/ui/dialog';
import { ErrorText } from '@/components/ui/field';
import { Switch } from '@/components/ui/switch';
import { FootprintLine } from '@/components/FootprintLine';
import { LockedBanner } from '@/components/LockedBanner';
import { api } from '@/lib/api';
import type { EngineView, Settings } from '@/lib/types';

export function EnginesPage({
  settings,
  server,
  onSaved,
}: {
  settings: Settings;
  server: string | null;
  onSaved: (settings: Settings) => void;
}) {
  const { locked } = settings;
  const [editing, setEditing] = useState<EngineView | 'new' | null>(null);
  const [removing, setRemoving] = useState<EngineView | null>(null);
  const [error, setError] = useState<string | null>(null);
  const run = (action: Promise<Settings>) =>
    action
      .then((next) => {
        onSaved(next);
        setError(null);
      })
      .catch((e: Error) => setError(e.message));
  return (
    <div>
    <LockedBanner settings={settings} server={server} />
    <Card>
      <CardHeader>
        <h2 className="font-semibold">Engines</h2>
        <Button disabled={locked} onClick={() => setEditing('new')}>
          Add engine
        </Button>
      </CardHeader>
      <CardContent className="space-y-2 p-0">
        <div className="px-3 pt-2">
          <ErrorText error={error} />
        </div>
        {settings.engines.length === 0 ? (
          <p className="text-muted-foreground px-3 pb-3 text-sm">No engine yet. Add the UCI engines of this machine that should play.</p>
        ) : (
          <ul className="divide-y divide-border">
            {settings.engines.map((engine) => (
              <li key={engine.key} className="flex flex-wrap items-center gap-3 px-3 py-2">
                <div className="min-w-0 flex-1">
                  <div className="font-medium">{engine.shownName}</div>
                  {engine.collidesWith && (
                    <div className="text-warning text-xs">
                      Another engine of this client is also called {engine.collidesWith}. Give one of them a name.
                    </div>
                  )}
                  {engine.idName === null ? (
                    <div className="text-muted-foreground text-xs">not read yet</div>
                  ) : (
                    engine.displayName && <div className="text-muted-foreground text-xs">UCI: {engine.idName}</div>
                  )}
                  <FootprintLine engine={engine} settings={settings} />
                  {engine.capabilities && engine.capabilities.length > 0 && (
                    <div className="text-muted-foreground text-xs" title="What a tournament may ask of this engine">
                      {engine.capabilities.join(' · ')}
                    </div>
                  )}
                  <div className="text-muted-foreground truncate font-mono text-xs">
                    {[engine.command, ...engine.arguments].join(' ')}
                  </div>
                  {Object.keys(engine.options).length > 0 && (
                    <div className="text-muted-foreground truncate text-xs">
                      {Object.entries(engine.options)
                        .map(([name, value]) => `${name} ${value}`)
                        .join(', ')}
                    </div>
                  )}
                </div>
                <Switch
                  disabled={locked}
                  checked={engine.enabled}
                  label={engine.enabled ? 'Enabled' : 'Disabled'}
                  onCheckedChange={(enabled) => run(api.enableEngine(engine.key, enabled))}
                />
                <Button variant="outline" onClick={() => setEditing(engine)}>
                  Edit
                </Button>
                <Button variant="danger" disabled={locked} onClick={() => setRemoving(engine)}>
                  Remove
                </Button>
              </li>
            ))}
          </ul>
        )}
        <p className="text-muted-foreground px-3 pb-3 text-xs">
          The order, the limits and auto-join are set on the{' '}
          <a href="#/play" className="text-link hover:underline">
            Play
          </a>{' '}
          tab.
        </p>
      </CardContent>
      {editing !== null && (
        <EngineDialog
          engine={editing === 'new' ? null : editing}
          settings={settings}
          onSaved={onSaved}
          onClose={() => setEditing(null)}
        />
      )}
      {removing !== null && (
        <Dialog title={`Remove ${removing.shownName}?`} onClose={() => setRemoving(null)}>
          <p className="text-sm">
            The engine is removed from the settings. A game it plays now plays to its end; it is not offered for new
            games.
          </p>
          <div className="mt-4 flex justify-end gap-2">
            <Button variant="outline" onClick={() => setRemoving(null)}>
              Cancel
            </Button>
            <Button
              variant="danger"
              onClick={() => {
                run(api.removeEngine(removing.key));
                setRemoving(null);
              }}
            >
              Remove
            </Button>
          </div>
        </Dialog>
      )}
    </Card>
    </div>
  );
}

