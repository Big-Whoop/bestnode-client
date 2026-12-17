import { Rich } from '@/components/Rich';
import { LANGUAGES, chooseLanguage, detect, locale, t } from '@/lib/i18n';
import { useEffect, useState } from 'react';
import { Card, CardContent, CardHeader } from '@/components/ui/card';
import { ErrorText, Select } from '@/components/ui/field';
import { Switch } from '@/components/ui/switch';
import { api } from '@/lib/api';
import { machineText, memoryText } from '@/lib/footprint';
import { featureList, systemText } from '@/lib/setup';
import { needsNewer } from '@/lib/maintenance';
import type { LoginItem, MaintenanceNotice, Settings, UpdateView } from '@/lib/types';
import { Button } from '@/components/ui/button';

export function GeneralPage({ settings, update, maintenance }: { settings: Settings; update: UpdateView | null; maintenance: MaintenanceNotice | null }) {
  const { machine } = settings;
  const [loginItem, setLoginItem] = useState<LoginItem | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [forgotten, setForgotten] = useState<string | null>(null);
  const forgetBrowsers = () =>
    api
      .forgetBrowsers()
      .then(() => setForgotten(t('general.forgotten')))
      .catch((e: Error) => setForgotten(e.message));
  useEffect(() => {
    api
      .setup()
      .then((setup) => setLoginItem(setup.loginItem))
      .catch(() => undefined);
  }, []);
  const switchLogin = (enabled: boolean) =>
    api
      .loginItem(enabled)
      .then((item) => {
        setLoginItem(item);
        setError(null);
      })
      .catch((e: Error) => setError(e.message));
  const features = featureList(machine).filter((feature) => feature.has).map((feature) => feature.name);
  return (
    <div className="grid grid-cols-[minmax(0,1fr)] gap-3 lg:grid-cols-2">
      <Card>
        <CardHeader>
          <h2 className="font-semibold">{t('general.thisClient')}</h2>
        </CardHeader>
        <CardContent className="space-y-2 text-sm">
          <LanguageChoice settings={settings} onError={setError} />
          <p>
            <Rich k="general.settingsFile" params={{ file: settings.file }} tags={{ file: (text) => <span className="font-mono break-all">{text}</span> }} />
          </p>
          <p className="text-muted-foreground">{t('general.rewrites')}</p>
          <p>
            <Rich
              k="general.webUi"
              params={{ address: `${settings.ui.address}:${settings.ui.port}` }}
              tags={{ address: (text) => <span className="font-mono">{text}</span> }}
            />
            {!settings.ui.loopback && <span className="text-warning"> {t('general.plainHttp')}</span>}
          </p>
          {!settings.ui.loopback && (
            <div className="flex flex-wrap items-center gap-2">
              <span className="text-muted-foreground">
                {t('general.remembered')}
              </span>
              <Button variant="outline" onClick={forgetBrowsers}>
                {t('general.forget')}
              </Button>
              {forgotten && <span className="text-muted-foreground">{forgotten}</span>}
            </div>
          )}
          <p>
            <Rich
              k={machine.memoryMb > 0 ? 'general.machineMemory' : 'general.machine'}
              params={{ machine: machineText(machine), memory: memoryText(machine.memoryMb) }}
              tags={{
                play: (text) => (
                  <a href="#/play" className="text-link hover:underline">
                    {text}
                  </a>
                ),
              }}
            />
          </p>
          <p>
            {t('general.processor', { processor: machine.processor ?? t('general.notTold'), system: systemText(machine) })}
            {features.length > 0 && ` · ${features.join(', ')}`}
          </p>
          {settings.limits.announced !== null && <p>{t('general.announced', { count: settings.limits.announced })}</p>}
        </CardContent>
      </Card>
      <Card>
        <CardHeader>
          <h2 className="font-semibold">{t('general.setup')}</h2>
        </CardHeader>
        <CardContent className="space-y-3 text-sm">
          <p>
            <a href="#/setup" className="text-link hover:underline">
              {t('general.runSetup')}
            </a>
            <span className="text-muted-foreground">{t('general.runSetupText')}</span>
          </p>
          {loginItem && (
            <div>
              <Switch
                checked={loginItem.enabled}
                disabled={!loginItem.available}
                onCheckedChange={switchLogin}
                label={t('general.startAtLogin')}
              />
              <p className="text-muted-foreground mt-1 ml-11">
                {loginItem.available ? t('general.writtenTo', { location: loginItem.location }) : t('general.notHere', { reason: loginItem.reason })}
              </p>
            </div>
          )}
          {/* no tray in a container (F31) */}
          {!machine.container && (
            <div>
              <Switch
                checked={settings.tray ?? true}
                onCheckedChange={(enabled) =>
                  api
                    .tray(enabled)
                    .then(() => setError(null))
                    .catch((e: Error) => setError(e.message))
                }
                label={t('general.tray')}
              />
              <p className="text-muted-foreground mt-1 ml-11">{t('general.trayText')}</p>
            </div>
          )}
          <ErrorText error={error} />
        </CardContent>
      </Card>
      {update && <UpdatesCard update={update} maintenance={maintenance} container={machine.container === true} />}
    </div>
  );
}

