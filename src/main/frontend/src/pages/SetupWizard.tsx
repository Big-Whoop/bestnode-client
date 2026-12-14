import { useEffect, useState, type ReactNode } from 'react';
import { Button } from '@/components/ui/button';
import { Card, CardContent, CardHeader } from '@/components/ui/card';
import { ErrorText, Field, Input } from '@/components/ui/field';
import { Switch } from '@/components/ui/switch';
import { api } from '@/lib/api';
import { HEAT_NOTICE, footprintText, machineText, measured, memoryText } from '@/lib/footprint';
import type { Live } from '@/lib/live';
import { hashParam } from '@/lib/router';
import { busy, downloaded, featureList, installText, megabytes, offered, serverAddress, shareText, siteOf, systemText } from '@/lib/setup';
import type { CatalogueView, Settings, SetupView, Share } from '@/lib/types';
import { cn } from '@/lib/utils';

/*
 * F25's setup wizard, #/setup: Server, This computer, Engines, Play. Each step saves through the client's API when
 * Next is pressed; the wizard keeps nothing the client does not have, so leaving it keeps what was saved.
 */

type Step = 'server' | 'machine' | 'engines' | 'play';

const STEPS: { key: Step; label: string }[] = [
  { key: 'server', label: 'Server' },
  { key: 'machine', label: 'This computer' },
  { key: 'engines', label: 'Engines' },
  { key: 'play', label: 'Play' },
];

function Steps({ step }: { step: Step }) {
  const current = STEPS.findIndex((s) => s.key === step);
  return (
    <ol className="mb-4 flex flex-wrap gap-x-6 gap-y-1 text-sm">
      {STEPS.map((s, i) => (
        <li key={s.key} className="flex items-center gap-2">
          <span
            className={cn(
              'inline-flex h-6 w-6 items-center justify-center rounded-full border text-xs font-semibold',
              i < current && 'border-success text-success',
              i === current && 'border-primary bg-primary text-primary-foreground',
              i > current && 'border-border text-muted-foreground',
            )}
          >
            {i < current ? '✓' : i + 1}
          </span>
          <span className={i === current ? 'font-semibold' : 'text-muted-foreground'}>{s.label}</span>
        </li>
      ))}
    </ol>
  );
}

function Frame({
  step,
  title,
  intro,
  children,
  onBack,
  next,
  onNext,
  nextDisabled,
  skip,
  onSkip,
}: {
  step: Step;
  title: string;
  intro: ReactNode;
  children: ReactNode;
  onBack?: () => void;
  next: string;
  onNext: () => void;
  nextDisabled?: boolean;
  skip?: string;
  onSkip?: () => void;
}) {
  return (
    <div className="mx-auto max-w-4xl">
      <Steps step={step} />
      <Card>
        <CardHeader>
          <h2 className="font-semibold">{title}</h2>
        </CardHeader>
        <CardContent className="space-y-4 py-3">
          <div className="text-sm">{intro}</div>
          {children}
        </CardContent>
        <div className="border-border flex items-center gap-3 border-t px-3 py-2">
          {onBack && (
            <Button variant="outline" onClick={onBack}>
              Back
            </Button>
          )}
          {skip && (
            <Button variant="ghost" className="text-muted-foreground" onClick={onSkip}>
              {skip}
            </Button>
          )}
          <Button className="ml-auto" disabled={nextDisabled} onClick={onNext}>
            {next}
          </Button>
        </div>
      </Card>
    </div>
  );
}

