import { Rich } from '@/components/Rich';
import { locale, t, type MessageKey } from '@/lib/i18n';
import { useEffect, useRef, useState, type ReactNode } from 'react';
import { LockedBanner } from '@/components/LockedBanner';
import { LowerLimitsDialog } from '@/components/LowerLimitsDialog';
import { PendingLowering } from '@/components/PendingLowering';
import { Button } from '@/components/ui/button';
import { Card, CardContent, CardHeader } from '@/components/ui/card';
import { ErrorText, Input, Select } from '@/components/ui/field';
import { Switch } from '@/components/ui/switch';
import { api, refusedLimits } from '@/lib/api';
import { FORMATS, VARIANTS, autoJoinOf, formOf, ordered, problems, type AutoJoinForm } from '@/lib/autoJoin';
import {
  HEAT_NOTICE,
  automatic,
  effective,
  footprintText,
  gamesThatFit,
  limitsBody,
  limitsFormOf,
  limitsProblems,
  machineText,
  measured,
  memoryText,
  type LimitsForm,
} from '@/lib/footprint';
import type { AutoJoinPick, EngineView, LimitsImpact, LoweringWhen, Settings } from '@/lib/types';
import { cn } from '@/lib/utils';

type Row = AutoJoinForm;
type Key = keyof Row;

const TEXT_KEYS = ['minTime', 'maxTime', 'maxMultiPv', 'maxGames', 'owners'] as const;
type TextKey = (typeof TEXT_KEYS)[number];

const PLACEHOLDER: Record<TextKey, MessageKey> = {
  minTime: 'play.any',
  maxTime: 'play.any',
  maxMultiPv: 'play.any',
  maxGames: 'play.any',
  owners: 'play.anyones',
};

const WIDTH: Record<TextKey, string> = {
  minTime: 'w-16',
  maxTime: 'w-16',
  maxMultiPv: 'w-16',
  maxGames: 'w-16',
  owners: 'w-28',
};

const LABEL = (key: Key): string => t(`play.label.${key}`);

const PICK_HINT = (pick: AutoJoinPick): string => t(`play.pick.${pick}`);

const same = (a: unknown, b: unknown) => JSON.stringify(a) === JSON.stringify(b);

/** A check box that can also show "mixed", for the row All engines. */
function TriBox({
  state,
  disabled,
  title,
  onChange,
}: {
  state: boolean | 'mixed';
  disabled?: boolean;
  title?: string;
  onChange: (on: boolean) => void;
}) {
  const ref = useRef<HTMLInputElement>(null);
  useEffect(() => {
    if (ref.current) ref.current.indeterminate = state === 'mixed';
  }, [state]);
  return (
    <input
      ref={ref}
      type="checkbox"
      title={title}
      disabled={disabled}
      checked={state === true}
      onChange={(event) => onChange(event.target.checked)}
      className="accent-primary h-4 w-4"
    />
  );
}

/** A cell; framed in the accent when its value differs from the saved one, framed red when it is wrong. */
function Cell({
  changed,
  error,
  dim,
  children,
  className,
}: {
  changed?: boolean;
  error?: string;
  dim?: boolean;
  children?: ReactNode;
  className?: string;
}) {
  return (
    <td className={cn('px-1.5 py-1.5 align-middle', changed && 'ring-primary ring-2 ring-inset', dim && 'opacity-50', className)} title={error}>
      <div className={cn('inline-flex items-center gap-2', error && 'ring-danger rounded-md ring-2')}>{children}</div>
    </td>
  );
}

/**
 * The Play tab (F22): the hard limits of this client on top, then every engine with its footprint, how many of its
 * games fit, and its auto-join criteria, in one matrix; the order of the rows is the order of the engines.
 */
