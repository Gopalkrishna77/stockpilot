import { zodResolver } from '@hookform/resolvers/zod'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useDeferredValue, useState } from 'react'
import { useForm, useWatch } from 'react-hook-form'
import { Link, useNavigate, useParams } from 'react-router'
import { z } from 'zod'

import { BackLink } from '../../components/lists.jsx'
import {
  Alert,
  Badge,
  Button,
  Card,
  FormSection,
  InlineLoader,
  PageHeader,
  SelectField,
  TextAreaField,
  TextField,
} from '../../components/ui.jsx'
import { api } from '../../lib/api.js'
import { applyServerErrors, daysField, optionalDaysField, optionalEmailField } from '../../lib/forms.js'
import { formatMoney } from '../../lib/money.js'
import { useOrganization, useReference } from '../../lib/reference.js'
import { formatQuantity, quantityError, unitLabel } from '../../lib/units.js'
import { useMe } from '../auth/session.js'
import { LeadTimes } from '../purchasing/PurchaseOrdersPage.jsx'

const optional = (max) => z.string().trim().max(max, `Use ${max} characters or fewer.`)

const schema = z.object({
  name: z.string().trim().min(1, 'Enter the supplier’s name.').max(120, 'Use 120 characters or fewer.'),
  contactName: optional(100),
  email: optionalEmailField,
  phone: optional(40),
  website: optional(200),
  addressLine1: optional(200),
  city: optional(100),
  countryCode: z.string(),
  defaultLeadTimeDays: daysField,
  notes: optional(2000),
})

const text = (v) => (v === null || v === undefined ? '' : String(v))

function toForm(s) {
  if (!s) return { ...Object.fromEntries(Object.keys(schema.shape).map((k) => [k, ''])), defaultLeadTimeDays: '7' }
  return Object.fromEntries(Object.keys(schema.shape).map((k) => [k, text(s[k])]))
}

/** Both "new supplier" and an existing supplier's page. */
export function SupplierPage() {
  const { id } = useParams()
  const isNew = id === undefined
  const supplier = useQuery({
    queryKey: ['supplier', id],
    queryFn: () => api(`/api/v1/suppliers/${id}`),
    enabled: !isNew,
  })
  const reference = useReference()
  const organization = useOrganization()
  const loading = (!isNew && supplier.isPending) || reference.isPending || organization.isPending
  const error = supplier.error ?? reference.error ?? organization.error

  return (
    <>
      <BackLink to="/suppliers">Suppliers</BackLink>
      {loading ? (
        <InlineLoader />
      ) : error ? (
        <>
          <PageHeader title="Supplier" />
          <Alert tone="error">{error.status === 404 ? 'This supplier doesn’t exist.' : error.message}</Alert>
        </>
      ) : (
        <>
          <SupplierForm key={supplier.data?.id ?? 'new'} supplier={supplier.data} reference={reference.data} />
          {supplier.data && (
            <SuppliedProducts supplier={supplier.data} currency={organization.data.profile.defaultCurrency} />
          )}
          {supplier.data && (
            <>
              <p className="mt-6 flex flex-wrap gap-4 text-sm font-medium">
                <Link to={`/purchase-orders?status=ALL&supplier=${supplier.data.id}`} className="text-brand underline">
                  Purchase orders with {supplier.data.name}
                </Link>
                {!supplier.data.archived && (
                  <Link to={`/purchase-orders/new?supplier=${supplier.data.id}`} className="text-brand underline">
                    New purchase order
                  </Link>
                )}
              </p>
              <LeadTimes supplierId={supplier.data.id} compact />
            </>
          )}
        </>
      )}
    </>
  )
}

