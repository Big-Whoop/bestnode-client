import { useEffect, useState } from 'react';
import { api } from '@/lib/api';
import type { CatalogueView, ConnectionState, GameView, Load, LogLine, MaintenanceNotice, MaintenanceView, Settings, UpdateView } from '@/lib/types';

export interface Live {
  settings: Settings | null;
  connection: ConnectionState | null;
  games: GameView[];
  load: Load | null;
  log: LogLine[];
  /** The catalogue as last sent, null until a job was asked for (F25). */
  catalogue: CatalogueView[] | null;
  /** The self-update, null until read (F25). */
  update: UpdateView | null;
  /** A server's scheduled update, null when none is known (F27). */
  maintenance: MaintenanceNotice | null;
  /** false while the event stream is down; true once it delivers. */
  online: boolean;
  /** true when the client answered 401: this browser has not been let in. */
  locked: boolean;
}

const MAX_LOG = 200;

/** Everything the pages show, kept current over the client's event stream. */
export function useLive(): [Live, (settings: Settings) => void] {
  const [live, setLive] = useState<Live>({
    settings: null,
    connection: null,
    games: [],
    load: null,
    log: [],
    catalogue: null,
    update: null,
    maintenance: null,
    online: false,
    locked: false,
  });
  useEffect(() => {
    const source = new EventSource('/api/events');
    const on = <T,>(name: string, apply: (current: Live, data: T) => Live) =>
      source.addEventListener(name, (event) => {
        const data = JSON.parse((event as MessageEvent<string>).data) as T;
        setLive((current) => ({ ...apply(current, data), online: true, locked: false }));
      });
    on<Settings>('settings', (current, settings) => ({ ...current, settings }));
    on<ConnectionState>('connection', (current, connection) => ({ ...current, connection }));
    on<GameView[]>('games', (current, games) => ({ ...current, games }));
    on<Load>('load', (current, load) => ({ ...current, load }));
    on<LogLine[]>('log', (current, log) => ({ ...current, log }));
    on<CatalogueView[]>('catalogue', (current, catalogue) => ({ ...current, catalogue }));
    on<UpdateView>('update', (current, update) => ({ ...current, update }));
    on<MaintenanceView>('maintenance', (current, view) => ({ ...current, maintenance: view.notice }));
    api
      .update()
      .then((update) => setLive((current) => (current.update === null ? { ...current, update } : current)))
      .catch(() => undefined);
    on<LogLine>('logline', (current, line) => ({ ...current, log: [...current.log, line].slice(-MAX_LOG) }));
    source.onerror = () => {
      setLive((current) => ({ ...current, online: false }));
      // EventSource does not tell why; ask, so that a browser without the cookie is told how to get in.
      fetch('/api/ping', { credentials: 'same-origin' })
        .then((response) => setLive((current) => ({ ...current, locked: response.status === 401 })))
        .catch(() => undefined);
    };
    return () => source.close();
  }, []);
  const replaceSettings = (settings: Settings) => setLive((current) => ({ ...current, settings }));
  return [live, replaceSettings];
}
