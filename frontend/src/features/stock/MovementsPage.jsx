import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { History } from 'lucide-react'
import { useState } from 'react'
import { Link, useSearchParams } from 'react-router'

import { Pagination } from '../../components/lists.jsx'
import { Alert, Badge, Button, Card, EmptyState, InlineLoader, PageHeader } from '../../components/ui.jsx'
import { api } from '../../lib/api.js'
import { formatDateTime } from '../../lib/labels.js'
import { formatMoney } from '../../lib/money.js'
import { useOrganization } from '../../lib/reference.js'
import { formatQuantity, unitLabel } from '../../lib/units.js'
import { MOVEMENT_TYPES, REASONS, signedQuantity } from './labels.js'
import { RecordActions } from './StockPage.jsx'
import { StockTabs } from './StockTabs.jsx'

const PAGE_SIZE = 25

/** The ledger: every movement, newest first, with the running balance after each. */
export function MovementsPage() {
  const [params, setParams] = useSearchParams()
  const product = params.get('product') ?? ''
  const warehouse = params.get('warehouse') ?? ''
  const type = params.get('type') ?? ''
  const [page, setPage] = useState(0)
  const organization = useOrganization()
  const currency = organization.data?.profile.defaultCurrency ?? 'USD'
  const warehouses = useQuery({ queryKey: ['warehouses'], queryFn: () => api('/api/v1/warehouses') })
  const productName = useQuery({
    queryKey: ['product', product],
    queryFn: () => api(`/api/v1/products/${product}`),
    enabled: Boolean(product),
  })
  const movements = useQuery({
    queryKey: ['stock', 'movements', { product, warehouse, type, page }],
    queryFn: () =>
      api(
        `/api/v1/inventory/movements?${new URLSearchParams({
          page,
          size: PAGE_SIZE,
          ...(product && { product }),
          ...(warehouse && { warehouse }),
          ...(type && { type }),
        })}`,
      ),
    placeholderData: keepPreviousData,
  })
  const filter = (name, value) => {
    const next = new URLSearchParams(params)
    if (value) next.set(name, value)
    else next.delete(name)
    setParams(next, { replace: true })
    setPage(0)
  }

  return (
    <>
      <PageHeader
        title="Stock"
        description="Every movement is permanent. A mistake is undone with a reversal, so the history stays honest."
        actions={<RecordActions />}
      />
      <StockTabs />
      <Card>
        <div className="mb-4 flex flex-wrap items-center gap-3">
          {product && (
            <span className="inline-flex items-center gap-2 rounded-lg border border-line px-3 py-1.5 text-sm">
              {productName.data ? `${productName.data.sku} · ${productName.data.name}` : 'One product'}
              <button
                type="button"
                onClick={() => filter('product', '')}
                className="cursor-pointer font-medium text-brand underline"
              >
                Show all products
              </button>
            </span>
          )}
          <select
            aria-label="Warehouse"
            value={warehouse}
            onChange={(e) => filter('warehouse', e.target.value)}
            className="h-10 rounded-lg border border-line bg-surface px-3 text-sm"
          >
            <option value="">All warehouses</option>
            {warehouses.data?.map((w) => (
              <option key={w.id} value={w.id}>
                {w.code} · {w.name}
              </option>
            ))}
          </select>
          <select
            aria-label="Type"
            value={type}
            onChange={(e) => filter('type', e.target.value)}
            className="h-10 rounded-lg border border-line bg-surface px-3 text-sm"
          >
            <option value="">All types</option>
            {Object.entries(MOVEMENT_TYPES).map(([value, label]) => (
              <option key={value} value={value}>
                {label}
              </option>
            ))}
          </select>
        </div>
        {movements.isPending && <InlineLoader />}
        {movements.isError && <Alert tone="error">{movements.error.message}</Alert>}
        {movements.isSuccess && movements.data.items.length === 0 && (
          <EmptyState icon={History} title="No movements yet" />
        )}
        {movements.isSuccess && movements.data.items.length > 0 && (
          <>
            <ol className="-mx-5 divide-y divide-line border-y border-line" aria-busy={movements.isFetching}>
              {movements.data.items.map((m) => (
                <MovementRow key={m.id} movement={m} currency={currency} />
              ))}
            </ol>
            <Pagination
              page={page}
              totalPages={movements.data.totalPages}
              totalItems={movements.data.totalItems}
              noun="movement"
              onChange={setPage}
            />
          </>
        )}
      </Card>
    </>
  )
}