/** Step 1: the server and the sign-in (F05's device authorization). */
function ServerStep({ live, setup, serverId, onServer, onNext }: {
  live: Live;
  setup: SetupView;
  serverId: string | null;
  onServer: (id: string) => void;
  onNext: () => void;
}) {
  const settings = live.settings as Settings;
  const existing = settings.servers.find((server) => server.id === serverId) ?? settings.servers[0] ?? null;
  const [site, setSite] = useState(
    () => hashParam(window.location.hash, 'server') ?? (existing ? siteOf(existing.url) : setup.defaultServer ?? ''),
  );
  const [name, setName] = useState(existing?.name ?? setup.hostName);
  const [started, setStarted] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const connection = live.connection;
  const ours = connection !== null && serverId !== null && connection.server === serverId;
  const authorization = ours && connection.phase === 'AUTHORIZING' ? connection.authorization ?? null : null;
  const signedIn =
    ours && (connection.phase === 'CONNECTED' || (connection.phase === 'OFFLINE' && connection.reason === null)) ? connection.account ?? null : null;
  const failure = started && ours && ['OFFLINE', 'REFUSED', 'LOST'].includes(connection.phase) ? connection.reason : null;
  const saved = settings.servers.find((server) => server.id === serverId);
  const waiting = started && ours && !signedIn && !failure;

  const signIn = () => {
    setError(null);
    let address;
    try {
      address = serverAddress(site);
    } catch (e) {
      setError((e as Error).message);
      return;
    }
    const body = { id: address.id, url: address.url, name: name.trim() || null, token: null, connectTimeout: '10s' };
    const known = settings.servers.some((server) => server.id === address.id);
    (known ? api.changeServer(address.id, body) : api.addServer(body))
      .then(() => {
        onServer(address.id);
        setStarted(true);
        return api.signIn(address.id);
      })
      .catch((e: Error) => setError(e.message));
  };

  const next = () => {
    // the configuration is locked while connected (F22); the client connects again at the end
    (connection && connection.phase !== 'OFFLINE' ? api.disconnect('now') : Promise.resolve()).then(onNext).catch((e: Error) => setError(e.message));
  };

  const host = (() => {
    try {
      return serverAddress(site).host;
    } catch {
      return site;
    }
  })();
  return (
    <Frame
      step="server"
      title="Which server do you play on?"
      intro={
        <>
          Welcome! In a few steps this computer plays chess tournaments with free engines. First the server: the address comes
          filled in when you opened this page from the server's <em>Play with your engines</em> page.
        </>
      }
      next={signedIn || (saved?.tokenSet && !started) ? 'Next: this computer' : waiting ? 'Waiting for your approval…' : 'Sign in'}
      onNext={signedIn || (saved?.tokenSet && !started) ? next : signIn}
      nextDisabled={waiting || site.trim() === ''}
    >
      <div className="grid gap-3 sm:grid-cols-2">
        <Field label="Server" hint="The address of the server's site.">
          <Input value={site} onChange={(event) => setSite(event.target.value)} placeholder="https://" disabled={waiting} />
        </Field>
        <Field label="Name of this computer" hint="Shown next to your engines, e.g. “anna / ryzen”.">
          <Input value={name} onChange={(event) => setName(event.target.value)} disabled={waiting} />
        </Field>
      </div>
      <ErrorText error={error ?? failure} />
      {authorization ? (
        <div className="border-info-strong rounded-md border px-3 py-3 text-sm">
          <p className="mb-2">
            Open <strong>{host}</strong>, sign in there (or create an account) and approve this computer. The code shown there must be:
          </p>
          <p className="mb-2 font-mono text-2xl font-bold tracking-widest">{authorization.userCode}</p>
          <p>
            <a className="text-link hover:underline" href={authorization.verificationUriComplete} target="_blank" rel="noreferrer">
              Open {host} to approve
            </a>{' '}
            <span className="text-muted-foreground">· The code is valid until {new Date(authorization.expiresAt).toLocaleTimeString()}.</span>
          </p>
        </div>
      ) : signedIn ? (
        <p className="text-success text-sm">✓ Signed in as {signedIn}</p>
      ) : saved?.tokenSet && !started ? (
        <p className="text-sm">
          This computer is signed in on {host} already.{' '}
          <button type="button" className="text-link hover:underline" onClick={signIn}>
            Sign in again
          </button>
        </p>
      ) : (
        <p className="text-muted-foreground text-sm">
          Sign in shows a code and a link to the server. You approve this computer there with your account; the client never sees your
          password. A link from another page only fills in the address: nothing is sent to that server before you press Sign in.
        </p>
      )}
    </Frame>
  );
}

const SHARE_LABELS: Record<Share, string> = { little: 'A little', half: 'Half', most: 'Most of it' };

