import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import { Link } from 'react-router'

import { Alert, Button, Card, InlineLoader, SelectField, TextField } from '../../components/ui.jsx'
import { api, ApiError } from '../../lib/api.js'
import { formatQuantity, quantityError, unitLabel } from '../../lib/units.js'
import { can, useMe } from '../auth/session.js'
import { servicePercent } from './labels.js'
import { SERVICE_LEVELS } from './ReorderSettingsPage.jsx'

/** This product's reorder rule in each warehouse: the defaults, or its own. */
export function ReorderRulesCard({ product }) {
  const { data: me } = useMe()
  const policies = useQuery({
    queryKey: ['reorder', 'policies', product.id],
    queryFn: () => api(`/api/v1/replenishment/policies/${product.id}`),
  })
  const settings = useQuery({ queryKey: ['reorder', 'settings'], queryFn: () => api('/api/v1/replenishment/settings') })
  const [editing, setEditing] = useState(null)
  const editable = can(me, 'EDIT_REPLENISHMENT_POLICIES')

  return (
    <Card
      title="Reorder rules"
      description={
        <>
          How this product is reordered in each warehouse. Without a rule of its own, it uses the{' '}
          <Link to="/reorder/settings" className="text-brand underline">
            defaults
          </Link>
          .
        </>
      }
      className="mt-6"
    >
      {(policies.isPending || settings.isPending) && <InlineLoader />}
      {policies.isError && <Alert tone="error">{policies.error.message}</Alert>}
      {policies.data && settings.data && (
        <ul className="-my-1 divide-y divide-line">
          {policies.data.map((p) => (
            <li key={p.warehouseId} className="py-3">
              <div className="flex flex-wrap items-center justify-between gap-3">
                <p>
                  <span className="font-mono">{p.warehouseCode}</span>{' '}
                  <span className="text-ink-soft">{p.warehouseName}</span>
                  <span className="block text-sm">
                    {p.excluded
                      ? 'Not reordered.'
                      : [
                          `${servicePercent(p.serviceLevel ?? settings.data.serviceLevel)} service level`,
                          `reviewed every ${p.reviewPeriodDays ?? settings.data.reviewPeriodDays} days`,
                          p.minQuantity !== null &&
                            `without a forecast, ${formatQuantity(p.minQuantity)} to ${formatQuantity(p.maxQuantity)} ${unitLabel(product.unit)}`,
                        ]
                          .filter(Boolean)
                          .join(', ')}
                    {!p.custom && <span className="text-ink-soft"> (defaults)</span>}
                  </span>
                </p>
                {editable && editing !== p.warehouseId && (
                  <Button
                    variant="secondary"
                    onClick={() => setEditing(p.warehouseId)}
                    aria-label={`Change the rule for ${p.warehouseCode}`}
                  >
                    Change
                  </Button>
                )}
              </div>
              {editing === p.warehouseId && <RuleForm product={product} policy={p} onDone={() => setEditing(null)} />}
            </li>
          ))}
        </ul>
      )}
    </Card>
  )
}

function RuleForm({ product, policy, onDone }) {
  const queryClient = useQueryClient()
  const text = (v) => (v === null || v === undefined ? '' : String(Number(v)))
  const [level, setLevel] = useState(policy.serviceLevel === null ? '' : String(Number(policy.serviceLevel)))
  const [review, setReview] = useState(text(policy.reviewPeriodDays))
  const [min, setMin] = useState(text(policy.minQuantity))
  const [max, setMax] = useState(text(policy.maxQuantity))
  const [excluded, setExcluded] = useState(policy.excluded)
  const [errors, setErrors] = useState({})
  const url = `/api/v1/replenishment/policies/${product.id}/${policy.warehouseId}`
  const done = () => {
    queryClient.invalidateQueries({ queryKey: ['reorder', 'policies', product.id] })
    onDone()
  }
  const save = useMutation({
    mutationFn: () =>
      api(url, {
        method: 'PUT',
        body: {
          serviceLevel: level || null,
          reviewPeriodDays: review.trim() ? Number(review) : null,
          minQuantity: min.trim() || null,
          maxQuantity: max.trim() || null,
          excluded,
        },
      }),
    onSuccess: done,
    onError: (error) => {
      if (error instanceof ApiError) setErrors(Object.fromEntries(error.fieldErrors.map((f) => [f.field, f.message])))
    },
  })
  const reset = useMutation({ mutationFn: () => api(url, { method: 'DELETE' }), onSuccess: done })

  function submit(e) {
    e.preventDefault()
    const found = {}
    if (review.trim() && !/^\d{1,2}$/.test(review.trim()))
      found.reviewPeriodDays = 'Enter 1 to 90 days, or leave empty.'
    if (min.trim() && min.trim() !== '0' && quantityError(min, product.unit))
      found.minQuantity = quantityError(min, product.unit)
    if (max.trim() && quantityError(max, product.unit)) found.maxQuantity = quantityError(max, product.unit)
    if (Boolean(min.trim()) !== Boolean(max.trim()))
      found[min.trim() ? 'maxQuantity' : 'minQuantity'] = 'Give both a minimum and a maximum, or neither.'
    setErrors(found)
    if (Object.keys(found).length === 0) save.mutate()
  }

  return (
    <form
      onSubmit={submit}
      noValidate
      className="mt-3 grid gap-4 rounded-lg border border-line bg-ground p-4 sm:grid-cols-2"
      aria-label={`Rule for ${policy.warehouseCode}`}
    >
      <SelectField
        label="Service level"
        value={level}
        error={errors.serviceLevel}
        onChange={(e) => setLevel(e.target.value)}
      >
        <option value="">Use the default</option>
        {SERVICE_LEVELS.map((l) => (
          <option key={l} value={l}>
            {Number((Number(l) * 100).toFixed(1))}%
          </option>
        ))}
      </SelectField>
      <TextField
        label="Review period (days)"
        hint="Empty uses the default"
        inputMode="numeric"
        value={review}
        error={errors.reviewPeriodDays}
        onChange={(e) => setReview(e.target.value)}
      />
      <TextField
        label={`Minimum (${unitLabel(product.unit)})`}
        hint="Only used when there is no tested forecast"
        inputMode="decimal"
        value={min}
        error={errors.minQuantity}
        onChange={(e) => setMin(e.target.value)}
      />
      <TextField
        label={`Maximum (${unitLabel(product.unit)})`}
        hint="Orders top the stock back up to this"
        inputMode="decimal"
        value={max}
        error={errors.maxQuantity}
        onChange={(e) => setMax(e.target.value)}
      />
      <label className="flex items-center gap-2 text-sm sm:col-span-2">
        <input type="checkbox" className="size-4" checked={excluded} onChange={(e) => setExcluded(e.target.checked)} />
        Don’t reorder this product here
      </label>
      <div className="flex flex-wrap gap-3 sm:col-span-2">
        <Button type="submit" loading={save.isPending}>
          Save rule
        </Button>
        {policy.custom && (
          <Button variant="secondary" loading={reset.isPending} onClick={() => reset.mutate()}>
            Back to defaults
          </Button>
        )}
        <Button variant="ghost" onClick={onDone}>
          Cancel
        </Button>
      </div>
      {(save.isError || reset.isError) && !Object.keys(errors).length && (
        <Alert tone="error" className="sm:col-span-2">
          {(save.error ?? reset.error).message}
        </Alert>
      )}
    </form>
  )
}
