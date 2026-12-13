import { useState } from 'react';
import { Button } from '@/components/ui/button';
import { ErrorText, Field, Input, Select } from '@/components/ui/field';
import { Switch } from '@/components/ui/switch';
import { api } from '@/lib/api';
import { FORMATS, VARIANTS, autoJoinOf, formOf, problems, type AutoJoinForm as Form } from '@/lib/autoJoin';
import type { EngineView, Settings } from '@/lib/types';

function Choices({
  options,
  chosen,
  disabled,
  onChange,
}: {
  options: { value: string; label: string; disabled?: boolean }[];
  chosen: string[];
  disabled: boolean;
  onChange: (chosen: string[]) => void;
}) {
  return (
    <div className="flex flex-wrap gap-4 text-sm">
      {options.map((option) => (
        <label key={option.value} className="inline-flex items-center gap-1.5">
          <input
            type="checkbox"
            disabled={disabled || option.disabled}
            checked={chosen.includes(option.value)}
            onChange={(event) =>
              onChange(
                event.target.checked
                  ? [...chosen, option.value]
                  : chosen.filter((value) => value !== option.value),
              )
            }
          />
          {option.label}
        </label>
      ))}
    </div>
  );
}

/**
 * The engine's auto-join criteria (F21): with auto-join on, the engine is entered by itself when a matching
 * tournament on a connected server starts.
 */
export function AutoJoinForm({ engine, onSaved }: { engine: EngineView; onSaved: (settings: Settings) => void }) {
  const [form, setForm] = useState<Form>(formOf(engine.autoJoin));
  const [saved, setSaved] = useState<Form>(formOf(engine.autoJoin));
  const [error, setError] = useState<string | null>(null);
  const found = problems(form);
  const dirty = JSON.stringify(form) !== JSON.stringify(saved);
  const off = !form.enabled;
  const capabilities = engine.capabilities ?? [];
  const noChess960 = capabilities.length > 0 && !capabilities.includes('Chess960');
  const set = <K extends keyof Form>(key: K, value: Form[K]) => setForm((was) => ({ ...was, [key]: value }));

  const save = () => {
    api
      .saveAutoJoin(engine.name, autoJoinOf(form))
      .then((settings) => {
        setSaved(form);
        setError(null);
        onSaved(settings);
      })
      .catch((e: Error) => setError(e.message));
  };

  return (
    <div className="space-y-3">
      <Switch
        checked={form.enabled}
        label="Join matching tournaments by itself"
        onCheckedChange={(enabled) => set('enabled', enabled)}
      />
      <p className="text-muted-foreground text-xs">
        When a tournament with auto-join starts on a connected server and has a free slot, the server may enter this
        engine if the tournament fits everything below. Empty fields mean any.
      </p>
      <fieldset disabled={off} className="space-y-3 disabled:opacity-60">
        <Field label="Variants" hint={noChess960 ? 'Chess960 needs an engine with UCI_Chess960.' : 'None ticked: any.'}>
          <Choices
            options={VARIANTS.map((v) => ({ ...v, disabled: v.value === 'chess960' && noChess960 }))}
            chosen={form.variants}
            disabled={off}
            onChange={(variants) => set('variants', variants)}
          />
        </Field>
        <div className="grid grid-cols-2 gap-3">
          <Field label="Time per side from" error={found.minTime} hint="Base time + 40 × increment, e.g. 1+0 = 1:00">
            <Input value={form.minTime} onChange={(event) => set('minTime', event.target.value)} placeholder="1:00" />
          </Field>
          <Field label="Time per side up to" error={found.maxTime} hint="e.g. 3+2 = 4:20, 10+0.1 = 10:04">
            <Input value={form.maxTime} onChange={(event) => set('maxTime', event.target.value)} placeholder="10:04" />
          </Field>
          <Field label="MultiPV up to" error={found.maxMultiPv} hint="1 to 8">
            <Input value={form.maxMultiPv} onChange={(event) => set('maxMultiPv', event.target.value)} />
          </Field>
          <Field label="Pondering">
            <Select value={form.ponder} onChange={(event) => set('ponder', event.target.value as Form['ponder'])}>
              <option value="any">Any</option>
              <option value="on">Only with pondering</option>
              <option value="off">Only without pondering</option>
            </Select>
          </Field>
        </div>
        <Field label="Formats" hint="None ticked: any.">
          <Choices options={FORMATS} chosen={form.formats} disabled={off} onChange={(formats) => set('formats', formats)} />
        </Field>
        <div className="grid grid-cols-2 gap-3">
          <Field label="Games per tournament up to" error={found.maxGames}>
            <Input value={form.maxGames} onChange={(event) => set('maxGames', event.target.value)} />
          </Field>
          <Field label="Tournaments at once" error={found.maxTournaments} hint="Running at the same time; empty: 1.">
            <Input value={form.maxTournaments} onChange={(event) => set('maxTournaments', event.target.value)} placeholder="1" />
          </Field>
        </div>
        <Field label="Only tournaments of" error={found.owners} hint="User names, separated by commas; empty: anyone's.">
          <Input value={form.owners} onChange={(event) => set('owners', event.target.value)} />
        </Field>
      </fieldset>
      <ErrorText error={error} />
      <div className="flex items-center gap-3">
        <Button type="button" disabled={!dirty || Object.keys(found).length > 0} onClick={save}>
          Save auto-join
        </Button>
        {!dirty && <span className="text-muted-foreground text-sm">Saved; the client tells connected servers at once.</span>}
      </div>
    </div>
  );
}
