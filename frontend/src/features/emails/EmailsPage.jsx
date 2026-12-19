import { useQuery } from '@tanstack/react-query'
import { Mail } from 'lucide-react'

import { Alert, Badge, Card, EmptyState, InlineLoader, PageHeader, useDocumentTitle } from '../../components/ui.jsx'
import { api } from '../../lib/api.js'
import { formatDateTime } from '../../lib/labels.js'
import { useMe } from '../auth/session.js'

const KINDS = { invitation: 'Invitation', password_reset: 'Password reset' }

const STATUSES = {
  SENT: { label: 'Sent', tone: 'good' },
  PENDING: { label: 'Queued', tone: 'wait' },
  CAPTURED: { label: 'Not sent (kept here)', tone: 'neutral' },
  FAILED: { label: 'Failed', tone: 'bad' },
}

/** The organisation's outgoing email, newest first, with what each message said. */
export function EmailsPage() {
  useDocumentTitle('Sent emails')
  const { data: me } = useMe()
  const emails = useQuery({ queryKey: ['emails'], queryFn: () => api('/api/v1/emails') })
  const demo = Boolean(me?.organization.demoExpiresAt)

  return (
    <>
      <PageHeader
        title="Sent emails"
        description={
          demo
            ? 'Invitations and notifications from this organisation. In the demo nothing leaves the app: every email is kept here instead.'
            : 'Invitations and notifications from this organisation, newest first, with their delivery status.'
        }
      />
      <Card>
        {emails.isError && <Alert tone="error">{emails.error.message}</Alert>}
        {emails.isPending && <InlineLoader />}
        {emails.data?.length === 0 && (
          <EmptyState icon={Mail} title="No emails yet">
            Invite someone to your team and the email appears here.
          </EmptyState>
        )}
        {emails.data?.length > 0 && (
          <ol className="-my-1 divide-y divide-line">
            {emails.data.map((m) => {
              const status = STATUSES[m.status] ?? { label: m.status, tone: 'neutral' }
              return (
                <li key={m.id} className="py-3">
                  <details className="group">
                    <summary className="grid cursor-pointer list-none gap-1 sm:grid-cols-[minmax(0,1fr)_auto] sm:gap-4 [&::-webkit-details-marker]:hidden">
                      <span className="min-w-0">
                        <span className="block truncate font-medium group-open:whitespace-normal">{m.subject}</span>
                        <span className="block text-sm text-ink-soft">
                          {KINDS[m.kind] ?? m.kind} to {m.to} ·{' '}
                          <time dateTime={m.createdAt}>{formatDateTime(m.createdAt)}</time>
                        </span>
                      </span>
                      <span className="sm:text-right">
                        <Badge tone={status.tone}>{status.label}</Badge>
                      </span>
                    </summary>
                    <p className="mt-3 rounded-lg border border-line bg-ground px-4 py-3 text-sm leading-relaxed break-words whitespace-pre-wrap">
                      {m.body}
                    </p>
                    {m.lastError && <p className="mt-2 text-sm text-bad">Last error: {m.lastError}</p>}
                  </details>
                </li>
              )
            })}
          </ol>
        )}
      </Card>
    </>
  )
}