export function MovementRow({ movement: m, currency }) {
  const queryClient = useQueryClient()
  const [confirming, setConfirming] = useState(false)
  const [note, setNote] = useState('')
  const reverse = useMutation({
    mutationFn: () =>
      api(`/api/v1/inventory/movements/${m.id}/reverse`, { method: 'POST', body: { note: note || null } }),
    onSuccess: () => {
      setConfirming(false)
      queryClient.invalidateQueries({ queryKey: ['stock'] })
    },
  })
  const negative = String(m.quantity).startsWith('-')

  return (
    <li className="px-5 py-3">
      <div className="grid gap-x-4 gap-y-1 sm:grid-cols-[minmax(0,1fr)_8rem_7rem] sm:items-start">
        <div className="min-w-0">
          <p className="flex flex-wrap items-center gap-2">
            <Badge tone={negative ? 'wait' : 'good'}>{MOVEMENT_TYPES[m.type]}</Badge>
            <Link to={`/products/${m.productId}`} className="font-medium text-brand underline">
              {m.productName}
            </Link>
            <span className="font-mono text-xs text-ink-soft">{m.sku}</span>
            {m.reversedBy && <Badge>Reversed</Badge>}
          </p>
          <p className="mt-0.5 text-sm text-ink-soft">
            {[
              `${m.warehouseCode}${m.locationCode ? ` · ${m.locationCode}` : ''}`,
              m.reason && REASONS[m.reason],
              m.reference,
              `${m.createdBy}, ${formatDateTime(m.createdAt)}`,
            ]
              .filter(Boolean)
              .join(' · ')}
          </p>
          {m.note && <p className="mt-0.5 text-sm">{m.note}</p>}
        </div>
        <p className={`font-medium tabular-nums sm:text-right ${negative ? 'text-wait' : 'text-good'}`}>
          {signedQuantity(m.quantity, m.unit)}
          <span className="block text-xs font-normal text-ink-soft">
            {formatMoney(m.value, currency)} at {formatMoney(m.unitCost, currency)}
          </span>
        </p>
        <p className="text-sm tabular-nums sm:text-right">
          {formatQuantity(m.onHandAfter)} {unitLabel(m.unit)}
          <span className="block text-xs text-ink-soft">on hand after</span>
        </p>
      </div>
      {m.reversible && !confirming && (
        <Button variant="ghost" className="mt-1 -ml-3" onClick={() => setConfirming(true)}>
          Reverse…
        </Button>
      )}
      {confirming && (
        <form
          noValidate
          onSubmit={(e) => {
            e.preventDefault()
            reverse.mutate()
          }}
          className="mt-2 flex flex-wrap items-end gap-2 rounded-lg border border-line bg-ground p-3"
          aria-label={`Reverse this ${MOVEMENT_TYPES[m.type].toLowerCase()}`}
        >
          <label className="min-w-0 flex-1 text-sm font-medium">
            Why? (kept in the history)
            <input
              value={note}
              maxLength={500}
              onChange={(e) => setNote(e.target.value)}
              className="mt-1 block h-10 w-full rounded-lg border border-line bg-surface px-3 font-normal"
            />
          </label>
          <Button type="submit" variant="danger" loading={reverse.isPending}>
            Reverse {signedQuantity(m.quantity, m.unit)}
          </Button>
          <Button variant="ghost" onClick={() => setConfirming(false)}>
            Cancel
          </Button>
          {reverse.isError && (
            <Alert tone="error" className="w-full">
              {reverse.error.fieldErrors?.[0]?.message ?? reverse.error.message}
            </Alert>
          )}
        </form>
      )}
    </li>
  )
}