export function PlayPage({
  settings,
  server,
  onSaved,
}: {
  settings: Settings;
  server: string | null;
  onSaved: (settings: Settings) => void;
}) {
  const { machine, locked } = settings;
  const measuring = settings.measuring;
  const busy = locked || measuring !== null;
  // while connected to a server that takes changed limits, only the limits may change (F44)
  const limitsOnly = locked && settings.limitsChangeable === true;
  const limitsBusy = (locked && !limitsOnly) || measuring !== null;

  const savedLimits = limitsFormOf(settings.limits);
  const [limits, setLimits] = useState<LimitsForm>(savedLimits);
  const savedPick: AutoJoinPick = settings.limits.autoJoinPick ?? 'first';
  const [pick, setPick] = useState<AutoJoinPick>(savedPick);
  const saved: Record<string, Row> = Object.fromEntries(settings.engines.map((engine) => [engine.key, formOf(engine.autoJoin)]));
  const [edits, setEdits] = useState<Record<string, Row>>({});
  const savedOrder = settings.engines.map((engine) => engine.key);
  const [localOrder, setLocalOrder] = useState<string[]>(savedOrder);
  const [draftAll, setDraftAll] = useState<Partial<Record<TextKey, string>>>({});
  const [dragged, setDragged] = useState<number | null>(null);
  const [error, setError] = useState<string | null>(null);
  /** When the tab was saved last, until it is changed again: the feedback of Save. */
  const [savedAt, setSavedAt] = useState<Date | null>(null);
  const [saving, setSaving] = useState(false);
  /** The lowering the owner chooses for, with why it was shown again (F44). */
  const [lowering, setLowering] = useState<{ impact: LimitsImpact; updated: string | null; error: string | null } | null>(null);
  /** Whether the limits saved last while connected are in force at once (F44). */
  const [inForceNow, setInForceNow] = useState(false);

  // engines added or removed on the Engines tab meanwhile: kept in the order, new ones at the end
  const order = [...localOrder.filter((key) => saved[key]), ...savedOrder.filter((key) => !localOrder.includes(key))];
  const rows: Record<string, Row> = Object.fromEntries(order.map((key) => [key, edits[key] ?? saved[key]]));
  const engines = order.map((key) => settings.engines.find((engine) => engine.key === key) as EngineView);

  const auto = automatic(machine);
  const limitErrors = limitsProblems(limits, machine);
  const now = effective(limits, machine);

  const move = (from: number, to: number) =>
    setLocalOrder(() => {
      const next = [...order];
      const [item] = next.splice(from, 1);
      next.splice(to, 0, item);
      return next;
    });
  const set = (key: string, field: Key, value: Row[Key]) =>
    setEdits((was) => ({ ...was, [key]: { ...(was[key] ?? saved[key]), [field]: value } }));
  const setAll = (field: Key, value: Row[Key]) =>
    setEdits(() => Object.fromEntries(order.map((key) => [key, { ...rows[key], [field]: value }])));
  const setList = (field: 'variants' | 'formats', value: string, on: boolean) =>
    setEdits(() =>
      Object.fromEntries(
        order.map((key) => {
          const row = rows[key];
          // an engine without UCI_Chess960 keeps Chess960 off (F14)
          if (on && value === 'chess960' && noChess960(engines.find((engine) => engine.key === key) as EngineView)) {
            return [key, row];
          }
          const list = on ? ordered(field, [...row[field], value]) : row[field].filter((each) => each !== value);
          return [key, { ...row, [field]: list }];
        }),
      ),
    );
  const column = <K extends Key>(field: K): Row[K] | 'mixed' => {
    const values = engines.map((engine) => rows[engine.key][field]);
    // without engines the row All engines shows the defaults
    if (values.length === 0) return formOf(undefined)[field];
    return values.every((value) => same(value, values[0])) ? values[0] : 'mixed';
  };

  // a limit typed as 16.0 or 016 is the saved 16
  const limitChanged = (field: keyof LimitsForm) =>
    !same(limitsBody(limits)[field], limitsBody(savedLimits)[field]) && limits[field].trim() !== savedLimits[field];
  const errors = Object.fromEntries(engines.map((engine) => [engine.key, problems(rows[engine.key])]));
  const errorList = [
    ...Object.entries(limitErrors).map(([field, message]) =>
      t('play.limitsError', {
        field: field === 'memoryGb' ? t('status.memory') : field === 'threads' ? t('status.threads') : t('play.autoJoinShare'),
        message,
      }),
    ),
    ...engines.flatMap((engine) =>
      Object.entries(errors[engine.key]).map(([field, message]) =>
        t('play.engineError', { engine: engine.shownName, field: LABEL(field as Key), message }),
      ),
    ),
  ];

  let changedCells =
    (Object.keys(limits) as (keyof LimitsForm)[]).filter((field) => limitChanged(field)).length +
    (pick !== savedPick ? 1 : 0) +
    (same(order, savedOrder) ? 0 : 1);
  const changedEngines = new Set<string>();
  for (const engine of engines) {
    for (const field of Object.keys(rows[engine.key]) as Key[]) {
      if (!same(rows[engine.key][field], saved[engine.key][field])) {
        changedCells++;
        changedEngines.add(engine.key);
      }
    }
  }
  const dirty = changedCells > 0;

  // the confirmation of Save stands until the tab is changed again
  useEffect(() => {
    if (dirty) setSavedAt(null);
  }, [dirty]);

  // leaving with unsaved changes asks first
  useEffect(() => {
    if (!dirty) return undefined;
    const beforeUnload = (event: BeforeUnloadEvent) => event.preventDefault();
    const leave = (event: MouseEvent) => {
      const link = (event.target as HTMLElement | null)?.closest('a[href^="#/"]');
      if (link && link.getAttribute('href') !== '#/play' && !window.confirm(t('play.leave'))) {
        event.preventDefault();
      }
    };
    window.addEventListener('beforeunload', beforeUnload);
    document.addEventListener('click', leave, true);
    return () => {
      window.removeEventListener('beforeunload', beforeUnload);
      document.removeEventListener('click', leave, true);
    };
  }, [dirty]);

  const discard = () => {
    setLimits(savedLimits);
    setPick(savedPick);
    setEdits({});
    setLocalOrder(savedOrder);
    setDraftAll({});
    setError(null);
  };

  const measureAgain = () => {
    setError(null);
    api.measureAgain().catch((e: Error) => setError(e.message));
  };

  const limitsSaved = (next: Settings, now: boolean) => {
    onSaved(next);
    setLowering(null);
    setSavedAt(new Date());
    setInForceNow(now);
  };

  /** Saves the limits while connected (F44): a lowering that does not fit asks how first. */
  const saveLimits = () => {
    setError(null);
    setSaving(true);
    const body = limitsBody(limits);
    api
      .checkLimits(body)
      .then((check) => {
        if (check.impact && check.lowering) {
          setLowering({ impact: check.impact, updated: null, error: null });
          return undefined;
        }
        return api.savePlay({ limits: body }).then((next) => limitsSaved(next, true));
      })
      .catch((e: Error) => {
        const refused = refusedLimits(e);
        if (refused?.lowering) {
          setLowering({ impact: refused.impact, updated: refused.message, error: null });
        } else {
          setError(e.message);
        }
      })
      .finally(() => setSaving(false));
  };

  const lower = (when: LoweringWhen, endGames: string[]) => {
    if (!lowering) return;
    setSaving(true);
    api
      .savePlay({ limits: limitsBody(limits), when, endGames, impact: lowering.impact.requestId })
      .then((next) => limitsSaved(next, when === 'now'))
      .catch((e: Error) => {
        const refused = refusedLimits(e);
        if (refused?.lowering) {
          setLowering({ impact: refused.impact, updated: refused.message, error: null });
        } else {
          setLowering((was) => (was ? { ...was, error: e.message } : was));
        }
      })
      .finally(() => setSaving(false));
  };

  const save = () => {
    setInForceNow(false);
    setError(null);
    setSaving(true);
    api
      .savePlay({
        limits: limitsBody(limits),
        autoJoinPick: pick,
        order,
        autoJoin: Object.fromEntries(order.map((key) => [key, autoJoinOf(rows[key])])),
      })
      .then((next) => {
        // what was saved is now the saved state
        onSaved(next);
        setEdits({});
        setLocalOrder(order);
        setSavedAt(new Date());
      })
      .catch((e: Error) => setError(e.message))
      .finally(() => setSaving(false));
  };

  const on = engines.filter((engine) => rows[engine.key].enabled).length;
  const noChess960 = (engine: EngineView) =>
    (engine.capabilities ?? []).length > 0 && !(engine.capabilities ?? []).includes('Chess960');
  const listState = (list: string[] | 'mixed', value: string): boolean | 'mixed' => (list === 'mixed' ? 'mixed' : list.includes(value));

  const footprintCell = (engine: EngineView) => {
    const view = engine.footprint;
    if (view.state === 'measuring') return <span className="text-info-strong font-medium">{t('footprint.measuring')}</span>;
    if (view.state === 'failed')
      return (
        <span className="text-danger" title={view.failure ?? undefined}>
          {t('play.measuringFailed')}
        </span>
      );
    const footprint = measured(engine);
    if (footprint === null)
      return view.state === 'stale' ? (
        <span className="text-muted-foreground" title={t('play.staleTitle')}>
          {t('play.stale')}
        </span>
      ) : (
        <span className="text-muted-foreground">{t('play.notMeasured')}</span>
      );
    return (
      <span
        title={
          view.measuredAt
            ? t(view.estimated ? 'play.measuredEstimated' : 'play.measured', { when: new Date(view.measuredAt).toLocaleString(locale()) })
            : undefined
        }
      >
        {footprintText(footprint)}
        {view.estimated && '*'}
      </span>
    );
  };
  const atOnceCell = (engine: EngineView) => {
    const footprint = measured(engine);
    if (footprint === null || !engine.enabled) return <span className="text-muted-foreground">–</span>;
    const all = gamesThatFit(footprint, now.threads, now.memoryMb);
    const autoJoined = rows[engine.key].enabled ? gamesThatFit(footprint, now.shareThreads, now.shareMemoryMb) : null;
    return (
      <span className={all === 0 ? 'text-danger' : undefined} title={all === 0 ? t('play.doesNotFit') : undefined}>
        {all} · {autoJoined === null ? '–' : autoJoined}
      </span>
    );
  };

  const limitField = (field: keyof LimitsForm, label: string, unit: string, placeholder: string, hint: string) => (
    <label className={cn('block space-y-1', limitChanged(field) && 'ring-primary rounded-md p-1 ring-2 ring-inset')}>
      <span className="text-sm font-medium">{label}</span>
      <span className="flex items-center gap-1.5">
        <Input
          className="w-24"
          disabled={limitsBusy}
          value={limits[field]}
          placeholder={placeholder}
          onChange={(event) => setLimits((was) => ({ ...was, [field]: event.target.value }))}
        />
        <span className="text-sm">{unit}</span>
      </span>
      {limitErrors[field] ? (
        <span className="text-danger block max-w-60 text-xs">{limitErrors[field]}</span>
      ) : (
        <span className="text-muted-foreground block max-w-60 text-xs">{hint}</span>
      )}
    </label>
  );

  const th = 'px-1.5 py-1 text-left text-xs font-medium text-muted-foreground whitespace-nowrap';
  const sticky = 'sticky left-0 z-10 bg-card';
  const measuringName = measuring ? (settings.engines.find((engine) => engine.key === measuring.engine)?.shownName ?? measuring.engine) : null;

  return (
    <div className="space-y-3">
      {!limitsOnly && <LockedBanner settings={settings} server={server} />}
      <Card>
        <CardHeader>
          <h2 className="font-semibold">{t('play.limits')}</h2>
          <span className="text-muted-foreground text-sm">
            {machine.memoryMb > 0
              ? t('play.machineMemory', { machine: machineText(machine), memory: memoryText(machine.memoryMb) })
              : t('play.machine', { machine: machineText(machine) })}
          </span>
        </CardHeader>
        <CardContent className="space-y-3">
          <p className="text-sm">{t('play.limitsText')}</p>
          <div className="flex flex-wrap items-start gap-5">
            {limitField('threads', t('status.threads'), t('play.threadsUnit'), t('play.auto', { value: auto.threads }), t('play.threadsHint'))}
            {limitField('memoryGb', t('status.memory'), 'GB', t('play.auto', { value: auto.memoryGb }), t('play.memoryHint'))}
            {limitField('autoJoinPercent', t('play.autoJoinShare'), '%', t('play.auto', { value: auto.percent }), t('play.shareHint'))}
            <div className="min-w-64 flex-1 space-y-1 text-sm">
              <p>
                <Rich
                  k="play.summary"
                  params={{
                    threads: t('lowering.threads', { count: now.threads }),
                    memory: memoryText(now.memoryMb),
                    shareThreads: t('lowering.threads', { count: now.shareThreads }),
                    shareMemory: memoryText(now.shareMemoryMb),
                  }}
                  tags={{ b: (text) => <b>{text}</b> }}
                />
              </p>
              <p className="text-warning" role="note">
                {HEAT_NOTICE()}
              </p>
            </div>
          </div>
          <PendingLowering
            settings={settings}
            onSaved={(next) => {
              onSaved(next);
              setLimits(limitsFormOf(next.limits));
            }}
          />
          {limitsOnly && (
            <div className="flex flex-wrap items-center gap-3">
              <Button disabled={limitsBusy || saving || !dirty || errorList.length > 0} onClick={saveLimits}>
                {t('common.save')}
              </Button>
              <Button variant="outline" disabled={saving || !dirty} onClick={discard}>
                {t('play.discard')}
              </Button>
              {!dirty && savedAt !== null ? (
                <span className="text-success text-sm font-medium" role="status" data-saved>
                  {t('play.savedAt', {
                    time: savedAt.toLocaleTimeString(locale()),
                    state: inForceNow ? t('play.inForce') : t('play.loweringAsChosen'),
                  })}
                </span>
              ) : (
                <span className="text-muted-foreground text-sm">{dirty ? t('play.limitsNotSaved') : t('play.noChanges')}</span>
              )}
            </div>
          )}
        </CardContent>
      </Card>
      {limitsOnly && <LockedBanner settings={settings} server={server} onPlayTab />}
      {lowering && (
        <LowerLimitsDialog
          impact={lowering.impact}
          updated={lowering.updated}
          busy={saving}
          error={lowering.error}
          onLower={lower}
          onClose={() => setLowering(null)}
        />
      )}
      <Card>
        <CardHeader>
          <h2 className="font-semibold">{t('engines.title')}</h2>
          <span className="text-muted-foreground text-sm">{t('play.enginesJoin', { on, count: engines.length })}</span>
        </CardHeader>
        <CardContent className="space-y-2">
          <p className="text-muted-foreground text-sm">
            <Rich k="play.explain" tags={{ i: (text) => <i>{text}</i> }} />
          </p>
          <div className="flex flex-wrap items-center gap-2 text-sm">
            <span className="font-medium">{t('play.severalMatch')}</span>
            <Select
              disabled={busy}
              className={cn('w-auto', pick !== savedPick && 'ring-primary ring-2 ring-inset')}
              value={pick}
              onChange={(event) => setPick(event.target.value as AutoJoinPick)}
            >
              <option value="first">{t('play.pickFirst')}</option>
              <option value="round-robin">{t('play.pickRoundRobin')}</option>
              <option value="random">{t('play.pickRandom')}</option>
            </Select>
            <span className="text-muted-foreground text-xs">
              {PICK_HINT(pick)} {t('play.skipped')}
            </span>
          </div>
        </CardContent>
        <fieldset disabled={busy} className="border-border min-w-0 overflow-x-auto border-y">
          <table className="w-full border-collapse text-sm">
            <thead>
              <tr className="border-border border-b">
                <th className={th} rowSpan={2} title={t('play.orderTitle')} />
                <th className={cn(th, sticky)} rowSpan={2}>
                  {t('play.col.engine')}
                </th>
                <th className={cn(th, 'border-border border-l')} rowSpan={2} title={t('play.col.footprintTitle')}>
                  {t('play.col.footprint')}
                  <br />
                  {t('play.col.perGame')}
                </th>
                <th className={th} rowSpan={2} title={t('play.col.atOnceTitle')}>
                  {t('play.col.atOnce')}
                  <br />
                  {t('play.col.allAuto')}
                </th>
                <th className={cn(th, 'border-border border-l')} rowSpan={2}>
                  {t('play.col.autoJoin')}
                </th>
                <th className={cn(th, 'text-center')} colSpan={2}>
                  {t('play.col.variant')}
                </th>
                <th className={cn(th, 'text-center')} colSpan={2} title={t('play.col.timeTitle')}>
                  {t('play.col.timePerSide')}
                </th>
                <th className={th} rowSpan={2} title={t('play.col.moveTimeTitle')}>
                  {t('play.col.timePer')}
                  <br />
                  {t('play.col.move')}
                </th>
                <th className={th} rowSpan={2}>
                  {t('play.col.multiPv')}
                  <br />
                  {t('play.col.upTo')}
                </th>
                <th className={th} rowSpan={2}>
                  {t('play.col.pondering')}
                </th>
                <th className={cn(th, 'text-center')} colSpan={3}>
                  {t('play.col.format')}
                </th>
                <th className={th} rowSpan={2}>
                  {t('play.col.gamesPer')}
                  <br />
                  {t('play.col.tournament')}
                </th>
                <th className={th} rowSpan={2}>
                  {t('play.col.owners')}
                </th>
              </tr>
              <tr className="border-border border-b">
                <th className={th}>{t('play.col.std')}</th>
                <th className={th}>{t('play.col.960')}</th>
                <th className={th}>{t('play.col.from')}</th>
                <th className={th}>{t('play.col.upTo')}</th>
                <th className={th}>{t('play.col.rr')}</th>
                <th className={th} title={t('play.col.gauntletTitle')}>
                  {t('play.col.gauntlet')}
                </th>
                <th className={th} title={t('play.col.swissTitle')}>
                  {t('play.col.swiss')}
                </th>
              </tr>
            </thead>
            <tbody className="divide-border divide-y">
              <tr className="bg-muted">
                <td className="px-1.5" />
                <td className={cn('px-1.5 py-1.5 font-medium whitespace-nowrap', sticky, 'bg-muted')}>{t('play.allEngines')}</td>
                <td className="px-1.5" />
                <td className="px-1.5" />
                <Cell>
                  <TriBox
                    state={on === engines.length && on > 0 ? true : on === 0 ? false : 'mixed'}
                    title={t('play.allAutoJoinTitle')}
                    onChange={(value) => setAll('enabled', value)}
                  />
                  <span className="text-muted-foreground text-xs">
                    {on}/{engines.length}
                  </span>
                </Cell>
                {VARIANTS.map((variant) => (
                  <Cell key={variant.value}>
                    <TriBox state={listState(column('variants'), variant.value)} onChange={(checked) => setList('variants', variant.value, checked)} />
                  </Cell>
                ))}
                {(['minTime', 'maxTime'] as const).map((field) => allText(field))}
                <Cell>
                  <TriBox
                    state={column('moveTime')}
                    title={t('play.allMoveTimeTitle')}
                    onChange={(value) => setAll('moveTime', value)}
                  />
                </Cell>
                {allText('maxMultiPv')}
                <Cell>
                  <Select
                    className="w-24"
                    value={column('ponder') === 'mixed' ? '' : (column('ponder') as string)}
                    onChange={(event) => setAll('ponder', event.target.value as Row['ponder'])}
                  >
                    {column('ponder') === 'mixed' && <option value="">{t('play.mixed')}</option>}
                    <option value="any">{t('play.ponderAny')}</option>
                    <option value="on">{t('play.ponderWith')}</option>
                    <option value="off">{t('play.ponderWithout')}</option>
                  </Select>
                </Cell>
                {FORMATS.map((format) => (
                  <Cell key={format.value}>
                    <TriBox state={listState(column('formats'), format.value)} onChange={(checked) => setList('formats', format.value, checked)} />
                  </Cell>
                ))}
                {(['maxGames', 'owners'] as const).map((field) => allText(field))}
              </tr>
              {engines.length === 0 && (
                <tr data-no-engines>
                  <td />
                  <td colSpan={15} className="text-muted-foreground px-1.5 py-3">
                    <Rich
                      k="play.noEngine"
                      tags={{
                        engines: (text) => (
                          <a href="#/engines" className="text-link hover:underline">
                            {text}
                          </a>
                        ),
                      }}
                    />
                  </td>
                </tr>
              )}
              {engines.map((engine, index) => {
                const row = rows[engine.key];
                const was = saved[engine.key];
                const found = errors[engine.key];
                const dim = !row.enabled;
                const changed = (field: Key) => !same(row[field], was[field]);
                const text = (field: TextKey) => (
                  <Cell key={field} changed={changed(field)} error={found[field]} dim={dim}>
                    <Input
                      className={WIDTH[field]}
                      value={row[field]}
                      placeholder={t(PLACEHOLDER[field])}
                      onChange={(event) => set(engine.key, field, event.target.value)}
                    />
                  </Cell>
                );
                const list = (field: 'variants' | 'formats', value: string, disabled?: boolean, title?: string) => (
                  <Cell key={value} changed={changed(field)} dim={dim}>
                    <TriBox
                      state={row[field].includes(value)}
                      disabled={disabled}
                      title={title}
                      onChange={(checked) =>
                        set(engine.key, field, checked ? ordered(field, [...row[field], value]) : row[field].filter((each) => each !== value))
                      }
                    />
                  </Cell>
                );
                return (
                  <tr
                    key={engine.key}
                    draggable={!busy}
                    onDragStart={() => setDragged(index)}
                    onDragOver={(event) => event.preventDefault()}
                    onDrop={() => {
                      if (dragged !== null && dragged !== index) move(dragged, index);
                      setDragged(null);
                    }}
                    onDragEnd={() => setDragged(null)}
                    className={cn(dragged === index && 'opacity-50')}
                  >
                    <td className={cn('px-1 py-1.5 whitespace-nowrap', savedOrder[index] !== engine.key && 'ring-primary ring-2 ring-inset')}>
                      <span className="inline-flex items-center gap-0.5">
                        <span className="text-muted-foreground cursor-grab px-0.5 select-none" title={t('play.dragTitle')}>
                          ⠿
                        </span>
                        <span className="text-muted-foreground w-4 text-right text-xs tabular-nums">{index + 1}</span>
                        <span className="flex flex-col">
                          <button
                            type="button"
                            className="text-muted-foreground hover:text-foreground h-3 text-[10px] leading-3 disabled:opacity-30"
                            disabled={index === 0}
                            onClick={() => move(index, index - 1)}
                            aria-label={t('play.moveUp', { name: engine.shownName })}
                          >
                            ▲
                          </button>
                          <button
                            type="button"
                            className="text-muted-foreground hover:text-foreground h-3 text-[10px] leading-3 disabled:opacity-30"
                            disabled={index === engines.length - 1}
                            onClick={() => move(index, index + 1)}
                            aria-label={t('play.moveDown', { name: engine.shownName })}
                          >
                            ▼
                          </button>
                        </span>
                      </span>
                    </td>
                    <td className={cn('px-1.5 py-1.5 whitespace-nowrap', sticky)}>
                      <div className={cn('font-medium', !engine.enabled && 'text-muted-foreground')}>{engine.shownName}</div>
                      <div className="text-muted-foreground text-xs">
                        {engine.enabled ? (engine.idName ?? t('play.notRead')) : t('play.disabled')}
                      </div>
                    </td>
                    <td className="border-border border-l px-1.5 py-1.5 whitespace-nowrap">{footprintCell(engine)}</td>
                    <td className="px-1.5 py-1.5 whitespace-nowrap tabular-nums">{atOnceCell(engine)}</td>
                    <Cell changed={changed('enabled')} className="border-border border-l">
                      <Switch checked={row.enabled} disabled={busy} label="" onCheckedChange={(value) => set(engine.key, 'enabled', value)} />
                    </Cell>
                    {list('variants', 'standard')}
                    {list('variants', 'chess960', noChess960(engine), noChess960(engine) ? t('play.chess960Title') : undefined)}
                    {text('minTime')}
                    {text('maxTime')}
                    <Cell changed={changed('moveTime')} dim={dim}>
                      <TriBox
                        state={row.moveTime}
                        title={t('play.moveTimeTitle')}
                        onChange={(checked) => set(engine.key, 'moveTime', checked)}
                      />
                    </Cell>
                    {text('maxMultiPv')}
                    <Cell changed={changed('ponder')} dim={dim}>
                      <Select className="w-24" value={row.ponder} onChange={(event) => set(engine.key, 'ponder', event.target.value as Row['ponder'])}>
                        <option value="any">{t('play.ponderAny')}</option>
                        <option value="on">{t('play.ponderWith')}</option>
                        <option value="off">{t('play.ponderWithout')}</option>
                      </Select>
                    </Cell>
                    {list('formats', 'round-robin')}
                    {list('formats', 'gauntlet')}
                    {list('formats', 'swiss')}
                    {text('maxGames')}
                    {text('owners')}
                  </tr>
                );
              })}
            </tbody>
          </table>
        </fieldset>
        <CardContent className="space-y-2">
          <p className="text-muted-foreground text-xs">
            {t('play.footer')}
          </p>
          {errorList.length > 0 && (
            <ul className="text-danger space-y-0.5 text-sm">
              {errorList.map((line) => (
                <li key={line}>{line}</li>
              ))}
            </ul>
          )}
          <ErrorText error={error} />
          <div className="flex flex-wrap items-center gap-3">
            <Button disabled={busy || saving || !dirty || errorList.length > 0} onClick={save}>
              {t('common.save')}
            </Button>
            <Button variant="outline" disabled={busy || !dirty} onClick={discard}>
              {t('play.discard')}
            </Button>
            <Button
              variant="outline"
              disabled={busy || dirty}
              title={t('play.measureAllTitle')}
              onClick={measureAgain}
            >
              {t('play.measureAll')}
            </Button>
            <span className="text-muted-foreground text-sm">
              {measuring
                ? t('play.measuringNow', { engine: measuringName, number: measuring.number, total: measuring.total })
                : !dirty
                  ? savedAt !== null
                    ? null
                    : t('play.noChanges')
                  : changedEngines.size > 0
                    ? t('play.changesIn', { count: changedCells, engines: t('play.engineCount', { count: changedEngines.size }) })
                    : t('play.changes', { count: changedCells })}
            </span>
            {!limitsOnly && !measuring && !dirty && savedAt !== null && (
              <span className="text-success text-sm font-medium" role="status" data-saved>
                {t('play.savedSends', { time: savedAt.toLocaleTimeString(locale()) })}
              </span>
            )}
          </div>
        </CardContent>
      </Card>
    </div>
  );

  function allText(field: TextKey) {
    const value = column(field);
    return (
      <Cell key={field}>
        <Input
          className={cn(WIDTH[field], value === 'mixed' && draftAll[field] === undefined && 'italic')}
          value={draftAll[field] ?? (value === 'mixed' ? '' : (value as string))}
          placeholder={value === 'mixed' ? t('play.mixed') : t(PLACEHOLDER[field])}
          onChange={(event) => setDraftAll((was) => ({ ...was, [field]: event.target.value }))}
          onBlur={() => {
            if (draftAll[field] !== undefined) {
              setAll(field, draftAll[field]);
              setDraftAll(({ [field]: _, ...rest }) => rest);
            }
          }}
        />
      </Cell>
    );
  }
}
