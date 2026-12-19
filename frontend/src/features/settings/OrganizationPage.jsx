import { zodResolver } from '@hookform/resolvers/zod'
import { useMutation, useQueryClient } from '@tanstack/react-query'
import { ImageUp, Trash2 } from 'lucide-react'
import { useRef, useState } from 'react'
import { useForm } from 'react-hook-form'
import { z } from 'zod'

import {
  Alert,
  Button,
  Card,
  FormSection,
  InlineLoader,
  PageHeader,
  SelectField,
  TextField,
} from '../../components/ui.jsx'
import { api, ApiError } from '../../lib/api.js'
import { applyServerErrors, optionalEmailField } from '../../lib/forms.js'
import { useOrganization, useReference } from '../../lib/reference.js'
import { can, ME_KEY, useMe } from '../auth/session.js'

const optional = (max) => z.string().trim().max(max, `Use ${max} characters or fewer.`)

const schema = z.object({
  name: z.string().trim().min(1, 'Enter the organisation’s name.').max(120, 'Use 120 characters or fewer.'),
  legalName: optional(200),
  taxNumber: optional(50),
  email: optionalEmailField,
  phone: optional(40),
  website: optional(200),
  addressLine1: optional(200),
  addressLine2: optional(200),
  city: optional(100),
  region: optional(100),
  postalCode: optional(20),
  countryCode: z.string(),
  defaultCurrency: z.string().min(1, 'Choose a currency.'),
  timeZone: z.string().min(1, 'Choose a time zone.'),
  purchaseOrderPrefix: z
    .string()
    .trim()
    .regex(/^[A-Za-z0-9/-]{0,10}$/, 'Use up to 10 letters, digits, - or /.'),
})

/** The API sends null for empty fields; the form works with empty strings. */
function toForm(profile) {
  return Object.fromEntries(Object.entries(profile).map(([k, v]) => [k, v === null ? '' : String(v)]))
}

export function OrganizationPage() {
  const { data: me } = useMe()
  const organization = useOrganization()
  const reference = useReference()
  const editable = can(me, 'MANAGE_SETTINGS')

  return (
    <>
      <PageHeader
        title="Organisation"
        description={
          editable
            ? 'Your details as they appear on purchase orders, and your defaults.'
            : 'Your organisation’s details. Ask an owner to change them.'
        }
      />
      {organization.isPending || reference.isPending ? (
        <InlineLoader />
      ) : organization.isError || reference.isError ? (
        <Alert tone="error">{(organization.error ?? reference.error).message}</Alert>
      ) : (
        <div className="space-y-6">
          <LogoCard hasLogo={organization.data.hasLogo} editable={editable} />
          <ProfileForm profile={organization.data.profile} reference={reference.data} editable={editable} />
        </div>
      )}
    </>
  )
}

