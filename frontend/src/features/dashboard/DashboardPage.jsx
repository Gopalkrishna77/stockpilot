import { useQuery } from '@tanstack/react-query'
import { CircleCheck } from 'lucide-react'
import { Link } from 'react-router'

import { Alert, Badge, Card, InlineLoader, PageHeader } from '../../components/ui.jsx'
import { api } from '../../lib/api.js'
import { describeAuditEvent, formatDateTime, roleLabel } from '../../lib/labels.js'
import { formatIsoDate, formatMoney } from '../../lib/money.js'
import { useOrganization } from '../../lib/reference.js'
import { formatQuantity, unitLabel } from '../../lib/units.js'
import { RISKS } from '../analytics/AnalyticsPage.jsx'
import { can, useMe } from '../auth/session.js'

export function DashboardPage() {
  const { data: me } = useMe()
  const firstName = me.user.fullName.split(' ')[0]

  return (
    <>
      <PageHeader title={`Welcome, ${firstName}`} description={`${me.organization.name} · ${roleLabel(me.role)}`} />
      <div className="space-y-6">
        <GettingStarted me={me} />
        <AtAGlance me={me} />
        {can(me, 'VIEW_AUDIT_LOG') && <RecentActivity />}
      </div>
    </>
  )
}

/** Shown until the organisation is set up; it goes away once every step is done. */
function GettingStarted({ me }) {
  const organization = useOrganization()
  const members = useQuery({ queryKey: ['members'], queryFn: () => api('/api/v1/members') })
  const warehouses = useQuery({ queryKey: ['warehouses'], queryFn: () => api('/api/v1/warehouses') })
  const products = useQuery({
    queryKey: ['products', { search: '', category: '', archived: false, page: 0 }],
    queryFn: () => api('/api/v1/products?q=&archived=false&page=0&size=25'),
  })
  const suppliers = useQuery({
    queryKey: ['suppliers', { search: '', archived: false, page: 0 }],
    queryFn: () => api('/api/v1/suppliers?q=&archived=false&page=0&size=25'),
  })
  if ([organization, members, warehouses, products, suppliers].some((q) => !q.isSuccess)) return null

  const settings = can(me, 'MANAGE_SETTINGS')
  const steps = [
    {
      done: Boolean(organization.data.profile.addressLine1),
      title: 'Add your company details',
      action: settings && { to: '/settings/organization', label: 'Add details' },
    },
    {
      done: members.data.totalItems > 1,
      title: 'Invite your team',
      action: can(me, 'MANAGE_TEAM') && { to: '/settings/team', label: 'Invite people' },
    },
    {
      done: warehouses.data.length > 0,
      title: 'Add a warehouse',
      action: can(me, 'EDIT_CATALOG') && { to: '/warehouses/new', label: 'Add a warehouse' },
    },
    {
      done: products.data.totalItems > 0,
      title: 'Add your products',
      action: can(me, 'EDIT_CATALOG') && { to: '/products/new', label: 'Add a product' },
    },
    {
      done: suppliers.data.totalItems > 0,
      title: 'Add your suppliers',
      action: can(me, 'EDIT_SUPPLIERS') && { to: '/suppliers/new', label: 'Add a supplier' },
    },
  ]
  if (steps.every((s) => s.done)) return null

  return (
    <Card title="Getting started" description={`${steps.filter((s) => s.done).length} of ${steps.length} done`}>
      <ol className="grid gap-4 sm:grid-cols-2 lg:grid-cols-3">
        {steps.map((s) => (
          <li key={s.title} className="flex gap-3">
            <CircleCheck
              aria-hidden="true"
              className={`mt-0.5 size-5 shrink-0 ${s.done ? 'text-good' : 'text-line'}`}
            />
            <div>
              <p className={s.done ? 'text-ink-soft line-through' : 'font-medium'}>
                {s.title}
                <span className="sr-only">{s.done ? ' (done)' : ''}</span>
              </p>
              {!s.done && s.action && (
                <Link to={s.action.to} className="text-sm font-medium text-brand underline">
                  {s.action.label}
                </Link>
              )}
            </div>
          </li>
        ))}
      </ol>
    </Card>
  )
}

function RecentActivity() {
  const events = useQuery({ queryKey: ['audit', 0, 5], queryFn: () => api('/api/v1/audit-events?size=5') })
  return (
    <Card
      title="Recent activity"
      actions={
        <Link to="/settings/audit" className="text-sm font-medium text-brand">
          Full audit log
        </Link>
      }
    >
      {events.isPending && <InlineLoader />}
      {events.isError && <Alert tone="error">{events.error.message}</Alert>}
      {events.isSuccess && (
        <ul className="divide-y divide-line">
          {events.data.items.map((e) => (
            <li key={e.id} className="flex flex-wrap justify-between gap-x-4 gap-y-1 py-2.5 first:pt-0 last:pb-0">
              <span>
                <strong className="font-medium">{e.actorName ?? 'Someone'}</strong> {describeAuditEvent(e)}
              </span>
              <time dateTime={e.occurredAt} className="text-sm text-ink-soft">
                {formatDateTime(e.occurredAt)}
              </time>
            </li>
          ))}
        </ul>
      )}
    </Card>
  )
}

