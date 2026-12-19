import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import { Link, useParams } from 'react-router'

import { BackLink } from '../../components/lists.jsx'
import { Alert, Badge, Button, Card, InlineLoader, PageHeader, TextField } from '../../components/ui.jsx'
import { api, ApiError } from '../../lib/api.js'
import { formatDateTime } from '../../lib/labels.js'
import { formatMoney } from '../../lib/money.js'
import { useOrganization } from '../../lib/reference.js'
import { formatQuantity, quantityError, unitLabel } from '../../lib/units.js'
import { DECISIONS, STATUSES, servicePercent } from './labels.js'

/** One suggestion: how it was worked out, and what was decided. */
export function RecommendationPage() {
  const { id } = useParams()
  const r = useQuery({
    queryKey: ['reorder', 'one', id],
    queryFn: () => api(`/api/v1/replenishment/recommendations/${id}`),
  })
  const organization = useOrganization()
  const currency = organization.data?.profile.defaultCurrency ?? 'USD'
  return (
    <>
      <BackLink to="/reorder">Reorder</BackLink>
      {r.isPending ? (
        <InlineLoader />
      ) : r.isError ? (
        <>
          <PageHeader title="Suggestion" />
          <Alert tone="error">{r.error.status === 404 ? 'This suggestion doesn’t exist.' : r.error.message}</Alert>
        </>
      ) : (
        <Detail r={r.data} currency={currency} />
      )}
    </>
  )
}

function Detail({ r, currency }) {
  const unit = unitLabel(r.unit)
  const quantity = r.finalQuantity ?? r.suggestedQuantity
  return (
    <>
      <PageHeader
        title={r.productName}
        description={
          <span className="inline-flex flex-wrap items-center gap-2">
            <span className="font-mono">{r.sku}</span> · {r.warehouseName} ({r.warehouseCode})
            {r.supplierName && <> · from {r.supplierName}</>}
            <Badge tone={STATUSES[r.status].tone}>{STATUSES[r.status].label}</Badge>
            {r.status === 'ORDER' && <Badge tone={DECISIONS[r.decision].tone}>{DECISIONS[r.decision].label}</Badge>}
          </span>
        }
        actions={
          <div className="flex flex-wrap gap-4 text-sm font-medium">
            {r.forecastSeriesId && (
              <Link to={`/forecasts/series/${r.forecastSeriesId}`} className="text-brand underline">
                Its forecast
              </Link>
            )}
            <Link to={`/products/${r.productId}`} className="text-brand underline">
              Product and stock
            </Link>
          </div>
        }
      />
      {!r.latest && (
        <Alert className="mb-6">
          A newer calculation has replaced this one, so it can no longer be changed.{' '}
          <Link to="/reorder">See the latest</Link>.
        </Alert>
      )}
      {r.note && <Alert className="mb-6">{r.note}</Alert>}
      {r.purchaseOrderNumber && (
        <Alert tone="success" className="mb-6">
          On purchase order <Link to={`/purchase-orders/${r.purchaseOrderId}`}>{r.purchaseOrderNumber}</Link>.
        </Alert>
      )}

      {r.status === 'ORDER' && (
        <div className="mb-6 rounded-xl border border-line bg-surface px-5 py-4">
          <p className="text-sm text-ink-soft">
            {r.decision === 'OVERRIDDEN' ? 'To order (changed)' : 'Suggested order'}
          </p>
          <p className="mt-1 text-3xl font-semibold tabular-nums">
            {formatQuantity(quantity)} {unit}
          </p>
          {r.unitPrice !== null && (
            <p className="text-sm text-ink-soft">
              about {formatMoney((Number(quantity) * Number(r.unitPrice)).toFixed(2), currency)} at{' '}
              {formatMoney(r.unitPrice, currency)} each
              {r.decision === 'OVERRIDDEN' && ` · suggested ${formatQuantity(r.suggestedQuantity)} ${unit}`}
            </p>
          )}
        </div>
      )}

      <Card title="How it was worked out" description="Every figure, as it was at the time of the calculation.">
        <ol className="space-y-3">
          {r.steps.map((s, i) => (
            <li key={i} className="grid gap-1 sm:grid-cols-[10rem_minmax(0,1fr)] sm:gap-4">
              <span className="font-medium">
                <span className="mr-2 text-ink-soft tabular-nums">{i + 1}.</span>
                {s.label}
              </span>
              <span className="tabular-nums">{s.detail}</span>
            </li>
          ))}
        </ol>
        <dl className="mt-6 grid gap-x-6 gap-y-2 border-t border-line pt-4 text-sm sm:grid-cols-3">
          <Fact label="Service level" value={servicePercent(r.serviceLevel)} />
          <Fact label="Review period" value={r.reviewPeriodDays ? `${r.reviewPeriodDays} days` : '—'} />
          <Fact label="Lead time" value={r.leadTimeDays !== null ? `${r.leadTimeDays} days` : '—'} />
          <Fact label="Minimum order" value={r.minOrderQty ? `${formatQuantity(r.minOrderQty)} ${unit}` : '—'} />
          <Fact label="Order multiple" value={r.orderMultiple ? formatQuantity(r.orderMultiple) : '—'} />
          <Fact
            label="Past forecast error (σ)"
            value={r.sigmaWeekly ? `${Number(r.sigmaWeekly).toFixed(2)} a week` : '—'}
          />
        </dl>
      </Card>

      {r.status === 'ORDER' && <Decision r={r} />}
    </>
  )
}

