import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Trash2 } from 'lucide-react'
import { useState } from 'react'
import { useNavigate, useParams, useSearchParams } from 'react-router'

import { BackLink } from '../../components/lists.jsx'
import {
  Alert,
  Button,
  Card,
  InlineLoader,
  PageHeader,
  SelectField,
  TextAreaField,
  TextField,
} from '../../components/ui.jsx'
import { api, ApiError } from '../../lib/api.js'
import { formatMoney } from '../../lib/money.js'
import { useOrganization } from '../../lib/reference.js'
import { formatQuantity, quantityError, unitLabel } from '../../lib/units.js'
import { can, useMe } from '../auth/session.js'
import { newKey } from '../stock/labels.js'

/** Drafting a new purchase order, or changing a draft. */
export function PurchaseOrderFormPage() {
  const { id } = useParams()
  const order = useQuery({
    queryKey: ['purchase-orders', 'one', id],
    queryFn: () => api(`/api/v1/purchase-orders/${id}`),
    enabled: Boolean(id),
  })
  const me = useMe()
  const title = id ? `Edit ${order.data?.number ?? 'draft'}` : 'New purchase order'
  return (
    <>
      <BackLink to={id ? `/purchase-orders/${id}` : '/purchase-orders'}>
        {id ? 'The order' : 'Purchase orders'}
      </BackLink>
      <PageHeader
        title={title}
        description="Choose a supplier and the warehouse to deliver to, then add products. The draft is approved by someone else before it is sent."
      />
      {!can(me.data, 'EDIT_PURCHASE_ORDERS') ? (
        <Alert>Buyers and the owner draft purchase orders.</Alert>
      ) : id && order.isPending ? (
        <InlineLoader />
      ) : id && order.isError ? (
        <Alert tone="error">{order.error.message}</Alert>
      ) : id && !order.data.canEdit ? (
        <Alert>Only drafts can be changed. Move it back to draft first, or cancel it and draft a new one.</Alert>
      ) : (
        <OrderForm order={id ? order.data : null} />
      )}
    </>
  )
}

function toLine(l) {
  return {
    productId: l.productId,
    sku: l.sku,
    name: l.productName,
    unit: l.unit,
    quantity: formatQuantity(l.quantity).replaceAll(',', ''),
    unitPrice: String(Number(l.unitPrice)),
  }
}

