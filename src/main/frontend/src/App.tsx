import { Logo } from '@/components/Logo';
import { describe, tone } from '@/lib/connection';
import { useLive } from '@/lib/live';
import { usePage, type Page } from '@/lib/router';
import { cn } from '@/lib/utils';
import { EnginesPage } from '@/pages/EnginesPage';
import { GeneralPage } from '@/pages/GeneralPage';
import { PlayPage } from '@/pages/PlayPage';
import { ServersPage } from '@/pages/ServersPage';
import { StatusPage } from '@/pages/StatusPage';

const TONES = { success: 'bg-success', warning: 'bg-warning', danger: 'bg-danger', muted: 'bg-muted-foreground' };

export function App() {
  const page = usePage();
  const [live, replaceSettings] = useLive();
  const { settings, connection, games } = live;

  if (live.locked) {
    return (
      <div className="mx-auto max-w-xl p-6">
        <h1 className="mb-2 text-lg font-bold">BestNode client</h1>
        <p>
          This browser has not been let in. The client listens beyond this machine, so open the address with the key that it wrote to its log at startup, or start
          the client again on its machine: it opens the UI in the default browser.
        </p>
      </div>
    );
  }

  const link = (target: Page, label: string) => (
    <a href={`#/${target}`} className={page === target ? 'font-semibold' : 'text-muted-foreground hover:text-foreground'}>
      {label}
    </a>
  );
  return (
    <div className={cn('mx-auto p-3 sm:p-4', page === 'play' ? 'max-w-[96rem]' : 'max-w-6xl')}>
      <header className="mb-3 flex flex-wrap items-center gap-x-4 gap-y-2">
        <a href="#/status" className="flex items-center gap-1.5 text-lg font-bold tracking-tight">
          <Logo className="-my-1 h-10 w-10" />
          <span>
            Best<span className="text-brand">Node</span> client
          </span>
        </a>
        <nav className="flex gap-3 text-sm">
          {link('status', 'Status')}
          {link('engines', 'Engines')}
          {link('play', 'Play')}
          {link('servers', 'Servers')}
          {link('general', 'General')}
        </nav>
        <div className="ml-auto flex items-center gap-2 text-sm">
          <span className={cn('inline-block h-2.5 w-2.5 rounded-full', TONES[connection ? tone(connection.phase) : 'muted'])} />
          <span>{connection ? describe(connection) : '…'}</span>
          {!live.online && <span className="text-danger">· client not reachable</span>}
        </div>
      </header>
      <main>
        {settings === null ? (
          <p className="text-muted-foreground">Loading…</p>
        ) : page === 'engines' ? (
          <EnginesPage settings={settings} server={connection?.server ?? null} onSaved={replaceSettings} />
        ) : page === 'play' ? (
          <PlayPage settings={settings} server={connection?.server ?? null} />
        ) : page === 'servers' ? (
          <ServersPage settings={settings} connection={connection} games={games} onSaved={replaceSettings} />
        ) : page === 'general' ? (
          <GeneralPage settings={settings} />
        ) : (
          <StatusPage live={live} settings={settings} />
        )}
      </main>
    </div>
  );
}
