import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Bookmark } from 'lucide-react'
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
  ['OPEN', 'Open'],
  ['FULFILLED', 'Shipped'],
  ['CANCELLED', 'Cancelled'],
]

/** Stock set aside for orders. Others can't ship or reserve it. */
export function ReservationsPage() {
  const { data: me } = useMe()
  const [status, setStatus] = useState('OPEN')
  const [adding, setAdding] = useState(false)
  const editable = can(me, 'RECORD_MOVEMENTS')
  const reservations = useQuery({
    queryKey: ['stock', 'reservations', status],
    queryFn: () => api(`/api/v1/inventory/reservations?status=${status}`),
  })

  return (
    <>
      <PageHeader
        title="Stock"
        description="Stock set aside for an order. Available stock is what is on hand minus what is reserved."
        actions={editable && !adding && <Button onClick={() => setAdding(true)}>New reservation</Button>}
      />
      <StockTabs />
      {adding && <NewReservation onDone={() => setAdding(false)} />}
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
        {reservations.isPending && <InlineLoader />}
        {reservations.isError && <Alert tone="error">{reservations.error.message}</Alert>}
        {reservations.data?.length === 0 && <EmptyState icon={Bookmark} title="None here" />}
        {reservations.data?.length > 0 && (
          <ul className="-mx-5 divide-y divide-line border-y border-line">
            {reservations.data.map((r) => (
              <ReservationRow key={r.id} reservation={r} editable={editable} />
            ))}
          </ul>
        )}
      </Card>
    </>
  )
}

function ReservationRow({ reservation: r, editable }) {
  const queryClient = useQueryClient()
  const cancel = useMutation({
    mutationFn: () => api(`/api/v1/inventory/reservations/${r.id}/cancel`, { method: 'POST' }),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ['stock'] }),
  })
  const partly = Number(r.remaining) !== Number(r.quantity)
  return (
    <li className="flex flex-wrap items-center justify-between gap-3 px-5 py-3">
      <div className="min-w-0">
        <p className="flex flex-wrap items-center gap-2">
          <span className="font-medium">{r.reference}</span>
          {r.status === 'FULFILLED' && <Badge tone="good">Shipped</Badge>}
          {r.status === 'CANCELLED' && <Badge>Cancelled</Badge>}
        </p>
        <p className="mt-0.5 text-sm">
          <strong className="tabular-nums">
            {formatQuantity(r.remaining)} {unitLabel(r.unit)}
          </strong>
          {partly && <span className="text-ink-soft"> of {formatQuantity(r.quantity)}</span>} ·{' '}
          <Link to={`/products/${r.productId}`} className="text-brand underline">
            {r.productName}
          </Link>{' '}
          in <span className="font-mono">{r.warehouseCode}</span>
          <span className="text-ink-soft">
            {' '}
            · {r.createdBy}, {formatDateTime(r.createdAt)}
          </span>
        </p>
      </div>
      {editable && r.status === 'OPEN' && (
        <div className="flex gap-2">
          <Link
            to={`/stock/record/ship?product=${r.productId}&warehouse=${r.warehouseId}`}
            className="inline-flex min-h-10 items-center rounded-lg bg-brand px-4 text-sm font-medium text-on-brand hover:opacity-90"
          >
            Ship
          </Link>
          <Button
            variant="secondary"
            loading={cancel.isPending}
            onClick={() => cancel.mutate()}
            aria-label={`Cancel reservation ${r.reference}`}
          >
            Cancel
          </Button>
        </div>
      )}
      {cancel.isError && (
        <Alert tone="error" className="w-full">
          {cancel.error.message}
        </Alert>
      )}
    </li>
  )
}

function NewReservation({ onDone }) {
  const queryClient = useQueryClient()
  const warehouses = useQuery({ queryKey: ['warehouses'], queryFn: () => api('/api/v1/warehouses') })
  const [product, setProduct] = useState(null)
  const [warehouseId, setWarehouseId] = useState('')
  const [quantity, setQuantity] = useState('')
  const [reference, setReference] = useState('')
  const [key] = useState(newKey)
  const [errors, setErrors] = useState({})
  const [formError, setFormError] = useState(null)
  const [saving, setSaving] = useState(false)

  async function submit(e) {
    e.preventDefault()
    const found = {}
    if (!product) found.productId = 'Choose a product.'
    if (!warehouseId) found.warehouseId = 'Choose a warehouse.'
    const message = quantityError(quantity, product?.unit ?? 'EACH')
    if (message) found.quantity = message
    if (!reference.trim()) found.reference = 'Enter the order it is for.'
    setErrors(found)
    setFormError(null)
    if (Object.keys(found).length > 0) return
    setSaving(true)
    try {
      await api('/api/v1/inventory/reservations', {
        method: 'POST',
        body: { productId: product.id, warehouseId, quantity: quantity.trim(), reference, idempotencyKey: key },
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
    <Card title="New reservation">
      <form onSubmit={submit} noValidate className="grid gap-4 sm:grid-cols-2">
        <ProductPicker value={product} onChange={setProduct} error={errors.productId} />
        <SelectField
          label="Warehouse"
          value={warehouseId}
          error={errors.warehouseId}
          onChange={(e) => setWarehouseId(e.target.value)}
        >
          <option value="">Choose a warehouse</option>
          {warehouses.data
            ?.filter((w) => !w.archived)
            .map((w) => (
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
          label="Order"
          hint="The order or customer this stock is for"
          value={reference}
          maxLength={60}
          error={errors.reference}
          onChange={(e) => setReference(e.target.value)}
        />
        <div className="flex flex-wrap items-center gap-3 sm:col-span-2">
          <Button type="submit" loading={saving}>
            Reserve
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
