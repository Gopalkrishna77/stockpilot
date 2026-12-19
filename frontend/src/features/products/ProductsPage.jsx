import { keepPreviousData, useQuery } from '@tanstack/react-query'
import { Package } from 'lucide-react'
import { useDeferredValue, useState } from 'react'
import { Link } from 'react-router'

import { ArchivedToggle, NewLink, Pagination, SearchBox } from '../../components/lists.jsx'
import { Alert, Badge, Card, EmptyState, InlineLoader, PageHeader } from '../../components/ui.jsx'
import { api } from '../../lib/api.js'
import { formatMoney } from '../../lib/money.js'
import { useOrganization } from '../../lib/reference.js'
import { unitLabel } from '../../lib/units.js'
import { can, useMe } from '../auth/session.js'
import { useCategories } from './categories.js'

const PAGE_SIZE = 25

export function ProductsPage() {
  const { data: me } = useMe()
  const organization = useOrganization()
  const categories = useCategories()
  const [query, setQuery] = useState('')
  const [category, setCategory] = useState('')
  const [archived, setArchived] = useState(false)
  const [page, setPage] = useState(0)
  const search = useDeferredValue(query.trim())
  const editable = can(me, 'EDIT_CATALOG')
  const currency = organization.data?.profile.defaultCurrency ?? 'USD'

  const products = useQuery({
    queryKey: ['products', { search, category, archived, page }],
    queryFn: () =>
      api(
        `/api/v1/products?${new URLSearchParams({ q: search, archived, page, size: PAGE_SIZE, ...(category && { category }) })}`,
      ),
    placeholderData: keepPreviousData,
  })
  const newProduct = editable && <NewLink to="/products/new">New product</NewLink>

  return (
    <>
      <PageHeader
        title="Products"
        description="Everything you stock, with its unit, cost and preferred supplier."
        actions={
          <div className="flex flex-wrap items-center gap-3">
            <Link to="/products/categories" className="text-sm font-medium text-brand underline">
              Categories
            </Link>
            {newProduct}
          </div>
        }
      />
      <Card>
        <div className="mb-4 flex flex-wrap items-center justify-between gap-3">
          <div className="flex w-full flex-wrap gap-3 sm:w-auto">
            <SearchBox
              label="Search products"
              placeholder="Search by SKU, name or barcode"
              value={query}
              onChange={(v) => {
                setQuery(v)
                setPage(0)
              }}
            />
            <select
              aria-label="Category"
              value={category}
              onChange={(e) => {
                setCategory(e.target.value)
                setPage(0)
              }}
              className="h-10 rounded-lg border border-line bg-surface px-3 text-sm"
            >
              <option value="">All categories</option>
              {categories.data?.map((c) => (
                <option key={c.id} value={c.id}>
                  {c.name}
                </option>
              ))}
            </select>
          </div>
          <ArchivedToggle
            archived={archived}
            onChange={(v) => {
              setArchived(v)
              setPage(0)
            }}
          />
        </div>

        {products.isPending && <InlineLoader />}
        {products.isError && <Alert tone="error">{products.error.message}</Alert>}
        {products.isSuccess && products.data.items.length === 0 && (
          <EmptyState
            icon={Package}
            title={search || category ? 'No products match' : archived ? 'No archived products' : 'No products yet'}
            action={!search && !category && !archived && newProduct}
          >
            {!search && !category && !archived && 'Add the items you buy, store and sell.'}
          </EmptyState>
        )}
        {products.isSuccess && products.data.items.length > 0 && (
          <>
            <ul className="-mx-5 divide-y divide-line border-y border-line" aria-busy={products.isFetching}>
              {products.data.items.map((p) => (
                <li key={p.id}>
                  <Link
                    to={`/products/${p.id}`}
                    className="grid gap-1 px-5 py-3 hover:bg-ground sm:grid-cols-[7rem_minmax(0,1.6fr)_minmax(0,1fr)_5rem_minmax(0,1fr)] sm:items-center sm:gap-4"
                  >
                    <span className="font-mono text-sm">{p.sku}</span>
                    <span className="min-w-0">
                      <span className="flex items-center gap-2">
                        <span className="truncate font-medium">{p.name}</span>
                        {p.archived && <Badge>Archived</Badge>}
                      </span>
                      <span className="block truncate text-sm text-ink-soft sm:hidden">
                        {[p.category?.name, unitLabel(p.unit), p.preferredSupplier].filter(Boolean).join(' · ')}
                      </span>
                    </span>
                    <span className="hidden truncate text-sm text-ink-soft sm:block">{p.category?.name ?? '—'}</span>
                    <span className="hidden text-sm tabular-nums sm:block">
                      {p.unitCost === null ? '—' : formatMoney(p.unitCost, currency)}
                      <span className="text-ink-soft"> /{unitLabel(p.unit)}</span>
                    </span>
                    <span className="hidden truncate text-sm text-ink-soft sm:block">
                      {p.preferredSupplier ?? 'No supplier yet'}
                    </span>
                  </Link>
                </li>
              ))}
            </ul>
            <Pagination
              page={page}
              totalPages={products.data.totalPages}
              totalItems={products.data.totalItems}
              noun="product"
              onChange={setPage}
            />
          </>
        )}
      </Card>
    </>
  )
}
