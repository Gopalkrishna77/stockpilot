import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { ShoppingCart } from 'lucide-react'
import { useDeferredValue, useState } from 'react'
import { Link } from 'react-router'

import { Pagination, SearchBox } from '../../components/lists.jsx'
import { Alert, Badge, Button, Card, EmptyState, InlineLoader, PageHeader } from '../../components/ui.jsx'
import { api } from '../../lib/api.js'
import { formatDateTime } from '../../lib/labels.js'
import { formatMoney } from '../../lib/money.js'
import { useOrganization } from '../../lib/reference.js'
import { formatQuantity, unitLabel } from '../../lib/units.js'
import { DECISIONS, FILTERS, STATUSES } from './labels.js'

const PAGE_SIZE = 25

export function useLatestRun() {
  return useQuery({
    queryKey: ['reorder', 'latest'],
    queryFn: async () => (await api('/api/v1/replenishment/runs/latest')) ?? null,
  })
}

/** What to order now, worked out from forecasts, stock and supplier terms. */
export function ReorderPage() {
  const queryClient = useQueryClient()
  const run = useLatestRun()
  const organization = useOrganization()
  const currency = organization.data?.profile.defaultCurrency ?? 'USD'
  const calculate = useMutation({
    mutationFn: () => api('/api/v1/replenishment/runs', { method: 'POST' }),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ['reorder'] }),
  })
  const canCalculate = run.data ? run.data.canCalculate : true

  return (
    <>
      <PageHeader
        title="Reorder"
        description="Suggested orders, each with its working shown. Accept them, change them with a reason, or dismiss them."
        actions={
          <div className="flex flex-wrap items-center gap-3">
            <Link to="/reorder/settings" className="text-sm font-medium text-brand underline">
              Settings
            </Link>
            {canCalculate && (
              <Button loading={calculate.isPending} onClick={() => calculate.mutate()}>
                {run.data ? 'Recalculate' : 'Work out suggestions'}
              </Button>
            )}
          </div>
        }
      />
      {calculate.isError && (
        <Alert tone="error" className="mb-6">
          {calculate.error.message}
        </Alert>
      )}
      {run.isPending && <InlineLoader />}
      {run.isError && <Alert tone="error">{run.error.message}</Alert>}
      {run.isSuccess && !run.data && (
        <Card>
          <EmptyState icon={ShoppingCart} title="No suggestions yet">
            Run a forecast first, then work out suggestions. Items without a forecast can use a manual minimum and
            maximum.
          </EmptyState>
        </Card>
      )}
      {run.data && <RunView run={run.data} currency={currency} />}
    </>
  )
}

