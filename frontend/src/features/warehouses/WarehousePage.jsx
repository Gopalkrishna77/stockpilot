import { zodResolver } from '@hookform/resolvers/zod'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import { useForm } from 'react-hook-form'
import { useNavigate, useParams } from 'react-router'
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
  TextField,
} from '../../components/ui.jsx'
import { api } from '../../lib/api.js'
import { applyServerErrors } from '../../lib/forms.js'
import { useReference } from '../../lib/reference.js'
import { can, useMe } from '../auth/session.js'

const optional = (max) => z.string().trim().max(max, `Use ${max} characters or fewer.`)

const schema = z.object({
  code: z
    .string()
    .trim()
    .regex(/^[A-Za-z0-9][A-Za-z0-9-]{0,9}$/, 'Use up to 10 letters, digits or -.'),
  name: z.string().trim().min(1, 'Enter the warehouse’s name.').max(100, 'Use 100 characters or fewer.'),
  addressLine1: optional(200),
  city: optional(100),
  region: optional(100),
  postalCode: optional(20),
  countryCode: z.string(),
  allowNegativeStock: z.boolean(),
})

function toForm(w) {
  const text = (v) => (v === null || v === undefined ? '' : String(v))
  if (!w) return { ...Object.fromEntries(Object.keys(schema.shape).map((k) => [k, ''])), allowNegativeStock: false }
  return {
    ...Object.fromEntries(Object.keys(schema.shape).map((k) => [k, text(w[k])])),
    allowNegativeStock: w.allowNegativeStock,
  }
}

/** Both "new warehouse" and an existing warehouse's page. */
export function WarehousePage() {
  const { id } = useParams()
  const isNew = id === undefined
  const warehouse = useQuery({
    queryKey: ['warehouse', id],
    queryFn: () => api(`/api/v1/warehouses/${id}`),
    enabled: !isNew,
  })
  const reference = useReference()
  const loading = (!isNew && warehouse.isPending) || reference.isPending
  const error = warehouse.error ?? reference.error

  return (
    <>
      <BackLink to="/warehouses">Warehouses</BackLink>
      {loading ? (
        <InlineLoader />
      ) : error ? (
        <>
          <PageHeader title="Warehouse" />
          <Alert tone="error">{error.status === 404 ? 'This warehouse doesn’t exist.' : error.message}</Alert>
        </>
      ) : (
        <>
          <WarehouseForm key={warehouse.data?.id ?? 'new'} warehouse={warehouse.data} reference={reference.data} />
          {warehouse.data && <Locations warehouse={warehouse.data} />}
        </>
      )}
    </>
  )
}

