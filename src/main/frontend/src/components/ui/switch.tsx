import { cn } from '@/lib/utils';

export function Switch({
  checked,
  onCheckedChange,
  label,
  disabled = false,
  title,
}: {
  checked: boolean;
  onCheckedChange: (checked: boolean) => void;
  label: string;
  disabled?: boolean;
  title?: string;
}) {
  return (
    <label className="inline-flex cursor-pointer items-center gap-2 text-sm select-none" title={title}>
      <button
        type="button"
        role="switch"
        aria-checked={checked}
        aria-label={label === '' ? title : undefined}
        disabled={disabled}
        onClick={() => onCheckedChange(!checked)}
        className={cn(
          'relative inline-flex h-5 w-9 shrink-0 items-center rounded-full transition-colors disabled:cursor-not-allowed disabled:opacity-50',
          checked ? 'bg-primary' : 'bg-muted-foreground/40',
        )}
      >
        <span
          className={cn(
            'bg-background inline-block h-4 w-4 rounded-full shadow transition-transform',
            checked ? 'translate-x-4' : 'translate-x-0.5',
          )}
        />
      </button>
      {label}
    </label>
  );
}
