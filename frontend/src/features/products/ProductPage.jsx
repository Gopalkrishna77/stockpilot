import { zodResolver } from '@hookform/resolvers/zod'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import { useForm } from 'react-hook-form'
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
import { applyServerErrors } from '../../lib/forms.js'
import { formatMoney } from '../../lib/money.js'
import { useOrganization } from '../../lib/reference.js'
import { formatQuantity, UNITS, unitLabel } from '../../lib/units.js'
import { can, useMe } from '../auth/session.js'
import { ReorderRulesCard } from '../reorder/ReorderRulesCard.jsx'
import { ProductStockCard } from '../stock/ProductStockCard.jsx'
import { useCategories } from './categories.js'

const schema = z.object({
  sku: z
    .string()
    .trim()
    .min(1, 'Enter a SKU.')
    .regex(
      /^[A-Za-z0-9][A-Za-z0-9._/-]{0,39}$/,
      'Use up to 40 letters, digits, . _ / or -, starting with a letter or digit.',
    ),
  name: z.string().trim().min(1, 'Enter the product’s name.').max(200, 'Use 200 characters or fewer.'),
  categoryId: z.string(),
  unit: z.string().min(1, 'Choose a unit.'),
  barcode: z
    .string()
    .trim()
    .regex(/^([0-9]{8}|[0-9]{12,14})?$/, 'Use 8, 12, 13 or 14 digits.'),
  unitCost: z
    .string()
    .trim()
    .regex(/^(\d{1,15}(\.\d{1,4})?)?$/, 'Enter an amount with at most 4 decimal places, or leave it empty.'),
  description: z.string().trim().max(2000, 'Use 2000 characters or fewer.'),
})

const EMPTY = { sku: '', name: '', categoryId: '', unit: 'EACH', barcode: '', unitCost: '', description: '' }

function toForm(p) {
  if (!p) return EMPTY
  return {
    sku: p.sku,
    name: p.name,
    categoryId: p.category?.id ?? '',
    unit: p.unit,
    barcode: p.barcode ?? '',
    unitCost: p.unitCost == null ? '' : p.unitCost.replace(/\.?0+$/, ''),
    description: p.description ?? '',
  }
}

function toRequest(values, version) {
  return {
    ...values,
    categoryId: values.categoryId || null,
    barcode: values.barcode || null,
    unitCost: values.unitCost || null,
    description: values.description || null,
    version,
  }
}

/** Both "new product" and an existing product's page. */
export function ProductPage() {
  const { id } = useParams()
  const isNew = id === undefined
  const product = useQuery({
    queryKey: ['product', id],
    queryFn: () => api(`/api/v1/products/${id}`),
    enabled: !isNew,
  })
  const categories = useCategories()
  const organization = useOrganization()
  const loading = (!isNew && product.isPending) || categories.isPending || organization.isPending
  const error = product.error ?? categories.error ?? organization.error

  return (
    <>
      <BackLink to="/products">Products</BackLink>
      {loading ? (
        <InlineLoader />
      ) : error ? (
        <>
          <PageHeader title="Product" />
          <Alert tone="error">{error.status === 404 ? 'This product doesn’t exist.' : error.message}</Alert>
        </>
      ) : (
        <ProductForm
          key={product.data?.version ?? 'new'}
          product={product.data}
          categories={categories.data}
          currency={organization.data.profile.defaultCurrency}
        />
      )}
    </>
  )
}

