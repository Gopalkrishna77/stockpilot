import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { TrendingUp } from 'lucide-react'
import { useState } from 'react'
import { Link, useNavigate } from 'react-router'

import { Alert, Badge, Button, Card, EmptyState, InlineLoader, PageHeader, SelectField } from '../../components/ui.jsx'
import { api } from '../../lib/api.js'
import { formatDateTime } from '../../lib/labels.js'
import { formatIsoDate } from '../../lib/money.js'
import { can, useMe } from '../auth/session.js'
import { METHODS, percent } from './labels.js'

const STATUS = {
  QUEUED: { label: 'Waiting to start', tone: 'wait' },
  RUNNING: { label: 'Running', tone: 'wait' },
  DONE: { label: 'Done', tone: 'good' },
  FAILED: { label: 'Failed', tone: 'bad' },
}

/** Polls while a run is working, so progress shows without reloading. */
export function useRuns() {
  return useQuery({
    queryKey: ['forecasts'],
    queryFn: () => api('/api/v1/forecasts'),
    refetchInterval: (query) =>
      query.state.data?.some((r) => r.status === 'QUEUED' || r.status === 'RUNNING') ? 1500 : false,
  })
}

export function ForecastsPage() {
  const { data: me } = useMe()
  const runs = useRuns()
  const busy = runs.data?.some((r) => r.status === 'QUEUED' || r.status === 'RUNNING')

  return (
    <>
      <PageHeader
        title="Forecasts"
        description="Weekly demand estimates for every product and warehouse, learned from sales history. Each forecast is tested on past weeks it never saw, so you can see how far to trust it."
      />
      {can(me, 'RUN_FORECASTS') && <StartRun disabled={busy} />}
      <Card title="Runs" className={can(me, 'RUN_FORECASTS') ? 'mt-6' : ''}>
        {runs.isPending && <InlineLoader />}
        {runs.isError && <Alert tone="error">{runs.error.message}</Alert>}
        {runs.data?.length === 0 && (
          <EmptyState icon={TrendingUp} title="No forecasts yet">
            Import sales history, then start a forecast.
          </EmptyState>
        )}
        {runs.data?.length > 0 && (
          <ul className="-mx-5 -my-4 divide-y divide-line">
            {runs.data.map((r) => (
              <li key={r.id}>
                <Link
                  to={`/forecasts/${r.id}`}
                  className="grid gap-1 px-5 py-3 hover:bg-ground sm:grid-cols-[minmax(0,1.4fr)_10rem_minmax(0,1fr)] sm:items-center sm:gap-4"
                >
                  <span className="min-w-0">
                    <span className="block font-medium">
                      {METHODS[r.method].label}, {r.horizonWeeks} weeks ahead
                    </span>
                    <span className="block text-sm text-ink-soft">
                      Sales up to the week of {formatIsoDate(r.historyUntil)} · {r.createdBy},{' '}
                      {formatDateTime(r.createdAt)}
                    </span>
                  </span>
                  <span>
                    <Badge tone={STATUS[r.status].tone}>{STATUS[r.status].label}</Badge>
                  </span>
                  <span className="text-sm text-ink-soft">
                    {r.status === 'RUNNING' || r.status === 'QUEUED' ? (
                      <Progress run={r} />
                    ) : r.status === 'DONE' ? (
                      `${r.seriesTotal} items · typical error ${percent(r.medianWape)}`
                    ) : (
                      r.error
                    )}
                  </span>
                </Link>
              </li>
            ))}
          </ul>
        )}
      </Card>
    </>
  )
}

export function Progress({ run }) {
  const total = Math.max(run.seriesTotal, 1)
  return (
    <span className="flex items-center gap-2">
      <progress
        value={run.seriesDone}
        max={total}
        aria-label="Forecast progress"
        className="h-2 w-24 accent-[var(--brand)]"
      />
      {run.seriesTotal === 0 ? 'Starting…' : `${run.seriesDone} of ${run.seriesTotal}`}
    </span>
  )
}

function StartRun({ disabled }) {
  const queryClient = useQueryClient()
  const navigate = useNavigate()
  const [method, setMethod] = useState('AUTO')
  const [horizon, setHorizon] = useState('13')
  const start = useMutation({
    mutationFn: () => api('/api/v1/forecasts', { method: 'POST', body: { method, horizonWeeks: Number(horizon) } }),
    onSuccess: (run) => {
      queryClient.invalidateQueries({ queryKey: ['forecasts'] })
      navigate(`/forecasts/${run.id}`)
    },
  })
  return (
    <Card title="New forecast" description="Runs in the background; you can leave this page.">
      <form
        noValidate
        onSubmit={(e) => {
          e.preventDefault()
          start.mutate()
        }}
        className="grid items-end gap-4 sm:grid-cols-[minmax(0,1fr)_12rem_auto]"
      >
        <SelectField
          label="Method"
          hint={METHODS[method].description}
          value={method}
          onChange={(e) => setMethod(e.target.value)}
        >
          {Object.entries(METHODS).map(([value, m]) => (
            <option key={value} value={value}>
              {m.label}
            </option>
          ))}
        </SelectField>
        <SelectField label="Weeks ahead" value={horizon} onChange={(e) => setHorizon(e.target.value)}>
          {[4, 8, 13, 26].map((w) => (
            <option key={w} value={w}>
              {w} weeks
            </option>
          ))}
        </SelectField>
        <Button type="submit" loading={start.isPending} disabled={disabled}>
          {disabled ? 'A forecast is running' : 'Start forecast'}
        </Button>
      </form>
      {start.isError && (
        <Alert tone="error" className="mt-3">
          {start.error.message}
        </Alert>
      )}
    </Card>
  )
}
