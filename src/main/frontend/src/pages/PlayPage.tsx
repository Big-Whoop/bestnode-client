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

const PLACEHOLDER: Record<TextKey, string> = {
  minTime: 'any',
  maxTime: 'any',
  maxMultiPv: 'any',
  maxGames: 'any',
  owners: "anyone's",
};

const WIDTH: Record<TextKey, string> = {
  minTime: 'w-16',
  maxTime: 'w-16',
  maxMultiPv: 'w-16',
  maxGames: 'w-16',
  owners: 'w-28',
};

const LABEL: Record<Key, string> = {
  enabled: 'Auto-join',
  variants: 'Variant',
  minTime: 'Time per side from',
  maxTime: 'Time per side up to',
  moveTime: 'Time per move',
  maxMultiPv: 'MultiPV up to',
  ponder: 'Pondering',
  formats: 'Format',
  maxGames: 'Games per tournament',
  owners: 'Only tournaments of',
};

const PICK_HINT: Record<AutoJoinPick, string> = {
  first: 'Each slot goes to the topmost matching engine.',
  'round-robin': 'Each slot goes to the next matching engine after the one that joined last.',
  random: 'Each slot goes to a matching engine drawn at random.',
};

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
    ...Object.entries(limitErrors).map(([field, message]) => `Limits · ${field === 'memoryGb' ? 'Memory' : field === 'threads' ? 'Threads' : 'Auto-join share'}: ${message}`),
    ...engines.flatMap((engine) =>
      Object.entries(errors[engine.key]).map(([field, message]) => `${engine.shownName} · ${LABEL[field as Key]}: ${message}`),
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
      if (link && link.getAttribute('href') !== '#/play' && !window.confirm('Leave the Play tab without saving the changes?')) {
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
    if (view.state === 'measuring') return <span className="text-info-strong font-medium">measuring…</span>;
    if (view.state === 'failed')
      return (
        <span className="text-danger" title={view.failure ?? undefined}>
          measuring failed
        </span>
      );
    const footprint = measured(engine);
    if (footprint === null)
      return view.state === 'stale' ? (
        <span className="text-muted-foreground" title="The engine's configuration or file changed since it was measured">
          changed, not measured
        </span>
      ) : (
        <span className="text-muted-foreground">not measured</span>
      );
    return (
      <span title={view.measuredAt ? `Measured ${new Date(view.measuredAt).toLocaleString()}${view.estimated ? '; memory estimated from Hash' : ''}` : undefined}>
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
      <span className={all === 0 ? 'text-danger' : undefined} title={all === 0 ? 'One game of this engine does not fit the limits' : undefined}>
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
          <h2 className="font-semibold">Limits</h2>
          <span className="text-muted-foreground text-sm">
            This machine: {machineText(machine)}
            {machine.memoryMb > 0 && `, ${memoryText(machine.memoryMb)}`}
          </span>
        </CardHeader>
        <CardContent className="space-y-3">
          <p className="text-sm">
            Hard limits for all engine processes of this client together. The client starts a game only if the engine's measured footprint
            still fits; games of tournaments an engine joined by itself use at most the auto-join share.
          </p>
          <div className="flex flex-wrap items-start gap-5">
            {limitField('threads', 'Threads', 'threads', `auto: ${auto.threads}`, 'Search threads of all games together. Empty: the physical cores.')}
            {limitField('memoryGb', 'Memory', 'GB', `auto: ${auto.memoryGb}`, 'Memory of all engine processes together. Empty: 75 % of the memory, at most all but 1 GB.')}
            {limitField('autoJoinPercent', 'Auto-join share', '%', `auto: ${auto.percent}`, 'Of both limits, for auto-joined tournaments. Empty: 50 %.')}
            <div className="min-w-64 flex-1 space-y-1 text-sm">
              <p>
                All games: up to <b>{now.threads} threads</b> and <b>{memoryText(now.memoryMb)}</b>. Of that, auto-joined games: up to{' '}
                <b>{now.shareThreads} threads</b> and <b>{memoryText(now.shareMemoryMb)}</b>.
              </p>
              <p className="text-warning" role="note">
                {HEAT_NOTICE}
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
                Save
              </Button>
              <Button variant="outline" disabled={saving || !dirty} onClick={discard}>
                Discard changes
              </Button>
              {!dirty && savedAt !== null ? (
                <span className="text-success text-sm font-medium" role="status" data-saved>
                  ✓ Saved at {savedAt.toLocaleTimeString()} · {inForceNow ? 'in force now' : 'lowering as chosen'}
                </span>
              ) : (
                <span className="text-muted-foreground text-sm">{dirty ? 'Limits not saved' : 'No unsaved changes.'}</span>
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
          <h2 className="font-semibold">Engines</h2>
          <span className="text-muted-foreground text-sm">
            {on} of {engines.length} engines join tournaments by themselves
          </span>
        </CardHeader>
        <CardContent className="space-y-2">
          <p className="text-muted-foreground text-sm">
            <i>Footprint</i> is what one game of the engine uses. The client measures an engine by itself when it is added and when its
            command or options change: it loads the engine, lets it search briefly and notes its threads and memory.{' '}
            <i>Measure all again</i> measures every enabled engine anew. <i>At once</i> is how many of its games fit the limits, all
            and auto-joined. With <i>Auto-join</i> on, the server enters the engine by itself when a tournament with auto-join starts with a
            free slot and fits its row. Empty cells mean any. The row <i>All engines</i> sets a column for every engine.
          </p>
          <div className="flex flex-wrap items-center gap-2 text-sm">
            <span className="font-medium">When several engines match one slot:</span>
            <Select
              disabled={busy}
              className={cn('w-auto', pick !== savedPick && 'ring-primary ring-2 ring-inset')}
              value={pick}
              onChange={(event) => setPick(event.target.value as AutoJoinPick)}
            >
              <option value="first">First matching, in this order</option>
              <option value="round-robin">Round robin, in this order</option>
              <option value="random">Random</option>
            </Select>
            <span className="text-muted-foreground text-xs">
              {PICK_HINT[pick]} An engine whose game would not fit the limits is skipped.
            </span>
          </div>
        </CardContent>
        <fieldset disabled={busy} className="border-border min-w-0 overflow-x-auto border-y">
          <table className="w-full border-collapse text-sm">
            <thead>
              <tr className="border-border border-b">
                <th className={th} rowSpan={2} title="Drag or use the arrows to set the order" />
                <th className={cn(th, sticky)} rowSpan={2}>
                  Engine
                </th>
                <th className={cn(th, 'border-border border-l')} rowSpan={2} title="What one game of the engine uses, measured when the engine was added or changed">
                  Footprint
                  <br />
                  per game
                </th>
                <th className={th} rowSpan={2} title="Games of this engine alone that fit the limits: all · auto-joined">
                  At once
                  <br />
                  all · auto
                </th>
                <th className={cn(th, 'border-border border-l')} rowSpan={2}>
                  Auto-join
                </th>
                <th className={cn(th, 'text-center')} colSpan={2}>
                  Variant
                </th>
                <th className={cn(th, 'text-center')} colSpan={2} title="Base time + 40 × increment: 1+0 = 1:00, 3+2 = 4:20, 10+0.1 = 10:04">
                  Time per side
                </th>
                <th className={th} rowSpan={2} title="Joins tournaments with a fixed time per move (UCI movetime)">
                  Time per
                  <br />
                  move
                </th>
                <th className={th} rowSpan={2}>
                  MultiPV
                  <br />
                  up to
                </th>
                <th className={th} rowSpan={2}>
                  Pondering
                </th>
                <th className={cn(th, 'text-center')} colSpan={3}>
                  Format
                </th>
                <th className={th} rowSpan={2}>
                  Games per
                  <br />
                  tournament
                </th>
                <th className={th} rowSpan={2}>
                  Only tournaments of
                </th>
              </tr>
              <tr className="border-border border-b">
                <th className={th}>Std</th>
                <th className={th}>960</th>
                <th className={th}>from</th>
                <th className={th}>up to</th>
                <th className={th}>RR</th>
                <th className={th} title="Field of a gauntlet; auto-join never fills challenger slots">
                  Gauntlet
                </th>
                <th className={th} title="Swiss: paired by score, round by round">
                  Swiss
                </th>
              </tr>
            </thead>
            <tbody className="divide-border divide-y">
              <tr className="bg-muted">
                <td className="px-1.5" />
                <td className={cn('px-1.5 py-1.5 font-medium whitespace-nowrap', sticky, 'bg-muted')}>All engines</td>
                <td className="px-1.5" />
                <td className="px-1.5" />
                <Cell>
                  <TriBox
                    state={on === engines.length && on > 0 ? true : on === 0 ? false : 'mixed'}
                    title="Turn auto-join on or off for every engine"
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
                    title="Let every engine join tournaments with a time per move, or none"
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
                    {column('ponder') === 'mixed' && <option value="">mixed</option>}
                    <option value="any">Any</option>
                    <option value="on">With</option>
                    <option value="off">Without</option>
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
                    No engine yet. Add the UCI engines of this machine on the{' '}
                    <a href="#/engines" className="text-link hover:underline">
                      Engines
                    </a>{' '}
                    tab; they then appear here.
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
                      placeholder={PLACEHOLDER[field]}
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
                        <span className="text-muted-foreground cursor-grab px-0.5 select-none" title="Drag to reorder">
                          ⠿
                        </span>
                        <span className="text-muted-foreground w-4 text-right text-xs tabular-nums">{index + 1}</span>
                        <span className="flex flex-col">
                          <button
                            type="button"
                            className="text-muted-foreground hover:text-foreground h-3 text-[10px] leading-3 disabled:opacity-30"
                            disabled={index === 0}
                            onClick={() => move(index, index - 1)}
                            aria-label={`Move ${engine.shownName} up`}
                          >
                            ▲
                          </button>
                          <button
                            type="button"
                            className="text-muted-foreground hover:text-foreground h-3 text-[10px] leading-3 disabled:opacity-30"
                            disabled={index === engines.length - 1}
                            onClick={() => move(index, index + 1)}
                            aria-label={`Move ${engine.shownName} down`}
                          >
                            ▼
                          </button>
                        </span>
                      </span>
                    </td>
                    <td className={cn('px-1.5 py-1.5 whitespace-nowrap', sticky)}>
                      <div className={cn('font-medium', !engine.enabled && 'text-muted-foreground')}>{engine.shownName}</div>
                      <div className="text-muted-foreground text-xs">
                        {engine.enabled ? (engine.idName ?? 'not read yet') : 'disabled: never joins'}
                      </div>
                    </td>
                    <td className="border-border border-l px-1.5 py-1.5 whitespace-nowrap">{footprintCell(engine)}</td>
                    <td className="px-1.5 py-1.5 whitespace-nowrap tabular-nums">{atOnceCell(engine)}</td>
                    <Cell changed={changed('enabled')} className="border-border border-l">
                      <Switch checked={row.enabled} disabled={busy} label="" onCheckedChange={(value) => set(engine.key, 'enabled', value)} />
                    </Cell>
                    {list('variants', 'standard')}
                    {list('variants', 'chess960', noChess960(engine), noChess960(engine) ? 'Chess960 needs an engine with UCI_Chess960' : undefined)}
                    {text('minTime')}
                    {text('maxTime')}
                    <Cell changed={changed('moveTime')} dim={dim}>
                      <TriBox
                        state={row.moveTime}
                        title="Joins tournaments with a fixed time per move"
                        onChange={(checked) => set(engine.key, 'moveTime', checked)}
                      />
                    </Cell>
                    {text('maxMultiPv')}
                    <Cell changed={changed('ponder')} dim={dim}>
                      <Select className="w-24" value={row.ponder} onChange={(event) => set(engine.key, 'ponder', event.target.value as Row['ponder'])}>
                        <option value="any">Any</option>
                        <option value="on">With</option>
                        <option value="off">Without</option>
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
            Time per side is the base time + 40 × increment: 1+0 = 1:00, 3+2 = 4:20, 10+0.1 = 10:04. No variant or format ticked means any.
            Tournaments an engine already joined are not left when its row changes. * memory estimated from Hash, where the client cannot read
            an engine's peak memory.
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
              Save
            </Button>
            <Button variant="outline" disabled={busy || !dirty} onClick={discard}>
              Discard changes
            </Button>
            <Button
              variant="outline"
              disabled={busy || dirty}
              title="Measures every enabled engine again, also those unchanged since they were measured"
              onClick={measureAgain}
            >
              Measure all again
            </Button>
            <span className="text-muted-foreground text-sm">
              {measuring
                ? `Measuring the engines one after another: ${measuringName} (${measuring.number} of ${measuring.total})…`
                : !dirty
                  ? savedAt !== null
                    ? null
                    : 'No unsaved changes.'
                  : `${changedCells} ${changedCells === 1 ? 'change' : 'changes'}${
                      changedEngines.size > 0 ? ` in ${changedEngines.size} ${changedEngines.size === 1 ? 'engine' : 'engines'}` : ''
                    } not saved`}
            </span>
            {!limitsOnly && !measuring && !dirty && savedAt !== null && (
              <span className="text-success text-sm font-medium" role="status" data-saved>
                ✓ Saved at {savedAt.toLocaleTimeString()}. The client sends limits and footprints to the server when it connects.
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
          placeholder={value === 'mixed' ? 'mixed' : PLACEHOLDER[field]}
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
