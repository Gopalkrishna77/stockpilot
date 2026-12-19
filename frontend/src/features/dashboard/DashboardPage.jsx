import { useQuery } from '@tanstack/react-query'
import { CircleCheck } from 'lucide-react'
import { Link } from 'react-router'

import { Alert, Card, InlineLoader, PageHeader } from '../../components/ui.jsx'
import { api } from '../../lib/api.js'
import { describeAuditEvent, formatDateTime, roleLabel } from '../../lib/labels.js'
import { useOrganization } from '../../lib/reference.js'
import { can, useMe } from '../auth/session.js'

export function DashboardPage() {
  const { data: me } = useMe()
  const firstName = me.user.fullName.split(' ')[0]

  return (
    <>
      <PageHeader title={`Welcome, ${firstName}`} description={`${me.organization.name} · ${roleLabel(me.role)}`} />
      <div className="space-y-6">
        <GettingStarted me={me} />
        {can(me, 'VIEW_AUDIT_LOG') && <RecentActivity />}
      </div>
    </>
  )
}

/** Shown until the organisation is set up; it goes away once every step is done. */
function GettingStarted({ me }) {
  const organization = useOrganization()
  const members = useQuery({ queryKey: ['members'], queryFn: () => api('/api/v1/members') })
  if ([organization, members].some((q) => !q.isSuccess)) return null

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
