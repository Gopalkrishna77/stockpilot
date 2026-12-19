import { useQuery, useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import { Link, useParams, useSearchParams } from 'react-router'

import { BackLink } from '../../components/lists.jsx'
import { ProductPicker } from '../../components/ProductPicker.jsx'
import { Alert, Button, Card, InlineLoader, PageHeader, SelectField, TextField } from '../../components/ui.jsx'
import { api, ApiError } from '../../lib/api.js'
import { formatMoney } from '../../lib/money.js'
import { useOrganization } from '../../lib/reference.js'
import { formatQuantity, quantityError, unitLabel } from '../../lib/units.js'
import { can, useMe } from '../auth/session.js'
import { newKey, REASONS, signedQuantity } from './labels.js'

const KINDS = {
  receive: {
    title: 'Receive goods',
    description: 'Goods arriving from a supplier. The price paid updates the average cost.',
    endpoint: 'receipts',
    button: 'Record receipt',
    permission: 'RECORD_MOVEMENTS',
  },
  ship: {
    title: 'Ship goods',
    description: 'Goods leaving for a customer. Reserved stock can only go to its own order.',
    endpoint: 'shipments',
    button: 'Record shipment',
    permission: 'RECORD_MOVEMENTS',
  },
  return: {
    title: 'Customer return',
    description: 'Goods a customer sent back, put back into stock.',
    endpoint: 'returns',
    button: 'Record return',
    permission: 'RECORD_MOVEMENTS',
  },
  adjust: {
    title: 'Count or adjust',
    description: 'Correct stock after a count, or for damage or loss. Every change needs a reason.',
    endpoint: 'adjustments',
    button: 'Record adjustment',
    permission: 'ADJUST_STOCK',
  },
}

/** One form for receipts, shipments, returns and adjustments. */
export function RecordMovementPage() {
  const { kind } = useParams()
  const [search] = useSearchParams()
  const config = KINDS[kind]
  const productId = search.get('product')
  const initial = useQuery({
    queryKey: ['product', productId],
    queryFn: () => api(`/api/v1/products/${productId}`),
    enabled: Boolean(productId),
  })
  if (!config) return <Alert tone="error">There is no such kind of stock movement.</Alert>
  return (
    <>
      <BackLink to="/stock">Stock</BackLink>
      <PageHeader title={config.title} description={config.description} />
      {productId && initial.isPending ? (
        <InlineLoader />
      ) : (
        <MovementForm
          key={kind}
          kind={kind}
          config={config}
          initialProduct={initial.data ?? null}
          initialWarehouse={search.get('warehouse') ?? ''}
        />
      )}
    </>
  )
}

function MovementForm({ kind, config, initialProduct, initialWarehouse }) {
  const { data: me } = useMe()
  const queryClient = useQueryClient()
  const organization = useOrganization()
  const warehouses = useQuery({ queryKey: ['warehouses'], queryFn: () => api('/api/v1/warehouses') })
  const [product, setProduct] = useState(initialProduct)
  const [warehouseId, setWarehouseId] = useState(initialWarehouse)
  const [locationId, setLocationId] = useState('')
  const [quantity, setQuantity] = useState('')
  const [mode, setMode] = useState('count')
  const [reason, setReason] = useState('COUNT')
  const [unitCost, setUnitCost] = useState('')
  const [reservationId, setReservationId] = useState('')
  const [reference, setReference] = useState('')
  const [note, setNote] = useState('')
  const [key, setKey] = useState(newKey)
  const [errors, setErrors] = useState({})
  const [formError, setFormError] = useState(null)
  const [saving, setSaving] = useState(false)
  const [done, setDone] = useState(null)
  const currency = organization.data?.profile.defaultCurrency ?? 'USD'

  const warehouse = useQuery({
    queryKey: ['warehouse', warehouseId],
    queryFn: () => api(`/api/v1/warehouses/${warehouseId}`),
    enabled: Boolean(warehouseId),
  })
  const stock = useQuery({
    queryKey: ['stock', 'product', product?.id],
    queryFn: () => api(`/api/v1/inventory/products/${product.id}`),
    enabled: Boolean(product),
  })
  const reservations = useQuery({
    queryKey: ['stock', 'reservations', 'OPEN', product?.id],
    queryFn: () => api(`/api/v1/inventory/reservations?status=OPEN&product=${product.id}`),
    enabled: kind === 'ship' && Boolean(product),
  })
  const here = stock.data?.warehouses.find((w) => w.warehouseId === warehouseId)
  const unit = product?.unit ?? 'EACH'
  const openOrders = reservations.data?.filter((r) => r.warehouseId === warehouseId) ?? []

  if (!can(me, config.permission)) {
    return <Alert tone="error">Your role doesn’t allow this. Ask an inventory manager or the owner.</Alert>
  }

  async function submit(e) {
    e.preventDefault()
    setFormError(null)
    setDone(null)
    const found = {}
    if (!product) found.productId = 'Choose a product.'
    if (!warehouseId) found.warehouseId = 'Choose a warehouse.'
    const adjusting = kind === 'adjust'
    const signedChange = adjusting && mode === 'change'
    const amount = quantity.trim().replace(/^[-−]/, '')
    const qtyMessage = adjusting && mode === 'count' && amount === '0' ? null : quantityError(amount, unit)
    if (qtyMessage) found.quantity = qtyMessage
    if (unitCost.trim() && !/^\d{1,15}(\.\d{1,4})?$/.test(unitCost.trim())) {
      found.unitCost = 'Enter an amount with at most 4 decimal places, or leave it empty.'
    }
    setErrors(found)
    if (Object.keys(found).length > 0) return

    const body = adjusting
      ? {
          productId: product.id,
          warehouseId,
          locationId: locationId || null,
          reason,
          countedQuantity: mode === 'count' ? amount : null,
          change: signedChange ? (/^[-−]/.test(quantity.trim()) ? `-${amount}` : amount) : null,
          reference: reference || null,
          note: note || null,
          idempotencyKey: key,
        }
      : {
          productId: product.id,
          warehouseId,
          locationId: locationId || null,
          quantity: amount,
          unitCost: unitCost.trim() || null,
          reservationId: reservationId || null,
          reference: reference || null,
          note: note || null,
          idempotencyKey: key,
        }
    setSaving(true)
    try {
      const movement = await api(`/api/v1/inventory/${config.endpoint}`, { method: 'POST', body })
      queryClient.invalidateQueries({ queryKey: ['stock'] })
      setDone(movement)
      setQuantity('')
      setUnitCost('')
      setReservationId('')
      setReference('')
      setNote('')
      setKey(newKey())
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
    <Card>
      <form onSubmit={submit} noValidate className="grid gap-4 sm:grid-cols-2">
        {done && (
          <Alert tone="success" className="sm:col-span-2">
            Recorded: {signedQuantity(done.quantity, done.unit)} of {done.sku} in {done.warehouseCode}. On hand is now{' '}
            {formatQuantity(done.onHandAfter)} {unitLabel(done.unit)}.{' '}
            <Link to={`/stock/movements?product=${done.productId}`}>See the ledger</Link>
          </Alert>
        )}
        <ProductPicker
          value={product}
          onChange={(p) => {
            setProduct(p)
            setReservationId('')
          }}
          error={errors.productId}
        />
        <SelectField
          label="Warehouse"
          value={warehouseId}
          error={errors.warehouseId}
          onChange={(e) => {
            setWarehouseId(e.target.value)
            setLocationId('')
            setReservationId('')
          }}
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
        <SelectField
          label="Bin"
          hint="Optional"
          value={locationId}
          error={errors.locationId}
          disabled={!warehouse.data}
          onChange={(e) => setLocationId(e.target.value)}
        >
          <option value="">No particular bin</option>
          {warehouse.data?.locations
            .filter((l) => !l.archived)
            .map((l) => (
              <option key={l.id} value={l.id}>
                {l.code}
                {l.description ? ` · ${l.description}` : ''}
              </option>
            ))}
        </SelectField>

        {product && warehouseId && (
          <p role="status" className="rounded-lg bg-ground px-3.5 py-2.5 text-sm sm:col-span-2">
            {here ? (
              <>
                On hand here: <strong>{formatQuantity(here.onHand)}</strong> {unitLabel(unit)} · reserved{' '}
                {formatQuantity(here.reserved)} · available <strong>{formatQuantity(here.available)}</strong> · average
                cost {formatMoney(here.averageCost, currency)}
              </>
            ) : (
              'Checking what is in stock…'
            )}
          </p>
        )}

        {kind === 'adjust' && (
          <>
            <fieldset className="sm:col-span-2">
              <legend className="text-sm font-medium">What do you want to record?</legend>
              <div className="mt-2 flex flex-wrap gap-4 text-sm">
                <label className="flex items-center gap-2">
                  <input
                    type="radio"
                    name="mode"
                    checked={mode === 'count'}
                    onChange={() => {
                      setMode('count')
                      setReason('COUNT')
                    }}
                  />
                  What I counted
                </label>
                <label className="flex items-center gap-2">
                  <input
                    type="radio"
                    name="mode"
                    checked={mode === 'change'}
                    onChange={() => {
                      setMode('change')
                      setReason('DAMAGED')
                    }}
                  />
                  A change (use − for a loss)
                </label>
              </div>
            </fieldset>
            <SelectField
              label="Reason"
              value={reason}
              error={errors.reason}
              onChange={(e) => setReason(e.target.value)}
            >
              {Object.entries(REASONS).map(([value, label]) => (
                <option key={value} value={value}>
                  {label}
                </option>
              ))}
            </SelectField>
          </>
        )}

        <TextField
          label={
            kind === 'adjust' && mode === 'count'
              ? `Counted quantity (${unitLabel(unit)})`
              : kind === 'adjust'
                ? `Change (${unitLabel(unit)})`
                : `Quantity (${unitLabel(unit)})`
          }
          inputMode="decimal"
          value={quantity}
          error={errors.quantity ?? errors.countedQuantity ?? errors.change}
          onChange={(e) => setQuantity(e.target.value)}
        />
        {(kind === 'receive' || kind === 'return') && (
          <TextField
            label={`Cost per ${unitLabel(unit)} (${currency})`}
            hint={kind === 'receive' ? 'The price paid. Empty uses the current average cost' : 'Optional'}
            inputMode="decimal"
            value={unitCost}
            error={errors.unitCost}
            onChange={(e) => setUnitCost(e.target.value)}
          />
        )}
        {kind === 'ship' && (
          <SelectField
            label="For a reserved order"
            hint={openOrders.length === 0 ? 'No open reservations here' : 'Optional'}
            value={reservationId}
            error={errors.reservationId}
            disabled={openOrders.length === 0}
            onChange={(e) => setReservationId(e.target.value)}
          >
            <option value="">Not reserved</option>
            {openOrders.map((r) => (
              <option key={r.id} value={r.id}>
                {r.reference} · {formatQuantity(r.remaining)} left
              </option>
            ))}
          </SelectField>
        )}
        <TextField
          label="Reference"
          hint="Delivery note, order or count sheet number"
          value={reference}
          maxLength={60}
          error={errors.reference}
          onChange={(e) => setReference(e.target.value)}
        />
        <TextField
          label="Note"
          hint="Optional"
          className="sm:col-span-2"
          value={note}
          maxLength={500}
          error={errors.note}
          onChange={(e) => setNote(e.target.value)}
        />
        <div className="flex flex-wrap items-center gap-3 border-t border-line pt-5 sm:col-span-2">
          <Button type="submit" loading={saving}>
            {config.button}
          </Button>
          {formError && <Alert tone="error">{formError}</Alert>}
        </div>
      </form>
    </Card>
  )
}
