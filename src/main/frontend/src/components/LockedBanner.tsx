import type { ReactNode } from 'react';
import { Rich } from '@/components/Rich';
import { t } from '@/lib/i18n';
import type { Settings } from '@/lib/types';

/**
 * Over the Play and Engines tabs while the client is connected: the configuration is locked (F22), all but the
 * limits on a server that takes changed limits (F44).
 */
export function LockedBanner({ settings, server, onPlayTab = false }: { settings: Settings; server?: string | null; onPlayTab?: boolean }) {
  if (!settings.locked) return null;
  const name = settings.servers.find((candidate) => candidate.id === server)?.name ?? server ?? t('locked.theServer');
  const tags = {
    b: (text: ReactNode) => <b>{text}</b>,
    play: (text: ReactNode) => (
      <a href="#/play" className="text-link hover:underline">
        {text}
      </a>
    ),
    servers: (text: ReactNode) => (
      <a href="#/servers" className="text-link hover:underline">
        {text}
      </a>
    ),
    status: (text: ReactNode) => (
      <a href="#/status" className="text-link hover:underline">
        {text}
      </a>
    ),
  };
  if (settings.limitsChangeable) {
    return (
      <div className="border-info-strong bg-card mb-3 rounded-md border px-3 py-2 text-sm" role="status">
        <Rich k={onPlayTab ? 'locked.limitsChangeableHere' : 'locked.limitsChangeable'} params={{ server: name }} tags={tags} />
      </div>
    );
  }
  return (
    <div className="border-info-strong bg-card mb-3 rounded-md border px-3 py-2 text-sm" role="status">
      <Rich k="locked.all" params={{ server: name }} tags={tags} />
    </div>
  );
}
