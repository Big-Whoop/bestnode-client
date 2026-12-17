import { t } from '@/lib/i18n';
import type { OptionView, OptionsView } from '@/lib/types';

/** The form's values by option name, as text, for every option that can be set. */
export type FormValues = Record<string, string>;

/** Whether an option is shown with an editable field. */
export function editable(option: OptionView): boolean {
  return option.type !== 'button' && !option.tournament;
}

/** UCI names are not case sensitive; the configured name may be written differently. */
function configuredValue(view: OptionsView, name: string): string | undefined {
  const key = Object.keys(view.configured).find((configured) => configured.toLowerCase() === name.toLowerCase());
  return key === undefined ? undefined : view.configured[key];
}

/** The values the form starts with: the configured value where there is one, else the engine's default. */
export function initialValues(view: OptionsView): FormValues {
  const values: FormValues = {};
  for (const option of view.options) {
    if (editable(option)) {
      values[option.name] = configuredValue(view, option.name) ?? option.defaultValue ?? '';
    }
  }
  return values;
}

/** Whether a value equals the engine's default, as the client compares them. */
export function isDefault(option: OptionView, value: string): boolean {
  const fallback = option.defaultValue ?? '';
  switch (option.type) {
    case 'check':
      return value.toLowerCase() === fallback.toLowerCase();
    case 'spin':
      return value.trim() !== '' && Number(value) === Number(fallback);
    case 'combo':
      return value.toLowerCase() === fallback.toLowerCase();
    default:
      return value === fallback;
  }
}

/** What is wrong with a value, or null. */
export function problem(option: OptionView, value: string): string | null {
  if (option.type === 'spin') {
    if (!/^-?\d+$/.test(value.trim())) {
      return t('options.wholeNumber');
    }
    const number = Number(value);
    if (option.min !== null && number < option.min) {
      return t('options.atLeast', { min: String(option.min) });
    }
    if (option.max !== null && number > option.max) {
      return t('options.atMost', { max: String(option.max) });
    }
  }
  if (option.type === 'string' && /[\r\n]/.test(value)) {
    return t('options.oneLine');
  }
  return null;
}

/** The values to save: only those that differ from the engine's default, in the engine's order. */
export function valuesToSave(view: OptionsView, values: FormValues): Record<string, string> {
  const save: Record<string, string> = {};
  for (const option of view.options) {
    const value = values[option.name];
    if (!editable(option) || value === undefined || isDefault(option, value)) {
      continue;
    }
    save[option.name] = option.type === 'spin' ? String(Number(value)) : value;
  }
  return save;
}

/** Whether the form has a value that cannot be saved. */
export function hasProblems(view: OptionsView, values: FormValues): boolean {
  return view.options.some((option) => editable(option) && problem(option, values[option.name] ?? '') !== null);
}

/** A string option that names a file or folder gets a file selector. */
export function namesAFile(option: OptionView): boolean {
  return option.type === 'string' && /(file|path|dir)$/i.test(option.name);
}
