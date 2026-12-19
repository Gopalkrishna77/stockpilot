import { useQuery } from '@tanstack/react-query'
import { Upload } from 'lucide-react'
import { Link } from 'react-router'

import { NewLink } from '../../components/lists.jsx'
import { Alert, Badge, Card, EmptyState, InlineLoader, PageHeader } from '../../components/ui.jsx'
import { api } from '../../lib/api.js'
import { formatDateTime } from '../../lib/labels.js'
import { can, useMe } from '../auth/session.js'
import { IMPORT_TYPES, STATUSES } from './labels.js'

export function ImportsPage() {
  const { data: me } = useMe()
  const imports = useQuery({ queryKey: ['imports'], queryFn: () => api('/api/v1/imports') })
  const newImport = can(me, 'RUN_IMPORTS') && <NewLink to="/imports/new">New import</NewLink>

  return (
    <>
      <PageHeader
        title="Imports"
        description="Bring in products, opening stock and sales history from CSV files. Every row is checked before anything is saved."
        actions={newImport}
      />
      <Card>
        {imports.isPending && <InlineLoader />}
        {imports.isError && <Alert tone="error">{imports.error.message}</Alert>}
        {imports.data?.length === 0 && (
          <EmptyState icon={Upload} title="No imports yet" action={newImport}>
            Start from a template, fill it in, and upload it.
          </EmptyState>
        )}
        {imports.data?.length > 0 && (
          <ul className="-mx-5 -my-4 divide-y divide-line">
            {imports.data.map((b) => (
              <li key={b.id}>
                <Link
                  to={`/imports/${b.id}`}
                  className="grid gap-1 px-5 py-3 hover:bg-ground sm:grid-cols-[minmax(0,1.5fr)_10rem_minmax(0,1fr)] sm:items-center sm:gap-4"
                >
                  <span className="min-w-0">
                    <span className="block truncate font-medium">{b.fileName}</span>
                    <span className="block text-sm text-ink-soft">
                      {IMPORT_TYPES[b.type].label} · {b.rowCount.toLocaleString()} rows
                      {b.status === 'COMMITTED' && b.skippedRows > 0 && ` · ${b.skippedRows} skipped`}
                    </span>
                  </span>
                  <span>
                    <Badge tone={STATUSES[b.status].tone}>{STATUSES[b.status].label}</Badge>
                  </span>
                  <span className="text-sm text-ink-soft">
                    {b.createdBy}, {formatDateTime(b.createdAt)}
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