/** Step 2: how much of this computer BestNode may use (F22's hard limits). */
function MachineStep({ settings, setup, onBack, onNext }: { settings: Settings; setup: SetupView; onBack: () => void; onNext: () => void }) {
  const machine = settings.machine;
  const [share, setShare] = useState<Share>(setup.share ?? 'half');
  const [error, setError] = useState<string | null>(null);
  const save = () =>
    api
      .saveShare(share)
      .then(onNext)
      .catch((e: Error) => setError(e.message));
  return (
    <Frame
      step="machine"
      title="How much of this computer may BestNode use?"
      intro="The client found this computer:"
      onBack={onBack}
      next="Next: engines"
      onNext={save}
      nextDisabled={settings.locked}
    >
      <div className="grid gap-x-6 gap-y-1 text-sm sm:grid-cols-[10rem_1fr]">
        <span className="text-muted-foreground">Processor</span>
        <span>
          {machine.processor ?? 'not told by the system'} · {machineText(machine)}
        </span>
        <span className="text-muted-foreground">Memory</span>
        <span>{machine.memoryMb > 0 ? memoryText(machine.memoryMb) : 'not told by the system'}</span>
        <span className="text-muted-foreground">System</span>
        <span>{systemText(machine)}</span>
        <span className="text-muted-foreground">Instruction sets</span>
        <span className="flex flex-wrap gap-1">
          {featureList(machine).map((feature) => (
            <span
              key={feature.name}
              className={cn(
                'rounded border px-1.5 py-0.5 font-mono text-xs',
                feature.has ? 'border-success text-success' : 'border-border text-muted-foreground line-through',
              )}
            >
              {feature.name}
            </span>
          ))}
        </span>
        <span />
        <span className="text-muted-foreground text-xs">The engines are downloaded in the fastest build these allow.</span>
      </div>
      <div className="grid gap-2 sm:grid-cols-3">
        {(Object.keys(SHARE_LABELS) as Share[]).map((key) => (
          <button
            key={key}
            type="button"
            onClick={() => setShare(key)}
            className={cn('rounded-md border p-3 text-left text-sm', share === key ? 'border-primary ring-primary ring-2' : 'border-border hover:bg-muted')}
          >
            <span className="block font-semibold">{SHARE_LABELS[key]}</span>
            <span className="text-muted-foreground">{shareText(setup.shares[key], machine)}</span>
          </button>
        ))}
      </div>
      <p className="text-muted-foreground text-sm">
        These are the client's hard limits; change them on the Play tab any time. Games of tournaments your engines join by
        themselves use at most half of them.
      </p>
      <p className="text-warning text-sm" role="note">
        {HEAT_NOTICE}
      </p>
      {settings.locked && <p className="text-muted-foreground text-sm">Disconnecting…</p>}
      <ErrorText error={error} />
    </Frame>
  );
}

function InstallRow({ engine, settings, onRetry }: { engine: CatalogueView; settings: Settings; onRetry: () => void }) {
  const job = engine.job;
  const installed = settings.engines.find((each) => each.key === engine.installedKey);
  const footprint = installed ? measured(installed) : null;
  const ratio = job ? downloaded(job) : null;
  return (
    <div className="grid grid-cols-[10rem_1fr] items-center gap-3 px-3 py-2 text-sm">
      <span className="font-semibold">
        {engine.name} {engine.version}
      </span>
      <span className="min-w-0">
        {job === null && engine.installedKey !== null ? (
          <span className="text-success">✓ installed</span>
        ) : job === null ? (
          <span className="text-muted-foreground">not chosen</span>
        ) : job.state === 'done' ? (
          <span className="text-success">✓ ready{footprint ? ` · ${footprintText(footprint)} per game` : ''}</span>
        ) : job.state === 'failed' ? (
          <span className="text-danger">
            ✗ {installText(job)}{' '}
            <button type="button" className="text-link ml-2 hover:underline" onClick={onRetry}>
              Try again
            </button>
          </span>
        ) : (
          <span className="block">
            <span className={job.state === 'queued' ? 'text-muted-foreground' : undefined}>{installText(job)}</span>
            {ratio !== null && (
              <span className="bg-track mt-1 block h-2 rounded-full">
                <span className="bg-info-strong block h-2 rounded-full" style={{ width: `${ratio * 100}%` }} />
              </span>
            )}
          </span>
        )}
      </span>
    </div>
  );
}