/** The figures that need someone today: what is running short, what to approve, what is arriving. */
function AtAGlance({ me }) {
  const overview = useQuery({
    queryKey: ['analytics', 'overview', ''],
    queryFn: () => api('/api/v1/analytics/overview'),
  })
  const risks = useQuery({
    queryKey: ['analytics', 'stock-risk', ''],
    queryFn: () => api('/api/v1/analytics/stock-risk'),
  })
  const arriving = useQuery({
    queryKey: ['analytics', 'upcoming-receipts', ''],
    queryFn: () => api('/api/v1/analytics/upcoming-receipts'),
  })
  const orders = useQuery({
    queryKey: ['purchase-orders', 'summary'],
    queryFn: () => api('/api/v1/purchase-orders/summary'),
  })
  const run = useQuery({
    queryKey: ['reorder', 'latest'],
    queryFn: async () => (await api('/api/v1/replenishment/runs/latest')) ?? null,
  })
  const o = overview.data
  if (!o || !orders.data || !run.isSuccess) return null
  if (o.itemsInStock === 0 && o.risk.out === 0) return null
  const toDecide = run.data?.decisions?.PENDING ?? 0
  const urgent = (risks.data ?? []).filter((r) => r.risk !== 'LOW' && !r.coveredByIncoming).slice(0, 5)
  const next = (arriving.data ?? []).filter((r) => r.expectedOn).slice(0, 5)

  return (
    <>
      <dl className="grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
        <Tile
          label="Stock value"
          value={formatMoney(o.stockValue, o.currency)}
          to="/analytics"
          note={`${o.itemsInStock} items in stock`}
        />
        <Tile
          label="Running short"
          value={o.risk.out + o.risk.atRisk}
          to="/analytics#running-short"
          note={`${o.risk.coveredByIncoming} covered by orders`}
          alert={o.risk.out + o.risk.atRisk > 0}
        />
        <Tile
          label="Suggestions to decide"
          value={toDecide}
          to="/reorder"
          note={run.data ? `${run.data.readyToOrder} ready to order` : 'Nothing worked out yet'}
        />
        {can(me, 'APPROVE_PURCHASE_ORDERS') ? (
          <Tile
            label="Orders to approve"
            value={orders.data.drafts}
            to="/purchase-orders?status=DRAFT"
            note={`${orders.data.late} late from suppliers`}
            alert={orders.data.late > 0}
          />
        ) : (
          <Tile
            label="Orders awaiting delivery"
            value={orders.data.awaiting}
            to="/purchase-orders?status=AWAITING"
            note={`${orders.data.late} late`}
            alert={orders.data.late > 0}
          />
        )}
      </dl>
      <div className="grid gap-6 lg:grid-cols-2">
        <Card
          title="Running short"
          description="Not covered by goods on the way"
          actions={
            <Link to="/analytics#running-short" className="text-sm font-medium text-brand">
              All of them
            </Link>
          }
        >
          {urgent.length === 0 ? (
            <p className="text-sm text-ink-soft">Nothing urgent.</p>
          ) : (
            <ul className="divide-y divide-line text-sm">
              {urgent.map((r) => (
                <li
                  key={`${r.productId}-${r.warehouseCode}`}
                  className="flex flex-wrap items-center justify-between gap-2 py-2.5 first:pt-0 last:pb-0"
                >
                  <span>
                    <Link to={`/products/${r.productId}`} className="font-medium text-brand underline">
                      {r.productName}
                    </Link>{' '}
                    <span className="font-mono text-xs text-ink-soft">{r.warehouseCode}</span>
                    <span className="block text-ink-soft">
                      {formatQuantity(r.available)} {unitLabel(r.unit)} available · {formatQuantity(r.coverDays)} days
                      of cover, lead time {r.leadTimeDays}
                    </span>
                  </span>
                  <Badge tone={RISKS[r.risk].tone}>{r.risk === 'OUT' ? 'Out of stock' : 'At risk'}</Badge>
                </li>
              ))}
            </ul>
          )}
        </Card>
        <Card
          title="Arriving next"
          actions={
            <Link to="/analytics#arriving" className="text-sm font-medium text-brand">
              All deliveries
            </Link>
          }
        >
          {next.length === 0 ? (
            <p className="text-sm text-ink-soft">Nothing is on its way.</p>
          ) : (
            <ul className="divide-y divide-line text-sm">
              {next.map((r) => (
                <li
                  key={r.orderId}
                  className="flex flex-wrap items-center justify-between gap-2 py-2.5 first:pt-0 last:pb-0"
                >
                  <span>
                    <Link to={`/purchase-orders/${r.orderId}`} className="font-mono font-medium text-brand underline">
                      {r.number}
                    </Link>{' '}
                    {r.supplierName}
                    <span className="block text-ink-soft">
                      {r.warehouseCode} · {formatMoney(r.openValue, r.currency)} still to arrive
                    </span>
                  </span>
                  <span className="inline-flex items-center gap-1.5 tabular-nums">
                    {formatIsoDate(r.expectedOn)}
                    {r.late && <Badge tone="bad">Late</Badge>}
                  </span>
                </li>
              ))}
            </ul>
          )}
        </Card>
      </div>
    </>
  )
}

function Tile({ label, value, note, to, alert = false }) {
  return (
    <div className="rounded-xl border border-line bg-surface px-5 py-4">
      <dt className="text-sm text-ink-soft">{label}</dt>
      <dd className="mt-1 text-2xl font-semibold tabular-nums">
        <Link to={to} className="underline-offset-4 hover:underline">
          {value}
        </Link>
      </dd>
      <dd className={`text-sm ${alert ? 'font-medium text-bad' : 'text-ink-soft'}`}>{note}</dd>
    </div>
  )
}