/** The language of this web UI and the tray menu (F48): Automatic, the browser's and the system's, or one per file. */
function LanguageChoice({ settings, onError }: { settings: Settings; onError: (error: string | null) => void }) {
  const browser = detect(typeof navigator === 'undefined' ? [] : (navigator.languages ?? [navigator.language]));
  const choices = Object.entries(LANGUAGES).sort(([, a], [, b]) => a.name.localeCompare(b.name));
  return (
    <label className="flex flex-wrap items-center gap-2">
      <span>{t('general.language')}</span>
      <Select
        className="w-auto"
        value={settings.language ?? ''}
        onChange={(event) => {
          const language = event.target.value === '' ? null : event.target.value;
          // the page follows at once; the live settings bring the stored choice
          chooseLanguage(language);
          api
            .language(language)
            .then(() => onError(null))
            .catch((e: Error) => onError(e.message));
        }}
      >
        <option value="">{t('general.automatic', { language: LANGUAGES[browser].name })}</option>
        {choices.map(([code, { name }]) => (
          <option key={code} value={code}>
            {name}
          </option>
        ))}
      </Select>
      <span className="text-muted-foreground basis-full">{t('general.languageHint')}</span>
    </label>
  );
}

/** General's updates (F25): automatic installation, the versions, the last check, Check now, Use previous version. */
function UpdatesCard({
  update,
  maintenance,
  container,
}: {
  update: UpdateView;
  maintenance: MaintenanceNotice | null;
  container: boolean;
}) {
  const [error, setError] = useState<string | null>(null);
  const run = (action: () => Promise<unknown>) =>
    action()
      .then(() => setError(null))
      .catch((e: Error) => setError(e.message));
  return (
    <Card>
      <CardHeader>
        <h2 className="font-semibold">{t('updates.title')}</h2>
      </CardHeader>
      <CardContent className="space-y-3 text-sm">
        <p>
          {update.latest
            ? t('updates.newest', { version: update.version, latest: update.latest })
            : update.checking === null && update.lastCheck
              ? t('updates.isNewest', { version: update.version })
              : t('updates.this', { version: update.version })}
          {update.lastCheck && (
            <span className="text-muted-foreground"> {t('updates.lastChecked', { when: new Date(update.lastCheck).toLocaleString(locale()) })}</span>
          )}
        </p>
        {maintenance && needsNewer(maintenance, update.version) && new Date(maintenance.reconnectAt).getTime() > Date.now() && (
          <p className="text-warning" data-maintenance-needs>
            {t('updates.serverNeeds', { server: maintenance.server, client: maintenance.client, when: new Date(maintenance.at).toLocaleString(locale()) })}
          </p>
        )}
        {update.checking !== null && <p className="text-muted-foreground">{t('updates.notChecking', { reason: update.checking })}</p>}
        {container && (
          <p className="text-muted-foreground" data-container-updates>
            <Rich
              k={update.previous ? 'updates.containerPrevious' : 'updates.container'}
              tags={{ code: (text) => <span className="font-mono">{text}</span> }}
            />
          </p>
        )}
        {!update.installable && (
          <p className="text-muted-foreground">
            {t('updates.plainJar')}
          </p>
        )}
        <div>
          <Switch
            checked={update.automatic}
            disabled={!update.installable}
            onCheckedChange={(on) => run(() => api.updateAutomatic(on))}
            label={t('updates.automatic')}
          />
          <p className="text-muted-foreground mt-1 ml-11">{t('updates.automaticHint')}</p>
        </div>
        <div className="flex flex-wrap gap-2">
          <Button variant="outline" disabled={update.checking !== null || update.state === 'checking'} onClick={() => run(api.checkUpdate)}>
            {t('updates.check')}
          </Button>
          {update.previous && (
            <Button variant="outline" onClick={() => run(api.previousVersion)}>
              {update.previous === 'bundled' ? t('updates.previous') : t('updates.previousVersion', { version: update.previous })}
            </Button>
          )}
        </div>
        {update.state === 'failed' && update.failure && <p className="text-danger">{update.failure}</p>}
        <ErrorText error={error} />
      </CardContent>
    </Card>
  );
}
