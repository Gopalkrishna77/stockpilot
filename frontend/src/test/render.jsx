import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render } from '@testing-library/react'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { vi } from 'vitest'

import { routes } from '../app/routes.jsx'

/**
 * Fakes the API. `handlers` maps "METHOD /path" to a response body, a function returning one,
 * or a Response. Unknown requests fail the test loudly.
 */
export function mockApi(handlers) {
  const calls = []
  const fetchMock = vi.fn(async (url, init = {}) => {
    const method = init.method ?? 'GET'
    const key = `${method} ${url}`
    const body = init.body ? JSON.parse(init.body) : undefined
    calls.push({ key, body, headers: init.headers ?? {} })
    if (!(key in handlers)) throw new Error(`Unexpected request: ${key}`)
    let result = handlers[key]
    if (typeof result === 'function') result = await result(body)
    if (result instanceof Response) return result
    return result === null ? new Response(null, { status: 204 }) : Response.json(result)
  })
  vi.stubGlobal('fetch', fetchMock)
  return calls
}

export function problem(status, detail, extra = {}) {
  return Response.json(
    { status, detail, ...extra },
    { status, headers: { 'content-type': 'application/problem+json' } },
  )
}

export function renderRoute(path) {
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  const router = createMemoryRouter(routes, { initialEntries: [path] })
  render(
    <QueryClientProvider client={queryClient}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  )
  return router
}

export const ownerMe = {
  user: { id: 'u1', fullName: 'Ada Owner', email: 'ada@example.test' },
  organization: { id: 'o1', name: 'Acme Foods' },
  role: 'OWNER',
  // Owners have every permission, as in Role.java.
  permissions: [
    'MANAGE_TEAM',
    'MANAGE_SETTINGS',
    'EDIT_CATALOG',
    'EDIT_SUPPLIERS',
    'RECORD_MOVEMENTS',
    'ADJUST_STOCK',
    'RUN_IMPORTS',
    'RUN_FORECASTS',
    'EDIT_REPLENISHMENT_POLICIES',
    'OVERRIDE_RECOMMENDATIONS',
    'EDIT_PURCHASE_ORDERS',
    'APPROVE_PURCHASE_ORDERS',
    'RECEIVE_GOODS',
    'VIEW_AUDIT_LOG',
  ],
  organizations: [{ id: 'o1', name: 'Acme Foods', role: 'OWNER' }],
}

export const analystMe = {
  ...ownerMe,
  role: 'ANALYST',
  permissions: ['VIEW_AUDIT_LOG'],
}

export const reference = {
  countries: [
    { code: 'US', name: 'United States' },
    { code: 'GB', name: 'United Kingdom' },
  ],
  currencies: [
    { code: 'GBP', name: 'British Pound' },
    { code: 'USD', name: 'US Dollar' },
  ],
  timeZones: ['Europe/London', 'UTC'],
}

export const organization = {
  profile: {
    name: 'Acme Foods',
    legalName: null,
    email: null,
    phone: null,
    website: null,
    taxNumber: null,
    addressLine1: null,
    addressLine2: null,
    city: null,
    region: null,
    postalCode: null,
    countryCode: 'US',
    defaultCurrency: 'USD',
    timeZone: 'UTC',
    purchaseOrderPrefix: 'PO-',
  },
  hasLogo: false,
}

/** The requests the dashboard makes, answered for an organisation with nothing yet. */
export const dashboardHandlers = {
  'GET /api/v1/members': { items: [], totalItems: 1 },
  'GET /api/v1/organization': organization,
  'GET /api/v1/audit-events?size=5': { items: [] },
  'GET /api/v1/warehouses': [],
  'GET /api/v1/products?q=&archived=false&page=0&size=25': { items: [], totalItems: 0, totalPages: 0 },
  'GET /api/v1/suppliers?q=&archived=false&page=0&size=25': { items: [], totalItems: 0, totalPages: 0 },
  'GET /api/v1/analytics/overview': {
    currency: 'USD',
    stockValue: '0.00',
    itemsInStock: 0,
    byCategory: [],
    byWarehouse: [],
    risk: { out: 0, atRisk: 0, low: 0, coveredByIncoming: 0 },
    excess: { items: 0, value: '0.00' },
    slow: { items: 0, value: '0.00' },
    receipts: { late: 0, nextSevenDays: 0, notSent: 0, openValue: '0.00' },
    accuracy: null,
    excessDays: 90,
    noSaleDays: 56,
    slowWeeks: 26,
  },
  'GET /api/v1/analytics/stock-risk': [],
  'GET /api/v1/analytics/upcoming-receipts': [],
  'GET /api/v1/purchase-orders/summary': {
    drafts: 0,
    approved: 0,
    awaiting: 0,
    late: 0,
    openValue: '0.00',
    currency: 'USD',
    canCreate: true,
  },
  'GET /api/v1/replenishment/runs/latest': null,
}