function RunView({ run, currency }) {
  const queryClient = useQueryClient()
  const [status, setStatus] = useState('ORDER')
  const [supplier, setSupplier] = useState('')
  const [query, setQuery] = useState('')
  const [page, setPage] = useState(0)
  const search = useDeferredValue(query.trim())
  const rows = useQuery({
    queryKey: ['reorder', 'rows', run.id, { status, supplier, search, page }],
    queryFn: () =>
      api(
        `/api/v1/replenishment/runs/${run.id}/recommendations?${new URLSearchParams({
          status,
          q: search,
          page,
          size: PAGE_SIZE,
          ...(supplier && { supplier }),
        })}`,
      ),
    placeholderData: keepPreviousData,
  })
  const accept = useMutation({
    mutationFn: (id) =>
      api(`/api/v1/replenishment/recommendations/${id}/decision`, { method: 'POST', body: { decision: 'ACCEPTED' } }),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ['reorder'] }),
  })
  const createOrders = useMutation({
    mutationFn: () => api('/api/v1/purchase-orders/from-recommendations', { method: 'POST', body: { runId: run.id } }),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ['reorder'] })
      queryClient.invalidateQueries({ queryKey: ['purchase-orders'] })
    },
  })
  const toOrder = run.statuses.ORDER ?? 0
  const decided = toOrder - (run.decisions.PENDING ?? 0)
  const cannot = (run.statuses.NO_FORECAST ?? 0) + (run.statuses.NO_SUPPLIER ?? 0)

  return (
    <>
      <p className="mb-4 text-sm text-ink-soft">
        Worked out {formatDateTime(run.createdAt)} by {run.createdBy}
        {run.forecastCreatedAt
          ? `, from the forecast of ${formatDateTime(run.forecastCreatedAt)}`
          : ', with no forecast'}
        .
      </p>
      <dl className="mb-6 grid gap-4 sm:grid-cols-3">
        <div className="rounded-xl border border-line bg-surface px-5 py-4">
          <dt className="text-sm text-ink-soft">To order</dt>
          <dd className="mt-1 text-2xl font-semibold tabular-nums">{toOrder}</dd>
          <dd className="text-sm text-ink-soft">
            {decided} of {toOrder} decided
          </dd>
        </div>
        <div className="rounded-xl border border-line bg-surface px-5 py-4">
          <dt className="text-sm text-ink-soft">Enough stock</dt>
          <dd className="mt-1 text-2xl font-semibold tabular-nums">{run.statuses.ENOUGH ?? 0}</dd>
        </div>
        <div className="rounded-xl border border-line bg-surface px-5 py-4">
          <dt className="text-sm text-ink-soft">Can’t be worked out</dt>
          <dd className="mt-1 text-2xl font-semibold tabular-nums">{cannot}</dd>
          <dd className="text-sm text-ink-soft">No forecast or no preferred supplier</dd>
        </div>
      </dl>

      {run.canOrder && (run.readyToOrder > 0 || createOrders.isSuccess) && (
        <Card
          title="Ready to order"
          description="Accepted and changed suggestions become draft purchase orders, one for each supplier and warehouse."
          className="mb-6"
        >
          {createOrders.isError && (
            <Alert tone="error" className="mb-3">
              {createOrders.error.message}
            </Alert>
          )}
          {createOrders.isSuccess && (
            <Alert tone="success" className="mb-3">
              Drafted{' '}
              {createOrders.data.orders.map((o, i) => (
                <span key={o.id}>
                  {i > 0 && ', '}
                  <Link to={`/purchase-orders/${o.id}`}>{o.number}</Link> ({o.supplierName}, {o.warehouseCode})
                </span>
              ))}
              . Each needs approval before it is sent.
            </Alert>
          )}
          {run.readyToOrder > 0 && (
            <Button loading={createOrders.isPending} onClick={() => createOrders.mutate()}>
              Create draft orders for {run.readyToOrder} {run.readyToOrder === 1 ? 'suggestion' : 'suggestions'}
            </Button>
          )}
        </Card>
      )}

      {run.suppliers.length > 0 && (
        <Card
          title="By supplier"
          description="Estimated cost at each supplier’s price, after your decisions."
          className="mb-6"
        >
          <ul className="-my-1 divide-y divide-line">
            {run.suppliers.map((s) => (
              <li key={s.supplierId} className="flex flex-wrap items-center justify-between gap-3 py-2.5">
                <button
                  type="button"
                  onClick={() => {
                    setSupplier(supplier === s.supplierId ? '' : s.supplierId)
                    setStatus('ORDER')
                    setPage(0)
                  }}
                  aria-pressed={supplier === s.supplierId}
                  className="cursor-pointer text-left font-medium text-brand underline"
                >
                  {s.supplierName}
                </button>
                <span className="text-sm tabular-nums">
                  {s.items} {s.items === 1 ? 'item' : 'items'} · <strong>{formatMoney(s.value, currency)}</strong>
                </span>
              </li>
            ))}
          </ul>
        </Card>
      )}

      <Card>
        <div className="mb-4 flex flex-wrap items-center justify-between gap-3">
          <div
            role="group"
            aria-label="Show"
            className="inline-flex flex-wrap rounded-lg border border-line p-0.5 text-sm"
          >
            {FILTERS.map(([value, label]) => (
              <button
                key={value}
                type="button"
                aria-pressed={status === value}
                onClick={() => {
                  setStatus(value)
                  setPage(0)
                }}
                className={`cursor-pointer rounded-md px-3 py-1.5 ${status === value ? 'bg-brand/10 font-medium text-brand' : 'text-ink-soft'}`}
              >
                {label}
              </button>
            ))}
          </div>
          <SearchBox
            label="Search products"
            placeholder="Search by SKU or name"
            value={query}
            onChange={(v) => {
              setQuery(v)
              setPage(0)
            }}
          />
        </div>
        {supplier && (
          <p className="mb-3 text-sm">
            Showing one supplier.{' '}
            <button
              type="button"
              onClick={() => setSupplier('')}
              className="cursor-pointer font-medium text-brand underline"
            >
              Show all suppliers
            </button>
          </p>
        )}
        {accept.isError && (
          <Alert tone="error" className="mb-3">
            {accept.error.message}
          </Alert>
        )}
        {rows.isPending && <InlineLoader />}
        {rows.data?.items.length === 0 && <EmptyState icon={ShoppingCart} title="Nothing here" />}
        {rows.data?.items.length > 0 && (
          <>
            <div className="-mx-5 overflow-x-auto" aria-busy={rows.isFetching}>
              <table className="w-full min-w-[52rem] text-sm">
                <caption className="sr-only">Order suggestions</caption>
                <thead className="border-y border-line text-left text-ink-soft">
                  <tr>
                    <th scope="col" className="px-5 py-2 font-medium">
                      Product
                    </th>
                    <th scope="col" className="px-3 py-2 font-medium">
                      Warehouse
                    </th>
                    <th scope="col" className="px-3 py-2 font-medium">
                      Supplier
                    </th>
                    <th scope="col" className="px-3 py-2 text-right font-medium">
                      Position / reorder point
                    </th>
                    <th scope="col" className="px-3 py-2 text-right font-medium">
                      Suggested
                    </th>
                    <th scope="col" className="px-5 py-2 font-medium">
                      Decision
                    </th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-line">
                  {rows.data.items.map((r) => (
                    <tr key={r.id}>
                      <td className="px-5 py-2.5">
                        <Link to={`/reorder/${r.id}`} className="font-medium text-brand underline">
                          {r.productName}
                        </Link>
                        <span className="block font-mono text-xs text-ink-soft">{r.sku}</span>
                      </td>
                      <td className="px-3 py-2.5 font-mono">{r.warehouseCode}</td>
                      <td className="px-3 py-2.5">{r.supplierName ?? <span className="text-ink-soft">None</span>}</td>
                      <td className="px-3 py-2.5 text-right tabular-nums">
                        {formatQuantity(r.position)} /{' '}
                        {r.reorderPoint === null ? '—' : formatQuantity(Number(r.reorderPoint).toFixed(1))}
                      </td>
                      <td className="px-3 py-2.5 text-right tabular-nums">
                        {r.status === 'ORDER' ? (
                          <>
                            <strong>{formatQuantity(r.finalQuantity ?? r.suggestedQuantity)}</strong>{' '}
                            <span className="text-ink-soft">{unitLabel(r.unit)}</span>
                            {r.unitPrice !== null && (
                              <span className="block text-xs text-ink-soft">
                                {formatMoney(
                                  (Number(r.finalQuantity ?? r.suggestedQuantity) * Number(r.unitPrice)).toFixed(2),
                                  currency,
                                )}
                              </span>
                            )}
                          </>
                        ) : (
                          <Badge tone={STATUSES[r.status].tone}>{STATUSES[r.status].label}</Badge>
                        )}
                      </td>
                      <td className="px-5 py-2.5">
                        {r.status === 'ORDER' &&
                          (r.decision === 'PENDING' && run.canDecide ? (
                            <Button
                              variant="secondary"
                              loading={accept.isPending && accept.variables === r.id}
                              onClick={() => accept.mutate(r.id)}
                              aria-label={`Accept ${formatQuantity(r.suggestedQuantity)} of ${r.sku} for ${r.warehouseCode}`}
                            >
                              Accept
                            </Button>
                          ) : (
                            <span className="inline-flex flex-col items-start gap-1">
                              <Badge tone={DECISIONS[r.decision].tone}>{DECISIONS[r.decision].label}</Badge>
                              {r.purchaseOrderNumber && (
                                <Link
                                  to={`/purchase-orders/${r.purchaseOrderId}`}
                                  className="font-mono text-xs text-brand underline"
                                >
                                  {r.purchaseOrderNumber}
                                </Link>
                              )}
                            </span>
                          ))}
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
            <Pagination
              page={page}
              totalPages={rows.data.totalPages}
              totalItems={rows.data.totalItems}
              noun="item"
              onChange={setPage}
            />
          </>
        )}
      </Card>
    </>
  )
}
