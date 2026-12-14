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
      <span className="text-info-strong">measuring…</span>
    ) : view.state === 'failed' ? (
      <span className="text-danger">measuring failed: {view.failure}</span>
    ) : footprint === null ? (
      <span className="text-muted-foreground">
        {view.state === 'stale' ? 'changed since measured' : 'not measured'}: not announced to a server
      </span>
    ) : (
      <span title={view.measuredAt ? `Measured ${new Date(view.measuredAt).toLocaleString()}` : undefined}>
        {footprintText(footprint)}
        {view.estimated && ' (memory estimated)'} · up to {gamesThatFit(footprint, machine.threads, machine.limitMemoryMb)} games at once
      </span>
    );
  return (
    <div className="text-xs">
      Footprint: {state} · <span className="text-muted-foreground">{autoJoinSummary(engine.autoJoin)}</span>
    </div>
  );
}
