import { keepPreviousData, useQuery } from '@tanstack/react-query'
import { Boxes } from 'lucide-react'
import { useDeferredValue, useState } from 'react'
import { Link } from 'react-router'

import { Pagination, SearchBox } from '../../components/lists.jsx'
import { Alert, Card, EmptyState, InlineLoader, PageHeader } from '../../components/ui.jsx'
import { api } from '../../lib/api.js'
import { formatMoney } from '../../lib/money.js'
import { useOrganization } from '../../lib/reference.js'
import { formatQuantity, unitLabel } from '../../lib/units.js'
import { can, useMe } from '../auth/session.js'
import { useCategories } from '../products/categories.js'
import { StockTabs } from './StockTabs.jsx'

const PAGE_SIZE = 25

const ACTIONS = [
  { to: '/stock/record/receive', label: 'Receive', permission: 'RECORD_MOVEMENTS' },
  { to: '/stock/record/ship', label: 'Ship', permission: 'RECORD_MOVEMENTS' },
  { to: '/stock/record/return', label: 'Customer return', permission: 'RECORD_MOVEMENTS' },
  { to: '/stock/record/adjust', label: 'Count or adjust', permission: 'ADJUST_STOCK' },
]

/** Buttons for recording movements, shown to those allowed to. */
export function RecordActions({ query = '' }) {
  const { data: me } = useMe()
  const allowed = ACTIONS.filter((a) => can(me, a.permission))
  if (allowed.length === 0) return null
  return (
    <div className="flex flex-wrap gap-2">
      {allowed.map((a, i) => (
        <Link
          key={a.to}
          to={`${a.to}${query}`}
          className={`inline-flex min-h-10 items-center rounded-lg px-4 text-sm font-medium ${
            i === 0 ? 'bg-brand text-on-brand hover:opacity-90' : 'border border-line bg-surface hover:bg-ground'
          }`}
        >
          {a.label}
        </Link>
      ))}
    </div>
  )
}