/** Step 3: engines from the catalogue, downloaded and tested one after another. */
function EnginesStep({ live, onBack, onNext }: { live: Live; onBack: () => void; onNext: () => void }) {
  const settings = live.settings as Settings;
  const [loaded, setLoaded] = useState<CatalogueView[] | null>(null);
  const [chosen, setChosen] = useState<string[] | null>(null);
  const [asked, setAsked] = useState(false);
  const [error, setError] = useState<string | null>(null);
  useEffect(() => {
    api
      .catalogue()
      .then((catalogue) => {
        setLoaded(catalogue);
        setChosen(offered(catalogue).filter((engine) => engine.recommended && engine.installedKey === null).map((engine) => engine.id));
      })
      .catch((e: Error) => setError(e.message));
  }, []);
  const catalogue = offered(live.catalogue ?? loaded ?? []);
  const install = (ids: string[]) =>
    api
      .install(ids)
      .then(() => setAsked(true))
      .catch((e: Error) => setError(e.message));
  const running = catalogue.some((engine) => busy(engine.job));
  const ready = catalogue.some((engine) => engine.installedKey !== null);
  if (asked || running) {
    return (
      <Frame
        step="engines"
        title="Downloading and testing the engines"
        intro="One after another: download, checksum, unpack, then a short search on this computer that also measures what one game uses."
        onBack={onBack}
        next="Next: play"
        onNext={onNext}
        nextDisabled={running || !ready}
      >
        <div className="divide-border border-border divide-y rounded-md border">
          {catalogue
            .filter((engine) => engine.job !== null)
            .map((engine) => (
              <InstallRow key={engine.id} engine={engine} settings={settings} onRetry={() => install([engine.id])} />
            ))}
        </div>
        <ErrorText error={error} />
        <p className="text-muted-foreground text-sm">
          A build this processor cannot run is replaced by the next more general one by itself. The engines are kept in the folder
          <code className="mx-1">.bestnode/engines</code> of your home folder.
        </p>
      </Frame>
    );
  }
  const ticked = chosen ?? [];
  return (
    <Frame
      step="engines"
      title="Which engines should play?"
      intro="Free, open-source engines. The client downloads them from their authors' own release pages, checks every file against its known checksum and tests each engine once on this computer."
      onBack={onBack}
      next={ticked.length === 1 ? 'Download and test 1 engine' : `Download and test ${ticked.length} engines`}
      onNext={() => install(ticked)}
      nextDisabled={ticked.length === 0 || settings.locked}
      skip={ready ? 'Next: play' : 'Skip: I add my own engines'}
      onSkip={onNext}
    >
      {loaded === null && error === null && <p className="text-muted-foreground text-sm">Loading…</p>}
      <div className="divide-border border-border divide-y rounded-md border">
        {catalogue.map((engine) => {
          const installed = engine.installedKey !== null;
          const on = ticked.includes(engine.id);
          return (
            <label key={engine.id} className={cn('flex gap-3 px-3 py-2', installed ? 'cursor-default' : 'cursor-pointer', on && 'bg-muted')}>
              <input
                type="checkbox"
                className="accent-primary mt-1 h-4 w-4"
                checked={on}
                disabled={installed}
                onChange={() => setChosen(on ? ticked.filter((id) => id !== engine.id) : [...ticked, engine.id])}
              />
              <span className="min-w-0 flex-1 text-sm">
                <span className="font-semibold">
                  {engine.name} {engine.version}
                </span>
                {engine.recommended && <span className="border-primary text-link ml-2 rounded border px-1 text-xs">recommended</span>}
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
              </span>
            </label>
          );
        })}
      </div>
      <ErrorText error={error} />
      <p className="text-muted-foreground text-sm">
        Every engine is set to 1 thread and 128 MB hash, so several games fit at once. Your own engines: skip this, or add them
        later on the Engines tab. The list comes with this version of the client.
      </p>
    </Frame>
  );
}

