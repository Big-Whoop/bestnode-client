import { useEffect, useState } from 'react';
import { AutoJoinForm } from '@/components/AutoJoinForm';
import { BudgetNotes } from '@/components/BudgetNotes';
import { FilePicker } from '@/components/FilePicker';
import { OptionsForm } from '@/components/OptionsForm';
import { Button } from '@/components/ui/button';
import { Dialog } from '@/components/ui/dialog';
import { ErrorText, Field, Input, Textarea } from '@/components/ui/field';
import { api } from '@/lib/api';
import { parallelProblem } from '@/lib/budget';
import { displayNameProblem } from '@/lib/names';
import type { EngineView, OptionsView, Settings } from '@/lib/types';

/**
 * Adding or editing an engine: first its executable, saved to the settings; then its UCI options, read from the
 * engine itself.
 */
export function EngineDialog({
  engine,
  settings,
  onSaved,
  onClose,
}: {
  engine: EngineView | null;
  settings: Settings;
  onSaved: (settings: Settings) => void;
  onClose: () => void;
}) {
  const [saved, setSaved] = useState<EngineView | null>(engine);
  const [name, setName] = useState(engine?.displayName ?? '');
  const [command, setCommand] = useState(engine?.command ?? '');
  const [args, setArgs] = useState((engine?.arguments ?? []).join('\n'));
  const [directory, setDirectory] = useState(engine?.workingDirectory ?? '');
  const [parallel, setParallel] = useState(engine?.parallel == null ? '' : String(engine.parallel));
  const [picking, setPicking] = useState<'command' | 'directory' | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [options, setOptions] = useState<OptionsView | null>(null);
  const [reading, setReading] = useState(false);

  useEffect(() => {
    if (saved) {
      api.knownOptions(saved.key).then((known) => known && setOptions(known)).catch(() => undefined);
    }
  }, [saved]);

  const dirty =
    saved === null ||
    name.trim() !== (saved.displayName ?? '') ||
    command !== saved.command ||
    args !== saved.arguments.join('\n') ||
    (directory || null) !== saved.workingDirectory ||
    (parallel.trim() === '' ? null : Number(parallel)) !== saved.parallel;
  const parallelError = parallelProblem(parallel);
  const nameError = displayNameProblem(name, saved?.key ?? null, settings.engines);
  // the budget as it would be with this form saved
  const edited: EngineView = {
    ...(saved ?? {
      key: '',
      displayName: null,
      shownName: 'This engine',
      collidesWith: null,
      enabled: true,
      command: '',
      arguments: [],
      workingDirectory: null,
      options: {},
      idName: null,
      idAuthor: null,
      games: 0,
    }),
    shownName: name.trim() || saved?.shownName || 'This engine',
    parallel: parallelError || parallel.trim() === '' ? null : Number(parallel),
  };
  const budgetEngines = [...settings.engines.filter((other) => other.key !== saved?.key), edited];

  const saveExecutable = () => {
    const body = {
      displayName: name.trim() === '' ? null : name.trim(),
      command: command.trim(),
      arguments: args.split('\n').map((line) => line.trim()).filter((line) => line !== ''),
      workingDirectory: directory.trim() === '' ? null : directory.trim(),
      parallel: parallel.trim() === '' ? null : Number(parallel),
    };
    const request =
      saved === null
        ? api.addEngine(body)
        : api.changeEngine(saved.key, body).then((next) => ({ key: saved.key, settings: next }));
    request
      .then(({ key, settings: next }) => {
        onSaved(next);
        const stored = next.engines.find((candidate) => candidate.key === key) ?? null;
        if (saved !== null && stored !== null && stored.command !== saved.command) {
          setOptions(null);
        }
        setSaved(stored);
        setError(null);
        // a new engine is read at once, so that its UCI name and options are there without a second click (F23)
        if (saved === null && stored !== null) {
          read(stored.key);
        }
      })
      .catch((e: Error) => setError(e.message));
  };

  const read = (key: string) => {
    setReading(true);
    setError(null);
    api
      .readOptions(key)
      .then((view) => {
        setOptions(view);
        // the UCI name read is shown in the settings
        return api.settings().then((next) => {
          onSaved(next);
          setSaved(next.engines.find((candidate) => candidate.key === key) ?? null);
        });
      })
      .catch((e: Error) => setError(e.message))
      .finally(() => setReading(false));
  };

  return (
    <Dialog title={saved ? `Engine ${saved.shownName}` : 'Add engine'} onClose={onClose} wide>
      <div className="space-y-5">
        <section className="space-y-3">
          <h3 className="text-muted-foreground text-xs font-semibold tracking-wide uppercase">1. Executable</h3>
          <Field label="Name" hint="Shown on the server with your user and client name. Empty: the engine's own UCI name.">
            <Input
              value={name}
              onChange={(event) => setName(event.target.value)}
              placeholder={saved?.idName ? `${saved.idName} (from the engine)` : 'read from the engine after saving'}
            />
          </Field>
          <ErrorText error={nameError} />
          <Field label="Command" hint="The UCI engine's executable on this machine.">
            <div className="flex gap-2">
              <Input value={command} onChange={(event) => setCommand(event.target.value)} className="font-mono" placeholder="/usr/games/stockfish" />
              <Button type="button" variant="outline" onClick={() => setPicking('command')}>
                Browse…
              </Button>
            </div>
          </Field>
          <Field label="Arguments" hint="One per line; most engines need none.">
            <Textarea rows={2} value={args} onChange={(event) => setArgs(event.target.value)} />
          </Field>
          <Field label="Working directory" hint="Optional; where the engine runs, e.g. next to its network files.">
            <div className="flex gap-2">
              <Input value={directory} onChange={(event) => setDirectory(event.target.value)} className="font-mono" />
              <Button type="button" variant="outline" onClick={() => setPicking('directory')}>
                Browse…
              </Button>
            </div>
          </Field>
          <Field
            label="Games at once"
            hint="How many games this engine may play at the same time, 1 to 64; each game runs in its own process with the options below. Empty: no cap of its own, the tournament and the limits decide."
          >
            <Input type="number" min={1} max={64} value={parallel} onChange={(event) => setParallel(event.target.value)} placeholder="no own cap" />
          </Field>
          <ErrorText error={parallelError} />
          <div className="-mx-3">
            <BudgetNotes engines={budgetEngines} settings={settings} />
          </div>
          <div className="flex items-center gap-3">
            <Button
              type="button"
              disabled={!dirty || command.trim() === '' || parallelError !== null || nameError !== null}
              onClick={saveExecutable}
            >
              {saved === null ? 'Save engine' : 'Save changes'}
            </Button>
            {saved !== null && !dirty && <span className="text-muted-foreground text-sm">Saved.</span>}
          </div>
        </section>
        <section className="space-y-3">
          <div className="flex items-center justify-between gap-2">
            <h3 className="text-muted-foreground text-xs font-semibold tracking-wide uppercase">2. UCI options</h3>
            <Button
              type="button"
              variant="outline"
              disabled={saved === null || dirty || reading}
              onClick={() => saved && read(saved.key)}
            >
              {reading ? 'Reading… (waits for a free engine slot)' : options ? 'Read again' : 'Read options'}
            </Button>
          </div>
          <ErrorText error={error} />
          {saved === null || dirty ? (
            <p className="text-muted-foreground text-sm">Save the executable first; then the client starts the engine and reads its options.</p>
          ) : options === null ? (
            <p className="text-muted-foreground text-sm">The client starts the engine once, reads its options with their defaults and quits it.</p>
          ) : (
            <OptionsForm
              engine={saved.key}
              view={options}
              onSaved={(next) => {
                setOptions(next);
                api.settings().then(onSaved).catch(() => undefined);
              }}
            />
          )}
        </section>
        <section className="space-y-3">
          <h3 className="text-muted-foreground text-xs font-semibold tracking-wide uppercase">3. Auto-join</h3>
          {saved === null || dirty ? (
            <p className="text-muted-foreground text-sm">Save the executable first.</p>
          ) : (
            <AutoJoinForm key={saved.key} engine={saved} onSaved={onSaved} />
          )}
        </section>
      </div>
      {picking !== null && (
        <FilePicker
          title={picking === 'command' ? 'Choose the engine' : 'Choose the working directory'}
          start={picking === 'command' ? command || null : directory || command || null}
          mode={picking === 'command' ? 'executable' : 'folder'}
          onPick={(path) => {
            if (picking === 'command') {
              setCommand(path);
            } else {
              setDirectory(path);
            }
            setPicking(null);
          }}
          onClose={() => setPicking(null)}
        />
      )}
    </Dialog>
  );
}