export function StockPage() {
  const organization = useOrganization()
  const categories = useCategories()
  const warehouses = useQuery({ queryKey: ['warehouses'], queryFn: () => api('/api/v1/warehouses') })
  const [query, setQuery] = useState('')
  const [warehouse, setWarehouse] = useState('')
  const [category, setCategory] = useState('')
  const [outOfStock, setOutOfStock] = useState(false)
  const [page, setPage] = useState(0)
  const search = useDeferredValue(query.trim())
  const currency = organization.data?.profile.defaultCurrency ?? 'USD'

  const balances = useQuery({
    queryKey: ['stock', 'balances', { search, warehouse, category, outOfStock, page }],
    queryFn: () =>
      api(
        `/api/v1/inventory/balances?${new URLSearchParams({
          q: search,
          outOfStock,
          page,
          size: PAGE_SIZE,
          ...(warehouse && { warehouse }),
          ...(category && { category }),
        })}`,
      ),
    placeholderData: keepPreviousData,
  })
  const reset = (setter) => (value) => {
    setter(value)
    setPage(0)
  }

  return (
    <>
      <PageHeader
        title="Stock"
        description="What you have in each warehouse, what is promised to orders, and what it is worth."
        actions={<RecordActions />}
      />
      <StockTabs />

      {balances.data && (
        <dl className="mb-6 grid gap-4 sm:grid-cols-2 lg:grid-cols-3">
          {balances.data.totals.map((t) => (
            <div key={t.warehouseId} className="rounded-xl border border-line bg-surface px-5 py-4">
              <dt className="text-sm text-ink-soft">
                {t.name} <span className="font-mono">({t.code})</span>
              </dt>
              <dd className="mt-1 text-2xl font-semibold tabular-nums">{formatMoney(t.value, currency)}</dd>
              <dd className="text-sm text-ink-soft">stock value at average cost</dd>
            </div>
          ))}
        </dl>
      )}

      <Card>
        <div className="mb-4 flex flex-wrap items-center gap-3">
          <SearchBox
            label="Search stock"
            placeholder="Search by SKU or name"
            value={query}
            onChange={reset(setQuery)}
          />
          <select
            aria-label="Warehouse"
            value={warehouse}
            onChange={(e) => reset(setWarehouse)(e.target.value)}
            className="h-10 rounded-lg border border-line bg-surface px-3 text-sm"
          >
            <option value="">All warehouses</option>
            {warehouses.data
              ?.filter((w) => !w.archived)
              .map((w) => (
                <option key={w.id} value={w.id}>
                  {w.code} · {w.name}
                </option>
              ))}
          </select>
          <select
            aria-label="Category"
            value={category}
            onChange={(e) => reset(setCategory)(e.target.value)}
            className="h-10 rounded-lg border border-line bg-surface px-3 text-sm"
          >
            <option value="">All categories</option>
            {categories.data?.map((c) => (
              <option key={c.id} value={c.id}>
                {c.name}
              </option>
            ))}
          </select>
          <label className="flex items-center gap-2 text-sm">
            <input
              type="checkbox"
              className="size-4"
              checked={outOfStock}
              onChange={(e) => reset(setOutOfStock)(e.target.checked)}
            />
            Only nothing available
          </label>
        </div>

        {balances.isPending && <InlineLoader />}
        {balances.isError && <Alert tone="error">{balances.error.message}</Alert>}
        {balances.isSuccess && balances.data.items.length === 0 && (
          <EmptyState icon={Boxes} title={search || category || outOfStock ? 'Nothing matches' : 'No stock yet'}>
            {!search && !category && !outOfStock && 'Add products and warehouses, then record your first receipt.'}
          </EmptyState>
        )}
        {balances.isSuccess && balances.data.items.length > 0 && (
          <>
            <div className="-mx-5 overflow-x-auto" aria-busy={balances.isFetching}>
              <table className="w-full min-w-[46rem] text-sm">
                <caption className="sr-only">Stock by product and warehouse</caption>
                <thead className="border-y border-line text-left text-ink-soft">
                  <tr>
                    <th scope="col" className="px-5 py-2 font-medium">
                      Product
                    </th>
                    <th scope="col" className="px-3 py-2 font-medium">
                      Warehouse
                    </th>
                    <th scope="col" className="px-3 py-2 text-right font-medium">
                      On hand
                    </th>
                    <th scope="col" className="px-3 py-2 text-right font-medium">
                      Reserved
                    </th>
                    <th scope="col" className="px-3 py-2 text-right font-medium">
                      Available
                    </th>
                    <th scope="col" className="px-3 py-2 text-right font-medium">
                      In transit
                    </th>
                    <th scope="col" className="px-5 py-2 text-right font-medium">
                      Value
                    </th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-line">
                  {balances.data.items.map((b) => {
                    const empty = Number(b.available) <= 0
                    return (
                      <tr key={`${b.productId}-${b.warehouseId}`}>
                        <td className="px-5 py-2.5">
                          <Link to={`/products/${b.productId}`} className="font-medium text-brand underline">
                            {b.name}
                          </Link>
                          <span className="block font-mono text-xs text-ink-soft">{b.sku}</span>
                        </td>
                        <td className="px-3 py-2.5 font-mono">{b.warehouseCode}</td>
                        <td className="px-3 py-2.5 text-right tabular-nums">
                          {formatQuantity(b.onHand)} <span className="text-ink-soft">{unitLabel(b.unit)}</span>
                        </td>
                        <td className="px-3 py-2.5 text-right tabular-nums">
                          {Number(b.reserved) === 0 ? '—' : formatQuantity(b.reserved)}
                        </td>
                        <td className={`px-3 py-2.5 text-right font-medium tabular-nums ${empty ? 'text-bad' : ''}`}>
                          {formatQuantity(b.available)}
                          {empty && <span className="sr-only"> (nothing available)</span>}
                        </td>
                        <td className="px-3 py-2.5 text-right tabular-nums">
                          {Number(b.inTransit) === 0 ? '—' : formatQuantity(b.inTransit)}
                        </td>
                        <td className="px-5 py-2.5 text-right tabular-nums">{formatMoney(b.value, currency)}</td>
                      </tr>
                    )
                  })}
                </tbody>
              </table>
            </div>
            <Pagination
              page={page}
              totalPages={balances.data.totalPages}
              totalItems={balances.data.totalItems}
              noun="row"
              onChange={setPage}
            />
          </>
        )}
      </Card>
    </>
  )
}
