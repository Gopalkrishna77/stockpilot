import { expect, test } from '@playwright/test'

test('accepted suggestions become an order that is approved, sent, part delivered and closed', async ({ page }) => {
  test.setTimeout(120_000)
  await page.goto('/login')
  await page.getByRole('button', { name: 'Try the live demo' }).click()
  await expect(page.getByRole('heading', { name: 'Welcome, Demo' })).toBeVisible({ timeout: 30_000 })
  await expect
    .poll(async () => (await page.request.get('/api/v1/replenishment/runs/latest')).status(), { timeout: 60_000 })
    .toBe(200)

  // The demo's orders: one is late, one waits for approval.
  await page.getByRole('link', { name: 'Purchase orders', exact: true }).first().click()
  await expect(page.getByRole('heading', { name: 'Purchase orders', exact: true })).toBeVisible()
  await expect(page.getByText('1 late')).toBeVisible()
  await page.getByRole('button', { name: 'Late', exact: true }).click()
  await expect(page.getByRole('table', { name: 'Purchase orders' }).getByText('Harvest Valley Foods')).toBeVisible()
  await expect(page.getByRole('table', { name: 'Lead times by supplier' })).toContainText('Meadowfield Dairy')

  // Accept a suggestion and turn it into a draft order.
  await page.getByRole('link', { name: 'Reorder', exact: true }).first().click()
  const rows = page.getByRole('table', { name: 'Order suggestions' }).getByRole('row')
  await rows
    .nth(1)
    .getByRole('button', { name: /^Accept/ })
    .click()
  await page.getByRole('button', { name: 'Create draft orders for 1 suggestion' }).click()
  const drafted = page.getByRole('status').filter({ hasText: 'Drafted' })
  await expect(drafted).toBeVisible()
  await expect(rows.nth(1).getByRole('link', { name: /^PO-/ })).toBeVisible()
  await drafted.getByRole('link', { name: /^PO-/ }).click()

  // The owner may approve their own order; it is recorded.
  await expect(page.getByText(/As the owner you may approve it yourself/)).toBeVisible()
  await page.getByRole('button', { name: 'Approve' }).click()
  await page.getByLabel(/How was it sent/).fill('Email')
  await page.getByRole('button', { name: 'Mark as sent' }).click()
  await expect(page.getByText(/^Sent$/).first()).toBeVisible()

  // Half of the first line arrives, then the rest is closed short.
  const form = page.getByRole('region', { name: 'Receive goods' })
  const first = form.getByLabel(/arrived/).first()
  const due = Number(await first.inputValue())
  const half = String(Math.max(1, Math.floor(due / 2)))
  await first.fill(half)
  const others = form.getByLabel(/arrived/)
  for (let i = 1; i < (await others.count()); i++) await others.nth(i).fill('0')
  await form.getByLabel(/Delivery note/).fill('DN-777')
  await form.getByRole('button', { name: 'Record delivery' }).click()
  await expect(page.getByText('Partly received').first()).toBeVisible()
  await expect(page.getByRole('region', { name: 'Deliveries' })).toContainText('DN-777')
  await page.getByRole('button', { name: 'Close without the rest…' }).click()
  await page.getByRole('button', { name: 'Close the order' }).click()
  await expect(page.getByText('Say why. It is kept with the order.')).toBeVisible()
  await page.getByLabel('Why?').fill('Supplier is out of stock until March')
  await page.getByRole('button', { name: 'Close the order' }).click()
  await expect(page.getByText('Closed short').first()).toBeVisible()
  await expect(page.getByText('“Supplier is out of stock until March”')).toBeVisible()

  // The delivery is in the stock ledger under the order number.
  await page.goto('/stock/movements')
  await expect(page.getByText(/PO-\d{5} · DN-777/).first()).toBeVisible()
})
