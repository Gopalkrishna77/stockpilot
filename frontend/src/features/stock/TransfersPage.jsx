import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { ArrowRight, Truck } from 'lucide-react'
import { useState } from 'react'
import { Link } from 'react-router'

import { ProductPicker } from '../../components/ProductPicker.jsx'
import {
  Alert,
  Badge,
  Button,
  Card,
  EmptyState,
  InlineLoader,
  PageHeader,
  SelectField,
  TextField,
} from '../../components/ui.jsx'
import { api, ApiError } from '../../lib/api.js'
import { formatDateTime } from '../../lib/labels.js'
import { formatQuantity, quantityError, unitLabel } from '../../lib/units.js'
import { can, useMe } from '../auth/session.js'
import { newKey } from './labels.js'
import { StockTabs } from './StockTabs.jsx'

const STATUSES = [
  ['IN_TRANSIT', 'In transit'],
  ['RECEIVED', 'Received'],
  ['CANCELLED', 'Cancelled'],
]

/** Moving stock between warehouses: it leaves one at once and arrives in the other when confirmed. */
export function TransfersPage() {
  const { data: me } = useMe()
  const [status, setStatus] = useState('IN_TRANSIT')
  const [adding, setAdding] = useState(false)
  const editable = can(me, 'RECORD_MOVEMENTS')
  const transfers = useQuery({
    queryKey: ['stock', 'transfers', status],
    queryFn: () => api(`/api/v1/inventory/transfers?status=${status}`),
  })

  return (
    <>
      <PageHeader
        title="Stock"
        description="Goods on their way between warehouses count as in transit until the receiving warehouse confirms them."
        actions={editable && !adding && <Button onClick={() => setAdding(true)}>New transfer</Button>}
      />
      <StockTabs />
      {adding && <NewTransfer onDone={() => setAdding(false)} />}
      <Card className={adding ? 'mt-6' : ''}>
        <div role="group" aria-label="Show" className="mb-4 inline-flex rounded-lg border border-line p-0.5 text-sm">
          {STATUSES.map(([value, label]) => (
            <button
              key={value}
              type="button"
              aria-pressed={status === value}
              onClick={() => setStatus(value)}
              className={`cursor-pointer rounded-md px-3 py-1.5 ${status === value ? 'bg-brand/10 font-medium text-brand' : 'text-ink-soft'}`}
            >
              {label}
            </button>
          ))}
        </div>
        {transfers.isPending && <InlineLoader />}
        {transfers.isError && <Alert tone="error">{transfers.error.message}</Alert>}
        {transfers.data?.length === 0 && (
          <EmptyState icon={Truck} title={status === 'IN_TRANSIT' ? 'Nothing in transit' : 'None yet'} />
        )}
        {transfers.data?.length > 0 && (
          <ul className="-mx-5 divide-y divide-line border-y border-line">
            {transfers.data.map((t) => (
              <TransferRow key={t.id} transfer={t} editable={editable} />
            ))}
          </ul>
        )}
      </Card>
    </>
  )
}

function TransferRow({ transfer: t, editable }) {
  const queryClient = useQueryClient()
  const act = useMutation({
    mutationFn: (action) => api(`/api/v1/inventory/transfers/${t.id}/${action}`, { method: 'POST' }),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ['stock'] }),
  })
  return (
    <li className="flex flex-wrap items-center justify-between gap-3 px-5 py-3">
      <div className="min-w-0">
        <p className="flex flex-wrap items-center gap-2">
          <Link to={`/products/${t.productId}`} className="font-medium text-brand underline">
            {t.productName}
          </Link>
          <span className="font-mono text-xs text-ink-soft">{t.sku}</span>
          {t.status === 'CANCELLED' && <Badge>Cancelled</Badge>}
          {t.status === 'RECEIVED' && <Badge tone="good">Received</Badge>}
        </p>
        <p className="mt-0.5 flex flex-wrap items-center gap-1.5 text-sm">
          <strong className="tabular-nums">
            {formatQuantity(t.quantity)} {unitLabel(t.unit)}
          </strong>
          <span className="font-mono">{t.fromCode}</span>
          <ArrowRight aria-label="to" className="size-4" />
          <span className="font-mono">{t.toCode}</span>
          <span className="text-ink-soft">
            · {[t.reference, `${t.createdBy}, ${formatDateTime(t.createdAt)}`].filter(Boolean).join(' · ')}
          </span>
        </p>
      </div>
      {editable && t.status === 'IN_TRANSIT' && (
        <div className="flex gap-2">
          <Button
            loading={act.isPending && act.variables === 'receive'}
            onClick={() => act.mutate('receive')}
            aria-label={`Confirm ${t.sku} arrived in ${t.toCode}`}
          >
            Confirm arrival
          </Button>
          <Button
            variant="secondary"
            loading={act.isPending && act.variables === 'cancel'}
            onClick={() => act.mutate('cancel')}
            aria-label={`Cancel the transfer of ${t.sku}`}
          >
            Cancel
          </Button>
        </div>
      )}
      {act.isError && (
        <Alert tone="error" className="w-full">
          {act.error.message}
        </Alert>
      )}
    </li>
  )
}

