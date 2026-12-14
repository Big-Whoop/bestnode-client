import { useState, type ReactNode } from 'react';
import { Button } from '@/components/ui/button';
import { Card, CardContent, CardHeader } from '@/components/ui/card';
import { Field, Input } from '@/components/ui/field';
import { Switch } from '@/components/ui/switch';
import { cn } from '@/lib/utils';

/*
 * PROTOTYPE of F25's first-run wizard, with fixed example data and no calls to the client. It shows the screens
 * of the spec; the build replaces the data with the client's API.
 */

export type Step = 'server' | 'signin' | 'machine' | 'engines' | 'installing' | 'play';

const STEPS: { key: Step[]; label: string }[] = [
  { key: ['server', 'signin'], label: 'Server' },
  { key: ['machine'], label: 'This computer' },
  { key: ['engines', 'installing'], label: 'Engines' },
  { key: ['play'], label: 'Play' },
];

function Steps({ step }: { step: Step }) {
  const current = STEPS.findIndex((s) => s.key.includes(step));
  return (
    <ol className="mb-4 flex flex-wrap gap-x-6 gap-y-1 text-sm">
      {STEPS.map((s, i) => (
        <li key={s.label} className="flex items-center gap-2">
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

function Frame({ step, title, intro, children, back, next, nextDisabled, skip }: {
  step: Step;
  title: string;
  intro: ReactNode;
  children: ReactNode;
  back?: boolean;
  next: string;
  nextDisabled?: boolean;
  skip?: string;
}) {
  return (
    <div className="mx-auto max-w-4xl p-3 sm:p-4">
      <header className="mb-3 flex items-center gap-4">
        <span className="text-lg font-bold tracking-tight">BestNode client</span>
        <span className="text-muted-foreground text-sm">Setup</span>
        <a className="text-link ml-auto text-sm" href="#/status">
          Leave setup
        </a>
      </header>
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
          {back && <Button variant="outline">Back</Button>}
          {skip && (
            <Button variant="ghost" className="text-muted-foreground">
              {skip}
            </Button>
          )}
          <Button className="ml-auto" disabled={nextDisabled}>
            {next}
          </Button>
        </div>
      </Card>
    </div>
  );
}

function ServerStep({ signingIn }: { signingIn: boolean }) {
  return (
    <Frame
      step={signingIn ? 'signin' : 'server'}
      title="Which server do you play on?"
      intro={
        <>
          Welcome! In a few steps your computer plays chess tournaments with free engines. First the server: the address comes
          filled in when you opened this page from the server's <em>Play with your engines</em> page.
        </>
      }
      next={signingIn ? 'Waiting for your approval…' : 'Sign in'}
      nextDisabled={signingIn}
    >
      <div className="grid gap-3 sm:grid-cols-2">
        <Field label="Server" hint="Filled in from the link on play.bestnode.example.">
          <Input value="https://play.bestnode.example" readOnly />
        </Field>
        <Field label="Name of this computer" hint="Shown next to your engines, e.g. “peter / ryzen”.">
          <Input value="ryzen" readOnly />
        </Field>
      </div>
      {signingIn ? (
        <div className="border-info-strong rounded-md border px-3 py-3 text-sm">
          <p className="mb-2">
            A browser tab opened on <strong>play.bestnode.example</strong>. Sign in there (or create an account) and approve this
            computer. The code shown there must be:
          </p>
          <p className="mb-2 font-mono text-2xl font-bold tracking-widest">KQ7R-B2NF</p>
          <p className="text-muted-foreground">
            No tab? <a className="text-link">Open play.bestnode.example/connect</a> · The code is valid for 10 minutes.
          </p>
        </div>
      ) : (
        <p className="text-muted-foreground text-sm">
          Sign in opens the server in a new tab. You approve this computer there with your account; the client never sees your
          password. No account yet? You can create one on that page.
        </p>
      )}
    </Frame>
  );
}

const SHARES = [
  { key: 'light', label: 'A little', text: 'Runs beside your work: 4 threads, 8 GB.' },
  { key: 'half', label: 'Half', text: 'Half of this computer: 8 threads, 32 GB.' },
  { key: 'most', label: 'Most of it', text: 'All cores, three quarters of the memory: 16 threads, 48 GB.' },
];

function Feature({ name, has }: { name: string; has: boolean }) {
  return (
    <span className={cn('rounded border px-1.5 py-0.5 font-mono text-xs', has ? 'border-success text-success' : 'border-border text-muted-foreground line-through')}>
      {name}
    </span>
  );
}

function MachineStep() {
  const [share, setShare] = useState('half');
  return (
    <Frame step="machine" title="How much of this computer may BestNode use?" intro="The client found this computer:" back next="Next: engines">
      <div className="grid gap-x-6 gap-y-1 text-sm sm:grid-cols-[10rem_1fr]">
        <span className="text-muted-foreground">Processor</span>
        <span>AMD Ryzen 9 7950X · 16 cores, 32 threads</span>
        <span className="text-muted-foreground">Memory</span>
        <span>64 GB</span>
        <span className="text-muted-foreground">System</span>
        <span>Linux, x86-64</span>
        <span className="text-muted-foreground">Instruction sets</span>
        <span className="flex flex-wrap gap-1">
          <Feature name="SSE4.2" has />
          <Feature name="AVX2" has />
          <Feature name="BMI2" has />
          <Feature name="AVX-512" has />
          <Feature name="VNNI" has />
          <Feature name="VBMI2" has />
        </span>
        <span />
        <span className="text-muted-foreground text-xs">The engines are downloaded in the fastest build these allow.</span>
      </div>
      <div className="grid gap-2 sm:grid-cols-3">
        {SHARES.map((s) => (
          <button
            key={s.key}
            type="button"
            onClick={() => setShare(s.key)}
            className={cn('rounded-md border p-3 text-left text-sm', share === s.key ? 'border-primary ring-primary ring-2' : 'border-border hover:bg-muted')}
          >
            <span className="block font-semibold">{s.label}</span>
            <span className="text-muted-foreground">{s.text}</span>
          </button>
        ))}
      </div>
      <p className="text-muted-foreground text-sm">
        These are the client's hard limits (Play tab); change them there any time. Of them, games of tournaments your engines join by
        themselves use at most half.
      </p>
      <p className="text-warning text-sm" role="note">
        Heat: games keep the cores busy for hours. Make sure your computer's cooling can carry that; BestNode does not watch
        temperatures.
      </p>
    </Frame>
  );
}

interface CatalogueEngine {
  id: string;
  name: string;
  version: string;
  text: string;
  licence: string;
  build: string;
  size: string;
  recommended?: boolean;
}

const CATALOGUE: CatalogueEngine[] = [
  { id: 'stockfish', name: 'Stockfish', version: '19', text: 'The strongest chess engine, open source since 2008.', licence: 'GPL-3.0', build: 'universal (picks AVX-512 VNNI itself)', size: '48 MB', recommended: true },
  { id: 'reckless', name: 'Reckless', version: '0.9.0', text: 'Young, very strong engine written in Rust.', licence: 'AGPL-3.0', build: 'avx512', size: '41 MB', recommended: true },
  { id: 'obsidian', name: 'Obsidian', version: '16.0', text: 'Strong engine in C++, a frequent top-10 guest.', licence: 'GPL-3.0', build: 'avx512', size: '35 MB' },
  { id: 'plentychess', name: 'PlentyChess', version: '8.0.0', text: 'Strong engine in C++.', licence: 'GPL-3.0', build: 'avx512vbmi2', size: '38 MB' },
  { id: 'berserk', name: 'Berserk', version: '14', text: 'Strong engine in C, aggressive style.', licence: 'GPL-3.0', build: 'avx512', size: '33 MB' },
  { id: 'viridithas', name: 'Viridithas', version: '20.0.0', text: 'Strong engine in Rust.', licence: 'MIT', build: 'x86-64-v4', size: '44 MB' },
];

function EnginesStep() {
  const [chosen, setChosen] = useState<string[]>(['stockfish', 'reckless']);
  return (
    <Frame
      step="engines"
      title="Which engines should play?"
      intro="Free, open-source engines. The client downloads them from their authors' own release pages, checks every file against its known checksum and tests each engine once on this computer."
      back
      next={`Download and test ${chosen.length} engines`}
      nextDisabled={chosen.length === 0}
      skip="Skip: I add my own engines"
    >
      <div className="divide-border border-border divide-y rounded-md border">
        {CATALOGUE.map((engine) => {
          const on = chosen.includes(engine.id);
          return (
            <label key={engine.id} className={cn('flex cursor-pointer gap-3 px-3 py-2', on && 'bg-muted')}>
              <input
                type="checkbox"
                className="accent-primary mt-1 h-4 w-4"
                checked={on}
                onChange={() => setChosen(on ? chosen.filter((c) => c !== engine.id) : [...chosen, engine.id])}
              />
              <span className="min-w-0 flex-1 text-sm">
                <span className="font-semibold">
                  {engine.name} {engine.version}
                </span>
                {engine.recommended && <span className="border-primary text-link ml-2 rounded border px-1 text-xs">recommended</span>}
                <span className="block">{engine.text}</span>
                <span className="text-muted-foreground block text-xs">
                  Build for this computer: {engine.build} · {engine.size} ·{' '}
                  <a className="text-link">licence {engine.licence}</a> · <a className="text-link">source</a>
                </span>
              </span>
            </label>
          );
        })}
      </div>
      <p className="text-muted-foreground text-sm">
        Every engine is set to 1 thread and 128 MB hash, so several games fit at once. Your own engines: <em>Skip</em>, or add them
        later on the Engines tab. The list comes with this version of the client.
      </p>
    </Frame>
  );
}

type RowState = { kind: 'done'; text: string } | { kind: 'running'; text: string; ratio?: number } | { kind: 'failed'; text: string } | { kind: 'waiting' };

function InstallRow({ name, state }: { name: string; state: RowState }) {
  return (
    <div className="grid grid-cols-[10rem_1fr] items-center gap-3 px-3 py-2 text-sm">
      <span className="font-semibold">{name}</span>
      <span className="min-w-0">
        {state.kind === 'waiting' && <span className="text-muted-foreground">waiting</span>}
        {state.kind === 'done' && <span className="text-success">✓ {state.text}</span>}
        {state.kind === 'failed' && (
          <span className="text-danger">
            ✗ {state.text} <a className="text-link ml-2">Try again</a>
          </span>
        )}
        {state.kind === 'running' && (
          <span className="block">
            <span>{state.text}</span>
            {state.ratio !== undefined && (
              <span className="bg-track mt-1 block h-2 rounded-full">
                <span className="bg-info-strong block h-2 rounded-full" style={{ width: `${state.ratio * 100}%` }} />
              </span>
            )}
          </span>
        )}
      </span>
    </div>
  );
}

function InstallingStep() {
  return (
    <Frame
      step="installing"
      title="Downloading and testing the engines"
      intro="One after another: download, checksum, unpack, then a short test game position on this computer that also measures what one game costs."
      back
      next="Next: play"
      nextDisabled
    >
      <div className="divide-border border-border divide-y rounded-md border">
        <InstallRow name="Stockfish 19" state={{ kind: 'done', text: 'ready · 1 thread · 140 MB per game · 8 at once' }} />
        <InstallRow name="Reckless 0.9.0" state={{ kind: 'running', text: 'Testing on this computer… (3 s)' }} />
        <InstallRow name="Obsidian 16.0" state={{ kind: 'running', text: 'Downloading 21 of 35 MB', ratio: 0.6 }} />
        <InstallRow name="Berserk 14" state={{ kind: 'waiting' }} />
        <InstallRow name="Viridithas 20.0.0" state={{ kind: 'failed', text: 'The download did not match its checksum; nothing was kept.' }} />
      </div>
      <p className="text-muted-foreground text-sm">
        A build this processor cannot run is replaced by the next more general one by itself. Engines are kept in
        <code className="mx-1">~/.bestnode/engines</code>.
      </p>
    </Frame>
  );
}

function PlayStep() {
  const [auto, setAuto] = useState(true);
  const [connect, setConnect] = useState(true);
  const [startup, setStartup] = useState(false);
  return (
    <Frame step="play" title="Ready to play" intro={<>Signed in as <strong>peter</strong> on play.bestnode.example. 2 engines are ready: Stockfish 19, Reckless 0.9.0.</>} back next="Finish and connect">
      <div className="space-y-3">
        <div>
          <Switch checked={auto} onCheckedChange={setAuto} label="Let my engines join tournaments by themselves" />
          <p className="text-muted-foreground mt-1 ml-11 text-sm">
            When a tournament that allows it starts and has a free slot, the server may enter one of your engines: standard chess,
            any time control, anyone's tournaments. Narrow it down later on the Play tab.
          </p>
        </div>
        <div>
          <Switch checked={connect} onCheckedChange={setConnect} label="Connect to play.bestnode.example whenever the client starts" />
          <p className="text-muted-foreground mt-1 ml-11 text-sm">Otherwise the client starts offline and you connect on the Servers tab.</p>
        </div>
        <div>
          <Switch checked={startup} onCheckedChange={setStartup} label="Start the client when I log in to this computer" />
          <p className="text-muted-foreground mt-1 ml-11 text-sm">It runs without a window; open it from the start menu or at localhost:8357.</p>
        </div>
      </div>
      <p className="text-sm">
        Without tournaments joined by themselves, enter your engines in a tournament on the server's page; the client plays the games it
        is given.
      </p>
    </Frame>
  );
}

export function SetupWizard({ step }: { step: Step }) {
  switch (step) {
    case 'server':
      return <ServerStep signingIn={false} />;
    case 'signin':
      return <ServerStep signingIn />;
    case 'machine':
      return <MachineStep />;
    case 'engines':
      return <EnginesStep />;
    case 'installing':
      return <InstallingStep />;
    case 'play':
      return <PlayStep />;
  }
}
