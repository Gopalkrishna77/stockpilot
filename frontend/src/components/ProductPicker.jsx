import { useQuery } from '@tanstack/react-query'
import { useDeferredValue, useId, useState } from 'react'

import { api } from '../lib/api.js'

/**
 * Search, then choose a product. Calls onChange with the chosen product (or null). The current
 * choice stays in the list even when a new search no longer matches it.
 */
export function ProductPicker({ value, onChange, error, label = 'Product', disabled = false }) {
  const [query, setQuery] = useState('')
  const search = useDeferredValue(query.trim())
  const id = useId()
  const products = useQuery({
    queryKey: ['products', { search, picker: true }],
    queryFn: () => api(`/api/v1/products?${new URLSearchParams({ q: search, size: 25 })}`),
  })
  const options = products.data?.items ?? []
  const list = value && !options.some((p) => p.id === value.id) ? [value, ...options] : options

  return (
    <div className="grid gap-3 sm:col-span-2 sm:grid-cols-2">
      <div>
        <label htmlFor={`${id}-search`} className="block text-sm font-medium">
          Find a product
        </label>
        <input
          id={`${id}-search`}
          type="search"
          value={query}
          disabled={disabled}
          placeholder="SKU, name or barcode"
          onChange={(e) => setQuery(e.target.value)}
          className="mt-1.5 block h-11 w-full rounded-lg border border-line bg-surface px-3"
        />
      </div>
      <div>
        <label htmlFor={id} className="block text-sm font-medium">
          {label}
        </label>
        <select
          id={id}
          value={value?.id ?? ''}
          disabled={disabled}
          aria-invalid={error ? true : undefined}
          aria-describedby={error ? `${id}-error` : undefined}
          onChange={(e) => onChange(list.find((p) => p.id === e.target.value) ?? null)}
          className="mt-1.5 block h-11 w-full rounded-lg border border-line bg-surface px-3 aria-invalid:border-bad"
        >
          <option value="">{products.isPending ? 'Loading…' : 'Choose a product'}</option>
          {list.map((p) => (
            <option key={p.id} value={p.id}>
              {p.sku} · {p.name}
            </option>
          ))}
        </select>
        {error && (
          <p id={`${id}-error`} className="mt-1.5 text-sm text-bad">
            {error}
          </p>
        )}
      </div>
    </div>
  )
}