function NewTransfer({ onDone }) {
  const queryClient = useQueryClient()
  const warehouses = useQuery({ queryKey: ['warehouses'], queryFn: () => api('/api/v1/warehouses') })
  const [product, setProduct] = useState(null)
  const [from, setFrom] = useState('')
  const [to, setTo] = useState('')
  const [quantity, setQuantity] = useState('')
  const [reference, setReference] = useState('')
  const [key] = useState(newKey)
  const [errors, setErrors] = useState({})
  const [formError, setFormError] = useState(null)
  const [saving, setSaving] = useState(false)
  const active = warehouses.data?.filter((w) => !w.archived) ?? []

  async function submit(e) {
    e.preventDefault()
    const found = {}
    if (!product) found.productId = 'Choose a product.'
    if (!from) found.fromWarehouseId = 'Choose where it comes from.'
    if (!to) found.toWarehouseId = 'Choose where it goes.'
    else if (to === from) found.toWarehouseId = 'Choose a different warehouse to send it to.'
    const message = quantityError(quantity, product?.unit ?? 'EACH')
    if (message) found.quantity = message
    setErrors(found)
    setFormError(null)
    if (Object.keys(found).length > 0) return
    setSaving(true)
    try {
      await api('/api/v1/inventory/transfers', {
        method: 'POST',
        body: {
          productId: product.id,
          fromWarehouseId: from,
          toWarehouseId: to,
          quantity: quantity.trim(),
          reference: reference || null,
          idempotencyKey: key,
        },
      })
      queryClient.invalidateQueries({ queryKey: ['stock'] })
      onDone()
    } catch (error) {
      if (error instanceof ApiError && error.fieldErrors.length > 0) {
        setErrors(Object.fromEntries(error.fieldErrors.map((f) => [f.field, f.message])))
      } else {
        setFormError(error.message)
      }
    } finally {
      setSaving(false)
    }
  }

  return (
    <Card title="New transfer">
      <form onSubmit={submit} noValidate className="grid gap-4 sm:grid-cols-2">
        <ProductPicker value={product} onChange={setProduct} error={errors.productId} />
        <SelectField label="From" value={from} error={errors.fromWarehouseId} onChange={(e) => setFrom(e.target.value)}>
          <option value="">Choose a warehouse</option>
          {active.map((w) => (
            <option key={w.id} value={w.id}>
              {w.code} · {w.name}
            </option>
          ))}
        </SelectField>
        <SelectField label="To" value={to} error={errors.toWarehouseId} onChange={(e) => setTo(e.target.value)}>
          <option value="">Choose a warehouse</option>
          {active.map((w) => (
            <option key={w.id} value={w.id}>
              {w.code} · {w.name}
            </option>
          ))}
        </SelectField>
        <TextField
          label={`Quantity (${unitLabel(product?.unit ?? 'EACH')})`}
          inputMode="decimal"
          value={quantity}
          error={errors.quantity}
          onChange={(e) => setQuantity(e.target.value)}
        />
        <TextField
          label="Reference"
          hint="Optional"
          value={reference}
          maxLength={60}
          onChange={(e) => setReference(e.target.value)}
        />
        <div className="flex flex-wrap items-center gap-3 sm:col-span-2">
          <Button type="submit" loading={saving}>
            Send
          </Button>
          <Button variant="ghost" onClick={onDone}>
            Cancel
          </Button>
          {formError && <Alert tone="error">{formError}</Alert>}
        </div>
      </form>
    </Card>
  )
}
