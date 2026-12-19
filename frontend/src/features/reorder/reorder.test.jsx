import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it } from 'vitest'

import { analystMe, mockApi, organization, ownerMe, renderRoute } from '../../test/render.jsx'

const suggestion = {
  id: 'r1',
  productId: 'p1',
  productName: 'Tortilla Chips 12 × 200 g',
  sku: 'SN-TOR-12',
  unit: 'CASE',
  warehouseName: 'North Depot',
  warehouseCode: 'NORTH',
  supplierName: 'Crispworks Snacks',
  status: 'ORDER',
  method: 'FORECAST',
  decision: 'PENDING',
  suggestedQuantity: '10',
  finalQuantity: null,
  unitPrice: '11.40',
  serviceLevel: '0.95',
  reviewPeriodDays: 7,
  leadTimeDays: 7,
  minOrderQty: '10',
  orderMultiple: '5',
  sigma: '0.82',
  forecastSeriesId: 's1',
  note: null,
  latest: true,
  canDecide: true,
  decidedBy: null,
  decidedAt: null,
  decisionReason: null,
  steps: [
    { label: 'Safety stock', detail: 'z 1.645 × σ 0.82 × √(14 ÷ 7) = 1.9 case' },
    { label: 'Reorder point', detail: '21.6 + 1.9 = 23.5 case' },
  ],
}

const handlers = (me, overrides = {}) => ({
  'GET /api/v1/auth/me': me,
  'GET /api/v1/organization': organization,
  'GET /api/v1/replenishment/recommendations/r1': { ...suggestion, ...overrides },
})

describe('a reorder suggestion', () => {
  it('shows each step of the working and the cost of the order', async () => {
    mockApi(handlers(ownerMe))
    renderRoute('/reorder/r1')
    const working = await screen.findByRole('region', { name: 'How it was worked out' })
    const steps = within(working).getAllByRole('listitem')
    expect(steps[0]).toHaveTextContent('1.Safety stock')
    expect(steps[1]).toHaveTextContent('21.6 + 1.9 = 23.5 case')
    expect(screen.getByText(/about \$114\.00 at \$11\.40 each/)).toBeInTheDocument()
  })

  it('will not save a changed quantity without a reason, or in part cases', async () => {
    document.cookie = 'XSRF-TOKEN=t; path=/'
    let saved = suggestion
    const calls = mockApi({
      ...handlers(ownerMe),
      'GET /api/v1/replenishment/recommendations/r1': () => saved,
      'POST /api/v1/replenishment/recommendations/r1/decision': (body) => {
        saved = {
          ...suggestion,
          decision: body.decision,
          finalQuantity: body.quantity,
          decisionReason: body.reason,
          decidedBy: 'Ada Owner',
          decidedAt: '2026-12-19T10:00:00Z',
        }
        return saved
      },
    })
    renderRoute('/reorder/r1')
    await userEvent.click(await screen.findByRole('button', { name: 'Change quantity…' }))
    const quantity = screen.getByLabelText(/^Quantity to order/)
    expect(quantity).toHaveValue('10')

    await userEvent.clear(quantity)
    await userEvent.type(quantity, '12.5')
    await userEvent.click(screen.getByRole('button', { name: 'Save the change' }))
    expect(await screen.findByText('Use a whole number for this product.')).toBeInTheDocument()
    expect(screen.getByText(/Say why you are changing/)).toBeInTheDocument()
    expect(calls.filter((c) => c.key.startsWith('POST'))).toHaveLength(0)

    await userEvent.clear(quantity)
    await userEvent.type(quantity, '15')
    await userEvent.type(screen.getByLabelText('Why?'), 'Promotion in January')
    await userEvent.click(screen.getByRole('button', { name: 'Save the change' }))
    expect(await screen.findByText('“Promotion in January”')).toBeInTheDocument()
    expect(screen.getByText('To order (changed)')).toBeInTheDocument()
    expect(calls.find((c) => c.key.startsWith('POST')).body).toEqual({
      decision: 'OVERRIDDEN',
      quantity: '15',
      reason: 'Promotion in January',
    })
  })

  it('is read-only for people who cannot decide, and once replaced by a newer calculation', async () => {
    mockApi(handlers(analystMe, { canDecide: false }))
    renderRoute('/reorder/r1')
    expect(await screen.findByText(/Buyers, demand planners and the owner can decide/)).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /^Accept/ })).not.toBeInTheDocument()
  })

  it('says when a newer calculation has replaced it', async () => {
    mockApi(handlers(ownerMe, { latest: false, canDecide: false }))
    renderRoute('/reorder/r1')
    expect(await screen.findByText(/A newer calculation has replaced this one/)).toBeInTheDocument()
    expect(screen.getByText('This calculation has been replaced.')).toBeInTheDocument()
  })
})
