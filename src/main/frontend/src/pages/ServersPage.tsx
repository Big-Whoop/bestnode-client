import { useEffect, useState } from 'react';
import { Button } from '@/components/ui/button';
import { Switch } from '@/components/ui/switch';
import { Card, CardContent, CardHeader } from '@/components/ui/card';
import { Dialog } from '@/components/ui/dialog';
import { ErrorText, Field, Input } from '@/components/ui/field';
import { api } from '@/lib/api';
import { active, describe, disconnectAction, heldGames, heldWarning, tokenRefused } from '@/lib/connection';
import { hashParam } from '@/lib/router';
import { serverEndpoint } from '@/lib/setup';
import type { Authorization, ConnectionState, GameView, ServerView, Settings } from '@/lib/types';

export function ServersPage({
  settings,
  connection,
  games,
  onSaved,
}: {
  settings: Settings;
  connection: ConnectionState | null;
  games: GameView[];
  onSaved: (settings: Settings) => void;
}) {
  const [editing, setEditing] = useState<ServerView | 'new' | null>(null);
  const [removing, setRemoving] = useState<ServerView | null>(null);
  const [disconnecting, setDisconnecting] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const busy = connection !== null && active(connection);
  const holds = (id: string) => busy && connection?.server === id;
  const disconnect = () => {
    if (disconnectAction(connection?.phase ?? 'OFFLINE', games.length) === 'now') {
      api.disconnect('now').catch((e: Error) => setError(e.message));
    } else {
      setDisconnecting(true);
    }
  };
  // Disconnect in the tray icon's menu while games run opens this page with the question (F29)
  useEffect(() => {
    if (hashParam(window.location.hash, 'ask') === 'disconnect') {
      window.history.replaceState(null, '', '#/servers');
      setDisconnecting(true);
    }
  }, []);
  return (
    <Card>
      <CardHeader>
        <h2 className="font-semibold">Servers</h2>
        <Button onClick={() => setEditing('new')}>Add server</Button>
      </CardHeader>
      <CardContent className="space-y-2 p-0">
        <div className="px-3 pt-2">
          <ErrorText error={error} />
          {connection && <p className="text-muted-foreground text-sm">{describe(connection)}. Only one server can be connected at a time.</p>}
        </div>
        {settings.servers.length === 0 ? (
          <p className="text-muted-foreground px-3 pb-3 text-sm">No server yet. Add the BestNode server this client plays for.</p>
        ) : (
          <ul className="divide-y divide-border">
            {settings.servers.map((server) => (
              <li key={server.id} className="flex flex-wrap items-center gap-3 px-3 py-2">
                <div className="min-w-0 flex-1">
                  <div className="font-medium">
                    {server.id}
                    {holds(server.id) && <span className={`${connection?.phase === 'CONNECTED' ? 'text-success' : 'text-muted-foreground'} font-normal`}> · {connection?.phase.toLowerCase()}</span>}
                  </div>
                  <div className="text-muted-foreground truncate font-mono text-xs">{server.url}</div>
                  <div className="text-muted-foreground text-xs">
                    {holds(server.id) && connection?.account ? (
                      <span className="text-foreground">as {connection.account}</span>
                    ) : (
                      <>as {server.name ?? '(token)'}</>
                    )}
                    {server.tokenSet ? ', with token' : ', no token yet'}, timeout {server.connectTimeout}
                  </div>
                  <div className="mt-1">
                    <Switch
                      checked={settings.connectAtStart === server.id}
                      label="Connect whenever the client starts"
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
                  <Button variant="danger" onClick={disconnect}>
                    {connection?.phase === 'DISCONNECTING' ? 'Leave now' : connection?.phase === 'AUTHORIZING' ? 'Cancel' : 'Disconnect'}
                  </Button>
                ) : tokenRefused(connection, server.id) ? (
                  <Button disabled={busy} onClick={() => api.authorize(server.id).then(() => setError(null)).catch((e: Error) => setError(e.message))}>
                    Authorize again
                  </Button>
                ) : (
                  <Button disabled={busy} onClick={() => api.connect(server.id).then(() => setError(null)).catch((e: Error) => setError(e.message))}>
                    Connect
                  </Button>
                )}
                <Button variant="outline" onClick={() => setEditing(server)}>
                  Edit
                </Button>
                <Button variant="danger" disabled={holds(server.id)} onClick={() => setRemoving(server)}>
                  Remove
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
        <Dialog title={`Remove ${removing.id}?`} onClose={() => setRemoving(null)}>
          <p className="text-sm">The server and its token are removed from the settings file.</p>
          <div className="mt-4 flex justify-end gap-2">
            <Button variant="outline" onClick={() => setRemoving(null)}>
              Cancel
            </Button>
            <Button
              variant="danger"
              onClick={() => {
                api.removeServer(removing.id).then(onSaved).catch((e: Error) => setError(e.message));
                setRemoving(null);
              }}
            >
              Remove
            </Button>
          </div>
        </Dialog>
      )}
      {disconnecting && (
        <Dialog title="Disconnect while games run?" onClose={() => setDisconnecting(false)}>
          <p className="text-sm">
            The client plays {games.length} {games.length === 1 ? 'game' : 'games'} now.
          </p>
          {heldGames(games).length > 0 && (
            <p className="mt-2 text-sm text-warning" data-held-warning>
              {heldWarning(heldGames(games).length)}
            </p>
          )}
          <div className="mt-4 flex flex-col gap-2">
            <Button
              onClick={() => {
                api.disconnect('after-games').catch((e: Error) => setError(e.message));
                setDisconnecting(false);
              }}
            >
              After the running games
            </Button>
            <p className="text-muted-foreground text-xs">New games are refused; the client disconnects when the last one ends.</p>
            <Button
              variant="danger"
              onClick={() => {
                api.disconnect('now').catch((e: Error) => setError(e.message));
                setDisconnecting(false);
              }}
            >
              Now
            </Button>
            <p className="text-muted-foreground text-xs">The running games are lost by abandonment.</p>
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
    <Dialog title={server ? `Server ${server.id}` : 'Add server'} onClose={onClose}>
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
        <Field label="Id" hint={connected ? 'Connected: disconnect to rename it.' : 'Your name for this server.'}>
          <Input value={id} disabled={connected} onChange={(event) => setId(event.target.value)} placeholder="homelab" />
        </Field>
        <Field label="URL" hint="The server's address, e.g. https://play.bestnode.org; /ws/client is added when it is missing. Behind a path prefix: wss://host/prefix/ws/client.">
          <Input value={url} onChange={(event) => setUrl(event.target.value)} className="font-mono" />
        </Field>
        <Field label="Client name" hint="This client's name on the server: the proposal when you approve it, and enough on a server in yolo mode.">
          <Input value={name} onChange={(event) => setName(event.target.value)} />
        </Field>
        <Field
          label="Token"
          hint={
            server?.tokenSet
              ? 'A token is stored; leave empty to keep it.'
              : 'Optional: without one, Connect asks the server for a token that you approve in the browser. Or paste one from your account page on the server.'
          }
        >
          <Input type="password" autoComplete="off" value={token} onChange={(event) => setToken(event.target.value)} />
        </Field>
        {server?.tokenSet && (
          <label className="flex items-center gap-2 text-sm">
            <input type="checkbox" checked={clearToken} onChange={(event) => setClearToken(event.target.checked)} />
            Remove the stored token
          </label>
        )}
        <Field label="Connect timeout">
          <Input value={timeout} onChange={(event) => setConnectTimeout(event.target.value)} />
        </Field>
        {connected && <p className="text-muted-foreground text-sm">Changes apply at the next connect.</p>}
        <ErrorText error={error} />
        <div className="flex justify-end gap-2">
          <Button type="button" variant="outline" onClick={onClose}>
            Cancel
          </Button>
          <Button type="submit">Save</Button>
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
      <p className="text-sm font-medium">Approve this client in your browser</p>
      <p className="font-mono text-3xl font-bold tracking-widest" data-testid="user-code">
        {authorization.userCode}
      </p>
      <p className="text-muted-foreground text-xs">
        Sign in on the server, check that it shows this code, and approve. The code expires at{' '}
        {new Date(authorization.expiresAt).toLocaleTimeString()}.
      </p>
      {webPage(authorization.verificationUriComplete) && (
        <a href={authorization.verificationUriComplete} target="_blank" rel="noopener noreferrer">
          <Button>Open the server</Button>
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
