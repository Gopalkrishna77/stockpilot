import { useQuery } from '@tanstack/react-query'
import { Warehouse } from 'lucide-react'
import { Link } from 'react-router'

import { NewLink } from '../../components/lists.jsx'
import { Alert, Badge, Card, EmptyState, InlineLoader, PageHeader } from '../../components/ui.jsx'
import { api } from '../../lib/api.js'
import { can, useMe } from '../auth/session.js'

export function WarehousesPage() {
  const { data: me } = useMe()
  const warehouses = useQuery({ queryKey: ['warehouses'], queryFn: () => api('/api/v1/warehouses') })
  const newWarehouse = can(me, 'EDIT_CATALOG') && <NewLink to="/warehouses/new">New warehouse</NewLink>

  return (
    <>
      <PageHeader
        title="Warehouses"
        description="Where stock is kept, and the bins or shelves inside each one."
        actions={newWarehouse}
      />
      <Card>
        {warehouses.isPending && <InlineLoader />}
        {warehouses.isError && <Alert tone="error">{warehouses.error.message}</Alert>}
        {warehouses.data?.length === 0 && (
          <EmptyState icon={Warehouse} title="No warehouses yet" action={newWarehouse}>
            Add at least one place where you keep stock.
          </EmptyState>
        )}
        {warehouses.data?.length > 0 && (
          <ul className="-mx-5 -my-4 divide-y divide-line">
            {warehouses.data.map((w) => (
              <li key={w.id}>
                <Link
                  to={`/warehouses/${w.id}`}
                  className="grid gap-1 px-5 py-3 hover:bg-ground sm:grid-cols-[6rem_minmax(0,1.5fr)_minmax(0,1fr)_7rem] sm:items-center sm:gap-4"
                >
                  <span className="font-mono text-sm">{w.code}</span>
                  <span className="flex items-center gap-2">
                    <span className="truncate font-medium">{w.name}</span>
                    {w.archived && <Badge>Archived</Badge>}
                    {w.allowNegativeStock && <Badge tone="wait">Negative stock allowed</Badge>}
                  </span>
                  <span className="truncate text-sm text-ink-soft">
                    {[w.city, w.countryCode].filter(Boolean).join(', ') || '—'}
                  </span>
                  <span className="text-sm text-ink-soft tabular-nums">
                    {w.locations} {w.locations === 1 ? 'bin' : 'bins'}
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