function SupplierForm({ supplier, reference }) {
  const { data: me } = useMe()
  const navigate = useNavigate()
  const queryClient = useQueryClient()
  const [formError, setFormError] = useState(null)
  const [saved, setSaved] = useState(false)
  const editable = supplier ? supplier.editable : me.permissions.includes('EDIT_SUPPLIERS')
  const {
    register,
    handleSubmit,
    setError,
    formState: { errors, isSubmitting },
  } = useForm({ resolver: zodResolver(schema), defaultValues: toForm(supplier) })

  async function onSubmit(values) {
    setFormError(null)
    setSaved(false)
    try {
      const result = supplier
        ? await api(`/api/v1/suppliers/${supplier.id}`, { method: 'PUT', body: values })
        : await api('/api/v1/suppliers', { method: 'POST', body: values })
      queryClient.invalidateQueries({ queryKey: ['suppliers'] })
      queryClient.setQueryData(['supplier', result.id], result)
      if (supplier) setSaved(true)
      else navigate(`/suppliers/${result.id}`, { replace: true })
    } catch (error) {
      setFormError(applyServerErrors(error, setError))
    }
  }

  const archive = useMutation({
    mutationFn: () =>
      api(`/api/v1/suppliers/${supplier.id}/${supplier.archived ? 'restore' : 'archive'}`, { method: 'POST' }),
    onSuccess: (result) => {
      queryClient.setQueryData(['supplier', result.id], result)
      queryClient.invalidateQueries({ queryKey: ['suppliers'] })
    },
  })

  return (
    <>
      <PageHeader
        title={supplier ? supplier.name : 'New supplier'}
        description={supplier?.archived ? 'Archived. Restore it to order from this supplier again.' : undefined}
        actions={
          supplier?.editable && (
            <Button variant="secondary" loading={archive.isPending} onClick={() => archive.mutate()}>
              {supplier.archived ? 'Restore' : 'Archive'}
            </Button>
          )
        }
      />
      {archive.isError && (
        <Alert tone="error" className="mb-6">
          {archive.error.message}
        </Alert>
      )}
      <Card>
        <form onSubmit={handleSubmit(onSubmit)} noValidate>
          <fieldset disabled={!editable} className="min-w-0">
            <FormSection title="Supplier">
              <TextField label="Name" error={errors.name?.message} {...register('name')} />
              <TextField
                label="Usual lead time (days)"
                hint="From ordering to delivery, unless a product says otherwise"
                inputMode="numeric"
                error={errors.defaultLeadTimeDays?.message}
                {...register('defaultLeadTimeDays')}
              />
            </FormSection>
            <FormSection title="Contact">
              <TextField label="Contact name" error={errors.contactName?.message} {...register('contactName')} />
              <TextField label="Email" type="email" error={errors.email?.message} {...register('email')} />
              <TextField label="Phone" type="tel" error={errors.phone?.message} {...register('phone')} />
              <TextField label="Website" error={errors.website?.message} {...register('website')} />
              <TextField label="Address" error={errors.addressLine1?.message} {...register('addressLine1')} />
              <TextField label="City" error={errors.city?.message} {...register('city')} />
              <SelectField label="Country" error={errors.countryCode?.message} {...register('countryCode')}>
                <option value="">Not set</option>
                {reference.countries.map((c) => (
                  <option key={c.code} value={c.code}>
                    {c.name}
                  </option>
                ))}
              </SelectField>
              <TextAreaField
                label="Notes"
                hint="Only your team sees these"
                className="sm:col-span-2"
                rows={3}
                error={errors.notes?.message}
                {...register('notes')}
              />
            </FormSection>
          </fieldset>
          {editable && (
            <div className="flex flex-wrap items-center gap-3 border-t border-line pt-5">
              <Button type="submit" loading={isSubmitting}>
                {supplier ? 'Save changes' : 'Add supplier'}
              </Button>
              {saved && (
                <p role="status" className="text-sm text-good">
                  Saved.
                </p>
              )}
              {formError && <Alert tone="error">{formError}</Alert>}
            </div>
          )}
        </form>
      </Card>
    </>
  )
}

