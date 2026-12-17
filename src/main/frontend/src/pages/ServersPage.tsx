import { locale, t } from '@/lib/i18n';
import { useEffect, useState } from 'react';
import { Button } from '@/components/ui/button';
import { Switch } from '@/components/ui/switch';
import { Card, CardContent, CardHeader } from '@/components/ui/card';
import { Dialog } from '@/components/ui/dialog';
import { ErrorText, Field, Input } from '@/components/ui/field';
import { api } from '@/lib/api';
import { active, describe, tokenRefused } from '@/lib/connection';
import { serverEndpoint } from '@/lib/setup';
import type { Authorization, ConnectionState, ServerView, Settings } from '@/lib/types';

export function ServersPage({
  settings,
  connection,
  onDisconnect,
  onSaved,
}: {
  settings: Settings;
  connection: ConnectionState | null;
  /** Disconnects, after asking when games run. */
  onDisconnect: () => void;
  onSaved: (settings: Settings) => void;
}) {
  const [editing, setEditing] = useState<ServerView | 'new' | null>(null);
  const [removing, setRemoving] = useState<ServerView | null>(null);
  const [error, setError] = useState<string | null>(null);
  const busy = connection !== null && active(connection);
  const holds = (id: string) => busy && connection?.server === id;
  return (
    <Card>
      <CardHeader>
        <h2 className="font-semibold">{t('servers.title')}</h2>
        <Button onClick={() => setEditing('new')}>{t('servers.add')}</Button>
      </CardHeader>
      <CardContent className="space-y-2 p-0">
        <div className="px-3 pt-2">
          <ErrorText error={error} />
          {connection && <p className="text-muted-foreground text-sm">{t('servers.onlyOne', { state: describe(connection) })}</p>}
        </div>
        {settings.servers.length === 0 ? (
          <p className="text-muted-foreground px-3 pb-3 text-sm">{t('servers.none')}</p>
        ) : (
          <ul className="divide-y divide-border">
            {settings.servers.map((server) => (
              <li key={server.id} className="flex flex-wrap items-center gap-3 px-3 py-2">
                <div className="min-w-0 flex-1">
                  <div className="font-medium">
                    {server.id}
                    {holds(server.id) && <span className={`${connection?.phase === 'CONNECTED' ? 'text-success' : 'text-muted-foreground'} font-normal`}> · {connection ? t(`phase.${connection.phase}`) : ''}</span>}
                  </div>
                  <div className="text-muted-foreground truncate font-mono text-xs">{server.url}</div>
                  <div className="text-muted-foreground text-xs">
                    {holds(server.id) && connection?.account ? (
                      <span className="text-foreground">{t('servers.as', { name: connection.account })}</span>
                    ) : (
                      t('servers.as', { name: server.name ?? t('servers.tokenName') })
                    )}
                    {server.tokenSet ? t('servers.withToken') : t('servers.noToken')}
                    {t('servers.timeout', { timeout: server.connectTimeout })}
                  </div>
                  <div className="mt-1">
                    <Switch
                      checked={settings.connectAtStart === server.id}
                      label={t('servers.connectAtStart')}
                      onCheckedChange={(enabled) =>
                        api
                          .connectAtStart(server.id, enabled)
                          .then((next) => {
                            onSaved(next);
                            setError(null);
                          })
                          .catch((e: Error) => setError(e.message))
                      }
                    />
                  </div>
                  {holds(server.id) && connection?.phase === 'AUTHORIZING' && connection.authorization && (
                    <Approval authorization={connection.authorization} loopback={settings.ui.loopback} />
                  )}
                </div>
                {holds(server.id) ? (
                  <Button variant="danger" onClick={onDisconnect}>
                    {connection?.phase === 'DISCONNECTING'
                      ? t('servers.leaveNow')
                      : connection?.phase === 'AUTHORIZING'
                        ? t('common.cancel')
                        : t('servers.disconnect')}
                  </Button>
                ) : tokenRefused(connection, server.id) ? (
                  <Button disabled={busy} onClick={() => api.authorize(server.id).then(() => setError(null)).catch((e: Error) => setError(e.message))}>
                    {t('servers.authorizeAgain')}
                  </Button>
                ) : (
                  <Button disabled={busy} onClick={() => api.connect(server.id).then(() => setError(null)).catch((e: Error) => setError(e.message))}>
                    {t('servers.connect')}
                  </Button>
                )}
                <Button variant="outline" onClick={() => setEditing(server)}>
                  {t('common.edit')}
                </Button>
                <Button variant="danger" disabled={holds(server.id)} onClick={() => setRemoving(server)}>
                  {t('common.remove')}
                </Button>
              </li>
            ))}
          </ul>
        )}
      </CardContent>
      {editing !== null && (
        <ServerDialog
          server={editing === 'new' ? null : editing}
          connected={editing !== 'new' && holds(editing.id)}
          onSaved={(next) => {
            onSaved(next);
            setEditing(null);
          }}
          onClose={() => setEditing(null)}
        />
      )}
      {removing !== null && (
        <Dialog title={t('servers.removeTitle', { server: removing.id })} onClose={() => setRemoving(null)}>
          <p className="text-sm">{t('servers.removeText')}</p>
          <div className="mt-4 flex justify-end gap-2">
            <Button variant="outline" onClick={() => setRemoving(null)}>
              {t('common.cancel')}
            </Button>
            <Button
              variant="danger"
              onClick={() => {
                api.removeServer(removing.id).then(onSaved).catch((e: Error) => setError(e.message));
                setRemoving(null);
              }}
            >
              {t('common.remove')}
            </Button>
          </div>
        </Dialog>
      )}
    </Card>
  );
}

