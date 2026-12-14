import type { Settings } from '@/lib/types';

/** Over the Play and Engines tabs while the client is connected: the configuration is locked (F22). */
export function LockedBanner({ settings, server }: { settings: Settings; server?: string | null }) {
  if (!settings.locked) return null;
  const name = settings.servers.find((candidate) => candidate.id === server)?.name ?? server ?? 'The server';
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