function SuppliedProducts({ supplier, currency }) {
  const [editing, setEditing] = useState(null)
  return (
    <Card
      title="Products supplied"
      description="Prices, lead times and order quantities. These drive reorder suggestions."
      className="mt-6"
      actions={
        supplier.editable &&
        !editing && (
          <Button variant="secondary" onClick={() => setEditing('new')}>
            Add a product
          </Button>
        )
      }
    >
      {editing && (
        <TermsEditor
          supplier={supplier}
          current={editing === 'new' ? null : editing}
          currency={currency}
          onDone={() => setEditing(null)}
        />
      )}
      {supplier.products.length === 0 && !editing && <p className="text-sm text-ink-soft">No products yet.</p>}
      {supplier.products.length > 0 && (
        <div className="-mx-5 overflow-x-auto">
          <table className="w-full min-w-[40rem] text-sm">
            <thead className="border-b border-line text-left text-ink-soft">
              <tr>
                <th scope="col" className="px-5 py-2 font-medium">
                  Product
                </th>
                <th scope="col" className="px-3 py-2 text-right font-medium">
                  Price
                </th>
                <th scope="col" className="px-3 py-2 text-right font-medium">
                  Lead time
                </th>
                <th scope="col" className="px-3 py-2 text-right font-medium">
                  Minimum · multiple
                </th>
                {supplier.editable && (
                  <th scope="col" className="px-5 py-2">
                    <span className="sr-only">Actions</span>
                  </th>
                )}
              </tr>
            </thead>
            <tbody className="divide-y divide-line">
              {supplier.products.map((p) => (
                <tr key={p.productId}>
                  <td className="px-5 py-2.5">
                    <Link to={`/products/${p.productId}`} className="font-medium text-brand underline">
                      {p.name}
                    </Link>{' '}
                    {p.preferred && <Badge tone="good">Preferred</Badge>}
                    {p.productArchived && <Badge>Archived</Badge>}
                    <span className="block text-ink-soft">
                      <span className="font-mono">{p.sku}</span>
                      {p.supplierSku && ` · their SKU ${p.supplierSku}`}
                    </span>
                  </td>
                  <td className="px-3 py-2.5 text-right tabular-nums">
                    {p.unitPrice === null ? '—' : formatMoney(p.unitPrice, currency)}
                    <span className="text-ink-soft"> /{unitLabel(p.unit)}</span>
                  </td>
                  <td className="px-3 py-2.5 text-right tabular-nums">
                    {p.effectiveLeadTimeDays} {p.effectiveLeadTimeDays === 1 ? 'day' : 'days'}
                  </td>
                  <td className="px-3 py-2.5 text-right tabular-nums">
                    {formatQuantity(p.minOrderQty)} · {formatQuantity(p.orderMultiple)}
                  </td>
                  {supplier.editable && (
                    <td className="px-5 py-2.5 text-right">
                      <Button variant="ghost" onClick={() => setEditing(p)} aria-label={`Edit terms for ${p.sku}`}>
                        Edit
                      </Button>
                    </td>
                  )}
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </Card>
  )
}

const termsSchema = z.object({
  productId: z.string().min(1, 'Choose a product.'),
  supplierSku: z.string().trim().max(60, 'Use 60 characters or fewer.'),
  unitPrice: z
    .string()
    .trim()
    .regex(/^(\d{1,15}(\.\d{1,4})?)?$/, 'Enter an amount with at most 4 decimal places, or leave it empty.'),
  leadTimeDays: optionalDaysField,
  minOrderQty: z.string(),
  orderMultiple: z.string(),
  preferred: z.boolean(),
})

/** Adds a product to the supplier, or changes or removes one row's terms. */
function TermsEditor({ supplier, current, currency, onDone }) {
  const queryClient = useQueryClient()
  const [search, setSearch] = useState('')
  const [formError, setFormError] = useState(null)
  const deferred = useDeferredValue(search.trim())
  const candidates = useQuery({
    queryKey: ['products', { search: deferred, picker: true }],
    queryFn: () => api(`/api/v1/products?${new URLSearchParams({ q: deferred, size: 20 })}`),
    enabled: !current,
  })
  const {
    register,
    handleSubmit,
    setError,
    control,
    formState: { errors, isSubmitting },
  } = useForm({
    resolver: zodResolver(termsSchema),
    defaultValues: current
      ? {
          productId: current.productId,
          supplierSku: text(current.supplierSku),
          unitPrice: current.unitPrice === null ? '' : current.unitPrice.replace(/\.?0+$/, ''),
          leadTimeDays: text(current.leadTimeDays),
          minOrderQty: formatQuantity(current.minOrderQty).replaceAll(',', ''),
          orderMultiple: formatQuantity(current.orderMultiple).replaceAll(',', ''),
          preferred: current.preferred,
        }
      : {
          productId: '',
          supplierSku: '',
          unitPrice: '',
          leadTimeDays: '',
          minOrderQty: '1',
          orderMultiple: '1',
          preferred: false,
        },
  })
  const productId = useWatch({ control, name: 'productId' })
  const unit = current?.unit ?? candidates.data?.items.find((p) => p.id === productId)?.unit ?? 'EACH'

  const done = (result) => {
    queryClient.setQueryData(['supplier', supplier.id], result)
    queryClient.invalidateQueries({ queryKey: ['product'] })
    queryClient.invalidateQueries({ queryKey: ['products'] })
    queryClient.invalidateQueries({ queryKey: ['suppliers'] })
    onDone()
  }

  async function onSubmit(values) {
    setFormError(null)
    let invalid = false
    for (const field of ['minOrderQty', 'orderMultiple']) {
      const message = quantityError(values[field], unit)
      if (message) {
        setError(field, { type: 'client', message })
        invalid = true
      }
    }
    if (invalid) return
    try {
      const { productId: product, ...terms } = values
      done(
        await api(`/api/v1/suppliers/${supplier.id}/products/${product}`, {
          method: 'PUT',
          body: { ...terms, supplierSku: terms.supplierSku || null, unitPrice: terms.unitPrice || null },
        }),
      )
    } catch (error) {
      setFormError(applyServerErrors(error, setError))
    }
  }

  const remove = useMutation({
    mutationFn: () => api(`/api/v1/suppliers/${supplier.id}/products/${current.productId}`, { method: 'DELETE' }),
    onSuccess: done,
  })

  return (
    <form
      onSubmit={handleSubmit(onSubmit)}
      noValidate
      className="mb-5 rounded-lg border border-line bg-ground p-4"
      aria-label={current ? `Terms for ${current.sku}` : 'Add a product'}
    >
      <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-3">
        {current ? (
          <p className="sm:col-span-2 lg:col-span-3">
            <span className="font-medium">{current.name}</span>{' '}
            <span className="font-mono text-sm text-ink-soft">{current.sku}</span>
          </p>
        ) : (
          <>
            <TextField
              label="Find a product"
              type="search"
              value={search}
              onChange={(e) => setSearch(e.target.value)}
              placeholder="SKU or name"
            />
            <SelectField
              label="Product"
              className="lg:col-span-2"
              error={errors.productId?.message}
              {...register('productId')}
            >
              <option value="">Choose a product</option>
              {candidates.data?.items
                .filter((p) => !supplier.products.some((s) => s.productId === p.id))
                .map((p) => (
                  <option key={p.id} value={p.id}>
                    {p.sku} · {p.name}
                  </option>
                ))}
            </SelectField>
          </>
        )}
        <TextField label="Their SKU" error={errors.supplierSku?.message} {...register('supplierSku')} />
        <TextField
          label={`Price per ${unitLabel(unit)} (${currency})`}
          inputMode="decimal"
          error={errors.unitPrice?.message}
          {...register('unitPrice')}
        />
        <TextField
          label="Lead time (days)"
          hint={`Leave empty for the usual ${supplier.defaultLeadTimeDays}`}
          inputMode="numeric"
          error={errors.leadTimeDays?.message}
          {...register('leadTimeDays')}
        />
        <TextField
          label={`Minimum order (${unitLabel(unit)})`}
          inputMode="decimal"
          error={errors.minOrderQty?.message}
          {...register('minOrderQty')}
        />
        <TextField
          label="Order in multiples of"
          hint="For example 5 for packs of five"
          inputMode="decimal"
          error={errors.orderMultiple?.message}
          {...register('orderMultiple')}
        />
        <label className="flex items-center gap-2 self-end pb-3 text-sm font-medium">
          <input type="checkbox" className="size-4" {...register('preferred')} />
          Preferred supplier for this product
        </label>
      </div>
      <div className="mt-4 flex flex-wrap items-center gap-3">
        <Button type="submit" loading={isSubmitting}>
          {current ? 'Save terms' : 'Add product'}
        </Button>
        <Button variant="ghost" onClick={onDone}>
          Cancel
        </Button>
        {current && (
          <Button variant="danger" className="ml-auto" loading={remove.isPending} onClick={() => remove.mutate()}>
            Stop buying from this supplier
          </Button>
        )}
      </div>
      {(formError || remove.error) && (
        <Alert tone="error" className="mt-3">
          {formError ?? remove.error.message}
        </Alert>
      )}
    </form>
  )
}
