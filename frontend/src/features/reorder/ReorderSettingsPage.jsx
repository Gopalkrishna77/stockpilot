import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'

import { BackLink } from '../../components/lists.jsx'
import { Alert, Button, Card, InlineLoader, PageHeader, SelectField, TextField } from '../../components/ui.jsx'
import { api, ApiError } from '../../lib/api.js'

export const SERVICE_LEVELS = ['0.9', '0.95', '0.975', '0.99', '0.995']

/** The defaults every product uses unless it has a rule of its own. */
export function ReorderSettingsPage() {
  const settings = useQuery({ queryKey: ['reorder', 'settings'], queryFn: () => api('/api/v1/replenishment/settings') })
  return (
    <>
      <BackLink to="/reorder">Reorder</BackLink>
      <PageHeader
        title="Reorder settings"
        description="Defaults for every product and warehouse. A product can have its own rule on its page."
      />
      {settings.isPending && <InlineLoader />}
      {settings.isError && <Alert tone="error">{settings.error.message}</Alert>}
      {settings.data && <SettingsForm key={JSON.stringify(settings.data)} settings={settings.data} />}
    </>
  )
}

function SettingsForm({ settings }) {
  const queryClient = useQueryClient()
  const [level, setLevel] = useState(String(Number(settings.serviceLevel)))
  const [review, setReview] = useState(String(settings.reviewPeriodDays))
  const [errors, setErrors] = useState({})
  const save = useMutation({
    mutationFn: () =>
      api('/api/v1/replenishment/settings', {
        method: 'PUT',
        body: { serviceLevel: level, reviewPeriodDays: Number(review) },
      }),
    onSuccess: (result) => {
      setErrors({})
      queryClient.setQueryData(['reorder', 'settings'], result)
    },
    onError: (error) => {
      if (error instanceof ApiError) setErrors(Object.fromEntries(error.fieldErrors.map((f) => [f.field, f.message])))
    },
  })
  return (
    <Card>
      <form
        noValidate
        onSubmit={(e) => {
          e.preventDefault()
          if (!/^\d{1,2}$/.test(review.trim())) {
            setErrors({ reviewPeriodDays: 'Enter a whole number of days, from 1 to 90.' })
            return
          }
          save.mutate()
        }}
        className="grid gap-4 sm:grid-cols-2"
      >
        <fieldset disabled={!settings.editable} className="contents">
          <SelectField
            label="Service level"
            hint="How often a delivery should arrive before stock runs out. Higher means more safety stock."
            value={level}
            error={errors.serviceLevel}
            onChange={(e) => setLevel(e.target.value)}
          >
            {SERVICE_LEVELS.map((l) => (
              <option key={l} value={l}>
                {Number((Number(l) * 100).toFixed(1))}%
              </option>
            ))}
          </SelectField>
          <TextField
            label="Review period (days)"
            hint="How often you place orders. Each order covers this much demand on top of the lead time."
            inputMode="numeric"
            value={review}
            error={errors.reviewPeriodDays}
            onChange={(e) => setReview(e.target.value)}
          />
        </fieldset>
        {settings.editable ? (
          <div className="flex flex-wrap items-center gap-3 sm:col-span-2">
            <Button type="submit" loading={save.isPending}>
              Save settings
            </Button>
            {save.isSuccess && (
              <p role="status" className="text-sm text-good">
                Saved. Recalculate to use them.
              </p>
            )}
          </div>
        ) : (
          <p className="text-sm text-ink-soft sm:col-span-2">
            Inventory managers, demand planners and the owner can change these.
          </p>
        )}
      </form>
    </Card>
  )
}
