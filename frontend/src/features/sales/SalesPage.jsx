import { keepPreviousData, useQuery } from '@tanstack/react-query'
import { LineChart } from 'lucide-react'
import { useState } from 'react'
import { Link } from 'react-router'

import { NewLink, Pagination } from '../../components/lists.jsx'
import { ProductPicker } from '../../components/ProductPicker.jsx'
import { Alert, Card, EmptyState, InlineLoader, PageHeader, SelectField, TextField } from '../../components/ui.jsx'
import { api } from '../../lib/api.js'
import { formatIsoDate } from '../../lib/money.js'
import { formatQuantity, unitLabel } from '../../lib/units.js'
import { can, useMe } from '../auth/session.js'

const PAGE_SIZE = 50

/** Imported sales, the demand history forecasts learn from. Sales do not move stock. */
export function SalesPage() {
  const { data: me } = useMe()
  const warehouses = useQuery({ queryKey: ['warehouses'], queryFn: () => api('/api/v1/warehouses') })
  const [product, setProduct] = useState(null)
  const [warehouse, setWarehouse] = useState('')
  const [from, setFrom] = useState('')
  const [to, setTo] = useState('')
  const [page, setPage] = useState(0)
  const sales = useQuery({
    queryKey: ['sales', { product: product?.id, warehouse, from, to, page }],
    queryFn: () =>
      api(
        `/api/v1/sales?${new URLSearchParams({
          page,
          size: PAGE_SIZE,
          ...(product && { product: product.id }),
          ...(warehouse && { warehouse }),
          ...(from && { from }),
          ...(to && { to }),
        })}`,
      ),
    placeholderData: keepPreviousData,
  })
  const reset = (setter) => (value) => {
    setter(value)
    setPage(0)
  }

  return (
    <>
      <PageHeader
        title="Sales history"
        description="What customers bought, as imported. Forecasts learn from it; it does not change stock."
        actions={can(me, 'RUN_IMPORTS') && <NewLink to="/imports/new">Import sales</NewLink>}
      />
      <Card>
        <div className="mb-4 grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
          <ProductPicker value={product} onChange={reset(setProduct)} label="Product" />
          <SelectField label="Warehouse" value={warehouse} onChange={(e) => reset(setWarehouse)(e.target.value)}>
            <option value="">All warehouses</option>
            {warehouses.data?.map((w) => (
              <option key={w.id} value={w.id}>
                {w.code} · {w.name}
              </option>
            ))}
          </SelectField>
          <div className="grid grid-cols-2 gap-3">
            <TextField label="From" type="date" value={from} onChange={(e) => reset(setFrom)(e.target.value)} />
            <TextField label="To" type="date" value={to} onChange={(e) => reset(setTo)(e.target.value)} />
          </div>
        </div>
        {product && (
          <button
            type="button"
            onClick={() => reset(setProduct)(null)}
            className="mb-4 cursor-pointer text-sm font-medium text-brand underline"
          >
            Show all products
          </button>
        )}

        {sales.isPending && <InlineLoader />}
        {sales.isError && <Alert tone="error">{sales.error.message}</Alert>}
        {sales.isSuccess && sales.data.totalItems === 0 && (
          <EmptyState icon={LineChart} title="No sales here">
            Import sales history to see it here and to forecast demand.
          </EmptyState>
        )}
        {sales.isSuccess && sales.data.totalItems > 0 && (
          <>
            <p role="status" className="mb-3 text-sm">
              <strong>{sales.data.totalItems.toLocaleString()}</strong> rows from {formatIsoDate(sales.data.firstDay)}{' '}
              to {formatIsoDate(sales.data.lastDay)}
              {product && (
                <>
                  {' '}
                  · <strong>{formatQuantity(sales.data.quantity)}</strong> {unitLabel(product.unit)} sold,{' '}
                  {formatQuantity(sales.data.returned)} returned
                </>
              )}
            </p>
            <div className="-mx-5 overflow-x-auto" aria-busy={sales.isFetching}>
              <table className="w-full min-w-[44rem] text-sm">
                <caption className="sr-only">Sales</caption>
                <thead className="border-y border-line text-left text-ink-soft">
                  <tr>
                    <th scope="col" className="px-5 py-2 font-medium">
                      Date
                    </th>
                    <th scope="col" className="px-3 py-2 font-medium">
                      Product
                    </th>
                    <th scope="col" className="px-3 py-2 font-medium">
                      Warehouse
                    </th>
                    <th scope="col" className="px-3 py-2 text-right font-medium">
                      Sold
                    </th>
                    <th scope="col" className="px-3 py-2 text-right font-medium">
                      Returned
                    </th>
                    <th scope="col" className="px-5 py-2 font-medium">
                      Source · channel · reference · import
                    </th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-line">
                  {sales.data.items.map((s) => (
                    <tr key={s.id}>
                      <td className="px-5 py-2 whitespace-nowrap tabular-nums">{formatIsoDate(s.soldOn)}</td>
                      <td className="px-3 py-2">
                        <Link to={`/products/${s.productId}`} className="text-brand underline">
                          {s.productName}
                        </Link>
                        <span className="block font-mono text-xs text-ink-soft">{s.sku}</span>
                      </td>
                      <td className="px-3 py-2 font-mono">{s.warehouseCode}</td>
                      <td className="px-3 py-2 text-right tabular-nums">
                        {formatQuantity(s.quantity)} <span className="text-ink-soft">{unitLabel(s.unit)}</span>
                      </td>
                      <td className="px-3 py-2 text-right tabular-nums">
                        {Number(s.returned) === 0 ? '—' : formatQuantity(s.returned)}
                      </td>
                      <td className="px-5 py-2 text-ink-soft">
                        {[s.source, s.channel, s.reference].filter(Boolean).join(' · ')}
                        {(s.source || s.channel || s.reference) && ' · '}
                        <Link to={`/imports/${s.importId}`} className="text-brand underline">
                          {s.importFile}
                        </Link>
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
            <Pagination
              page={page}
              totalPages={sales.data.totalPages}
              totalItems={sales.data.totalItems}
              noun="row"
              onChange={setPage}
            />
          </>
        )}
      </Card>
    </>
  )
}