/** Step 4: auto-join, connect at start, start at login; then connect. */
function PlayStep({ live, setup, serverId, onBack }: { live: Live; setup: SetupView; serverId: string | null; onBack: () => void }) {
  const settings = live.settings as Settings;
  const server = settings.servers.find((each) => each.id === serverId) ?? settings.servers[0] ?? null;
  const fromCatalogue = settings.engines.filter((engine) => engine.catalogue);
  const [auto, setAuto] = useState(true);
  const [connect, setConnect] = useState(server !== null);
  const [startup, setStartup] = useState(setup.loginItem.enabled);
  const [updating, setUpdating] = useState(live.update?.automatic ?? true);
  const [finishing, setFinishing] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const host = server ? siteOf(server.url).replace(/^https?:\/\//, '') : null;

  // Connect waits for the engines' measurements (F22)
  useEffect(() => {
    if (!finishing || settings.measuring !== null || server === null) return;
    api
      .connect(server.id)
      .then(() => (window.location.hash = '#/status'))
      .catch((e: Error) => {
        setError(e.message);
        setFinishing(false);
      });
  }, [finishing, settings.measuring, server]);

  const finish = () => {
    setError(null);
    api
      .savePlaySetup({
        autoJoin: auto ? fromCatalogue.map((engine) => engine.key) : [],
        connectAtStart: connect && server ? server.id : null,
        startAtLogin: setup.loginItem.available ? startup : null,
      })
      .then(() => (live.update?.installable ? api.updateAutomatic(updating).then(() => undefined) : undefined))
      .then(() => (connect && server ? setFinishing(true) : (window.location.hash = '#/status')))
      .catch((e: Error) => setError(e.message));
  };
  const ready = settings.engines.filter((engine) => engine.enabled);
  return (
    <Frame
      step="play"
      title="Ready to play"
      intro={
        <>
          {server ? (
            <>
              On <strong>{host}</strong>.{' '}
            </>
          ) : (
            'No server yet. '
          )}
          {ready.length === 0
            ? 'No engine yet: add one on the Engines tab.'
            : `${ready.length} ${ready.length === 1 ? 'engine is' : 'engines are'} ready: ${ready.map((engine) => engine.shownName).join(', ')}.`}
        </>
      }
      onBack={onBack}
      next={finishing ? 'Waiting for the measurements…' : connect && server ? 'Finish and connect' : 'Finish'}
      onNext={finish}
      nextDisabled={finishing || settings.locked}
    >
      <div className="space-y-3">
        {fromCatalogue.length > 0 && (
          <div>
            <Switch checked={auto} onCheckedChange={setAuto} label="Let my engines join tournaments by themselves" />
            <p className="text-muted-foreground mt-1 ml-11 text-sm">
              When a tournament that allows it starts and has a free slot, the server may enter one of the engines installed here:
              standard chess, any time control, anyone's tournaments. Narrow it down later on the Play tab.
            </p>
          </div>
        )}
        {server && (
          <div>
            <Switch checked={connect} onCheckedChange={setConnect} label={`Connect to ${host} whenever the client starts`} />
            <p className="text-muted-foreground mt-1 ml-11 text-sm">Otherwise the client starts offline and you connect on the Servers tab.</p>
          </div>
        )}
        <div>
          <Switch
            checked={startup}
            onCheckedChange={setStartup}
            disabled={!setup.loginItem.available}
            label="Start the client when I log in to this computer"
          />
          <p className="text-muted-foreground mt-1 ml-11 text-sm">
            {setup.loginItem.available
              ? `It starts without opening the browser; open the client from its icon or at localhost:${settings.ui.port}.`
              : `Not here: ${setup.loginItem.reason}.`}
          </p>
        </div>
        {live.update?.installable && (
          <div>
            <Switch checked={updating} onCheckedChange={setUpdating} label="Install updates automatically" />
            <p className="text-muted-foreground mt-1 ml-11 text-sm">Between games, at most once a day, so the client stays compatible with the server.</p>
          </div>
        )}
      </div>
      <ErrorText error={error} />
    </Frame>
  );
}

export function SetupWizard({ live }: { live: Live }) {
  const [step, setStep] = useState<Step>('server');
  const [setup, setSetup] = useState<SetupView | null>(null);
  const [serverId, setServerId] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  useEffect(() => {
    api
      .setup()
      .then(setSetup)
      .catch((e: Error) => setError(e.message));
  }, []);
  const settings = live.settings;
  if (settings === null || setup === null) {
    return error ? <ErrorText error={error} /> : <p className="text-muted-foreground">Loading…</p>;
  }
  switch (step) {
    case 'server':
      return <ServerStep live={live} setup={setup} serverId={serverId} onServer={setServerId} onNext={() => setStep('machine')} />;
    case 'machine':
      return <MachineStep settings={settings} setup={setup} onBack={() => setStep('server')} onNext={() => setStep('engines')} />;
    case 'engines':
      return <EnginesStep live={live} onBack={() => setStep('machine')} onNext={() => setStep('play')} />;
    case 'play':
      return <PlayStep live={live} setup={setup} serverId={serverId} onBack={() => setStep('engines')} />;
  }
}
