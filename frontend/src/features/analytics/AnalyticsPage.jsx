import { useQuery } from '@tanstack/react-query'
import { Download } from 'lucide-react'
import { useState } from 'react'
import { Link, useSearchParams } from 'react-router'

import { ForecastChart, GroupedColumns, HorizontalBars } from '../../components/charts.jsx'
import { Alert, Badge, Button, Card, InlineLoader, PageHeader, SelectField } from '../../components/ui.jsx'
import { api } from '../../lib/api.js'
import { formatDateTime } from '../../lib/labels.js'
import { formatIsoDate, formatMoney } from '../../lib/money.js'
import { formatQuantity, unitLabel } from '../../lib/units.js'
import { percent } from '../forecasts/labels.js'
import { STATUSES as ORDER_STATUSES } from '../purchasing/labels.js'

export const RISKS = {
  OUT: { label: 'Out of stock', tone: 'bad' },
  AT_RISK: { label: 'Runs out before a new order arrives', tone: 'bad' },
  LOW: { label: 'Low', tone: 'wait' },
}

const SLOW_REASONS = {
  NEVER_SOLD: 'Never sold',
  NO_RECENT_SALES: 'No sale in 8 weeks',
  SELLING_SLOWLY: 'Over 26 weeks of stock',
}

const PREVIEW = 10

const HEALTH = {
  OUT: { label: 'Out of stock', href: '#running-short' },
  AT_RISK: { label: 'Runs out before delivery', href: '#running-short' },
  LOW: { label: 'Low', href: '#running-short' },
  HEALTHY: { label: 'Healthy' },
  EXCESS: { label: 'Over 90 days of stock', href: '#excess' },
  NOT_SELLING: { label: 'In stock, not selling', href: '#slow-movers' },
}

function exportUrl(kind, warehouse) {
  return `/api/v1/exports/${kind}.csv${warehouse ? `?warehouse=${warehouse}` : ''}`
}

/** Stock value, what will run short, what is too much, what is arriving and how good the forecasts are. */
export function AnalyticsPage() {
  const [params, setParams] = useSearchParams()
  const warehouse = params.get('warehouse') ?? ''
  const warehouses = useQuery({ queryKey: ['warehouses'], queryFn: () => api('/api/v1/warehouses') })
  const query = warehouse ? `?warehouse=${warehouse}` : ''
  const overview = useQuery({
    queryKey: ['analytics', 'overview', warehouse],
    queryFn: () => api(`/api/v1/analytics/overview${query}`),
  })
  const o = overview.data

  return (
    <>
      <PageHeader
        title="Analytics"
        description="Worked out from current stock, the latest forecast and open purchase orders, each time you open the page."
        actions={
          <SelectField
            label="Warehouse"
            value={warehouse}
            onChange={(e) => setParams(e.target.value ? { warehouse: e.target.value } : {}, { replace: true })}
            className="min-w-52"
          >
            <option value="">All warehouses</option>
            {(warehouses.data ?? [])
              .filter((w) => !w.archived)
              .map((w) => (
                <option key={w.id} value={w.id}>
                  {w.name} ({w.code})
                </option>
              ))}
          </SelectField>
        }
      />
      {overview.isPending && <InlineLoader />}
      {overview.isError && <Alert tone="error">{overview.error.message}</Alert>}
      {o && (
        <div className="space-y-6">
          <dl className="grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
            <Tile
              label="Stock value"
              value={formatMoney(o.stockValue, o.currency)}
              note={`${o.itemsInStock} items in stock`}
            />
            <Tile
              label="Running short"
              value={o.risk.out + o.risk.atRisk}
              note={`${o.risk.out} out of stock · ${o.risk.low} low`}
              href="#running-short"
            />
            <Tile
              label="Excess stock"
              value={formatMoney(o.excess.value, o.currency)}
              note={`${o.excess.items} items over ${o.excessDays} days of cover`}
              href="#excess"
            />
            <Tile
              label="Slow movers"
              value={formatMoney(o.slow.value, o.currency)}
              note={`${o.slow.items} items`}
              href="#slow-movers"
            />
          </dl>

          <SalesTrend warehouse={warehouse} currency={o.currency} />

          <Card
            title="Stock health"
            description="Every product in every warehouse, by how long its stock lasts at the expected rate of sale."
          >
            <HorizontalBars
              title="Items by cover"
              labelWidth="13rem"
              rows={o.health.map((h) => ({
                label: HEALTH[h.label].label,
                href: h.items > 0 ? HEALTH[h.label].href : undefined,
                value: h.items,
                display: `${h.items} ${h.items === 1 ? 'item' : 'items'} · ${formatMoney(h.value, o.currency)}`,
              }))}
            />
          </Card>

          <Card
            title="Stock value"
            description={`At weighted average cost.${o.byWarehouse.length > 1 ? ` ${o.byWarehouse.map((w) => `${w.label} ${formatMoney(w.value, o.currency)}`).join(' · ')}.` : ''}`}
          >
            {o.byCategory.length === 0 ? (
              <p className="text-sm text-ink-soft">Nothing in stock.</p>
            ) : (
              <HorizontalBars
                title="By category"
                labelWidth="11rem"
                rows={o.byCategory.map((c) => ({
                  label: c.label,
                  value: Number(c.value),
                  display: `${formatMoney(c.value, o.currency)} · ${c.items} ${c.items === 1 ? 'item' : 'items'}`,
                }))}
              />
            )}
          </Card>

          <RunningShort warehouse={warehouse} overview={o} />
          <Excess warehouse={warehouse} currency={o.currency} days={o.excessDays} />
          <SlowMovers warehouse={warehouse} currency={o.currency} />
          <Arriving warehouse={warehouse} receipts={o.receipts} currency={o.currency} />
          <SupplierLeadTimes />
          <Accuracy />
          <Downloads warehouse={warehouse} />
        </div>
      )}
    </>
  )
}

