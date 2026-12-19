import { CircleAlert, CircleCheck, Info, LoaderCircle } from 'lucide-react'
import { useEffect, useId } from 'react'

const BUTTON_VARIANTS = {
  primary: 'bg-brand text-on-brand hover:opacity-90',
  secondary: 'border border-line bg-surface text-ink hover:bg-ground',
  danger: 'border border-bad/40 bg-surface text-bad hover:bg-bad/10',
  ghost: 'text-ink-soft hover:bg-ground hover:text-ink',
}

export function Button({ variant = 'primary', loading = false, className = '', children, disabled, ...props }) {
  return (
    <button
      type="button"
      {...props}
      disabled={disabled || loading}
      aria-busy={loading || undefined}
      className={`inline-flex min-h-10 cursor-pointer items-center justify-center gap-2 rounded-lg px-4 text-sm font-medium transition-colors disabled:cursor-not-allowed disabled:opacity-60 ${BUTTON_VARIANTS[variant]} ${className}`}
    >
      {loading && <LoaderCircle aria-hidden="true" className="size-4 animate-spin" />}
      {children}
    </button>
  )
}

const CONTROL =
  'mt-1.5 block h-11 w-full rounded-lg border border-line bg-surface px-3 text-ink placeholder:text-ink-soft aria-invalid:border-bad'

function FieldFrame({ id, label, hint, error, className = '', children }) {
  return (
    <div className={className}>
      <label htmlFor={id} className="block text-sm font-medium">
        {label}
      </label>
      {hint && (
        <p id={`${id}-hint`} className="mt-1 text-sm text-ink-soft">
          {hint}
        </p>
      )}
      {children}
      {error && (
        <p id={`${id}-error`} className="mt-1.5 flex items-start gap-1.5 text-sm text-bad">
          <CircleAlert aria-hidden="true" className="mt-0.5 size-4 shrink-0" />
          {error}
        </p>
      )}
    </div>
  )
}

function describedBy(id, hint, error) {
  return [hint && `${id}-hint`, error && `${id}-error`].filter(Boolean).join(' ') || undefined
}

export function TextField({ label, hint, error, className, ...input }) {
  const id = useId()
  return (
    <FieldFrame id={id} label={label} hint={hint} error={error} className={className}>
      <input
        id={id}
        aria-invalid={error ? true : undefined}
        aria-describedby={describedBy(id, hint, error)}
        className={CONTROL}
        {...input}
      />
    </FieldFrame>
  )
}

export function SelectField({ label, hint, error, className, children, ...select }) {
  const id = useId()
  return (
    <FieldFrame id={id} label={label} hint={hint} error={error} className={className}>
      <select
        id={id}
        aria-invalid={error ? true : undefined}
        aria-describedby={describedBy(id, hint, error)}
        className={`${CONTROL} cursor-pointer`}
        {...select}
      >
        {children}
      </select>
    </FieldFrame>
  )
}

export function TextAreaField({ label, hint, error, className, rows = 4, ...textarea }) {
  const id = useId()
  return (
    <FieldFrame id={id} label={label} hint={hint} error={error} className={className}>
      <textarea
        id={id}
        rows={rows}
        aria-invalid={error ? true : undefined}
        aria-describedby={describedBy(id, hint, error)}
        className="mt-1.5 block w-full rounded-lg border border-line bg-surface px-3 py-2.5 text-ink aria-invalid:border-bad"
        {...textarea}
      />
    </FieldFrame>
  )
}

/** A titled group of fields, with the title beside the fields on wide screens. */
export function FormSection({ title, description, children }) {
  return (
    <section className="grid gap-x-10 gap-y-4 border-t border-line py-8 first-of-type:border-t-0 first-of-type:pt-0 md:grid-cols-[14rem_minmax(0,1fr)]">
      <div>
        <h2 className="font-semibold">{title}</h2>
        {description && <p className="mt-1 text-sm text-ink-soft">{description}</p>}
      </div>
      <div className="grid gap-4 sm:grid-cols-2">{children}</div>
    </section>
  )
}

export function EmptyState({ icon: Icon, title, children, action }) {
  return (
    <div className="flex flex-col items-center px-4 py-12 text-center">
      {Icon && <Icon aria-hidden="true" className="size-8 text-ink-soft" />}
      <p className="mt-3 font-semibold">{title}</p>
      {children && <p className="mt-1 max-w-sm text-sm text-ink-soft">{children}</p>}
      {action && <div className="mt-5">{action}</div>}
    </div>
  )
}

const ALERT_TONES = {
  error: { icon: CircleAlert, style: 'border-bad/30 bg-bad/10 text-bad', role: 'alert' },
  success: { icon: CircleCheck, style: 'border-good/30 bg-good/10 text-good', role: 'status' },
  info: { icon: Info, style: 'border-line bg-ground text-ink', role: 'status' },
}

export function Alert({ tone = 'info', children, className = '' }) {
  const { icon: Icon, style, role } = ALERT_TONES[tone]
  return (
    <div role={role} className={`flex items-start gap-2.5 rounded-lg border px-3.5 py-3 text-sm ${style} ${className}`}>
      <Icon aria-hidden="true" className="mt-0.5 size-4 shrink-0" />
      <div className="min-w-0 text-ink [&_a]:font-medium [&_a]:underline">{children}</div>
    </div>
  )
}

export function Card({ title, description, actions, children, className = '' }) {
  const titleId = useId()
  return (
    <section
      aria-labelledby={title ? titleId : undefined}
      className={`rounded-xl border border-line bg-surface ${className}`}
    >
      {(title || actions) && (
        <header className="flex flex-wrap items-start justify-between gap-3 border-b border-line px-5 py-4">
          <div>
            <h2 id={titleId} className="font-semibold">
              {title}
            </h2>
            {description && <p className="mt-0.5 text-sm text-ink-soft">{description}</p>}
          </div>
          {actions}
        </header>
      )}
      <div className="px-5 py-4">{children}</div>
    </section>
  )
}

export function PageHeader({ title, description, actions }) {
  useDocumentTitle(title)
  return (
    <div className="mb-8 flex flex-wrap items-end justify-between gap-4">
      <div>
        <h1 className="text-2xl font-semibold tracking-tight sm:text-3xl">{title}</h1>
        {description && <p className="mt-1.5 max-w-prose text-ink-soft">{description}</p>}
      </div>
      {actions}
    </div>
  )
}

const BADGE_TONES = {
  neutral: 'bg-ground text-ink-soft border-line',
  good: 'bg-good/10 text-good border-good/30',
  wait: 'bg-wait/10 text-wait border-wait/30',
  bad: 'bg-bad/10 text-bad border-bad/30',
}

export function Badge({ tone = 'neutral', children }) {
  return (
    <span
      className={`inline-flex items-center rounded-full border px-2 py-0.5 text-xs font-medium ${BADGE_TONES[tone]}`}
    >
      {children}
    </span>
  )
}

export function FullPageLoader({ label = 'Loading' }) {
  return (
    <div className="grid min-h-dvh place-items-center" role="status">
      <LoaderCircle aria-hidden="true" className="size-6 animate-spin text-ink-soft" />
      <span className="sr-only">{label}</span>
    </div>
  )
}

export function InlineLoader({ label = 'Loading' }) {
  return (
    <p role="status" className="flex items-center gap-2 py-6 text-sm text-ink-soft">
      <LoaderCircle aria-hidden="true" className="size-4 animate-spin" />
      {label}…
    </p>
  )
}

export function useDocumentTitle(title) {
  useEffect(() => {
    document.title = title ? `${title} · StockPilot` : 'StockPilot'
  }, [title])
}