function ProfileForm({ profile, reference, editable }) {
  const queryClient = useQueryClient()
  const [notice, setNotice] = useState(null)
  const [formError, setFormError] = useState(null)
  const {
    register,
    handleSubmit,
    setError,
    reset,
    formState: { errors, isSubmitting, isDirty },
  } = useForm({ resolver: zodResolver(schema), defaultValues: toForm(profile) })

  async function onSubmit(values) {
    setNotice(null)
    setFormError(null)
    try {
      const saved = await api('/api/v1/organization', { method: 'PUT', body: values })
      queryClient.setQueryData(['organization'], saved)
      reset(toForm(saved.profile))
      // The organisation's name also appears in the menu.
      queryClient.invalidateQueries({ queryKey: ME_KEY })
      queryClient.invalidateQueries({ queryKey: ['audit'] })
      setNotice('Saved.')
    } catch (error) {
      setFormError(applyServerErrors(error, setError))
    }
  }

  return (
    <Card>
      <form onSubmit={handleSubmit(onSubmit)} noValidate>
        <fieldset disabled={!editable} className="min-w-0">
          <legend className="sr-only">Organisation details</legend>
          <FormSection title="Business" description="Printed at the top of every purchase order.">
            <TextField
              label="Trading name"
              className="sm:col-span-2"
              error={errors.name?.message}
              {...register('name')}
            />
            <TextField
              label="Legal name"
              hint="If different"
              error={errors.legalName?.message}
              {...register('legalName')}
            />
            <TextField
              label="Tax registration number"
              hint="For example a GSTIN or VAT number"
              error={errors.taxNumber?.message}
              {...register('taxNumber')}
            />
          </FormSection>

          <FormSection title="Contact">
            <TextField label="Email" type="email" error={errors.email?.message} {...register('email')} />
            <TextField label="Phone" type="tel" error={errors.phone?.message} {...register('phone')} />
            <TextField
              label="Website"
              className="sm:col-span-2"
              error={errors.website?.message}
              {...register('website')}
            />
          </FormSection>

          <FormSection title="Address">
            <TextField
              label="Address line 1"
              className="sm:col-span-2"
              autoComplete="address-line1"
              error={errors.addressLine1?.message}
              {...register('addressLine1')}
            />
            <TextField
              label="Address line 2"
              className="sm:col-span-2"
              autoComplete="address-line2"
              error={errors.addressLine2?.message}
              {...register('addressLine2')}
            />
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

          <FormSection title="Defaults" description="How stock is valued and when each sales week starts.">
            <SelectField label="Currency" error={errors.defaultCurrency?.message} {...register('defaultCurrency')}>
              {reference.currencies.map((c) => (
                <option key={c.code} value={c.code}>
                  {c.code} · {c.name}
                </option>
              ))}
            </SelectField>
            <TextField
              label="Purchase order prefix"
              hint="Purchase orders are numbered like PO-00001"
              error={errors.purchaseOrderPrefix?.message}
              {...register('purchaseOrderPrefix')}
            />
            <SelectField
              label="Time zone"
              hint="Decides where each sales week starts and ends"
              className="sm:col-span-2"
              error={errors.timeZone?.message}
              {...register('timeZone')}
            >
              {reference.timeZones.map((z) => (
                <option key={z} value={z}>
                  {z.replaceAll('_', ' ')}
                </option>
              ))}
            </SelectField>
          </FormSection>
        </fieldset>

        {editable && (
          <div className="flex flex-wrap items-center gap-4 border-t border-line pt-5">
            <Button type="submit" loading={isSubmitting} disabled={!isDirty}>
              Save changes
            </Button>
            {notice && !isDirty && (
              <span role="status" className="text-sm text-good">
                {notice}
              </span>
            )}
            {formError && <Alert tone="error">{formError}</Alert>}
          </div>
        )}
      </form>
    </Card>
  )
}

const MAX_LOGO_BYTES = 256 * 1024

function LogoCard({ hasLogo, editable }) {
  const queryClient = useQueryClient()
  const input = useRef(null)
  const [version, setVersion] = useState(() => Date.now())
  const [error, setError] = useState(null)

  const refresh = () => {
    setVersion(Date.now())
    queryClient.invalidateQueries({ queryKey: ['organization'] })
    queryClient.invalidateQueries({ queryKey: ['audit'] })
  }
  const upload = useMutation({
    mutationFn: (file) => {
      const form = new FormData()
      form.append('file', file)
      return api('/api/v1/organization/logo', { method: 'PUT', form })
    },
    onSuccess: refresh,
    onError: (e) => setError(e instanceof ApiError ? e.message : 'The upload failed. Please try again.'),
  })
  const remove = useMutation({
    mutationFn: () => api('/api/v1/organization/logo', { method: 'DELETE' }),
    onSuccess: refresh,
    onError: (e) => setError(e.message),
  })

  function choose(event) {
    const file = event.target.files?.[0]
    event.target.value = ''
    setError(null)
    if (!file) return
    if (file.size > MAX_LOGO_BYTES) {
      setError('That file is too large. Use one under 256 KB.')
      return
    }
    upload.mutate(file)
  }

  return (
    <Card title="Logo" description="Shown on purchase orders. PNG or JPEG, under 256 KB. Large images are scaled down.">
      <div className="flex flex-wrap items-center gap-5">
        <div className="grid h-24 w-48 place-items-center rounded-lg border border-dashed border-line bg-ground p-2">
          {hasLogo ? (
            <img
              src={`/api/v1/organization/logo?v=${version}`}
              alt="Your logo"
              className="max-h-full max-w-full object-contain"
            />
          ) : (
            <span className="text-sm text-ink-soft">No logo yet</span>
          )}
        </div>
        {editable && (
          <div className="flex flex-wrap gap-3">
            <input
              ref={input}
              type="file"
              accept="image/png,image/jpeg"
              className="sr-only"
              aria-label="Logo file"
              onChange={choose}
            />
            <Button variant="secondary" loading={upload.isPending} onClick={() => input.current?.click()}>
              <ImageUp aria-hidden="true" className="size-4" />
              {hasLogo ? 'Replace logo' : 'Upload logo'}
            </Button>
            {hasLogo && (
              <Button variant="ghost" loading={remove.isPending} onClick={() => remove.mutate()}>
                <Trash2 aria-hidden="true" className="size-4" />
                Remove
              </Button>
            )}
          </div>
        )}
      </div>
      {error && (
        <Alert tone="error" className="mt-4">
          {error}
        </Alert>
      )}
    </Card>
  )
}
