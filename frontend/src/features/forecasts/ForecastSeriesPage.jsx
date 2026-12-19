import { useQuery } from '@tanstack/react-query'
import { Link, useParams } from 'react-router'

import { ForecastChart } from '../../components/charts.jsx'
import { BackLink } from '../../components/lists.jsx'
import { Alert, Badge, Card, InlineLoader, PageHeader } from '../../components/ui.jsx'
import { api } from '../../lib/api.js'
import { formatIsoDate } from '../../lib/money.js'
import { formatQuantity, unitLabel } from '../../lib/units.js'
import { MEASURES, METHODS, percent, signedPercent } from './labels.js'

const ORDER = ['window', 'alpha', 'beta', 'gamma', 'season']

const PARAMETER_NAMES = {
  window: 'Weeks averaged',
  alpha: 'α (level smoothing)',
  beta: 'β (trend smoothing)',
  gamma: 'γ (seasonal smoothing)',
  season: 'Season length (weeks)',
}

/** One product in one warehouse: the forecast, how it was chosen, and how accurate it was. */
export function ForecastSeriesPage() {
  const { seriesId } = useParams()
  const series = useQuery({
    queryKey: ['forecast-detail', seriesId],
    queryFn: () => api(`/api/v1/forecasts/series/${seriesId}`),
  })
  if (series.isPending) return <InlineLoader />
  if (series.isError) {
    return (
      <>
        <BackLink to="/forecasts">Forecasts</BackLink>
        <Alert tone="error">
          {series.error.status === 404 ? 'This forecast doesn’t exist.' : series.error.message}
        </Alert>
      </>
    )
  }
  return <SeriesDetail s={series.data} />
}

