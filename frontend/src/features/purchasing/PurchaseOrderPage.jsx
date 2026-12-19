import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Printer } from 'lucide-react'
import { useState } from 'react'
import { Link, useParams } from 'react-router'

import { BackLink } from '../../components/lists.jsx'
import { Alert, Badge, Button, Card, InlineLoader, PageHeader, TextField } from '../../components/ui.jsx'
import { api, ApiError } from '../../lib/api.js'
import { formatDateTime } from '../../lib/labels.js'
import { formatIsoDate, formatMoney } from '../../lib/money.js'
import { formatQuantity, quantityError, unitLabel } from '../../lib/units.js'
import { newKey } from '../stock/labels.js'
import { days, OVER_RECEIPT_ALLOWANCE, STATUSES } from './labels.js'

/** One purchase order: what was ordered, what has arrived, and the next step. */
export function PurchaseOrderPage() {
  const { id } = useParams()
  const order = useQuery({
    queryKey: ['purchase-orders', 'one', id],
    queryFn: () => api(`/api/v1/purchase-orders/${id}`),
  })
  return (
    <>
      <div className="print:hidden">
        <BackLink to="/purchase-orders">Purchase orders</BackLink>
      </div>
      {order.isPending ? (
        <InlineLoader />
      ) : order.isError ? (
        <>
          <PageHeader title="Purchase order" />
          <Alert tone="error">
            {order.error.status === 404 ? 'This purchase order doesn’t exist.' : order.error.message}
          </Alert>
        </>
      ) : (
        <Detail o={order.data} />
      )}
    </>
  )
}

/** Saves a changed order into the cache, and refreshes everything it affects. */
function useOrderAction(o, path) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (body) => api(`/api/v1/purchase-orders/${o.id}/${path}`, { method: 'POST', body: body ?? {} }),
    onSuccess: (result) => {
      queryClient.setQueryData(['purchase-orders', 'one', o.id], result)
      queryClient.invalidateQueries({ queryKey: ['purchase-orders'] })
      queryClient.invalidateQueries({ queryKey: ['reorder'] })
      queryClient.invalidateQueries({ queryKey: ['stock'] })
    },
  })
}

