import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it } from 'vitest'

import { analystMe, mockApi, organization, ownerMe, reference, renderRoute } from '../../test/render.jsx'
import { formatQuantity, quantityError } from '../../lib/units.js'

const categories = [{ id: 'c1', name: 'Beverages', products: 0 }]

const water = {
  id: 'p1',
  sku: 'BEV-001',
  name: 'Water',
  category: null,
  unit: 'CASE',
  barcode: null,
  unitCost: null,
  description: null,
  archived: false,
  version: 0,
  editable: true,
  suppliers: [],
}

describe('product form', () => {
  it('checks SKU, barcode and cost before sending, and sends empty fields as null', async () => {
    document.cookie = 'XSRF-TOKEN=t; path=/'
    const calls = mockApi({
      'GET /api/v1/auth/me': ownerMe,
      'GET /api/v1/categories': categories,
      'GET /api/v1/organization': organization,
      'POST /api/v1/products': water,
      'GET /api/v1/products/p1': water,
    })
    renderRoute('/products/new')
    await userEvent.type(await screen.findByLabelText('SKU'), 'has space')
    await userEvent.type(screen.getByLabelText('Name'), 'Water')
    await userEvent.type(screen.getByLabelText(/^Barcode/), '12345')
    await userEvent.type(screen.getByLabelText(/^Standard cost/), '1.23456')
    await userEvent.click(screen.getByRole('button', { name: 'Add product' }))
    expect(await screen.findByText(/Use up to 40 letters/)).toBeInTheDocument()
    expect(screen.getByText('Use 8, 12, 13 or 14 digits.')).toBeInTheDocument()
    expect(screen.getByText(/at most 4 decimal places/)).toBeInTheDocument()
    expect(calls.some((c) => c.key.startsWith('POST'))).toBe(false)

    await userEvent.clear(screen.getByLabelText('SKU'))
    await userEvent.type(screen.getByLabelText('SKU'), 'BEV-001')
    await userEvent.clear(screen.getByLabelText(/^Barcode/))
    await userEvent.clear(screen.getByLabelText(/^Standard cost/))
    await userEvent.selectOptions(screen.getByLabelText(/^Unit/), 'CASE')
    await userEvent.click(screen.getByRole('button', { name: 'Add product' }))
    expect(await screen.findByRole('heading', { name: 'Water' })).toBeInTheDocument()
    expect(calls.find((c) => c.key === 'POST /api/v1/products').body).toEqual({
      sku: 'BEV-001',
      name: 'Water',
      categoryId: null,
      unit: 'CASE',
      barcode: null,
      unitCost: null,
      description: null,
      version: null,
    })
  })

  it('is read-only for people who cannot edit the catalogue', async () => {
    mockApi({
      'GET /api/v1/auth/me': analystMe,
      'GET /api/v1/categories': categories,
      'GET /api/v1/organization': organization,
      'GET /api/v1/reference': reference,
      'GET /api/v1/warehouses/w1': {
        id: 'w1',
        code: 'NORTH',
        name: 'North Depot',
        allowNegativeStock: false,
        archived: false,
        editable: false,
        locations: [],
      },
    })
    renderRoute('/warehouses/w1')
    expect(await screen.findByLabelText('Code')).toBeDisabled()
    expect(screen.queryByRole('button', { name: 'Save changes' })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Add bin' })).not.toBeInTheDocument()
    const bins = screen.getByRole('region', { name: 'Bins and shelves' })
    expect(within(bins).getByText(/No bins yet/)).toBeInTheDocument()
  })
})

describe('quantities', () => {
  it('follow the unit’s decimal places', () => {
    expect(quantityError('2.5', 'CASE')).toBe('Use a whole number for this product.')
    expect(quantityError('2.50', 'KG')).toBeNull()
    expect(quantityError('2.0001', 'KG')).toBe('Use at most 3 decimal places.')
    expect(quantityError('0', 'EACH')).toBe('Use a quantity above 0.')
    expect(quantityError('abc', 'EACH')).toBe('Enter a number.')
  })

  it('are shown without trailing zeros', () => {
    expect(formatQuantity('10.000')).toBe('10')
    expect(formatQuantity('2.500')).toBe('2.5')
    expect(formatQuantity(null)).toBe('—')
  })
})
