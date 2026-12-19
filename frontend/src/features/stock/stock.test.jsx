import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it } from 'vitest'

import { analystMe, mockApi, organization, ownerMe, renderRoute } from '../../test/render.jsx'
import { signedQuantity } from './labels.js'

const rice = {
  id: 'p1',
  sku: 'PAN-001',
  name: 'Long-Grain Rice',
  category: null,
  unit: 'KG',
  barcode: null,
  unitCost: '1.2000',
  description: null,
  archived: false,
  version: 0,
  editable: true,
  suppliers: [],
}
const north = { id: 'w1', code: 'NORTH', name: 'North Depot', archived: false, locations: [], editable: true }

describe('recording a movement', () => {
  it('shows what is on hand and checks the quantity against the unit before sending', async () => {
    document.cookie = 'XSRF-TOKEN=t; path=/'
    const calls = mockApi({
      'GET /api/v1/auth/me': ownerMe,
      'GET /api/v1/organization': organization,
      'GET /api/v1/products/p1': rice,
      'GET /api/v1/products?q=&size=25': { items: [rice], totalItems: 1, totalPages: 1 },
      'GET /api/v1/warehouses': [north],
      'GET /api/v1/warehouses/w1': north,
      'GET /api/v1/inventory/products/p1': {
        unit: 'KG',
        warehouses: [
          { warehouseId: 'w1', onHand: '120.500', reserved: '20.000', available: '100.500', averageCost: '1.2000' },
        ],
      },
      'POST /api/v1/inventory/adjustments': {
        id: 'm1',
        type: 'ADJUSTMENT',
        productId: 'p1',
        sku: 'PAN-001',
        unit: 'KG',
        warehouseCode: 'NORTH',
        quantity: '-0.500',
        onHandAfter: '120.000',
      },
    })
    renderRoute('/stock/record/adjust?product=p1&warehouse=w1')
    expect(await screen.findByText(/On hand here:/)).toHaveTextContent('120.5')
    expect(screen.getByText(/On hand here:/)).toHaveTextContent('available 100.5')

    await userEvent.type(screen.getByLabelText(/^Counted quantity/), '120.0001')
    await userEvent.click(screen.getByRole('button', { name: 'Record adjustment' }))
    expect(await screen.findByText('Use at most 3 decimal places.')).toBeInTheDocument()
    expect(calls.some((c) => c.key.startsWith('POST'))).toBe(false)

    await userEvent.clear(screen.getByLabelText(/^Counted quantity/))
    await userEvent.type(screen.getByLabelText(/^Counted quantity/), '120')
    await userEvent.click(screen.getByRole('button', { name: 'Record adjustment' }))
    expect(await screen.findByText(/Recorded: −0.5 kg of PAN-001/)).toBeInTheDocument()
    const body = calls.find((c) => c.key === 'POST /api/v1/inventory/adjustments').body
    expect(body).toMatchObject({
      productId: 'p1',
      warehouseId: 'w1',
      countedQuantity: '120',
      change: null,
      reason: 'COUNT',
    })
    expect(body.idempotencyKey).toMatch(/^[0-9a-f-]{36}$/)
  })

  it('tells people without the right role instead of showing the form', async () => {
    mockApi({
      'GET /api/v1/auth/me': analystMe,
      'GET /api/v1/organization': organization,
      'GET /api/v1/warehouses': [north],
    })
    renderRoute('/stock/record/receive')
    expect(await screen.findByText(/Your role doesn’t allow this/)).toBeInTheDocument()
  })
})

describe('signed quantities', () => {
  it('use a real minus sign and the unit', () => {
    expect(signedQuantity('-3.000', 'CASE')).toBe('−3 case')
    expect(signedQuantity('12.500', 'KG')).toBe('+12.5 kg')
  })
})