function Detail({ o }) {
  const status = STATUSES[o.status]
  const onTime = o.actualLeadTimeDays !== null && o.actualLeadTimeDays <= o.leadTimeDays
  return (
    <>
      <PageHeader
        title={o.number}
        description={
          <span className="inline-flex flex-wrap items-center gap-2">
            {o.supplierName} · deliver to {o.warehouseName} ({o.warehouseCode})
            <Badge tone={status.tone}>{status.label}</Badge>
            {o.late && <Badge tone="bad">Late</Badge>}
          </span>
        }
        actions={
          <div className="flex flex-wrap items-center gap-3 print:hidden">
            {o.canEdit && (
              <Link to={`/purchase-orders/${o.id}/edit`} className="text-sm font-medium text-brand underline">
                Edit draft
              </Link>
            )}
            <Button variant="secondary" onClick={() => window.print()}>
              <Printer aria-hidden="true" className="size-4" />
              Print
            </Button>
          </div>
        }
      />
      {o.late && (
        <Alert tone="error" className="mb-6">
          Expected on {formatIsoDate(o.expectedOn)} and not complete yet. Contact {o.supplierName}
          {o.supplierPhone ? ` on ${o.supplierPhone}` : ''}.
        </Alert>
      )}

      <Card title="Order details" className="mb-6">
        <dl className="grid gap-x-6 gap-y-4 text-sm sm:grid-cols-2 lg:grid-cols-3">
          <Fact label="Supplier">
            <Link to={`/suppliers/${o.supplierId}`} className="text-brand underline">
              {o.supplierName}
            </Link>
            {o.supplierEmail && <span className="block text-ink-soft">{o.supplierEmail}</span>}
            {o.supplierPhone && <span className="block text-ink-soft">{o.supplierPhone}</span>}
          </Fact>
          <Fact label="Deliver to">
            {o.warehouseName} <span className="font-mono">({o.warehouseCode})</span>
          </Fact>
          <Fact label="Expected">
            {o.expectedOn ? formatIsoDate(o.expectedOn) : `About ${days(o.leadTimeDays)} after it is sent`}
          </Fact>
          <Fact label="Drafted">
            <Who p={o.created} />
          </Fact>
          <Fact label="Approved">{o.approved ? <Who p={o.approved} /> : 'Not yet'}</Fact>
          <Fact label="Sent">
            {o.sent ? (
              <>
                <Who p={o.sent} />
                {o.sentVia && <span className="block text-ink-soft">{o.sentVia}</span>}
              </>
            ) : (
              'Not yet'
            )}
          </Fact>
          <Fact label="Lead time">
            Expected {days(o.leadTimeDays)}
            {o.actualLeadTimeDays !== null && (
              <span className="block">
                First delivery after {days(o.actualLeadTimeDays)}{' '}
                <Badge tone={onTime ? 'good' : 'bad'}>{onTime ? 'On time' : 'Late'}</Badge>
              </span>
            )}
          </Fact>
          {o.closed && (
            <Fact label={o.status === 'RECEIVED' ? 'Completed' : o.status === 'CANCELLED' ? 'Cancelled' : 'Closed'}>
              <Who p={o.closed} />
              {o.closeReason && <span className="block text-ink-soft">“{o.closeReason}”</span>}
            </Fact>
          )}
          {o.note && (
            <Fact label="Note" wide>
              {o.note}
            </Fact>
          )}
        </dl>
      </Card>

      <Card title="Lines" className="mb-6">
        <div className="-mx-5 -my-4 overflow-x-auto">
          <table className="w-full min-w-[46rem] text-sm">
            <caption className="sr-only">Lines of {o.number}</caption>
            <thead className="border-b border-line text-left text-ink-soft">
              <tr>
                <th scope="col" className="px-5 py-2 font-medium">
                  Product
                </th>
                <th scope="col" className="px-3 py-2 text-right font-medium">
                  Ordered
                </th>
                <th scope="col" className="px-3 py-2 text-right font-medium">
                  Received
                </th>
                <th scope="col" className="px-3 py-2 text-right font-medium">
                  Still due
                </th>
                <th scope="col" className="px-3 py-2 text-right font-medium">
                  Price
                </th>
                <th scope="col" className="px-5 py-2 text-right font-medium">
                  Total
                </th>
              </tr>
            </thead>
            <tbody className="divide-y divide-line">
              {o.lines.map((l) => (
                <tr key={l.id}>
                  <td className="px-5 py-2.5">
                    <Link to={`/products/${l.productId}`} className="font-medium text-brand underline">
                      {l.productName}
                    </Link>
                    <span className="block font-mono text-xs text-ink-soft">
                      {l.sku}
                      {l.supplierSku && ` · supplier’s code ${l.supplierSku}`}
                    </span>
                    {l.recommendationId && (
                      <Link to={`/reorder/${l.recommendationId}`} className="text-xs text-brand underline print:hidden">
                        From a reorder suggestion
                      </Link>
                    )}
                  </td>
                  <td className="px-3 py-2.5 text-right tabular-nums">
                    {formatQuantity(l.quantity)} <span className="text-ink-soft">{unitLabel(l.unit)}</span>
                  </td>
                  <td className="px-3 py-2.5 text-right tabular-nums">{formatQuantity(l.received)}</td>
                  <td className="px-3 py-2.5 text-right tabular-nums">{formatQuantity(l.open)}</td>
                  <td className="px-3 py-2.5 text-right tabular-nums">{formatMoney(l.unitPrice, o.currency)}</td>
                  <td className="px-5 py-2.5 text-right tabular-nums">{formatMoney(l.total, o.currency)}</td>
                </tr>
              ))}
            </tbody>
            <tfoot className="border-t border-line">
              <tr>
                <th scope="row" colSpan={5} className="px-3 py-2.5 text-right font-medium">
                  Order total
                </th>
                <td className="px-5 py-2.5 text-right font-semibold tabular-nums">
                  {formatMoney(o.total, o.currency)}
                </td>
              </tr>
              {Number(o.receivedValue) > 0 && (
                <tr>
                  <th scope="row" colSpan={5} className="px-3 pb-2.5 text-right font-normal text-ink-soft">
                    Received so far
                  </th>
                  <td className="px-5 pb-2.5 text-right tabular-nums text-ink-soft">
                    {formatMoney(o.receivedValue, o.currency)}
                  </td>
                </tr>
              )}
            </tfoot>
          </table>
        </div>
      </Card>

      <div className="print:hidden">
        <NextStep o={o} />
        {o.canReceive && <ReceiveForm o={o} />}
      </div>
      {o.receipts.length > 0 && <Receipts o={o} />}
    </>
  )
}

function Fact({ label, wide = false, children }) {
  return (
    <div className={wide ? 'sm:col-span-2 lg:col-span-3' : ''}>
      <dt className="text-ink-soft">{label}</dt>
      <dd className="mt-0.5">{children}</dd>
    </div>
  )
}

function Who({ p }) {
  return (
    <>
      {p.name}
      <span className="block text-ink-soft">{formatDateTime(p.at)}</span>
    </>
  )
}

