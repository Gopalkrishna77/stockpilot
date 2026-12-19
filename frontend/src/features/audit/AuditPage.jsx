import { keepPreviousData, useQuery } from '@tanstack/react-query'
import { useState } from 'react'

import { Alert, Button, Card, InlineLoader, PageHeader } from '../../components/ui.jsx'
import { api } from '../../lib/api.js'
import { describeAuditEvent, formatDateTime } from '../../lib/labels.js'

const PAGE_SIZE = 25

export function AuditPage() {
  const [page, setPage] = useState(0)
  const events = useQuery({
    queryKey: ['audit', page, PAGE_SIZE],
    queryFn: () => api(`/api/v1/audit-events?page=${page}&size=${PAGE_SIZE}`),
    placeholderData: keepPreviousData,
  })

  return (
    <>
      <PageHeader
        title="Audit log"
        description="Every sensitive action in this organisation, newest first. Entries can’t be edited or deleted."
      />
      <Card>
        {events.isError && <Alert tone="error">{events.error.message}</Alert>}
        {events.isPending ? (
          <InlineLoader />
        ) : (
          events.data && (
            <>
              <ol className="-my-1 divide-y divide-line">
                {events.data.items.map((e) => (
                  <li key={e.id} className="grid gap-1 py-3 sm:grid-cols-[minmax(0,1fr)_12rem] sm:gap-4">
                    <p>
                      <strong className="font-medium">{e.actorName ?? 'Someone'}</strong> {describeAuditEvent(e)}
                    </p>
                    <time dateTime={e.occurredAt} className="text-sm text-ink-soft sm:text-right">
                      {formatDateTime(e.occurredAt)}
                    </time>
                  </li>
                ))}
              </ol>
              {events.data.totalPages > 1 && (
                <nav
                  aria-label="Pages"
                  className="mt-4 flex items-center justify-between gap-3 border-t border-line pt-4"
                >
                  <Button variant="secondary" disabled={page === 0} onClick={() => setPage((p) => p - 1)}>
                    Newer
                  </Button>
                  <span className="text-sm text-ink-soft">
                    Page {page + 1} of {events.data.totalPages}
                  </span>
                  <Button
                    variant="secondary"
                    disabled={page + 1 >= events.data.totalPages}
                    onClick={() => setPage((p) => p + 1)}
                  >
                    Older
                  </Button>
                </nav>
              )}
            </>
          )
        )}
      </Card>
    </>
  )
}
