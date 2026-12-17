import { t } from '@/lib/i18n';
import { useEffect, useState } from 'react';
import { FilePicker } from '@/components/FilePicker';
import { Button } from '@/components/ui/button';
import { ErrorText, Input, Select } from '@/components/ui/field';
import { Switch } from '@/components/ui/switch';
import { api } from '@/lib/api';
import { editable, hasProblems, initialValues, isDefault, namesAFile, problem, valuesToSave, type FormValues } from '@/lib/optionsForm';
import type { OptionView, OptionsView } from '@/lib/types';

/** The engine's options as it reported them, each with its default and a reset to it. */
export function OptionsForm({ engine, view, onSaved }: { engine: string; view: OptionsView; onSaved: (view: OptionsView) => void }) {
  const [values, setValues] = useState<FormValues>(() => initialValues(view));
  const [error, setError] = useState<string | null>(null);
  const [saved, setSaved] = useState(false);
  const [picking, setPicking] = useState<OptionView | null>(null);
  useEffect(() => setValues(initialValues(view)), [view]);
  const set = (name: string, value: string) => {
    setValues((current) => ({ ...current, [name]: value }));
    setSaved(false);
  };
  const toSave = valuesToSave(view, values);
  return (
    <form
      className="space-y-3"
      onSubmit={(event) => {
        event.preventDefault();
        api
          .saveOptions(engine, toSave)
          .then((next) => {
            onSaved(next);
            setError(null);
            setSaved(true);
          })
          .catch((e: Error) => setError(e.message));
      }}
    >
      <p className="text-sm">
        <span className="font-medium">{view.idName}</span>
        {view.idAuthor && <span className="text-muted-foreground"> {t('options.by', { author: view.idAuthor })}</span>}
      </p>
      {view.unknown.length > 0 && (
        <p className="text-warning text-sm">
          {t('options.unknown', { options: view.unknown.join(', ') })}
        </p>
      )}
      <div className="divide-y divide-border rounded-md border border-border">
        {view.options
          .filter((option) => option.type !== 'button')
          .map((option) => {
            const value = values[option.name] ?? '';
            const wrong = editable(option) ? problem(option, value) : null;
            const changed = editable(option) && !isDefault(option, value);
            return (
              <div key={option.name} className="grid items-center gap-2 px-3 py-2 sm:grid-cols-[14rem_1fr_auto]">
                <div>
                  <div className={changed ? 'font-medium' : ''}>{option.name}</div>
                  <div className="text-muted-foreground text-xs">
                    {option.tournament
                      ? t('options.byTournament')
                      : t(option.type === 'spin' ? 'options.defaultRange' : 'options.default', {
                          value: option.defaultValue === '' ? t('options.empty') : option.defaultValue,
                          min: option.min,
                          max: option.max,
                        })}
                  </div>
                </div>
                <div>
                  {option.tournament ? (
                    <span className="text-muted-foreground text-sm">–</span>
                  ) : option.type === 'check' ? (
                    <Switch checked={value === 'true'} label={value === 'true' ? t('common.on') : t('common.off')} onCheckedChange={(checked) => set(option.name, String(checked))} />
                  ) : option.type === 'combo' ? (
                    <Select value={option.vars.find((v) => v.toLowerCase() === value.toLowerCase()) ?? value} onChange={(event) => set(option.name, event.target.value)}>
                      {option.vars.map((variant) => (
                        <option key={variant}>{variant}</option>
                      ))}
                    </Select>
                  ) : option.type === 'spin' ? (
                    <Input
                      type="number"
                      aria-label={option.name}
                      min={option.min ?? undefined}
                      max={option.max ?? undefined}
                      value={value}
                      onChange={(event) => set(option.name, event.target.value)}
                    />
                  ) : (
                    <div className="flex gap-2">
                      <Input aria-label={option.name} value={value} onChange={(event) => set(option.name, event.target.value)} className="font-mono" />
                      {namesAFile(option) && (
                        <Button type="button" variant="outline" onClick={() => setPicking(option)}>
                          {t('common.browse')}
                        </Button>
                      )}
                    </div>
                  )}
                  {wrong && <span className="text-danger text-xs">{wrong}</span>}
                </div>
                <div className="text-right">
                  {changed && (
                    <Button type="button" variant="ghost" onClick={() => set(option.name, option.defaultValue ?? '')}>
                      {t('options.reset')}
                    </Button>
                  )}
                </div>
              </div>
            );
          })}
      </div>
      <ErrorText error={error} />
      <div className="flex items-center gap-3">
        <Button type="submit" disabled={hasProblems(view, values)}>
          {t('options.save')}
        </Button>
        <span className="text-muted-foreground text-sm">
          {saved ? `${t('common.saved')} ` : ''}
          {Object.keys(toSave).length === 0 ? t('options.allDefaults') : t('options.changed', { count: Object.keys(toSave).length })}
        </span>
      </div>
      {picking !== null && (
        <FilePicker
          title={t('options.choose', { name: picking.name })}
          start={values[picking.name] || null}
          mode={/(path|dir)$/i.test(picking.name) ? 'folder' : 'file'}
          onPick={(path) => {
            set(picking.name, path);
            setPicking(null);
          }}
          onClose={() => setPicking(null)}
        />
      )}
    </form>
  );
}
