import { keepPreviousData, useQuery } from '@tanstack/react-query'
import { useDeferredValue, useState } from 'react'
import { Link, useParams } from 'react-router'

import { BackLink, Pagination, SearchBox } from '../../components/lists.jsx'
import { Alert, Badge, Card, InlineLoader, PageHeader } from '../../components/ui.jsx'
import { api } from '../../lib/api.js'
import { formatIsoDate } from '../../lib/money.js'
import { formatQuantity, unitLabel } from '../../lib/units.js'
import { Progress } from './ForecastsPage.jsx'
import { METHODS, percent, signedPercent } from './labels.js'

const PAGE_SIZE = 25

/** One run: how accurate it was overall, and each product's forecast. */
export function ForecastRunPage() {
  const { id } = useParams()
  const run = useQuery({
    queryKey: ['forecast', id],
    queryFn: () => api(`/api/v1/forecasts/${id}`),
    refetchInterval: (query) => (['QUEUED', 'RUNNING'].includes(query.state.data?.status) ? 1500 : false),
  })

  return (
    <>
      <BackLink to="/forecasts">Forecasts</BackLink>
      {run.isPending ? (
        <InlineLoader />
      ) : run.isError ? (
        <>
          <PageHeader title="Forecast" />
          <Alert tone="error">{run.error.status === 404 ? 'This forecast doesn’t exist.' : run.error.message}</Alert>
        </>
      ) : (
        <RunDetail run={run.data} />
      )}
    </>
  )
}

