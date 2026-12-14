import { useState } from 'react';
import { Button } from '@/components/ui/button';
import { Dialog } from '@/components/ui/dialog';
import { ErrorText } from '@/components/ui/field';
import { api } from '@/lib/api';
import { busy, downloaded, installText, megabytes, offered } from '@/lib/setup';
import type { CatalogueView } from '@/lib/types';
import { cn } from '@/lib/utils';

/** Add from the catalogue (F25): free engines, downloaded, checked and tested on this computer. */
export function CatalogueDialog({ catalogue, onClose }: { catalogue: CatalogueView[]; onClose: () => void }) {
  const [chosen, setChosen] = useState<string[]>([]);
  const [error, setError] = useState<string | null>(null);
  const engines = offered(catalogue);
  const install = (ids: string[]) =>
    api
      .install(ids)
      .then(() => setChosen([]))
      .catch((e: Error) => setError(e.message));
  return (
    <Dialog title="Add from the catalogue" onClose={onClose} wide>
      <p className="mb-3 text-sm">
        Free, open-source engines, downloaded from their authors' own release pages, checked against their known checksums and
        tested once on this computer. Each starts with 1 thread and 128 MB hash.
      </p>
      <div className="divide-border border-border divide-y rounded-md border">
        {engines.map((engine) => {
          const job = engine.job;
          const installed = engine.installedKey !== null;
          const running = busy(job);
          const on = chosen.includes(engine.id);
          const ratio = job ? downloaded(job) : null;
          return (
            <label key={engine.id} className={cn('flex gap-3 px-3 py-2', on && 'bg-muted', installed || running ? 'cursor-default' : 'cursor-pointer')}>
              <input
                type="checkbox"
                className="accent-primary mt-1 h-4 w-4"
                checked={on}
                disabled={installed || running}
                onChange={() => setChosen(on ? chosen.filter((id) => id !== engine.id) : [...chosen, engine.id])}
              />
              <span className="min-w-0 flex-1 text-sm">
                <span className="font-semibold">
                  {engine.name} {engine.version}
                </span>
                {installed && <span className="text-success ml-2 text-xs">✓ installed</span>}
                <span className="block">{engine.description}</span>
                <span className="text-muted-foreground block text-xs">
                  Build for this computer: {engine.build} · {megabytes(engine.size)} ·{' '}
                  <a className="text-link hover:underline" href={engine.licenceUrl} target="_blank" rel="noreferrer">
                    licence {engine.licence}
                  </a>{' '}
                  ·{' '}
                  <a className="text-link hover:underline" href={engine.source} target="_blank" rel="noreferrer">
                    source
                  </a>
                </span>
                {job && !installed && (
                  <span className={cn('block text-xs', job.state === 'failed' ? 'text-danger' : 'text-muted-foreground')}>
                    {job.state === 'failed' ? `✗ ${installText(job)}` : installText(job)}
                  </span>
                )}
                {ratio !== null && (
                  <span className="bg-track mt-1 block h-2 rounded-full">
                    <span className="bg-info-strong block h-2 rounded-full" style={{ width: `${ratio * 100}%` }} />
                  </span>
                )}
              </span>
            </label>
          );
        })}
      </div>
      {engines.length < catalogue.length && (
        <p className="text-muted-foreground mt-2 text-xs">
          Not listed: {catalogue.filter((engine) => engine.build === null).map((engine) => engine.name).join(', ')}, which have no build for this
          computer.
        </p>
      )}
      <ErrorText error={error} />
      <div className="mt-4 flex justify-end gap-2">
        <Button variant="outline" onClick={onClose}>
          Close
        </Button>
        <Button disabled={chosen.length === 0} onClick={() => install(chosen)}>
          {chosen.length === 1 ? 'Download and test 1 engine' : `Download and test ${chosen.length} engines`}
        </Button>
      </div>
    </Dialog>
  );
}
