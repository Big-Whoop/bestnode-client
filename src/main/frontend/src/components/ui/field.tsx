import type { InputHTMLAttributes, ReactNode, SelectHTMLAttributes, TextareaHTMLAttributes } from 'react';
import { cn } from '@/lib/utils';

const control =
  'h-8 w-full rounded-md border border-border px-2 text-sm focus-visible:ring-ring focus-visible:outline-none focus-visible:ring-2 disabled:opacity-60';

export function Input({ className, ...props }: InputHTMLAttributes<HTMLInputElement>) {
  return <input className={cn(control, className)} {...props} />;
}

export function Select({ className, ...props }: SelectHTMLAttributes<HTMLSelectElement>) {
  return <select className={cn(control, className)} {...props} />;
}

export function Textarea({ className, ...props }: TextareaHTMLAttributes<HTMLTextAreaElement>) {
  return <textarea className={cn(control, 'h-auto py-1 font-mono', className)} {...props} />;
}

/** A labelled field with an optional hint and error. */
export function Field({ label, hint, error, children }: { label: string; hint?: ReactNode; error?: string | null; children: ReactNode }) {
  return (
    <label className="block space-y-1">
      <span className="text-sm font-medium">{label}</span>
      {children}
      {error ? <span className="text-danger block text-xs">{error}</span> : hint ? <span className="text-muted-foreground block text-xs">{hint}</span> : null}
    </label>
  );
}

/** An error the client answered. */
export function ErrorText({ error }: { error: string | null }) {
  return error ? <p className="text-danger text-sm">{error}</p> : null;
}