function RunDetail({ run }) {
  const warehouses = useQuery({ queryKey: ['warehouses'], queryFn: () => api('/api/v1/warehouses') })
  const [query, setQuery] = useState('')
  const [warehouse, setWarehouse] = useState('')
  const [lowOnly, setLowOnly] = useState(false)
  const [page, setPage] = useState(0)
  const search = useDeferredValue(query.trim())
  const done = run.status === 'DONE'
  const series = useQuery({
    queryKey: ['forecast-series', run.id, { search, warehouse, lowOnly, page }],
    queryFn: () =>
      api(
        `/api/v1/forecasts/${run.id}/series?${new URLSearchParams({
          q: search,
          lowConfidence: lowOnly,
          page,
          size: PAGE_SIZE,
          ...(warehouse && { warehouse }),
        })}`,
      ),
    enabled: done,
    placeholderData: keepPreviousData,
  })

  return (
    <>
      <PageHeader
        title={`${METHODS[run.method].label} forecast, ${run.horizonWeeks} weeks ahead`}
        description={`Learned from sales up to the week of ${formatIsoDate(run.historyUntil)}. Forecasts are estimates, not certainties.`}
      />
      {(run.status === 'QUEUED' || run.status === 'RUNNING') && (
        <Alert className="mb-6">
          <span className="flex flex-wrap items-center gap-3">
            Working through every product and warehouse… <Progress run={run} />
          </span>
        </Alert>
      )}
      {run.status === 'FAILED' && (
        <Alert tone="error" className="mb-6">
          {run.error}
        </Alert>
      )}
      {done && (
        <>
          <dl className="mb-6 grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
            <Tile label="Items forecast" value={run.seriesTotal - run.withoutForecast} />
            <Tile
              label="Typical error (median WAPE)"
              value={percent(run.medianWape)}
              note="Over 8 past test weeks per item"
            />
            <Tile label="Less certain" value={run.lowConfidence} note="Short history or large past errors" />
            <div className="rounded-xl border border-line bg-surface px-5 py-4">
              <dt className="text-sm text-ink-soft">Methods chosen</dt>
              <dd className="mt-1 space-y-0.5 text-sm">
                {run.methods.map((m) => (
                  <p key={m.method} className="flex justify-between gap-3">
                    <span>{METHODS[m.method].label}</span>
                    <span className="tabular-nums">{m.series}</span>
                  </p>
                ))}
              </dd>
            </div>
          </dl>
          <Card>
            <div className="mb-4 flex flex-wrap items-center gap-3">
              <SearchBox
                label="Search products"
                placeholder="Search by SKU or name"
                value={query}
                onChange={(v) => {
                  setQuery(v)
                  setPage(0)
                }}
              />
              <select
                aria-label="Warehouse"
                value={warehouse}
                onChange={(e) => {
                  setWarehouse(e.target.value)
                  setPage(0)
                }}
                className="h-10 rounded-lg border border-line bg-surface px-3 text-sm"
              >
                <option value="">All warehouses</option>
                {warehouses.data?.map((w) => (
                  <option key={w.id} value={w.id}>
                    {w.code} · {w.name}
                  </option>
                ))}
              </select>
              <label className="flex items-center gap-2 text-sm">
                <input
                  type="checkbox"
                  className="size-4"
                  checked={lowOnly}
                  onChange={(e) => {
                    setLowOnly(e.target.checked)
                    setPage(0)
                  }}
                />
                Only the less certain
              </label>
            </div>
            {series.isPending && <InlineLoader />}
            {series.isError && <Alert tone="error">{series.error.message}</Alert>}
            {series.data && (
              <>
                <div className="-mx-5 overflow-x-auto" aria-busy={series.isFetching}>
                  <table className="w-full min-w-[48rem] text-sm">
                    <caption className="sr-only">Forecast for each product and warehouse</caption>
                    <thead className="border-y border-line text-left text-ink-soft">
                      <tr>
                        <th scope="col" className="px-5 py-2 font-medium">
                          Product
                        </th>
                        <th scope="col" className="px-3 py-2 font-medium">
                          Warehouse
                        </th>
                        <th scope="col" className="px-3 py-2 font-medium">
                          Method
                        </th>
                        <th scope="col" className="px-3 py-2 text-right font-medium">
                          WAPE
                        </th>
                        <th scope="col" className="px-3 py-2 text-right font-medium">
                          Bias
                        </th>
                        <th scope="col" className="px-5 py-2 text-right font-medium">
                          Next 4 weeks
                        </th>
                      </tr>
                    </thead>
                    <tbody className="divide-y divide-line">
                      {series.data.items.map((s) => (
                        <tr key={s.id}>
                          <td className="px-5 py-2.5">
                            <Link to={`/forecasts/series/${s.id}`} className="font-medium text-brand underline">
                              {s.productName}
                            </Link>
                            <span className="block font-mono text-xs text-ink-soft">{s.sku}</span>
                          </td>
                          <td className="px-3 py-2.5 font-mono">{s.warehouseCode}</td>
                          <td className="px-3 py-2.5">
                            {s.method ? METHODS[s.method].label : <span className="text-ink-soft">None</span>}{' '}
                            {s.lowConfidence && s.method && <Badge tone="wait">Less certain</Badge>}
                          </td>
                          <td className="px-3 py-2.5 text-right tabular-nums">{percent(s.wape)}</td>
                          <td className="px-3 py-2.5 text-right tabular-nums">{signedPercent(s.bias)}</td>
                          <td className="px-5 py-2.5 text-right tabular-nums">
                            {s.method ? (
                              <>
                                {formatQuantity(Number(s.nextFourWeeks).toFixed(1))}{' '}
                                <span className="text-ink-soft">{unitLabel(s.unit)}</span>
                              </>
                            ) : (
                              '—'
                            )}
                          </td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
                <Pagination
                  page={page}
                  totalPages={series.data.totalPages}
                  totalItems={series.data.totalItems}
                  noun="item"
                  onChange={setPage}
                />
              </>
            )}
          </Card>
        </>
      )}
    </>
  )
}

function Tile({ label, value, note }) {
  return (
    <div className="rounded-xl border border-line bg-surface px-5 py-4">
      <dt className="text-sm text-ink-soft">{label}</dt>
      <dd className="mt-1 text-2xl font-semibold tabular-nums">{value}</dd>
      {note && <dd className="text-sm text-ink-soft">{note}</dd>}
    </div>
  )
}