function Fact({ label, value }) {
  return (
    <div className="flex justify-between gap-3 sm:block">
      <dt className="text-ink-soft">{label}</dt>
      <dd className="tabular-nums">{value}</dd>
    </div>
  )
}

function Decision({ r }) {
  const queryClient = useQueryClient()
  const [changing, setChanging] = useState(false)
  const [quantity, setQuantity] = useState('')
  const [reason, setReason] = useState('')
  const [errors, setErrors] = useState({})
  const decide = useMutation({
    mutationFn: (body) => api(`/api/v1/replenishment/recommendations/${r.id}/decision`, { method: 'POST', body }),
    onSuccess: (result) => {
      queryClient.setQueryData(['reorder', 'one', r.id], result)
      queryClient.invalidateQueries({ queryKey: ['reorder'] })
      setChanging(false)
      setErrors({})
    },
    onError: (error) => {
      if (error instanceof ApiError && error.fieldErrors.length > 0) {
        setErrors(Object.fromEntries(error.fieldErrors.map((f) => [f.field, f.message])))
      }
    },
  })
  const unit = unitLabel(r.unit)

  function change(e) {
    e.preventDefault()
    const found = {}
    const message = quantity.trim() === '0' ? null : quantityError(quantity, r.unit)
    if (message) found.quantity = message
    if (!reason.trim()) found.reason = 'Say why you are changing the suggestion. It is kept with the original figures.'
    setErrors(found)
    if (Object.keys(found).length === 0) {
      decide.mutate({ decision: 'OVERRIDDEN', quantity: quantity.trim(), reason })
    }
  }

  return (
    <Card title="Decision" className="mt-6">
      {r.decision !== 'PENDING' && (
        <p className="mb-4 text-sm">
          <strong>{DECISIONS[r.decision].label}</strong> by {r.decidedBy}, {formatDateTime(r.decidedAt)}
          {r.decision === 'OVERRIDDEN' &&
            `: ${formatQuantity(r.finalQuantity)} ${unit} instead of ${formatQuantity(r.suggestedQuantity)}`}
          {r.decisionReason && <span className="block text-ink-soft">“{r.decisionReason}”</span>}
        </p>
      )}
      {!r.canDecide ? (
        <p className="text-sm text-ink-soft">
          {r.purchaseOrderNumber
            ? `This suggestion is on purchase order ${r.purchaseOrderNumber}. Change the order instead.`
            : r.latest
              ? 'Buyers, demand planners and the owner can decide on suggestions.'
              : 'This calculation has been replaced.'}
        </p>
      ) : changing ? (
        <form onSubmit={change} noValidate className="grid gap-4 sm:grid-cols-2">
          <TextField
            label={`Quantity to order (${unit})`}
            inputMode="decimal"
            value={quantity}
            error={errors.quantity}
            onChange={(e) => setQuantity(e.target.value)}
          />
          <TextField
            label="Why?"
            hint="For example a promotion, a known event or limited shelf space"
            value={reason}
            maxLength={500}
            error={errors.reason}
            onChange={(e) => setReason(e.target.value)}
          />
          <div className="flex flex-wrap gap-3 sm:col-span-2">
            <Button type="submit" loading={decide.isPending}>
              Save the change
            </Button>
            <Button variant="ghost" onClick={() => setChanging(false)}>
              Cancel
            </Button>
          </div>
        </form>
      ) : (
        <div className="flex flex-wrap gap-3">
          {r.decision !== 'ACCEPTED' && (
            <Button
              loading={decide.isPending && decide.variables?.decision === 'ACCEPTED'}
              onClick={() => decide.mutate({ decision: 'ACCEPTED' })}
            >
              Accept {formatQuantity(r.suggestedQuantity)} {unit}
            </Button>
          )}
          <Button
            variant="secondary"
            onClick={() => {
              setQuantity(formatQuantity(r.finalQuantity ?? r.suggestedQuantity).replaceAll(',', ''))
              setChanging(true)
            }}
          >
            Change quantity…
          </Button>
          {r.decision !== 'DISMISSED' && (
            <Button variant="secondary" onClick={() => decide.mutate({ decision: 'DISMISSED' })}>
              Dismiss
            </Button>
          )}
          {r.decision !== 'PENDING' && (
            <Button variant="ghost" onClick={() => decide.mutate({ decision: 'PENDING' })}>
              Undo decision
            </Button>
          )}
        </div>
      )}
      {decide.isError && !Object.keys(errors).length && (
        <Alert tone="error" className="mt-3">
          {decide.error.message}
        </Alert>
      )}
    </Card>
  )
}
