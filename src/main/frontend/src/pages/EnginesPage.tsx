import { Rich } from '@/components/Rich';
import { t } from '@/lib/i18n';
import { useEffect, useState } from 'react';
import { CatalogueDialog } from '@/components/CatalogueDialog';
import { EngineDialog } from '@/components/EngineDialog';
import { Button } from '@/components/ui/button';
import { Card, CardContent, CardHeader } from '@/components/ui/card';
import { Dialog } from '@/components/ui/dialog';
import { ErrorText } from '@/components/ui/field';
import { Switch } from '@/components/ui/switch';
import { FootprintLine } from '@/components/FootprintLine';
import { LockedBanner } from '@/components/LockedBanner';
import { api } from '@/lib/api';
import { busy, installText, megabytes } from '@/lib/setup';
import type { CatalogueView, EngineView, Settings } from '@/lib/types';

export function EnginesPage({
  settings,
  server,
  catalogue: sent,
  onSaved,
}: {
  settings: Settings;
  server: string | null;
  /** The catalogue as the event stream last sent it (F25), null before. */
  catalogue: CatalogueView[] | null;
  onSaved: (settings: Settings) => void;
}) {
  const { locked } = settings;
  const [editing, setEditing] = useState<EngineView | 'new' | null>(null);
  const [removing, setRemoving] = useState<EngineView | null>(null);
  const [removeFiles, setRemoveFiles] = useState<number | null>(null);
  const [adding, setAdding] = useState(false);
  const [loaded, setLoaded] = useState<CatalogueView[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  useEffect(() => {
    api.catalogue().then(setLoaded).catch(() => undefined);
  }, [settings.engines.length]);
  const catalogue = sent ?? loaded ?? [];
  const entryOf = (engine: EngineView) => (engine.catalogue ? catalogue.find((each) => each.id === engine.catalogue?.id) ?? null : null);
  const act = (action: Promise<void>) => action.then(() => setError(null)).catch((e: Error) => setError(e.message));
  const askRemove = (engine: EngineView) => {
    setRemoving(engine);
    setRemoveFiles(null);
    if (engine.catalogue) {
      api
        .catalogueSize(engine.catalogue.id)
        .then((size) => setRemoveFiles(size.bytes))
        .catch(() => undefined);
    }
  };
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
        <h2 className="font-semibold">{t('engines.title')}</h2>
        <div className="flex gap-2">
          <Button variant="outline" disabled={locked} onClick={() => setAdding(true)}>
            {t('catalogue.title')}
          </Button>
          <Button disabled={locked} onClick={() => setEditing('new')}>
            {t('engine.add')}
          </Button>
        </div>
      </CardHeader>
      <CardContent className="space-y-2 p-0">
        <div className="px-3 pt-2">
          <ErrorText error={error} />
        </div>
        {settings.engines.length === 0 ? (
          <p className="text-muted-foreground px-3 pb-3 text-sm">{t('engines.none')}</p>
        ) : (
          <ul className="divide-y divide-border">
            {settings.engines.map((engine) => (
              <li key={engine.key} className="flex flex-wrap items-center gap-3 px-3 py-2">
                <div className="min-w-0 flex-1">
                  <div className="font-medium">{engine.shownName}</div>
                  {engine.collidesWith && (
                    <div className="text-warning text-xs">
                      {t('engines.collides', { name: engine.collidesWith })}
                    </div>
                  )}
                  {engine.idName === null ? (
                    <div className="text-muted-foreground text-xs">{t('engines.notRead')}</div>
                  ) : (
                    engine.displayName && <div className="text-muted-foreground text-xs">{t('engines.uci', { name: engine.idName })}</div>
                  )}
                  <FootprintLine engine={engine} settings={settings} />
                  {engine.catalogue && <CatalogueLine engine={engine} entry={entryOf(engine)} locked={locked} act={act} />}
                  {engine.capabilities && engine.capabilities.length > 0 && (
                    <div className="text-muted-foreground text-xs" title={t('engines.capabilitiesTitle')}>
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
                  label={engine.enabled ? t('engines.enabled') : t('engines.disabled')}
                  onCheckedChange={(enabled) => run(api.enableEngine(engine.key, enabled))}
                />
                <Button variant="outline" onClick={() => setEditing(engine)}>
                  {t('common.edit')}
                </Button>
                <Button variant="danger" disabled={locked} onClick={() => askRemove(engine)}>
                  {t('common.remove')}
                </Button>
              </li>
            ))}
          </ul>
        )}
        <p className="text-muted-foreground px-3 pb-3 text-xs">
          <Rich
            k="engines.playTab"
            tags={{
              play: (text) => (
                <a href="#/play" className="text-link hover:underline">
                  {text}
                </a>
              ),
            }}
          />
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
      {adding && <CatalogueDialog catalogue={catalogue} onClose={() => setAdding(false)} />}
      {removing !== null && (
        <Dialog title={t('engines.removeTitle', { name: removing.shownName })} onClose={() => setRemoving(null)}>
          <p className="text-sm">{t('engines.removeText')}</p>
          <div className="mt-4 flex flex-wrap justify-end gap-2">
            <Button variant="outline" onClick={() => setRemoving(null)}>
              {t('common.cancel')}
            </Button>
            {removing.catalogue && (
              <Button
                variant="danger"
                onClick={() => {
                  run(api.removeEngine(removing.key, true));
                  setRemoving(null);
                }}
              >
                {removeFiles === null ? t('engines.removeFiles') : t('engines.removeFilesSize', { size: megabytes(removeFiles) })}
              </Button>
            )}
            <Button
              variant="danger"
              onClick={() => {
                run(api.removeEngine(removing.key));
                setRemoving(null);
              }}
            >
              {removing.catalogue ? t('engines.removeKeep') : t('common.remove')}
            </Button>
          </div>
        </Dialog>
      )}
    </Card>
    </div>
  );
}


/** "From the catalogue: Stockfish 19, build universal · licence GPL-3.0-only · source", with Update and Use previous (F25). */
function CatalogueLine({
  engine,
  entry,
  locked,
  act,
}: {
  engine: EngineView;
  entry: CatalogueView | null;
  locked: boolean;
  act: (action: Promise<void>) => void;
}) {
  const installed = engine.catalogue!;
  const job = entry?.job ?? null;
  return (
    <div className="text-muted-foreground text-xs">
      {t('engines.fromCatalogue', { name: entry?.name ?? installed.id, version: installed.version })}
      {installed.build && t('engines.build', { build: installed.build })}
      {entry && (
        <>
          {' · '}
          <a className="text-link hover:underline" href={entry.licenceUrl} target="_blank" rel="noreferrer">
            {t('catalogue.licence', { licence: entry.licence })}
          </a>
          {' · '}
          <a className="text-link hover:underline" href={entry.source} target="_blank" rel="noreferrer">
            {t('catalogue.source')}
          </a>
        </>
      )}
      {busy(job) && job && <span className="ml-2">· {installText(job)}</span>}
      {job?.state === 'failed' && <span className="text-danger ml-2">· {installText(job)}</span>}
      {entry && entry.installedVersion !== entry.version && !busy(job) && (
        <button
          type="button"
          className="text-link ml-2 hover:underline disabled:opacity-50"
          disabled={locked}
          title={locked ? t('engines.disconnectFirst') : undefined}
          onClick={() => act(api.updateEngine(engine.key))}
        >
          {t('engines.updateTo', { name: entry.name, version: entry.version })}
        </button>
      )}
      {installed.previous && !busy(job) && (
        <button
          type="button"
          className="text-link ml-2 hover:underline disabled:opacity-50"
          disabled={locked}
          onClick={() => act(api.previousEngine(engine.key))}
        >
          {t('engines.previous', { version: installed.previousVersion })}
        </button>
      )}
    </div>
  );
}