/** The actions open to this person at this stage. */
function NextStep({ o }) {
  const approve = useOrderAction(o, 'approve')
  const reopen = useOrderAction(o, 'reopen')
  const send = useOrderAction(o, 'send')
  const [sentVia, setSentVia] = useState('')
  const [ending, setEnding] = useState(null)
  const anything = o.canApprove || o.canReopen || o.canSend || o.canCancel || o.canClose || o.approvalNote
  if (!anything) return null
  const error = approve.error ?? reopen.error ?? send.error

  return (
    <Card title="Next step" className="mb-6">
      {error && (
        <Alert tone="error" className="mb-4">
          {error.message}
        </Alert>
      )}
      {o.approvalNote && <p className="mb-4 text-sm text-ink-soft">{o.approvalNote}</p>}
      {o.canSend && (
        <form
          onSubmit={(e) => {
            e.preventDefault()
            send.mutate({ sentVia })
          }}
          className="mb-4 flex flex-wrap items-end gap-3"
        >
          <TextField
            label="How was it sent? (optional)"
            hint="For example by email, phone or the supplier’s portal"
            value={sentVia}
            maxLength={100}
            onChange={(e) => setSentVia(e.target.value)}
            className="min-w-64 flex-1"
          />
          <Button type="submit" loading={send.isPending}>
            Mark as sent
          </Button>
        </form>
      )}
      <div className="flex flex-wrap gap-3">
        {o.canApprove && (
          <Button loading={approve.isPending} onClick={() => approve.mutate()}>
            Approve
          </Button>
        )}
        {o.canReopen && (
          <Button variant="secondary" loading={reopen.isPending} onClick={() => reopen.mutate()}>
            Back to draft
          </Button>
        )}
        {o.canCancel && ending === null && (
          <Button variant="secondary" onClick={() => setEnding('cancel')}>
            Cancel order…
          </Button>
        )}
        {o.canClose && ending === null && (
          <Button variant="secondary" onClick={() => setEnding('close')}>
            Close without the rest…
          </Button>
        )}
      </div>
      {ending && <EndForm o={o} kind={ending} onDone={() => setEnding(null)} />}
    </Card>
  )
}

/** Cancelling or closing short, each with a reason that stays with the order. */
function EndForm({ o, kind, onDone }) {
  const action = useOrderAction(o, kind)
  const [reason, setReason] = useState('')
  const [error, setError] = useState(null)
  const cancel = kind === 'cancel'
  return (
    <form
      noValidate
      onSubmit={(e) => {
        e.preventDefault()
        if (!reason.trim()) {
          setError('Say why. It is kept with the order.')
          return
        }
        action.mutate({ reason }, { onSuccess: onDone })
      }}
      className="mt-4 grid gap-3 border-t border-line pt-4"
    >
      <p className="text-sm">
        {cancel
          ? 'Nothing more is expected from this order, and any reorder suggestions on it can be ordered again.'
          : 'What has arrived stays in stock; the rest is no longer expected.'}
      </p>
      {action.isError && !(action.error instanceof ApiError && action.error.fieldErrors.length > 0) && (
        <Alert tone="error">{action.error.message}</Alert>
      )}
      <TextField
        label="Why?"
        value={reason}
        maxLength={500}
        error={error ?? action.error?.fieldErrors?.[0]?.message}
        onChange={(e) => setReason(e.target.value)}
      />
      <div className="flex flex-wrap gap-3">
        <Button type="submit" loading={action.isPending}>
          {cancel ? 'Cancel the order' : 'Close the order'}
        </Button>
        <Button variant="ghost" onClick={onDone}>
          Keep it open
        </Button>
      </div>
    </form>
  )
}

