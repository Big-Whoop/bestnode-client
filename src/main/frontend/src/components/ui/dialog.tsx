import { t } from '@/lib/i18n';
import { useEffect, type ReactNode } from 'react';
import { cn } from '@/lib/utils';

/** A modal dialog; Escape or a click on the backdrop closes it. */
export function Dialog({
  title,
  onClose,
  children,
  wide = false,
}: {
  title: string;
  onClose: () => void;
  children: ReactNode;
  wide?: boolean;
}) {
  useEffect(() => {
    const key = (event: KeyboardEvent) => event.key === 'Escape' && onClose();
    window.addEventListener('keydown', key);
    return () => window.removeEventListener('keydown', key);
  }, [onClose]);
  return (
    <div className="fixed inset-0 z-50 flex items-start justify-center overflow-y-auto bg-scrim p-2 sm:p-6" onMouseDown={onClose}>
      <div
        role="dialog"
        aria-label={title}
        className={cn('bg-card text-card-foreground mt-4 w-full rounded-lg border border-border shadow-lg', wide ? 'max-w-3xl' : 'max-w-lg')}
        onMouseDown={(event) => event.stopPropagation()}
      >
        <div className="flex items-center justify-between border-b border-border px-4 py-2">
          <h2 className="font-semibold">{title}</h2>
          <button type="button" aria-label={t('common.close')} className="text-muted-foreground hover:text-foreground text-xl leading-none" onClick={onClose}>
            ×
          </button>
        </div>
        <div className="p-4">{children}</div>
      </div>
    </div>
  );
}
