import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it } from 'vitest'

import { mockApi, organization, ownerMe, renderRoute } from '../../test/render.jsx'

const buyerMe = {
  ...ownerMe,
  role: 'PURCHASING',
  permissions: ['EDIT_SUPPLIERS', 'OVERRIDE_RECOMMENDATIONS', 'EDIT_PURCHASE_ORDERS', 'RECEIVE_GOODS'],
}

const order = {
  id: 'o1',
  number: 'PO-00042',
  status: 'SENT',
  supplierId: 's1',
  supplierName: 'Riverbend Beverage Co.',
  supplierEmail: 'orders@riverbend.example',
  supplierPhone: '+1 555 0142 300',
  warehouseId: 'w1',
  warehouseCode: 'NORTH',
  warehouseName: 'North Depot',
  currency: 'USD',
  leadTimeDays: 5,
  expectedOn: '2026-12-24',
  late: false,
  actualLeadTimeDays: null,
  firstReceivedAt: null,
  note: null,
  created: { name: 'Bo Buyer', at: '2026-12-18T09:00:00Z' },
  approved: { name: 'Maya Chen', at: '2026-12-18T11:00:00Z' },
  sent: { name: 'Bo Buyer', at: '2026-12-19T08:00:00Z' },
  sentVia: 'Email',
  closed: null,
  closeReason: null,
  total: '640.00',
  receivedValue: '0.00',
  lines: [
    {
      id: 'l1',
      lineNo: 1,
      productId: 'p1',
      sku: 'BEV-001',
      productName: 'Sparkling Water 12 × 500 ml',
      unit: 'CASE',
      supplierSku: 'RB-BEV001',
      quantity: '100.000',
      unitPrice: '6.4000',
      received: '0.000',
      open: '100.000',
      total: '640.00',
      recommendationId: null,
    },
  ],
  receipts: [],
  canEdit: false,
  canApprove: false,
  approvalNote: null,
  canReopen: false,
  canSend: false,
  canCancel: true,
  canClose: false,
  canReceive: true,
}

describe('a purchase order', () => {
  it('receives up to 10% over the order, and refuses more before asking the server', async () => {
    document.cookie = 'XSRF-TOKEN=t; path=/'
    let saved = order
    const calls = mockApi({
      'GET /api/v1/auth/me': buyerMe,
      'GET /api/v1/organization': organization,
      'GET /api/v1/purchase-orders/o1': () => saved,
      'POST /api/v1/purchase-orders/o1/receipts': (body) => {
        const quantity = Number(body.lines[0].quantity)
        saved = {
          ...order,
          status: 'PARTLY_RECEIVED',
          lines: [{ ...order.lines[0], received: String(quantity), open: String(Math.max(100 - quantity, 0)) }],
          receipts: [
            {
              id: 'r1',
              receivedAt: '2026-12-19T10:00:00Z',
              receivedBy: 'Bo Buyer',
              deliveryNote: body.deliveryNote,
              note: null,
              lines: [{ lineId: 'l1', sku: 'BEV-001', quantity: String(quantity), movementId: 'm1' }],
            },
          ],
        }
        return saved
      },
    })
    renderRoute('/purchase-orders/o1')
    const form = await screen.findByRole('region', { name: 'Receive goods' })
    const arrived = within(form).getByLabelText(/^BEV-001 arrived/)
    // It starts at the quantity still due.
    expect(arrived).toHaveValue('100')

    await userEvent.clear(arrived)
    await userEvent.type(arrived, '111')
    await userEvent.click(within(form).getByRole('button', { name: 'Record delivery' }))
    expect(await within(form).findByText(/Up to 10% more can be received/)).toBeInTheDocument()
    expect(calls.filter((c) => c.key.startsWith('POST'))).toHaveLength(0)

    await userEvent.clear(arrived)
    await userEvent.type(arrived, '105')
    expect(within(form).getByText('5 more than ordered, within the 10% allowed')).toBeInTheDocument()
    await userEvent.type(within(form).getByLabelText(/Delivery note/), 'RB-1')
    await userEvent.click(within(form).getByRole('button', { name: 'Record delivery' }))
    expect(await screen.findByText('Delivery recorded.')).toBeInTheDocument()
    const post = calls.find((c) => c.key.startsWith('POST'))
    expect(post.body).toMatchObject({ lines: [{ lineId: 'l1', quantity: '105' }], deliveryNote: 'RB-1' })
    expect(post.body.idempotencyKey).toBeTruthy()
    expect(screen.getByRole('region', { name: 'Deliveries' })).toHaveTextContent('BEV-001 105 case')
  })

  it('tells the person who drafted it that someone else must approve it', async () => {
    mockApi({
      'GET /api/v1/auth/me': buyerMe,
      'GET /api/v1/organization': organization,
      'GET /api/v1/purchase-orders/o1': {
        ...order,
        status: 'DRAFT',
        approved: null,
        sent: null,
        expectedOn: null,
        canEdit: true,
        canReceive: false,
        approvalNote: 'Waiting for approval by an inventory manager or the owner.',
      },
    })
    renderRoute('/purchase-orders/o1')
    expect(await screen.findByText('Waiting for approval by an inventory manager or the owner.')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Approve' })).not.toBeInTheDocument()
    expect(screen.getByText('About 5 days after it is sent')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Edit draft' })).toHaveAttribute('href', '/purchase-orders/o1/edit')
    expect(screen.queryByRole('region', { name: 'Receive goods' })).not.toBeInTheDocument()
  })
})
