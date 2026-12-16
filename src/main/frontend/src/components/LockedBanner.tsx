import type { Settings } from '@/lib/types';

/**
 * Over the Play and Engines tabs while the client is connected: the configuration is locked (F22), all but the
 * limits on a server that takes changed limits (F44).
 */
export function LockedBanner({ settings, server, onPlayTab = false }: { settings: Settings; server?: string | null; onPlayTab?: boolean }) {
  if (!settings.locked) return null;
  const name = settings.servers.find((candidate) => candidate.id === server)?.name ?? server ?? 'The server';
  if (settings.limitsChangeable) {
    return (
      <div className="border-info-strong bg-card mb-3 rounded-md border px-3 py-2 text-sm" role="status">
        <b>Engines locked while connected.</b> {name} uses these engines. You can change the limits{' '}
        {onPlayTab ? (
          'above'
        ) : (
          <>
            on the{' '}
            <a href="#/play" className="text-link hover:underline">
              Play
            </a>{' '}
            tab
          </>
        )}
        ; disconnect on the{' '}
        <a href="#/servers" className="text-link hover:underline">
          Servers
        </a>{' '}
        tab to change engines or auto-join.
      </div>
    );
  }
  return (
    <div className="border-info-strong bg-card mb-3 rounded-md border px-3 py-2 text-sm" role="status">
      <b>Locked while connected.</b> {name} uses these limits and engines. Disconnect on the{' '}
      <a href="#/servers" className="text-link hover:underline">
        Servers
      </a>{' '}
      tab to change them; the current load is on the{' '}
      <a href="#/status" className="text-link hover:underline">
        Status
      </a>{' '}
      tab.
    </div>
  );
}
