import { budgetLine, budgetNotes, budgetWarnings, HEAT_NOTICE, PONDER_HINT } from '@/lib/budget';
import type { EngineView, Settings } from '@/lib/types';

/** The budget line, its warnings and the heat notice (F20), under the engines and in the engine form. */
export function BudgetNotes({ engines, settings }: { engines: EngineView[]; settings: Settings }) {
  const warnings = budgetWarnings(engines, settings.machine);
  return (
    <div className="space-y-1 border-t border-border px-3 py-2 text-sm">
      <p>
        {budgetLine(engines, settings.machine)} <span className="text-muted-foreground">{PONDER_HINT}</span>
      </p>
      {budgetNotes(engines).map((note) => (
        <p key={note} className="text-muted-foreground">
          {note}
        </p>
      ))}
      {warnings.map((warning) => (
        <p key={warning} className="text-warning">
          {warning}
        </p>
      ))}
      <p className="text-warning" role="note">
        {HEAT_NOTICE}
      </p>
    </div>
  );
}