function WarehouseForm({ warehouse, reference }) {
  const { data: me } = useMe()
  const navigate = useNavigate()
  const queryClient = useQueryClient()
  const [formError, setFormError] = useState(null)
  const [saved, setSaved] = useState(false)
  const editable = warehouse ? warehouse.editable : can(me, 'EDIT_CATALOG')
  const {
    register,
    handleSubmit,
    setError,
    formState: { errors, isSubmitting },
  } = useForm({ resolver: zodResolver(schema), defaultValues: toForm(warehouse) })

  async function onSubmit(values) {
    setFormError(null)
    setSaved(false)
    try {
      const result = warehouse
        ? await api(`/api/v1/warehouses/${warehouse.id}`, { method: 'PUT', body: values })
        : await api('/api/v1/warehouses', { method: 'POST', body: values })
      queryClient.invalidateQueries({ queryKey: ['warehouses'] })
      queryClient.setQueryData(['warehouse', result.id], result)
      if (warehouse) setSaved(true)
      else navigate(`/warehouses/${result.id}`, { replace: true })
    } catch (error) {
      setFormError(applyServerErrors(error, setError))
    }
  }

  const archive = useMutation({
    mutationFn: () =>
      api(`/api/v1/warehouses/${warehouse.id}/${warehouse.archived ? 'restore' : 'archive'}`, { method: 'POST' }),
    onSuccess: (result) => {
      queryClient.setQueryData(['warehouse', result.id], result)
      queryClient.invalidateQueries({ queryKey: ['warehouses'] })
    },
  })

  return (
    <>
      <PageHeader
        title={warehouse ? warehouse.name : 'New warehouse'}
        description={warehouse ? <span className="font-mono">{warehouse.code}</span> : undefined}
        actions={
          warehouse?.editable && (
            <Button variant="secondary" loading={archive.isPending} onClick={() => archive.mutate()}>
              {warehouse.archived ? 'Restore' : 'Archive'}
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
            <FormSection title="Warehouse">
              <TextField
                label="Code"
                hint="Short and unique, such as NORTH"
                error={errors.code?.message}
                {...register('code')}
              />
              <TextField label="Name" error={errors.name?.message} {...register('name')} />
              <label className="flex items-start gap-2 text-sm sm:col-span-2">
                <input type="checkbox" className="mt-0.5 size-4" {...register('allowNegativeStock')} />
                <span>
                  <span className="font-medium">Allow negative stock</span>
                  <span className="block text-ink-soft">
                    Lets goods be shipped before their receipt is recorded. Off by default, so stock can never go below
                    zero.
                  </span>
                </span>
              </label>
            </FormSection>
            <FormSection title="Address">
              <TextField label="Address" error={errors.addressLine1?.message} {...register('addressLine1')} />
              <TextField label="City" error={errors.city?.message} {...register('city')} />
              <TextField label="State or region" error={errors.region?.message} {...register('region')} />
              <TextField label="Postal code" error={errors.postalCode?.message} {...register('postalCode')} />
              <SelectField label="Country" error={errors.countryCode?.message} {...register('countryCode')}>
                <option value="">Not set</option>
                {reference.countries.map((c) => (
                  <option key={c.code} value={c.code}>
                    {c.name}
                  </option>
                ))}
              </SelectField>
            </FormSection>
          </fieldset>
          {editable && (
            <div className="flex flex-wrap items-center gap-3 border-t border-line pt-5">
              <Button type="submit" loading={isSubmitting}>
                {warehouse ? 'Save changes' : 'Add warehouse'}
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

function Locations({ warehouse }) {
  const queryClient = useQueryClient()
  const [code, setCode] = useState('')
  const [description, setDescription] = useState('')
  const saved = (result) => queryClient.setQueryData(['warehouse', warehouse.id], result)
  const add = useMutation({
    mutationFn: () =>
      api(`/api/v1/warehouses/${warehouse.id}/locations`, {
        method: 'POST',
        body: { code, description: description || null },
      }),
    onSuccess: (result) => {
      setCode('')
      setDescription('')
      saved(result)
    },
  })
  const toggle = useMutation({
    mutationFn: (location) =>
      api(`/api/v1/warehouses/${warehouse.id}/locations/${location.id}`, {
        method: 'PUT',
        body: { code: location.code, description: location.description, archived: !location.archived },
      }),
    onSuccess: saved,
  })

  return (
    <Card
      title="Bins and shelves"
      description="Optional. Use them to record exactly where goods are put away."
      className="mt-6"
    >
      {warehouse.editable && (
        <form
          noValidate
          onSubmit={(e) => {
            e.preventDefault()
            add.mutate()
          }}
          className="mb-4 flex flex-wrap items-end gap-3"
        >
          <label className="w-40 text-sm font-medium">
            Code
            <input
              value={code}
              maxLength={20}
              placeholder="A-01"
              onChange={(e) => setCode(e.target.value)}
              className="mt-1.5 block h-10 w-full rounded-lg border border-line bg-surface px-3 font-normal uppercase"
            />
          </label>
          <label className="min-w-0 flex-1 text-sm font-medium">
            Description
            <input
              value={description}
              maxLength={100}
              placeholder="Dry goods, aisle A"
              onChange={(e) => setDescription(e.target.value)}
              className="mt-1.5 block h-10 w-full rounded-lg border border-line bg-surface px-3 font-normal"
            />
          </label>
          <Button type="submit" loading={add.isPending} disabled={!code.trim()}>
            Add bin
          </Button>
        </form>
      )}
      {(add.error || toggle.error) && (
        <Alert tone="error" className="mb-4">
          {(add.error ?? toggle.error).fieldErrors?.[0]?.message ?? (add.error ?? toggle.error).message}
        </Alert>
      )}
      {warehouse.locations.length === 0 ? (
        <p className="text-sm text-ink-soft">No bins yet. Stock can still be kept in the warehouse as a whole.</p>
      ) : (
        <ul className="-mx-5 divide-y divide-line border-t border-line">
          {warehouse.locations.map((l) => (
            <li key={l.id} className="flex flex-wrap items-center justify-between gap-3 px-5 py-2.5">
              <span>
                <span className="font-mono">{l.code}</span>
                {l.description && <span className="text-ink-soft"> · {l.description}</span>}{' '}
                {l.archived && <Badge>Archived</Badge>}
              </span>
              {warehouse.editable && (
                <Button
                  variant="ghost"
                  onClick={() => toggle.mutate(l)}
                  aria-label={`${l.archived ? 'Restore' : 'Archive'} bin ${l.code}`}
                >
                  {l.archived ? 'Restore' : 'Archive'}
                </Button>
              )}
            </li>
          ))}
        </ul>
      )}
    </Card>
  )
}