function Tile({ label, value, note, href }) {
  return (
    <div className="rounded-xl border border-line bg-surface px-5 py-4">
      <dt className="text-sm text-ink-soft">{label}</dt>
      <dd className="mt-1 text-2xl font-semibold tabular-nums">
        {href ? (
          <a href={href} className="underline-offset-4 hover:underline">
            {value}
          </a>
        ) : (
          value
        )}
      </dd>
      <dd className="text-sm text-ink-soft">{note}</dd>
    </div>
  )
}

function DownloadLink({ kind, warehouse, children = 'Download CSV' }) {
  return (
    <a
      href={exportUrl(kind, warehouse)}
      download
      className="inline-flex items-center gap-1.5 text-sm font-medium text-brand underline"
    >
      <Download aria-hidden="true" className="size-4" />
      {children}
    </a>
  )
}

/** A table that shows the first rows, with a button for the rest. */
function Table({ caption, columns, rows, rowKey, minWidth = '44rem' }) {
  const [all, setAll] = useState(false)
  const shown = all ? rows : rows.slice(0, PREVIEW)
  return (
    <>
      <div className="-mx-5 -my-4 overflow-x-auto">
        <table className="w-full text-sm" style={{ minWidth }}>
          <caption className="sr-only">{caption}</caption>
          <thead className="border-b border-line text-left text-ink-soft">
            <tr>
              {columns.map((c, i) => (
                <th
                  key={c.header}
                  scope="col"
                  className={`py-2 font-medium ${i === 0 ? 'pl-5' : 'pl-3'} ${i === columns.length - 1 ? 'pr-5' : 'pr-3'} ${c.right ? 'text-right' : ''}`}
                >
                  {c.header}
                </th>
              ))}
            </tr>
          </thead>
          <tbody className="divide-y divide-line">
            {shown.map((r) => (
              <tr key={rowKey(r)}>
                {columns.map((c, i) => (
                  <td
                    key={c.header}
                    className={`py-2.5 ${i === 0 ? 'pl-5' : 'pl-3'} ${i === columns.length - 1 ? 'pr-5' : 'pr-3'} ${c.right ? 'text-right tabular-nums' : ''}`}
                  >
                    {c.cell(r)}
                  </td>
                ))}
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      {rows.length > PREVIEW && (
        <div className="mt-6">
          <Button variant="secondary" onClick={() => setAll(!all)}>
            {all ? `Show the first ${PREVIEW}` : `Show all ${rows.length}`}
          </Button>
        </div>
      )}
    </>
  )
}

function product(r) {
  return (
    <>
      <Link to={`/products/${r.productId}`} className="font-medium text-brand underline">
        {r.productName}
      </Link>
      <span className="block font-mono text-xs text-ink-soft">{r.sku}</span>
    </>
  )
}

function qty(value, unit) {
  return (
    <>
      {formatQuantity(value)} <span className="text-ink-soft">{unitLabel(unit)}</span>
    </>
  )
}

function useList(path, warehouse) {
  return useQuery({
    queryKey: ['analytics', path, warehouse],
    queryFn: () => api(`/api/v1/analytics/${path}${warehouse ? `?warehouse=${warehouse}` : ''}`),
  })
}

function Section({ id, title, description, kind, warehouse, list, empty, children }) {
  return (
    <div id={id} className="scroll-mt-6">
      <Card title={title} description={description} actions={<DownloadLink kind={kind} warehouse={warehouse} />}>
        {list.isPending && <InlineLoader />}
        {list.isError && <Alert tone="error">{list.error.message}</Alert>}
        {list.data?.length === 0 && <p className="text-sm text-ink-soft">{empty}</p>}
        {list.data?.length > 0 && children(list.data)}
      </Card>
    </div>
  )
}

function RunningShort({ warehouse, overview }) {
  const list = useList('stock-risk', warehouse)
  return (
    <Section
      id="running-short"
      title="Running short"
      description={`Days of cover against the supplier’s lead time, at the forecast rate (or the last 13 weeks’ sales). ${overview.risk.coveredByIncoming} covered by goods already on the way.`}
      kind="stock-risk"
      warehouse={warehouse}
      list={list}
      empty="Nothing is running short."
    >
      {(rows) => (
        <Table
          caption="Items running short"
          rowKey={(r) => `${r.productId}-${r.warehouseCode}`}
          rows={rows}
          columns={[
            { header: 'Product', cell: product },
            { header: 'Warehouse', cell: (r) => <span className="font-mono">{r.warehouseCode}</span> },
            {
              header: 'Status',
              cell: (r) => (
                <span className="inline-flex flex-wrap gap-1.5">
                  <Badge tone={RISKS[r.risk].tone}>{RISKS[r.risk].label}</Badge>
                  {r.coveredByIncoming && <Badge tone="good">Covered by orders</Badge>}
                </span>
              ),
            },
            { header: 'Available', right: true, cell: (r) => qty(r.available, r.unit) },
            {
              header: 'Days of cover',
              right: true,
              cell: (r) => (
                <>
                  {formatQuantity(r.coverDays)}
                  <span className="block text-xs text-ink-soft">lead time {r.leadTimeDays}</span>
                </>
              ),
            },
            {
              header: 'On the way',
              right: true,
              cell: (r) => qty(Number(r.inTransit) + Number(r.onOrder), r.unit),
            },
          ]}
        />
      )}
    </Section>
  )
}

function Excess({ warehouse, currency, days }) {
  const list = useList('excess', warehouse)
  return (
    <Section
      id="excess"
      title="Excess stock"
      description={`Stock beyond ${days} days of expected sales, valued at average cost.`}
      kind="excess"
      warehouse={warehouse}
      list={list}
      empty={`Nothing has more than ${days} days of cover.`}
    >
      {(rows) => (
        <Table
          caption="Excess stock"
          rowKey={(r) => `${r.productId}-${r.warehouseCode}`}
          rows={rows}
          columns={[
            { header: 'Product', cell: product },
            { header: 'Warehouse', cell: (r) => <span className="font-mono">{r.warehouseCode}</span> },
            { header: 'Available', right: true, cell: (r) => qty(r.available, r.unit) },
            { header: 'Days of cover', right: true, cell: (r) => formatQuantity(r.coverDays) },
            { header: 'Excess', right: true, cell: (r) => qty(r.excessQuantity, r.unit) },
            { header: 'Excess value', right: true, cell: (r) => formatMoney(r.excessValue, currency) },
          ]}
        />
      )}
    </Section>
  )
}

function SlowMovers({ warehouse, currency }) {
  const list = useList('slow-movers', warehouse)
  return (
    <Section
      id="slow-movers"
      title="Slow movers"
      description="Stock with no sale in 8 weeks, or more than 26 weeks of stock at the last 13 weeks’ rate."
      kind="slow-movers"
      warehouse={warehouse}
      list={list}
      empty="Everything in stock is selling."
    >
      {(rows) => (
        <Table
          caption="Slow movers"
          rowKey={(r) => `${r.productId}-${r.warehouseCode}`}
          rows={rows}
          columns={[
            { header: 'Product', cell: product },
            { header: 'Warehouse', cell: (r) => <span className="font-mono">{r.warehouseCode}</span> },
            { header: 'Why', cell: (r) => SLOW_REASONS[r.reason] },
            { header: 'On hand', right: true, cell: (r) => qty(r.onHand, r.unit) },
            { header: 'Sold in 13 weeks', right: true, cell: (r) => formatQuantity(r.soldLast13Weeks) },
            { header: 'Last sold', right: true, cell: (r) => formatIsoDate(r.lastSold) },
            { header: 'Value', right: true, cell: (r) => formatMoney(r.value, currency) },
          ]}
        />
      )}
    </Section>
  )
}

function Arriving({ warehouse, receipts, currency }) {
  const list = useList('upcoming-receipts', warehouse)
  return (
    <Section
      id="arriving"
      title="Arriving"
      description={`${formatMoney(receipts.openValue, currency)} still to arrive on approved and sent orders. ${receipts.late} late, ${receipts.nextSevenDays} due in the next 7 days, ${receipts.notSent} not sent yet.`}
      kind="upcoming-receipts"
      warehouse={warehouse}
      list={list}
      empty="No goods are on order."
    >
      {(rows) => (
        <Table
          caption="Goods arriving"
          rowKey={(r) => r.orderId}
          rows={rows}
          minWidth="40rem"
          columns={[
            {
              header: 'Order',
              cell: (r) => (
                <Link to={`/purchase-orders/${r.orderId}`} className="font-mono font-medium text-brand underline">
                  {r.number}
                </Link>
              ),
            },
            { header: 'Supplier', cell: (r) => r.supplierName },
            { header: 'Warehouse', cell: (r) => <span className="font-mono">{r.warehouseCode}</span> },
            {
              header: 'Expected',
              cell: (r) => (
                <span className="inline-flex flex-wrap items-center gap-1.5">
                  {r.expectedOn ? formatIsoDate(r.expectedOn) : ORDER_STATUSES[r.status].label + ', not sent'}
                  {r.late && <Badge tone="bad">Late</Badge>}
                </span>
              ),
            },
            { header: 'Still to arrive', right: true, cell: (r) => formatMoney(r.openValue, r.currency) },
          ]}
        />
      )}
    </Section>
  )
}

function SalesTrend({ warehouse, currency }) {
  const trend = useList('sales-trend', warehouse)
  const t = trend.data
  return (
    <Card
      title="Sales trend"
      description="Valued at each product’s standard cost, so cases, kilos and packs add up. The forecast is the latest run."
    >
      {trend.isPending && <InlineLoader />}
      {trend.isError && <Alert tone="error">{trend.error.message}</Alert>}
      {t && t.weeks.length === 0 && <p className="text-sm text-ink-soft">No sales or forecast yet.</p>}
      {t && t.weeks.length > 0 && (
        <ForecastChart
          title={`Weekly sales at cost (${t.currency}), last 52 weeks and the forecast`}
          rows={t.weeks.map((w) => ({
            week: w.week,
            actual: w.actual === null ? null : Number(w.actual),
            forecast: w.forecast === null ? null : Number(w.forecast),
            low: null,
            high: null,
          }))}
          nowWeek={t.lastActualWeek ?? t.weeks[0].week}
          format={(v) => formatMoney(v.toFixed(2), currency)}
          range={false}
          actualName="Sales"
        />
      )}
    </Card>
  )
}

/** Expected against actual lead time, for suppliers that have delivered against an order. */
function SupplierLeadTimes() {
  const leadTimes = useQuery({
    queryKey: ['purchase-orders', 'lead-times', 'all'],
    queryFn: () => api('/api/v1/purchase-orders/lead-times'),
  })
  const rows = leadTimes.data ?? []
  const days = (n) => `${Number(n)} ${Number(n) === 1 ? 'day' : 'days'}`
  return (
    <Card
      title="Supplier lead times"
      description="Days from sending an order to its first delivery, against what each supplier’s terms say. All warehouses."
    >
      {leadTimes.isPending && <InlineLoader />}
      {leadTimes.isError && <Alert tone="error">{leadTimes.error.message}</Alert>}
      {leadTimes.isSuccess && rows.length === 0 && (
        <p className="text-sm text-ink-soft">Nothing has been delivered against a purchase order yet.</p>
      )}
      {rows.length > 0 && (
        <GroupedColumns
          title="Expected and actual lead time"
          categories={rows.map((r) => r.supplierName)}
          categoryLabel="Supplier"
          axisLabel={(name) => name.split(' ')[0]}
          format={{ axis: (v) => (Number.isInteger(v) ? String(v) : '') }}
          series={[
            {
              name: 'Expected',
              color: 'var(--series-1)',
              values: rows.map((r) => r.expectedDays),
              labels: rows.map((r) => days(r.expectedDays)),
            },
            {
              name: 'Average actual',
              color: 'var(--series-2)',
              values: rows.map((r) => Number(r.averageDays)),
              labels: rows.map((r) => `${days(r.averageDays)} · ${r.onTime} of ${r.orders} on time`),
            },
          ]}
        />
      )}
    </Card>
  )
}

function Accuracy() {
  const accuracy = useQuery({ queryKey: ['analytics', 'accuracy'], queryFn: () => api('/api/v1/analytics/accuracy') })
  const a = accuracy.data
  return (
    <div id="accuracy" className="scroll-mt-6">
      <Card
        title="Forecast accuracy"
        description="WAPE: the forecast’s total error as a share of actual sales. Lower is better."
      >
        {accuracy.isPending && <InlineLoader />}
        {accuracy.isError && <Alert tone="error">{accuracy.error.message}</Alert>}
        {a && !a.summary && <p className="text-sm text-ink-soft">No forecast has been run yet.</p>}
        {a?.summary && (
          <div className="grid gap-6">
            <p className="text-sm">
              The latest forecast ({formatDateTime(a.summary.createdAt)}) has a median tested WAPE of{' '}
              <strong>{percent(a.summary.medianWape)}</strong> over {a.summary.series} product and warehouse pairs;{' '}
              {a.summary.lowConfidence} are marked less certain.{' '}
              <Link to={`/forecasts/${a.summary.runId}`} className="font-medium text-brand underline">
                See the forecast
              </Link>
            </p>
            {a.categories.length > 0 && (
              <HorizontalBars
                title="Median WAPE by category"
                labelWidth="11rem"
                rows={a.categories.map((c) => ({
                  label: c.category,
                  value: Number(c.medianWape),
                  display: `${percent(c.medianWape)} · ${c.series} series`,
                }))}
              />
            )}
            {a.leastAccurate.length > 0 && (
              <div>
                <h3 className="mb-2 font-semibold">Least accurate</h3>
                <ul className="divide-y divide-line text-sm">
                  {a.leastAccurate.map((s) => (
                    <li key={s.seriesId} className="flex flex-wrap items-baseline justify-between gap-3 py-2">
                      <Link to={`/forecasts/series/${s.seriesId}`} className="text-brand underline">
                        {s.productName}{' '}
                        <span className="font-mono text-xs">
                          ({s.sku}, {s.warehouseCode})
                        </span>
                      </Link>
                      <span className="tabular-nums">
                        {percent(s.wape)}
                        {s.lowConfidence && <span className="text-ink-soft"> · less certain</span>}
                      </span>
                    </li>
                  ))}
                </ul>
              </div>
            )}
            <div>
              <h3 className="mb-1 font-semibold">Against what actually sold</h3>
              {a.realised.length === 0 ? (
                <p className="text-sm text-ink-soft">
                  No forecast has met real sales yet. Once sales for the forecast weeks are imported, each forecast is
                  compared with them here.
                </p>
              ) : (
                <ul className="divide-y divide-line text-sm">
                  {a.realised.map((r) => (
                    <li key={r.runId} className="flex flex-wrap justify-between gap-3 py-2">
                      <span>
                        Forecast of {formatDateTime(r.createdAt)}, {r.weeks} {r.weeks === 1 ? 'week' : 'weeks'} so far
                      </span>
                      <span className="tabular-nums">
                        actual WAPE <strong>{percent(r.actualWape)}</strong>, tested {percent(r.backtestWape)}
                      </span>
                    </li>
                  ))}
                </ul>
              )}
            </div>
          </div>
        )}
      </Card>
    </div>
  )
}

function Downloads({ warehouse }) {
  return (
    <Card
      title="Downloads"
      description="CSV files that open in any spreadsheet. Each download is recorded in the audit log."
    >
      <ul className="grid gap-3 sm:grid-cols-2">
        <li>
          <DownloadLink kind="stock" warehouse={warehouse}>
            Stock on hand, value and cover
          </DownloadLink>
        </li>
        <li>
          <DownloadLink kind="movements" warehouse={warehouse}>
            Stock ledger (latest 50,000 movements)
          </DownloadLink>
        </li>
        <li>
          <DownloadLink kind="stock-risk" warehouse={warehouse}>
            Running short
          </DownloadLink>
        </li>
        <li>
          <DownloadLink kind="excess" warehouse={warehouse}>
            Excess stock
          </DownloadLink>
        </li>
        <li>
          <DownloadLink kind="slow-movers" warehouse={warehouse}>
            Slow movers
          </DownloadLink>
        </li>
        <li>
          <DownloadLink kind="upcoming-receipts" warehouse={warehouse}>
            Goods arriving
          </DownloadLink>
        </li>
      </ul>
    </Card>
  )
}