function SeriesDetail({ s }) {
  const unit = unitLabel(s.unit)
  const rows = buildRows(s)
  const format = (v) => `${formatQuantity(Number(v).toFixed(1))} ${unit}`
  const total = s.forecast.reduce((sum, f) => sum + Number(f.quantity), 0)

  return (
    <>
      <BackLink to={`/forecasts/${s.runId}`}>This forecast run</BackLink>
      <PageHeader
        title={s.productName}
        description={
          <span className="inline-flex flex-wrap items-center gap-2">
            <span className="font-mono">{s.sku}</span> · {s.warehouseName} ({s.warehouseCode}) ·{' '}
            {s.method ? METHODS[s.method].label : 'No forecast'}
            {s.lowConfidence && s.method && <Badge tone="wait">Less certain</Badge>}
          </span>
        }
        actions={
          <Link to={`/products/${s.productId}`} className="text-sm font-medium text-brand underline">
            Product and stock
          </Link>
        }
      />
      {s.note && <Alert className="mb-6">{s.note}</Alert>}

      {s.method && (
        <Card>
          <ForecastChart
            title={`Weekly demand and forecast, in ${unit}`}
            rows={rows}
            nowWeek={s.historyUntil}
            format={format}
          />
          <p className="mt-3 text-sm text-ink-soft">
            Estimated demand over the next {s.horizonWeeks} weeks: <strong className="text-ink">{format(total)}</strong>
            . Before “Now”, the orange line is what this method would have forecast at the last test point, without
            seeing those weeks.
          </p>
        </Card>
      )}

      {s.method && (
        <Card
          title="How accurate it has been"
          className="mt-6"
          description={`Tested at ${s.origins} past points, ${s.horizonWeeks} weeks ahead each time, on weeks the method never saw.`}
        >
          {s.origins === 0 ? (
            <p className="text-sm text-ink-soft">Not enough history to test this forecast yet.</p>
          ) : (
            <dl className="grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
              {[
                ['wape', percent(s.wape)],
                ['bias', signedPercent(s.bias)],
                ['mae', format(s.mae)],
                ['rmse', format(s.rmse)],
              ].map(([key, value]) => (
                <div key={key} className="rounded-lg border border-line px-4 py-3">
                  <dt className="text-sm font-medium">{MEASURES[key].label}</dt>
                  <dd className="text-xl font-semibold tabular-nums">{value}</dd>
                  <dd className="mt-1 text-xs text-ink-soft">{MEASURES[key].description}</dd>
                </div>
              ))}
            </dl>
          )}
        </Card>
      )}

      <Card
        title="Methods tried"
        className="mt-6"
        description={
          s.runMethod === 'AUTO'
            ? 'Each method that suits this item was tested the same way; the one with the lowest WAPE was chosen.'
            : `This run used ${METHODS[s.runMethod].label} only.`
        }
      >
        <div className="-mx-5 overflow-x-auto">
          <table className="w-full min-w-[40rem] text-sm">
            <caption className="sr-only">Methods tried and their test results</caption>
            <thead className="border-y border-line text-left text-ink-soft">
              <tr>
                <th scope="col" className="px-5 py-2 font-medium">
                  Method
                </th>
                <th scope="col" className="px-3 py-2 text-right font-medium">
                  WAPE
                </th>
                <th scope="col" className="px-3 py-2 text-right font-medium">
                  Bias
                </th>
                <th scope="col" className="px-5 py-2 text-right font-medium">
                  MAE
                </th>
              </tr>
            </thead>
            <tbody className="divide-y divide-line">
              {s.candidates.map((c) => (
                <tr key={c.method}>
                  <td className="px-5 py-2.5">
                    <span className="font-medium">{METHODS[c.method].label}</span>{' '}
                    {c.method === s.method && <Badge tone="good">Chosen</Badge>}
                    {!c.applies && <span className="block text-ink-soft">{c.reason}</span>}
                  </td>
                  <td className="px-3 py-2.5 text-right tabular-nums">{c.applies ? percent(c.wape) : '—'}</td>
                  <td className="px-3 py-2.5 text-right tabular-nums">{c.applies ? signedPercent(c.bias) : '—'}</td>
                  <td className="px-5 py-2.5 text-right tabular-nums">{c.applies ? format(c.mae) : '—'}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
        {s.method && Object.keys(s.parameters).length > 0 && (
          <>
            <h3 className="mt-5 text-sm font-semibold">Settings it chose</h3>
            <dl className="mt-2 flex flex-wrap gap-x-6 gap-y-1 text-sm">
              {Object.entries(s.parameters)
                .sort(([a], [b]) => ORDER.indexOf(a) - ORDER.indexOf(b))
                .map(([key, value]) => (
                  <div key={key} className="flex gap-2">
                    <dt className="text-ink-soft">{PARAMETER_NAMES[key] ?? key}</dt>
                    <dd className="tabular-nums">{value}</dd>
                  </div>
                ))}
            </dl>
            <p className="mt-2 text-xs text-ink-soft">
              Chosen from the history before each test point only, so the test can’t be gamed.
            </p>
          </>
        )}
        <p className="mt-4 text-sm text-ink-soft">
          {s.historyWeeks} weeks of history up to {formatIsoDate(s.historyUntil)}, {s.zeroWeeks} of them without sales.
        </p>
      </Card>
    </>
  )
}

/** One row per week: actual sales, the test forecast before “Now”, and the forecast with its range after. */
function buildRows(s) {
  const byWeek = new Map()
  const row = (week) => {
    if (!byWeek.has(week)) byWeek.set(week, { week, actual: null, forecast: null, low: null, high: null })
    return byWeek.get(week)
  }
  for (const h of s.history.filter((h) => h.week <= s.historyUntil)) row(h.week).actual = Number(h.quantity)
  for (const b of s.backtest) row(b.week).forecast = Number(b.forecast)
  for (const f of s.forecast) {
    const r = row(f.week)
    r.forecast = Number(f.quantity)
    r.low = Number(f.low)
    r.high = Number(f.high)
  }
  return [...byWeek.values()].sort((a, b) => a.week.localeCompare(b.week))
}
