import { t } from '@/lib/i18n';
import { useCallback, useEffect, useRef, useState } from 'react';
import { Button } from '@/components/ui/button';
import { Dialog } from '@/components/ui/dialog';
import { ErrorText, Input } from '@/components/ui/field';
import { api } from '@/lib/api';
import type { FilesView } from '@/lib/types';

/**
 * The client's own file selector: a browser does not reveal the path of a file it opens, so the client lists its
 * folders. It only lists; it never reads or starts a file.
 */
export function FilePicker({
  title,
  start,
  mode,
  onPick,
  onClose,
}: {
  title: string;
  start: string | null;
  /** executable: files that can be run; file: any file; folder: a folder */
  mode: 'executable' | 'file' | 'folder';
  onPick: (path: string) => void;
  onClose: () => void;
}) {
  const [view, setView] = useState<FilesView | null>(null);
  const [typed, setTyped] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [onlyExecutables, setOnlyExecutables] = useState(mode === 'executable');

  // only the answer to the last request counts, so a slow first listing cannot replace a later one
  const latest = useRef(0);
  const open = useCallback(
    (path: string | null) => {
      const request = ++latest.current;
      api
        .files(path, onlyExecutables)
        .then((files) => {
          if (request !== latest.current) {
            return;
          }
          setView(files);
          setTyped(files.path);
          setError(null);
        })
        .catch((e: Error) => request === latest.current && setError(e.message));
    },
    [onlyExecutables],
  );

  useEffect(() => {
    // start in the folder of the current value, else in the user's home
    const folder = start ? start.replace(/[\\/][^\\/]*$/, '') || start : null;
    open(view?.path ?? folder);
  }, [onlyExecutables]);

  return (
    <Dialog title={title} onClose={onClose} wide>
      <div className="space-y-3">
        <form
          className="flex gap-2"
          onSubmit={(event) => {
            event.preventDefault();
            open(typed);
          }}
        >
          <Input aria-label={t('files.folder')} value={typed} onChange={(event) => setTyped(event.target.value)} className="font-mono" />
          <Button type="submit" variant="outline">
            {t('files.go')}
          </Button>
        </form>
        <div className="flex flex-wrap items-center gap-3 text-sm">
          <Button type="button" variant="outline" disabled={!view?.parent} onClick={() => view?.parent && open(view.parent)}>
            {t('files.parent')}
          </Button>
          {mode !== 'folder' && (
            <label className="inline-flex items-center gap-2">
              <input type="checkbox" checked={onlyExecutables} onChange={(event) => setOnlyExecutables(event.target.checked)} />
              {t('files.executables')}
            </label>
          )}
          {mode === 'folder' && view && (
            <Button type="button" onClick={() => onPick(view.path)}>
              {t('files.chooseFolder')}
            </Button>
          )}
        </div>
        <ErrorText error={error} />
        <ul className="max-h-[55vh] divide-y divide-border overflow-y-auto rounded-md border border-border text-sm">
          {view?.entries.length === 0 && <li className="text-muted-foreground px-3 py-2">{t('files.empty')}</li>}
          {view?.entries
            .filter((entry) => mode !== 'folder' || entry.directory)
            .map((entry) => (
              <li key={entry.path}>
                <button
                  type="button"
                  className="hover:bg-muted flex w-full items-center gap-2 px-3 py-1.5 text-left"
                  onClick={() => (entry.directory ? open(entry.path) : onPick(entry.path))}
                >
                  <span aria-hidden className="w-5 text-center">
                    {entry.directory ? '📁' : entry.executable ? '⚙️' : '📄'}
                  </span>
                  <span className="flex-1 truncate font-mono">{entry.name}</span>
                  {!entry.directory && <span className="text-muted-foreground text-xs">{formatSize(entry.size)}</span>}
                </button>
              </li>
            ))}
        </ul>
      </div>
    </Dialog>
  );
}

function formatSize(bytes: number): string {
  if (bytes < 1024) {
    return `${bytes} B`;
  }
  if (bytes < 1024 * 1024) {
    return `${(bytes / 1024).toFixed(0)} KB`;
  }
  return `${(bytes / 1024 / 1024).toFixed(1)} MB`;
}
