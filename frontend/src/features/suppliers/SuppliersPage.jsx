import { keepPreviousData, useQuery } from '@tanstack/react-query'
import { Truck } from 'lucide-react'
import { useDeferredValue, useState } from 'react'
import { Link } from 'react-router'

import { ArchivedToggle, NewLink, Pagination, SearchBox } from '../../components/lists.jsx'
import { Alert, Badge, Card, EmptyState, InlineLoader, PageHeader } from '../../components/ui.jsx'
import { api } from '../../lib/api.js'
import { can, useMe } from '../auth/session.js'

const PAGE_SIZE = 25

export function SuppliersPage() {
  const { data: me } = useMe()
  const [query, setQuery] = useState('')
  const [archived, setArchived] = useState(false)
  const [page, setPage] = useState(0)
  const search = useDeferredValue(query.trim())
  const editable = can(me, 'EDIT_SUPPLIERS')

  const suppliers = useQuery({
    queryKey: ['suppliers', { search, archived, page }],
    queryFn: () => api(`/api/v1/suppliers?${new URLSearchParams({ q: search, archived, page, size: PAGE_SIZE })}`),
    placeholderData: keepPreviousData,
  })
  const newSupplier = editable && <NewLink to="/suppliers/new">New supplier</NewLink>

  return (
    <>
      <PageHeader
        title="Suppliers"
        description="Who you buy from, how long they take to deliver, and what they sell you."
        actions={newSupplier}
      />
      <Card>
        <div className="mb-4 flex flex-wrap items-center justify-between gap-3">
          <SearchBox
            label="Search suppliers"
            placeholder="Search by name, contact or email"
            value={query}
            onChange={(v) => {
              setQuery(v)
              setPage(0)
            }}
          />
          <ArchivedToggle
            archived={archived}
            onChange={(v) => {
              setArchived(v)
              setPage(0)
            }}
          />
        </div>
        {suppliers.isPending && <InlineLoader />}
        {suppliers.isError && <Alert tone="error">{suppliers.error.message}</Alert>}
        {suppliers.isSuccess && suppliers.data.items.length === 0 && (
          <EmptyState
            icon={Truck}
            title={search ? 'No suppliers match' : archived ? 'No archived suppliers' : 'No suppliers yet'}
            action={!search && !archived && newSupplier}
          >
            {!search && !archived && 'Add the companies you buy stock from.'}
          </EmptyState>
        )}
        {suppliers.isSuccess && suppliers.data.items.length > 0 && (
          <>
            <ul className="-mx-5 divide-y divide-line border-y border-line" aria-busy={suppliers.isFetching}>
              {suppliers.data.items.map((s) => (
                <li key={s.id}>
                  <Link
                    to={`/suppliers/${s.id}`}
                    className="grid gap-1 px-5 py-3 hover:bg-ground sm:grid-cols-[minmax(0,1.5fr)_minmax(0,1fr)_7rem_7rem] sm:items-center sm:gap-4"
                  >
                    <span className="min-w-0">
                      <span className="flex items-center gap-2">
                        <span className="truncate font-medium">{s.name}</span>
                        {s.archived && <Badge>Archived</Badge>}
                      </span>
                      <span className="block truncate text-sm text-ink-soft">
                        {[s.contactName, s.email].filter(Boolean).join(' · ') || 'No contact yet'}
                      </span>
                    </span>
                    <span className="truncate text-sm text-ink-soft">
                      {[s.city, s.countryCode].filter(Boolean).join(', ') || '—'}
                    </span>
                    <span className="text-sm tabular-nums">
                      {s.defaultLeadTimeDays} {s.defaultLeadTimeDays === 1 ? 'day' : 'days'}
                    </span>
                    <span className="text-sm text-ink-soft tabular-nums">
                      {s.products} {s.products === 1 ? 'product' : 'products'}
                    </span>
                  </Link>
                </li>
              ))}
            </ul>
            <Pagination
              page={page}
              totalPages={suppliers.data.totalPages}
              totalItems={suppliers.data.totalItems}
              noun="supplier"
              onChange={setPage}
            />
          </>
        )}
      </Card>
    </>
  )
}
