import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it } from 'vitest'

import { analystMe, dashboardHandlers, mockApi, organization, renderRoute } from '../../test/render.jsx'

const overview = {
  ...dashboardHandlers['GET /api/v1/analytics/overview'],
  stockValue: '1384.00',
  itemsInStock: 3,
  byCategory: [
    { label: 'Pantry Staples', value: '1200.00', items: 1 },
    { label: 'Drinks', value: '84.00', items: 1 },
  ],
  byWarehouse: [{ label: 'NORTH', value: '1384.00', items: 3 }],
  risk: { out: 1, atRisk: 1, low: 0, coveredByIncoming: 1 },
  excess: { items: 1, value: '660.00' },
  slow: { items: 1, value: '100.00' },
  health: [
    { label: 'OUT', value: '0.00', items: 1 },
    { label: 'AT_RISK', value: '84.00', items: 1 },
    { label: 'LOW', value: '0.00', items: 0 },
    { label: 'HEALTHY', value: '0.00', items: 0 },
    { label: 'EXCESS', value: '1200.00', items: 1 },
    { label: 'NOT_SELLING', value: '100.00', items: 1 },
  ],
}

const trend = {
  currency: 'USD',
  lastActualWeek: '2026-12-07',
  weeks: [
    { week: '2026-11-30', actual: '120.00', forecast: null },
    { week: '2026-12-07', actual: '140.00', forecast: null },
    { week: '2026-12-14', actual: null, forecast: '150.00' },
  ],
}

const leadTimes = [
  {
    supplierId: 's1',
    supplierName: 'Meadowfield Dairy',
    expectedDays: 2,
    orders: 1,
    averageDays: '3.0',
    lastDays: 3,
    onTime: 0,
  },
]

const risk = [
  {
    productId: 'p1',
    sku: 'BEV-001',
    productName: 'Water',
    unit: 'CASE',
    warehouseCode: 'NORTH',
    available: '14.000',
    inTransit: '0.000',
    onOrder: '100.000',
    weeklyDemand: '28.000',
    demandSource: 'FORECAST',
    coverDays: '3.5',
    leadTimeDays: 5,
    supplierName: 'Riverbend',
    risk: 'AT_RISK',
    coveredByIncoming: true,
  },
]

const warehouses = [{ id: 'w1', code: 'NORTH', name: 'North Depot', archived: false }]

function handlers(extra = {}) {
  return {
    'GET /api/v1/auth/me': analystMe,
    'GET /api/v1/organization': organization,
    'GET /api/v1/warehouses': warehouses,
    'GET /api/v1/analytics/overview': overview,
    'GET /api/v1/analytics/stock-risk': risk,
    'GET /api/v1/analytics/excess': [],
    'GET /api/v1/analytics/slow-movers': [],
    'GET /api/v1/analytics/upcoming-receipts': [],
    'GET /api/v1/analytics/accuracy': { summary: null, categories: [], methods: {}, leastAccurate: [], realised: [] },
    'GET /api/v1/analytics/sales-trend': trend,
    'GET /api/v1/purchase-orders/lead-times': leadTimes,
    ...extra,
  }
}

describe('analytics', () => {
  it('shows the figures, what is running short, and downloads for the chosen warehouse', async () => {
    const north = { ...overview, stockValue: '1000.00' }
    mockApi(
      handlers({
        'GET /api/v1/analytics/overview?warehouse=w1': north,
        'GET /api/v1/analytics/stock-risk?warehouse=w1': risk,
        'GET /api/v1/analytics/excess?warehouse=w1': [],
        'GET /api/v1/analytics/slow-movers?warehouse=w1': [],
        'GET /api/v1/analytics/upcoming-receipts?warehouse=w1': [],
        'GET /api/v1/analytics/sales-trend?warehouse=w1': trend,
      }),
    )
    renderRoute('/analytics')
    expect(await screen.findByText('$1,384.00')).toBeInTheDocument()
    expect(screen.getByRole('figure', { name: 'By category' })).toHaveTextContent('Pantry Staples')
    const health = screen.getByRole('figure', { name: 'Items by cover' })
    expect(within(health).getByRole('link', { name: 'Over 90 days of stock' })).toHaveAttribute('href', '#excess')
    // An empty band names itself but links nowhere.
    expect(within(health).queryByRole('link', { name: 'Low' })).not.toBeInTheDocument()
    expect(health).toHaveTextContent('1 item · $1,200.00')
    const sales = await screen.findByRole('figure', { name: /Weekly sales at cost/ })
    expect(within(sales).queryByText('80% range')).not.toBeInTheDocument()
    await userEvent.click(within(sales).getByRole('button', { name: 'Show as table' }))
    expect(within(sales).getAllByRole('row')[1]).toHaveTextContent('$150.00')
    const lead = await screen.findByRole('figure', { name: 'Expected and actual lead time' })
    await userEvent.click(within(lead).getByRole('button', { name: 'Show as table' }))
    expect(within(lead).getAllByRole('row')[1]).toHaveTextContent('Meadowfield Dairy2 days3 days · 0 of 1 on time')

    const short = screen.getByRole('region', { name: 'Running short' })
    const row = (await within(short).findAllByRole('row'))[1]
    expect(row).toHaveTextContent('Runs out before a new order arrives')
    expect(row).toHaveTextContent('Covered by orders')
    expect(row).toHaveTextContent('lead time 5')
    expect(within(short).getByRole('link', { name: 'Download CSV' })).toHaveAttribute(
      'href',
      '/api/v1/exports/stock-risk.csv',
    )
    expect(screen.getByRole('region', { name: 'Excess stock' })).toHaveTextContent('Nothing has more than 90 days')
    expect(screen.getByText('No forecast has been run yet.')).toBeInTheDocument()

    await userEvent.selectOptions(screen.getByLabelText('Warehouse'), 'w1')
    expect(await screen.findByText('$1,000.00')).toBeInTheDocument()
    expect(
      within(screen.getByRole('region', { name: 'Downloads' })).getByRole('link', { name: /Stock ledger/ }),
    ).toHaveAttribute('href', '/api/v1/exports/movements.csv?warehouse=w1')
  })
})
