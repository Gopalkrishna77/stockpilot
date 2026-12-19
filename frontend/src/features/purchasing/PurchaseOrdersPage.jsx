import { keepPreviousData, useQuery } from '@tanstack/react-query'
import { ClipboardList } from 'lucide-react'
import { useDeferredValue, useState } from 'react'
import { Link, useSearchParams } from 'react-router'

import { NewLink, Pagination, SearchBox } from '../../components/lists.jsx'
import { Alert, Badge, Card, EmptyState, InlineLoader, PageHeader } from '../../components/ui.jsx'
import { api } from '../../lib/api.js'
import { formatDate } from '../../lib/labels.js'
import { formatIsoDate, formatMoney } from '../../lib/money.js'
import { days, FILTERS, STATUSES } from './labels.js'

const PAGE_SIZE = 25

/** Every purchase order, from draft to delivery, with suppliers' lead times. */
export function PurchaseOrdersPage() {
  const [params, setParams] = useSearchParams()
  const status = params.get('status') ?? 'OPEN'
  const supplier = params.get('supplier') ?? ''
  const [query, setQuery] = useState('')
  const [page, setPage] = useState(0)
  const search = useDeferredValue(query.trim())
  const summary = useQuery({
    queryKey: ['purchase-orders', 'summary'],
    queryFn: () => api('/api/v1/purchase-orders/summary'),
  })
  const orders = useQuery({
    queryKey: ['purchase-orders', 'list', { status, supplier, search, page }],
    queryFn: () =>
      api(
        `/api/v1/purchase-orders?${new URLSearchParams({ status, q: search, page, size: PAGE_SIZE, ...(supplier && { supplier }) })}`,
      ),
    placeholderData: keepPreviousData,
  })

  function show(next) {
    const p = new URLSearchParams(params)
    Object.entries(next).forEach(([k, v]) => (v ? p.set(k, v) : p.delete(k)))
    setParams(p, { replace: true })
    setPage(0)
  }

  const s = summary.data
  return (
    <>
      <PageHeader
        title="Purchase orders"
        description="Orders to suppliers: drafted, approved by someone else, sent, then received, in parts if need be."
        actions={s?.canCreate && <NewLink to="/purchase-orders/new">New purchase order</NewLink>}
      />
      {s && (
        <dl className="mb-6 grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
          <Tile label="To approve" value={s.drafts} onClick={() => show({ status: 'DRAFT' })} />
          <Tile label="Approved, not sent" value={s.approved} onClick={() => show({ status: 'APPROVED' })} />
          <Tile
            label="Awaiting delivery"
            value={s.awaiting}
            note={s.late > 0 ? `${s.late} late` : 'None late'}
            late={s.late > 0}
            onClick={() => show({ status: s.late > 0 ? 'LATE' : 'AWAITING' })}
          />
          <div className="rounded-xl border border-line bg-surface px-5 py-4">
            <dt className="text-sm text-ink-soft">Still to arrive</dt>
            <dd className="mt-1 text-2xl font-semibold tabular-nums">{formatMoney(s.openValue, s.currency)}</dd>
            <dd className="text-sm text-ink-soft">Approved and sent orders</dd>
          </div>
        </dl>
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
                onClick={() => show({ status: value === 'OPEN' ? '' : value })}
                className={`cursor-pointer rounded-md px-3 py-1.5 ${status === value ? 'bg-brand/10 font-medium text-brand' : 'text-ink-soft'}`}
              >
                {label}
              </button>
            ))}
          </div>
          <SearchBox
            label="Search orders"
            placeholder="Order number or supplier"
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
              onClick={() => show({ supplier: '' })}
              className="cursor-pointer font-medium text-brand underline"
            >
              Show all suppliers
            </button>
          </p>
        )}
        {orders.isError && <Alert tone="error">{orders.error.message}</Alert>}
        {orders.isPending && <InlineLoader />}
        {orders.data?.items.length === 0 && (
          <EmptyState icon={ClipboardList} title="No purchase orders here">
            Draft one by hand, or create drafts from accepted reorder suggestions on the{' '}
            <Link to="/reorder" className="text-brand underline">
              Reorder
            </Link>{' '}
            page.
          </EmptyState>
        )}
        {orders.data?.items.length > 0 && (
          <>
            <div className="-mx-5 overflow-x-auto" aria-busy={orders.isFetching}>
              <table className="w-full min-w-[46rem] text-sm">
                <caption className="sr-only">Purchase orders</caption>
                <thead className="border-y border-line text-left text-ink-soft">
                  <tr>
                    <th scope="col" className="px-5 py-2 font-medium">
                      Order
                    </th>
                    <th scope="col" className="px-3 py-2 font-medium">
                      Supplier
                    </th>
                    <th scope="col" className="px-3 py-2 font-medium">
                      Deliver to
                    </th>
                    <th scope="col" className="px-3 py-2 font-medium">
                      Status
                    </th>
                    <th scope="col" className="px-3 py-2 font-medium">
                      Expected
                    </th>
                    <th scope="col" className="px-5 py-2 text-right font-medium">
                      Total
                    </th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-line">
                  {orders.data.items.map((o) => (
                    <tr key={o.id}>
                      <td className="px-5 py-2.5">
                        <Link to={`/purchase-orders/${o.id}`} className="font-mono font-medium text-brand underline">
                          {o.number}
                        </Link>
                        <span className="block text-xs text-ink-soft">
                          {formatDate(o.createdAt)} by {o.createdBy}
                        </span>
                      </td>
                      <td className="px-3 py-2.5">{o.supplierName}</td>
                      <td className="px-3 py-2.5 font-mono">{o.warehouseCode}</td>
                      <td className="px-3 py-2.5">
                        <span className="inline-flex flex-wrap gap-1.5">
                          <Badge tone={STATUSES[o.status].tone}>{STATUSES[o.status].label}</Badge>
                          {o.late && <Badge tone="bad">Late</Badge>}
                        </span>
                      </td>
                      <td className="px-3 py-2.5 tabular-nums">{formatIsoDate(o.expectedOn)}</td>
                      <td className="px-5 py-2.5 text-right tabular-nums">
                        {formatMoney(o.total, o.currency)}
                        <span className="block text-xs text-ink-soft">
                          {o.lines} {o.lines === 1 ? 'line' : 'lines'}
                        </span>
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
            <Pagination
              page={orders.data.page}
              totalPages={orders.data.totalPages}
              totalItems={orders.data.totalItems}
              noun="order"
              onChange={setPage}
            />
          </>
        )}
      </Card>
      <LeadTimes />
    </>
  )
}

function Tile({ label, value, note, late = false, onClick }) {
  return (
    <div className="rounded-xl border border-line bg-surface px-5 py-4">
      <dt className="text-sm text-ink-soft">{label}</dt>
      <dd className="mt-1 text-2xl font-semibold tabular-nums">
        <button type="button" onClick={onClick} className="cursor-pointer underline-offset-4 hover:underline">
          {value}
          <span className="sr-only"> – show them</span>
        </button>
      </dd>
      {note && <dd className={`text-sm ${late ? 'font-medium text-bad' : 'text-ink-soft'}`}>{note}</dd>}
    </div>
  )
}

/** Expected against actual lead time, for suppliers that have delivered. */
export function LeadTimes({ supplierId, compact = false }) {
  const leadTimes = useQuery({
    queryKey: ['purchase-orders', 'lead-times', supplierId ?? 'all'],
    queryFn: () => api(`/api/v1/purchase-orders/lead-times${supplierId ? `?supplier=${supplierId}` : ''}`),
  })
  if (!leadTimes.data || (compact && leadTimes.data.length === 0)) return null
  return (
    <Card
      title="Lead times"
      description="Days from sending an order to its first delivery, against what the supplier’s terms say."
      className="mt-6"
    >
      {leadTimes.data.length === 0 ? (
        <p className="text-sm text-ink-soft">Nothing has been delivered against a purchase order yet.</p>
      ) : (
        <div className="-mx-5 overflow-x-auto">
          <table className="w-full min-w-[36rem] text-sm">
            <caption className="sr-only">Lead times by supplier</caption>
            <thead className="border-y border-line text-left text-ink-soft">
              <tr>
                <th scope="col" className="px-5 py-2 font-medium">
                  Supplier
                </th>
                <th scope="col" className="px-3 py-2 text-right font-medium">
                  Expected
                </th>
                <th scope="col" className="px-3 py-2 text-right font-medium">
                  Average actual
                </th>
                <th scope="col" className="px-3 py-2 text-right font-medium">
                  Last order
                </th>
                <th scope="col" className="px-5 py-2 text-right font-medium">
                  On time
                </th>
              </tr>
            </thead>
            <tbody className="divide-y divide-line">
              {leadTimes.data.map((l) => {
                const slower = Number(l.averageDays) > l.expectedDays
                return (
                  <tr key={l.supplierId}>
                    <td className="px-5 py-2.5">
                      <Link to={`/suppliers/${l.supplierId}`} className="font-medium text-brand underline">
                        {l.supplierName}
                      </Link>
                    </td>
                    <td className="px-3 py-2.5 text-right tabular-nums">{days(l.expectedDays)}</td>
                    <td className="px-3 py-2.5 text-right tabular-nums">
                      <span className={slower ? 'font-medium text-bad' : ''}>{days(Number(l.averageDays))}</span>
                      {slower && <span className="block text-xs text-ink-soft">slower than expected</span>}
                    </td>
                    <td className="px-3 py-2.5 text-right tabular-nums">
                      {l.lastDays === null ? '—' : days(l.lastDays)}
                    </td>
                    <td className="px-5 py-2.5 text-right tabular-nums">
                      {l.onTime} of {l.orders}
                    </td>
                  </tr>
                )
              })}
            </tbody>
          </table>
        </div>
      )}
    </Card>
  )
}
