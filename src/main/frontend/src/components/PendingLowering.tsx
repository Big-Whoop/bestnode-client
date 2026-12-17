import { t } from '@/lib/i18n';
import { useState } from 'react';
import { LowerLimitsDialog } from '@/components/LowerLimitsDialog';
import { Button } from '@/components/ui/button';
import { ErrorText } from '@/components/ui/field';
import { api, refusedLimits } from '@/lib/api';
import { limitsBody, limitsFormOf } from '@/lib/footprint';
import { pendingText } from '@/lib/lowering';
import type { LimitsImpact, LoweringWhen, Settings } from '@/lib/types';

/**
 * The lowering of the limits that waits (F44), on the Status tab's Load card and the Play tab's Limits card:
 * "Lower now…" opens the dialog with only now, its cost freshly checked; "Keep the current limits" ends it.
 */
export function PendingLowering({ settings, onSaved }: { settings: Settings; onSaved?: (settings: Settings) => void }) {
  const [impact, setImpact] = useState<LimitsImpact | null>(null);
  const [updated, setUpdated] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [dialogError, setDialogError] = useState<string | null>(null);
  const lowering = settings.lowering;
  if (!lowering) return null;
  // the limits set are the target of the lowering
  const target = limitsBody(limitsFormOf(settings.limits));

  const lowerNow = () => {
    setError(null);
    setBusy(true);
    api
      .checkLimits(target)
      .then((check) => {
        if (check.impact && check.lowering) {
          setUpdated(null);
          setDialogError(null);
          setImpact(check.impact);
          return undefined;
        }
        // everything committed fits by now: in force at once
        return api.savePlay({ limits: target }).then((next) => onSaved?.(next));
      })
      .catch((e: Error) => setError(e.message))
      .finally(() => setBusy(false));
  };

  const lower = (when: LoweringWhen, endGames: string[]) => {
    if (!impact) return;
    setBusy(true);
    setDialogError(null);
    api
      .savePlay({ limits: target, when, endGames, impact: impact.requestId })
      .then((next) => {
        setImpact(null);
        onSaved?.(next);
      })
      .catch((e: Error) => {
        const refused = refusedLimits(e);
        if (refused?.lowering) {
          setImpact(refused.impact);
          setUpdated(refused.message);
        } else {
          setDialogError(e.message);
        }
      })
      .finally(() => setBusy(false));
  };

  const keep = () => {
    setError(null);
    setBusy(true);
    api
      .keepLimits()
      .then((next) => onSaved?.(next))
      .catch((e: Error) => setError(e.message))
      .finally(() => setBusy(false));
  };

  return (
    <div className="border-warning space-y-2 rounded-md border px-3 py-2 text-sm" role="status" data-pending-lowering>
      <p className="text-warning font-medium">{pendingText(lowering)}</p>
      <div className="flex flex-wrap gap-2">
        <Button variant="danger" disabled={busy} onClick={lowerNow}>
          {t('lowering.now')}
        </Button>
        <Button variant="outline" disabled={busy} onClick={keep}>
          {t('lowering.keep')}
        </Button>
      </div>
      <ErrorText error={error} />
      {impact && (
        <LowerLimitsDialog
          impact={impact}
          updated={updated}
          onlyNow
          busy={busy}
          error={dialogError}
          onLower={lower}
          onClose={() => setImpact(null)}
        />
      )}
    </div>
  );
}
