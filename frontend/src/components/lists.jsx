import { ArrowLeft, Plus, Search } from 'lucide-react'
import { Link } from 'react-router'

import { Button } from './ui.jsx'

/** A link styled as the page's main action, such as "New product". */
export function NewLink({ to, children }) {
  return (
    <Link
      to={to}
      className="inline-flex min-h-10 items-center gap-2 rounded-lg bg-brand px-4 text-sm font-medium text-on-brand hover:opacity-90"
    >
      <Plus aria-hidden="true" className="size-4" />
      {children}
    </Link>
  )
}

export function BackLink({ to, children }) {
  return (
    <Link to={to} className="mb-4 inline-flex items-center gap-1.5 text-sm text-ink-soft hover:text-ink">
      <ArrowLeft aria-hidden="true" className="size-4" /> {children}
    </Link>
  )
}

export function SearchBox({ label, placeholder, value, onChange }) {
  return (
    <div className="relative w-full sm:max-w-xs">
      <Search
        aria-hidden="true"
        className="pointer-events-none absolute top-1/2 left-3 size-4 -translate-y-1/2 text-ink-soft"
      />
      <input
        type="search"
        aria-label={label}
        placeholder={placeholder}
        value={value}
        onChange={(e) => onChange(e.target.value)}
        className="h-10 w-full rounded-lg border border-line bg-surface pr-3 pl-9 text-sm"
      />
    </div>
  )
}

/** Switches a list between active and archived records. */
export function ArchivedToggle({ archived, onChange }) {
  return (
    <div role="group" aria-label="Show" className="inline-flex rounded-lg border border-line p-0.5 text-sm">
      {[
        [false, 'Active'],
        [true, 'Archived'],
      ].map(([value, label]) => (
        <button
          key={label}
          type="button"
          aria-pressed={archived === value}
          onClick={() => onChange(value)}
          className={`cursor-pointer rounded-md px-3 py-1.5 ${archived === value ? 'bg-brand/10 font-medium text-brand' : 'text-ink-soft'}`}
        >
          {label}
        </button>
      ))}
    </div>
  )
}

export function Pagination({ page, totalPages, totalItems, noun, onChange }) {
  return (
    <nav aria-label="Pages" className="mt-4 flex flex-wrap items-center justify-between gap-3">
      <span className="text-sm text-ink-soft">
        {totalItems} {totalItems === 1 ? noun : `${noun}s`}
      </span>
      {totalPages > 1 && (
        <div className="flex items-center gap-3">
          <Button variant="secondary" disabled={page === 0} onClick={() => onChange(page - 1)}>
            Previous
          </Button>
          <span className="text-sm text-ink-soft">
            Page {page + 1} of {totalPages}
          </span>
          <Button variant="secondary" disabled={page + 1 >= totalPages} onClick={() => onChange(page + 1)}>
            Next
          </Button>
        </div>
      )}
    </nav>
  )
}
