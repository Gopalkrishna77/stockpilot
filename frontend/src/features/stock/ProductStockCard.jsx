import { useQuery } from '@tanstack/react-query'
import { Link } from 'react-router'

import { Alert, Card, InlineLoader } from '../../components/ui.jsx'
import { api } from '../../lib/api.js'
import { formatMoney } from '../../lib/money.js'
import { formatQuantity, unitLabel } from '../../lib/units.js'
import { MovementRow } from './MovementsPage.jsx'
import { RecordActions } from './StockPage.jsx'

/** One product's stock in every warehouse, and its latest movements. */
export function ProductStockCard({ productId, currency }) {
  const stock = useQuery({
    queryKey: ['stock', 'product', productId],
    queryFn: () => api(`/api/v1/inventory/products/${productId}`),
  })
  return (
    <Card
      title="Stock"
      description={
        stock.data &&
        `${formatQuantity(stock.data.onHand)} ${unitLabel(stock.data.unit)} on hand, ${formatQuantity(stock.data.available)} available, worth ${formatMoney(stock.data.value, currency)}`
      }
      className="mt-6"
      actions={<RecordActions query={`?product=${productId}`} />}
    >
      {stock.isPending && <InlineLoader />}
      {stock.isError && <Alert tone="error">{stock.error.message}</Alert>}
      {stock.data && (
        <>
          <div className="-mx-5 overflow-x-auto">
            <table className="w-full min-w-[34rem] text-sm">
              <caption className="sr-only">Stock by warehouse</caption>
              <thead className="border-b border-line text-left text-ink-soft">
                <tr>
                  <th scope="col" className="px-5 py-2 font-medium">
                    Warehouse
                  </th>
                  <th scope="col" className="px-3 py-2 text-right font-medium">
                    On hand
                  </th>
                  <th scope="col" className="px-3 py-2 text-right font-medium">
                    Reserved
                  </th>
                  <th scope="col" className="px-3 py-2 text-right font-medium">
                    Available
                  </th>
                  <th scope="col" className="px-3 py-2 text-right font-medium">
                    In transit
                  </th>
                  <th scope="col" className="px-3 py-2 text-right font-medium">
                    Average cost
                  </th>
                  <th scope="col" className="px-5 py-2 font-medium">
                    <span className="sr-only">Forecast</span>
                  </th>
                </tr>
              </thead>
              <tbody className="divide-y divide-line">
                {stock.data.warehouses.map((w) => (
                  <tr key={w.warehouseId}>
                    <td className="px-5 py-2.5">
                      <span className="font-mono">{w.code}</span> <span className="text-ink-soft">{w.name}</span>
                    </td>
                    <td className="px-3 py-2.5 text-right tabular-nums">{formatQuantity(w.onHand)}</td>
                    <td className="px-3 py-2.5 text-right tabular-nums">{formatQuantity(w.reserved)}</td>
                    <td
                      className={`px-3 py-2.5 text-right font-medium tabular-nums ${Number(w.available) <= 0 ? 'text-bad' : ''}`}
                    >
                      {formatQuantity(w.available)}
                    </td>
                    <td className="px-3 py-2.5 text-right tabular-nums">
                      {Number(w.inTransit) === 0 ? '—' : formatQuantity(w.inTransit)}
                    </td>
                    <td className="px-3 py-2.5 text-right tabular-nums">{formatMoney(w.averageCost, currency)}</td>
                    <td className="px-5 py-2.5 text-right">
                      <ForecastLink productId={productId} warehouse={w} />
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          <h3 className="mt-5 font-semibold">Latest movements</h3>
          {stock.data.recent.length === 0 ? (
            <p className="mt-1 text-sm text-ink-soft">None yet.</p>
          ) : (
            <ol className="-mx-5 mt-2 divide-y divide-line border-y border-line">
              {stock.data.recent.map((m) => (
                <MovementRow key={m.id} movement={m} currency={currency} />
              ))}
            </ol>
          )}
          <Link
            to={`/stock/movements?product=${productId}`}
            className="mt-3 inline-block text-sm font-medium text-brand underline"
          >
            Full history
          </Link>
        </>
      )}
    </Card>
  )
}

/** A link to the latest forecast for this product in one warehouse, when there is one. */
function ForecastLink({ productId, warehouse }) {
  const latest = useQuery({
    queryKey: ['forecast-latest', productId, warehouse.warehouseId],
    queryFn: () => api(`/api/v1/forecasts/latest?product=${productId}&warehouse=${warehouse.warehouseId}`),
  })
  if (!latest.data?.seriesId) return null
  return (
    <Link
      to={`/forecasts/series/${latest.data.seriesId}`}
      className="text-sm font-medium whitespace-nowrap text-brand underline"
      aria-label={`Forecast for ${warehouse.code}`}
    >
      Forecast
    </Link>
  )
}