function ServerDialog({
  server,
  connected,
  onSaved,
  onClose,
}: {
  server: ServerView | null;
  connected: boolean;
  onSaved: (settings: Settings) => void;
  onClose: () => void;
}) {
  const [id, setId] = useState(server?.id ?? '');
  const [url, setUrl] = useState(server?.url ?? 'wss://');
  const [name, setName] = useState(server?.name ?? '');
  const [token, setToken] = useState('');
  const [clearToken, setClearToken] = useState(false);
  const [timeout, setConnectTimeout] = useState(server?.connectTimeout ?? '10s');
  const [error, setError] = useState<string | null>(null);
  return (
    <Dialog title={server ? t('servers.serverTitle', { server: server.id }) : t('servers.add')} onClose={onClose}>
      <form
        className="space-y-3"
        onSubmit={(event) => {
          event.preventDefault();
          let endpoint: string;
          try {
            endpoint = serverEndpoint(url);
          } catch (e) {
            setError((e as Error).message);
            return;
          }
          const body = {
            id: id.trim(),
            url: endpoint,
            name: name.trim() === '' ? null : name.trim(),
            token: token.trim() === '' ? null : token.trim(),
            clearToken,
            connectTimeout: timeout.trim(),
          };
          (server ? api.changeServer(server.id, body) : api.addServer(body)).then(onSaved).catch((e: Error) => setError(e.message));
        }}
      >
        <Field label={t('servers.id')} hint={connected ? t('servers.idConnected') : t('servers.idHint')}>
          <Input value={id} disabled={connected} onChange={(event) => setId(event.target.value)} placeholder={t('servers.idExample')} />
        </Field>
        <Field label={t('servers.url')} hint={t('servers.urlHint')}>
          <Input value={url} onChange={(event) => setUrl(event.target.value)} className="font-mono" />
        </Field>
        <Field label={t('servers.clientName')} hint={t('servers.clientNameHint')}>
          <Input value={name} onChange={(event) => setName(event.target.value)} />
        </Field>
        <Field
          label={t('servers.token')}
          hint={server?.tokenSet ? t('servers.tokenStored') : t('servers.tokenHint')}
        >
          <Input type="password" autoComplete="off" value={token} onChange={(event) => setToken(event.target.value)} />
        </Field>
        {server?.tokenSet && (
          <label className="flex items-center gap-2 text-sm">
            <input type="checkbox" checked={clearToken} onChange={(event) => setClearToken(event.target.checked)} />
            {t('servers.removeToken')}
          </label>
        )}
        <Field label={t('servers.connectTimeout')}>
          <Input value={timeout} onChange={(event) => setConnectTimeout(event.target.value)} />
        </Field>
        {connected && <p className="text-muted-foreground text-sm">{t('servers.nextConnect')}</p>}
        <ErrorText error={error} />
        <div className="flex justify-end gap-2">
          <Button type="button" variant="outline" onClick={onClose}>
            {t('common.cancel')}
          </Button>
          <Button type="submit">{t('common.save')}</Button>
        </div>
      </form>
    </Dialog>
  );
}

/** The code to approve on the server's site, and the button that opens it; on loopback it opens by itself, once. */
function Approval({ authorization, loopback }: { authorization: Authorization; loopback: boolean }) {
  useEffect(() => {
    if (loopback && webPage(authorization.verificationUriComplete) && !opened.has(authorization.userCode)) {
      opened.add(authorization.userCode);
      window.open(authorization.verificationUriComplete, '_blank', 'noopener');
    }
  }, [authorization.userCode, authorization.verificationUriComplete, loopback]);
  return (
    <div className="mt-2 space-y-2 rounded-md border border-border p-3">
      <p className="text-sm font-medium">{t('approval.title')}</p>
      <p className="font-mono text-3xl font-bold tracking-widest" data-testid="user-code">
        {authorization.userCode}
      </p>
      <p className="text-muted-foreground text-xs">
        {t('approval.text', { time: new Date(authorization.expiresAt).toLocaleTimeString(locale()) })}
      </p>
      {webPage(authorization.verificationUriComplete) && (
        <a href={authorization.verificationUriComplete} target="_blank" rel="noopener noreferrer">
          <Button>{t('approval.open')}</Button>
        </a>
      )}
    </div>
  );
}

/** Whether a URL from the server is a web page; the client checks it too, the UI opens nothing else. */
function webPage(url: string): boolean {
  return /^https?:\/\/[^\s]+$/i.test(url);
}

/** The codes whose page was opened already, so that a re-render does not open it again. */
const opened = new Set<string>();