/** What arrived in one delivery. Each line starts at the quantity still due. */
function ReceiveForm({ o }) {
  const receive = useOrderAction(o, 'receipts')
  const [key, setKey] = useState(newKey)
  const [quantities, setQuantities] = useState(() =>
    Object.fromEntries(o.lines.map((l) => [l.id, formatQuantity(l.open).replaceAll(',', '')])),
  )
  const [deliveryNote, setDeliveryNote] = useState('')
  const [errors, setErrors] = useState({})
  const [done, setDone] = useState(false)

  function check(line, text) {
    const value = text.trim()
    if (value === '' || Number(value) === 0) return null
    const message = quantityError(value, line.unit)
    if (message) return message
    const after = Number(line.received) + Number(value)
    if (after > Number(line.quantity) * OVER_RECEIPT_ALLOWANCE + 1e-9) {
      return `That makes ${formatQuantity(after)} of ${formatQuantity(line.quantity)} ordered. Up to 10% more can be received; raise a new order for the rest.`
    }
    return null
  }

  function submit(e) {
    e.preventDefault()
    const found = {}
    o.lines.forEach((l) => {
      const message = check(l, quantities[l.id] ?? '')
      if (message) found[l.id] = message
    })
    const any = o.lines.some((l) => Number((quantities[l.id] ?? '').trim() || 0) > 0)
    if (!any && Object.keys(found).length === 0) found.form = 'Enter the quantity that arrived on at least one line.'
    setErrors(found)
    if (Object.keys(found).length > 0) return
    receive.mutate(
      {
        lines: o.lines.map((l) => ({ lineId: l.id, quantity: (quantities[l.id] ?? '').trim() || '0' })),
        deliveryNote,
        idempotencyKey: key,
      },
      {
        onSuccess: (result) => {
          setKey(newKey())
          setDeliveryNote('')
          setQuantities(Object.fromEntries(result.lines.map((l) => [l.id, formatQuantity(l.open).replaceAll(',', '')])))
          setDone(true)
        },
        onError: (error) => {
          if (error instanceof ApiError) {
            setErrors(
              Object.fromEntries(
                error.fieldErrors.map((f) => {
                  const index = Number(/lines\[(\d+)]/.exec(f.field)?.[1])
                  return [Number.isNaN(index) ? f.field : o.lines[index]?.id, f.message]
                }),
              ),
            )
          }
        },
      },
    )
  }

  return (
    <Card
      title="Receive goods"
      description={`Count what arrived at ${o.warehouseName}. Stock and average cost update at the order’s prices.`}
      className="mb-6"
    >
      <form noValidate onSubmit={submit} className="grid gap-4">
        {done && !receive.isPending && <Alert tone="success">Delivery recorded.</Alert>}
        {receive.isError && !(receive.error instanceof ApiError && receive.error.fieldErrors.length > 0) && (
          <Alert tone="error">{receive.error.message}</Alert>
        )}
        {errors.form && <Alert tone="error">{errors.form}</Alert>}
        <ul className="grid gap-4">
          {o.lines.map((l) => {
            const text = quantities[l.id] ?? ''
            const over = Number(l.received) + Number(text || 0) - Number(l.quantity)
            return (
              <li key={l.id} className="grid gap-x-4 sm:grid-cols-[minmax(0,1fr)_12rem] sm:items-start">
                <div className="pt-1 text-sm">
                  <span className="font-medium">{l.productName}</span>
                  <span className="block text-ink-soft">
                    <span className="font-mono">{l.sku}</span> · {formatQuantity(l.received)} of{' '}
                    {formatQuantity(l.quantity)} {unitLabel(l.unit)} received
                  </span>
                </div>
                <TextField
                  label={`${l.sku} arrived (${unitLabel(l.unit)})`}
                  inputMode="decimal"
                  value={text}
                  error={errors[l.id]}
                  hint={
                    !errors[l.id] && over > 0 && !check(l, text)
                      ? `${formatQuantity(over)} more than ordered, within the 10% allowed`
                      : undefined
                  }
                  onChange={(e) => {
                    setQuantities({ ...quantities, [l.id]: e.target.value })
                    setErrors({ ...errors, [l.id]: undefined, form: undefined })
                  }}
                />
              </li>
            )
          })}
        </ul>
        <TextField
          label="Delivery note number (optional)"
          value={deliveryNote}
          maxLength={40}
          onChange={(e) => setDeliveryNote(e.target.value)}
          className="sm:max-w-xs"
        />
        <div>
          <Button type="submit" loading={receive.isPending}>
            Record delivery
          </Button>
        </div>
      </form>
    </Card>
  )
}

function Receipts({ o }) {
  const units = Object.fromEntries(o.lines.map((l) => [l.id, unitLabel(l.unit)]))
  return (
    <Card title="Deliveries" description="Each one posted a receipt to the stock ledger.">
      <ol className="-my-1 divide-y divide-line">
        {o.receipts.map((r) => (
          <li key={r.id} className="py-3 text-sm">
            <p>
              <strong>{formatDateTime(r.receivedAt)}</strong> by {r.receivedBy}
              {r.deliveryNote && <span className="text-ink-soft"> · delivery note {r.deliveryNote}</span>}
            </p>
            <p className="mt-1 text-ink-soft">
              {r.lines.map((l) => `${l.sku} ${formatQuantity(l.quantity)} ${units[l.lineId]}`).join(', ')}
            </p>
          </li>
        ))}
      </ol>
    </Card>
  )
}