function OrderForm({ order }) {
  const queryClient = useQueryClient()
  const navigate = useNavigate()
  const [params] = useSearchParams()
  const organization = useOrganization()
  const currency = organization.data?.profile.defaultCurrency ?? 'USD'
  const [supplierId, setSupplierId] = useState(order?.supplierId ?? params.get('supplier') ?? '')
  const [warehouseId, setWarehouseId] = useState(order?.warehouseId ?? '')
  const [note, setNote] = useState(order?.note ?? '')
  const [lines, setLines] = useState(order ? order.lines.map(toLine) : [])
  const [adding, setAdding] = useState('')
  const [errors, setErrors] = useState({})
  const [key] = useState(newKey)

  const suppliers = useQuery({
    queryKey: ['suppliers', 'all-active'],
    queryFn: () => api('/api/v1/suppliers?archived=false&size=100'),
  })
  const warehouses = useQuery({ queryKey: ['warehouses'], queryFn: () => api('/api/v1/warehouses') })
  const supplier = useQuery({
    queryKey: ['suppliers', supplierId],
    queryFn: () => api(`/api/v1/suppliers/${supplierId}`),
    enabled: Boolean(supplierId),
  })
  const offered = (supplier.data?.products ?? []).filter(
    (p) => !p.productArchived && !lines.some((l) => l.productId === p.productId),
  )

  const save = useMutation({
    mutationFn: (body) =>
      order
        ? api(`/api/v1/purchase-orders/${order.id}`, { method: 'PUT', body })
        : api('/api/v1/purchase-orders', { method: 'POST', body: { ...body, idempotencyKey: key } }),
    onSuccess: (result) => {
      queryClient.setQueryData(['purchase-orders', 'one', result.id], result)
      queryClient.invalidateQueries({ queryKey: ['purchase-orders'] })
      queryClient.invalidateQueries({ queryKey: ['reorder'] })
      navigate(`/purchase-orders/${result.id}`)
    },
    onError: (error) => {
      if (error instanceof ApiError) {
        setErrors(Object.fromEntries(error.fieldErrors.map((f) => [f.field, f.message])))
      }
    },
  })

  function add(productId) {
    const p = supplier.data.products.find((x) => x.productId === productId)
    if (!p) return
    const start = Math.max(Number(p.minOrderQty), Number(p.orderMultiple))
    setLines([
      ...lines,
      {
        productId: p.productId,
        sku: p.sku,
        name: p.name,
        unit: p.unit,
        quantity: formatQuantity(start).replaceAll(',', ''),
        unitPrice: p.unitPrice === null ? '' : String(Number(p.unitPrice)),
      },
    ])
    setAdding('')
  }

  function change(index, field, value) {
    setLines(lines.map((l, i) => (i === index ? { ...l, [field]: value } : l)))
  }

  function submit(e) {
    e.preventDefault()
    const found = {}
    if (!supplierId) found.supplierId = 'Choose a supplier.'
    if (!warehouseId) found.warehouseId = 'Choose the warehouse to deliver to.'
    if (lines.length === 0) found.lines = 'Add at least one product.'
    lines.forEach((l, i) => {
      const q = quantityError(l.quantity, l.unit)
      if (q) found[`lines[${i}].quantity`] = q
      if (!/^\d{1,15}(\.\d{1,4})?$/.test(l.unitPrice.trim())) {
        found[`lines[${i}].unitPrice`] = 'Enter a price of 0 or more, with at most 4 decimal places.'
      }
    })
    setErrors(found)
    if (Object.keys(found).length > 0) return
    save.mutate({
      supplierId,
      warehouseId,
      note,
      lines: lines.map((l) => ({ productId: l.productId, quantity: l.quantity.trim(), unitPrice: l.unitPrice.trim() })),
    })
  }

  const total = lines.reduce((sum, l) => sum + (Number(l.quantity) || 0) * (Number(l.unitPrice) || 0), 0)
  const fieldErrors = Object.keys(errors).length > 0
  const activeWarehouses = (warehouses.data ?? []).filter((w) => !w.archived || w.id === warehouseId)

  return (
    <form noValidate onSubmit={submit} className="grid gap-6">
      {save.isError && !(save.error instanceof ApiError && save.error.fieldErrors.length > 0) && (
        <Alert tone="error">{save.error.message}</Alert>
      )}
      {fieldErrors && !save.isError && <Alert tone="error">Check the highlighted fields.</Alert>}
      <Card title="Supplier and delivery">
        <div className="grid gap-4 sm:grid-cols-2">
          <SelectField
            label="Supplier"
            value={supplierId}
            error={errors.supplierId}
            onChange={(e) => {
              setSupplierId(e.target.value)
              setAdding('')
            }}
          >
            <option value="">Choose a supplier</option>
            {(suppliers.data?.items ?? []).map((s) => (
              <option key={s.id} value={s.id}>
                {s.name}
              </option>
            ))}
          </SelectField>
          <SelectField
            label="Deliver to"
            value={warehouseId}
            error={errors.warehouseId}
            onChange={(e) => setWarehouseId(e.target.value)}
          >
            <option value="">Choose a warehouse</option>
            {activeWarehouses.map((w) => (
              <option key={w.id} value={w.id}>
                {w.name} ({w.code})
              </option>
            ))}
          </SelectField>
          <TextAreaField
            label="Note for the order (optional)"
            rows={2}
            value={note}
            maxLength={1000}
            onChange={(e) => setNote(e.target.value)}
            className="sm:col-span-2"
          />
        </div>
      </Card>

      <Card
        title="Products"
        description={
          supplierId
            ? 'Products this supplier sells, at their price. Quantities start at the minimum order.'
            : 'Choose a supplier first.'
        }
      >
        {errors.lines && (
          <Alert tone="error" className="mb-4">
            {errors.lines}
          </Alert>
        )}
        {lines.length > 0 && (
          <ul className="mb-4 divide-y divide-line">
            {lines.map((l, i) => (
              <li
                key={l.productId}
                className="grid gap-3 py-3 sm:grid-cols-[minmax(0,1fr)_9rem_9rem_7rem_auto] sm:items-start"
              >
                <div className="pt-1 text-sm">
                  <span className="font-medium">{l.name}</span>
                  <span className="block font-mono text-xs text-ink-soft">{l.sku}</span>
                </div>
                <TextField
                  label={`${l.sku} quantity (${unitLabel(l.unit)})`}
                  inputMode="decimal"
                  value={l.quantity}
                  error={errors[`lines[${i}].quantity`]}
                  onChange={(e) => change(i, 'quantity', e.target.value)}
                />
                <TextField
                  label={`${l.sku} price (${currency})`}
                  inputMode="decimal"
                  value={l.unitPrice}
                  error={errors[`lines[${i}].unitPrice`] ?? errors[`lines[${i}].productId`]}
                  onChange={(e) => change(i, 'unitPrice', e.target.value)}
                />
                <p className="pt-1 text-right text-sm tabular-nums sm:pt-9">
                  {formatMoney(((Number(l.quantity) || 0) * (Number(l.unitPrice) || 0)).toFixed(2), currency)}
                </p>
                <div className="sm:pt-7">
                  <Button
                    variant="ghost"
                    aria-label={`Remove ${l.sku}`}
                    onClick={() => setLines(lines.filter((_, j) => j !== i))}
                  >
                    <Trash2 aria-hidden="true" className="size-4" />
                  </Button>
                </div>
              </li>
            ))}
          </ul>
        )}
        {supplierId && (
          <div className="flex flex-wrap items-end gap-3">
            <SelectField
              label="Add a product"
              value={adding}
              onChange={(e) => add(e.target.value)}
              className="min-w-72 flex-1"
              disabled={!supplier.data}
            >
              <option value="">
                {offered.length === 0 && supplier.data ? 'Nothing more from this supplier' : 'Choose a product'}
              </option>
              {offered.map((p) => (
                <option key={p.productId} value={p.productId}>
                  {p.sku} · {p.name}
                  {p.unitPrice !== null ? ` · ${formatMoney(p.unitPrice, currency)}` : ''}
                </option>
              ))}
            </SelectField>
          </div>
        )}
        <p className="mt-4 text-right text-sm">
          Total <strong className="tabular-nums">{formatMoney(total.toFixed(2), currency)}</strong>
        </p>
      </Card>

      <div>
        <Button type="submit" loading={save.isPending}>
          {order ? 'Save the draft' : 'Save as draft'}
        </Button>
      </div>
    </form>
  )
}
