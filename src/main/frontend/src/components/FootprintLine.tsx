import { locale, t } from '@/lib/i18n';
import { summary as autoJoinSummary } from '@/lib/autoJoin';
import { footprintText, gamesThatFit, measured } from '@/lib/footprint';
import type { EngineView, Settings } from '@/lib/types';

/** What one game of the engine uses and how many fit the limits (F22), in one line. */
export function FootprintLine({ engine, settings }: { engine: EngineView; settings: Settings }) {
  const footprint = measured(engine);
  const { machine } = settings;
  const view = engine.footprint;
  const state =
    view.state === 'measuring' ? (
      <span className="text-info-strong">{t('footprint.measuring')}</span>
    ) : view.state === 'failed' ? (
      <span className="text-danger">{t('footprint.failed', { failure: view.failure })}</span>
    ) : footprint === null ? (
      <span className="text-muted-foreground">
        {t(view.state === 'stale' ? 'footprint.stale' : 'footprint.notMeasured')}
      </span>
    ) : (
      <span title={view.measuredAt ? t('footprint.measuredAt', { when: new Date(view.measuredAt).toLocaleString(locale()) }) : undefined}>
        {footprintText(footprint)}
        {view.estimated && ` ${t('footprint.estimated')}`} · {t('footprint.upTo', { count: gamesThatFit(footprint, machine.threads, machine.limitMemoryMb) })}
      </span>
    );
  return (
    <div className="text-xs">
      {t('footprint.label')} {state} · <span className="text-muted-foreground">{autoJoinSummary(engine.autoJoin)}</span>
    </div>
  );
}