function ProductForm({ product, categories, currency }) {
  const { data: me } = useMe()
  const navigate = useNavigate()
  const queryClient = useQueryClient()
  const [formError, setFormError] = useState(null)
  const [saved, setSaved] = useState(false)
  const editable = product ? product.editable : can(me, 'EDIT_CATALOG')
  const {
    register,
    handleSubmit,
    setError,
    formState: { errors, isSubmitting },
  } = useForm({ resolver: zodResolver(schema), defaultValues: toForm(product) })

  async function onSubmit(values) {
    setFormError(null)
    setSaved(false)
    try {
      const result = product
        ? await api(`/api/v1/products/${product.id}`, { method: 'PUT', body: toRequest(values, product.version) })
        : await api('/api/v1/products', { method: 'POST', body: toRequest(values, null) })
      queryClient.invalidateQueries({ queryKey: ['products'] })
      queryClient.invalidateQueries({ queryKey: ['categories'] })
      queryClient.setQueryData(['product', result.id], result)
      if (product) setSaved(true)
      else navigate(`/products/${result.id}`, { replace: true })
    } catch (error) {
      setFormError(applyServerErrors(error, setError))
    }
  }

  const archive = useMutation({
    mutationFn: () =>
      api(`/api/v1/products/${product.id}/${product.archived ? 'restore' : 'archive'}`, { method: 'POST' }),
    onSuccess: (result) => {
      queryClient.setQueryData(['product', result.id], result)
      queryClient.invalidateQueries({ queryKey: ['products'] })
    },
  })

  return (
    <>
      <PageHeader
        title={product ? product.name : 'New product'}
        description={
          product ? (
            <span className="inline-flex flex-wrap items-center gap-2">
              <span className="font-mono">{product.sku}</span>
              {product.archived && <Badge>Archived</Badge>}
            </span>
          ) : (
            'SKUs and barcodes must be unique.'
          )
        }
        actions={
          product?.editable && (
            <Button variant="secondary" loading={archive.isPending} onClick={() => archive.mutate()}>
              {product.archived ? 'Restore' : 'Archive'}
            </Button>
          )
        }
      />
      {archive.isError && (
        <Alert tone="error" className="mb-6">
          {archive.error.message}
        </Alert>
      )}
      {product?.archived && (
        <Alert className="mb-6">
          Archived products stay in history and reports, but can’t be used in new orders or stock movements.
        </Alert>
      )}
      <Card>
        <form onSubmit={handleSubmit(onSubmit)} noValidate>
          <fieldset disabled={!editable} className="min-w-0">
            <FormSection title="Product">
              <TextField label="SKU" error={errors.sku?.message} {...register('sku')} />
              <TextField label="Name" error={errors.name?.message} {...register('name')} />
              <SelectField
                label="Category"
                hint={
                  <Link to="/products/categories" className="text-brand underline">
                    Manage categories
                  </Link>
                }
                error={errors.categoryId?.message}
                {...register('categoryId')}
              >
                <option value="">No category</option>
                {categories.map((c) => (
                  <option key={c.id} value={c.id}>
                    {c.name}
                  </option>
                ))}
              </SelectField>
              <SelectField
                label="Unit"
                hint="Stock and orders are counted in this unit"
                error={errors.unit?.message}
                {...register('unit')}
              >
                {UNITS.map((u) => (
                  <option key={u.value} value={u.value}>
                    {u.label}
                  </option>
                ))}
              </SelectField>
              <TextField
                label="Barcode"
                hint="Optional. 8, 12, 13 or 14 digits"
                inputMode="numeric"
                error={errors.barcode?.message}
                {...register('barcode')}
              />
              <TextField
                label={`Standard cost (${currency})`}
                hint="Per unit. Used until goods are received at a real cost"
                inputMode="decimal"
                error={errors.unitCost?.message}
                {...register('unitCost')}
              />
              <TextAreaField
                label="Description"
                className="sm:col-span-2"
                rows={3}
                error={errors.description?.message}
                {...register('description')}
              />
            </FormSection>
          </fieldset>
          {editable && (
            <div className="flex flex-wrap items-center gap-3 border-t border-line pt-5">
              <Button type="submit" loading={isSubmitting}>
                {product ? 'Save changes' : 'Add product'}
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
      {product && <ProductStockCard productId={product.id} currency={currency} />}
      {product && <Suppliers product={product} currency={currency} />}
      {product && <ReorderRulesCard product={product} />}
    </>
  )
}

function Suppliers({ product, currency }) {
  return (
    <Card
      title="Suppliers"
      description="Who sells you this product, and on what terms. Change terms on the supplier’s page."
      className="mt-6"
    >
      {product.suppliers.length === 0 ? (
        <p className="text-sm text-ink-soft">
          No supplier sells this product yet. Open a{' '}
          <Link to="/suppliers" className="text-brand underline">
            supplier
          </Link>{' '}
          to add it.
        </p>
      ) : (
        <div className="-mx-5 overflow-x-auto">
          <table className="w-full min-w-[36rem] text-sm">
            <thead className="border-b border-line text-left text-ink-soft">
              <tr>
                <th scope="col" className="px-5 py-2 font-medium">
                  Supplier
                </th>
                <th scope="col" className="px-3 py-2 text-right font-medium">
                  Price
                </th>
                <th scope="col" className="px-3 py-2 text-right font-medium">
                  Lead time
                </th>
                <th scope="col" className="px-3 py-2 text-right font-medium">
                  Minimum order
                </th>
                <th scope="col" className="px-5 py-2 text-right font-medium">
                  Order in multiples of
                </th>
              </tr>
            </thead>
            <tbody className="divide-y divide-line">
              {product.suppliers.map((s) => (
                <tr key={s.supplierId}>
                  <td className="px-5 py-2.5">
                    <Link to={`/suppliers/${s.supplierId}`} className="font-medium text-brand underline">
                      {s.supplierName}
                    </Link>{' '}
                    {s.preferred && <Badge tone="good">Preferred</Badge>}
                    {s.supplierSku && <span className="block text-ink-soft">Their SKU: {s.supplierSku}</span>}
                  </td>
                  <td className="px-3 py-2.5 text-right tabular-nums">
                    {s.unitPrice === null ? '—' : formatMoney(s.unitPrice, currency)}
                  </td>
                  <td className="px-3 py-2.5 text-right tabular-nums">
                    {s.effectiveLeadTimeDays} {s.effectiveLeadTimeDays === 1 ? 'day' : 'days'}
                    {s.leadTimeDays === null && <span className="block text-ink-soft">supplier default</span>}
                  </td>
                  <td className="px-3 py-2.5 text-right tabular-nums">
                    {formatQuantity(s.minOrderQty)} {unitLabel(product.unit)}
                  </td>
                  <td className="px-5 py-2.5 text-right tabular-nums">{formatQuantity(s.orderMultiple)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </Card>
  )
}
