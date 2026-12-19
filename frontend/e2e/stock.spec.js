import { expect, test } from '@playwright/test'

async function api(page, method, path, body) {
  const token = (await page.context().cookies()).find((c) => c.name === 'XSRF-TOKEN')?.value
  const response = await page.request.fetch(path, {
    method,
    data: body,
    headers: { 'X-XSRF-TOKEN': token ?? '', 'Content-Type': 'application/json' },
  })
  expect(response.ok()).toBeTruthy()
  return response.json()
}

test('stock is received, shipped, counted, reversed and transferred, and the ledger shows it all', async ({ page }) => {
  await page.goto('/register')
  await expect(page.getByRole('heading', { name: 'Create your account' })).toBeVisible()
  await page.getByLabel('Organisation name').fill('Acme Foods')
  await page.getByLabel('Your name').fill('Ada Owner')
  await page.getByLabel('Email address').fill(`ada.${Date.now()}.${Math.random()}@example.test`)
  await page.getByLabel(/^Password/).fill('correct horse battery')
  await page.getByRole('button', { name: 'Create account' }).click()
  await expect(page.getByRole('heading', { name: 'Welcome, Ada' })).toBeVisible()

  // Set-up through the API; the screens for these are tested in catalog.spec.js.
  const product = await api(page, 'POST', '/api/v1/products', { sku: 'BEV-001', name: 'Sparkling Water', unit: 'CASE' })
  await api(page, 'POST', '/api/v1/warehouses', { code: 'NORTH', name: 'North Depot' })
  await api(page, 'POST', '/api/v1/warehouses', { code: 'SOUTH', name: 'South Depot' })

  // Receive 20 cases at 6.00.
  await page.getByRole('link', { name: 'Stock' }).first().click()
  await expect(page.getByRole('heading', { name: 'Stock' })).toBeVisible()
  await page.getByRole('link', { name: 'Receive' }).click()
  await expect(page.getByRole('heading', { name: 'Receive goods' })).toBeVisible()
  await page.getByLabel('Product', { exact: true }).selectOption({ label: 'BEV-001 · Sparkling Water' })
  await page.getByLabel('Warehouse').selectOption({ label: 'NORTH · North Depot' })
  await expect(page.getByText(/On hand here:/)).toContainText('On hand here: 0')
  await page.getByLabel(/^Quantity/).fill('20')
  await page.getByLabel(/^Cost per case/).fill('6.00')
  await page.getByLabel('Reference').fill('DN-1001')
  await page.getByRole('button', { name: 'Record receipt' }).click()
  await expect(page.getByText(/Recorded: \+20 case of BEV-001 in NORTH/)).toBeVisible()

  // Shipping more than is there is refused with the reason.
  await page.goto(`/stock/record/ship?product=${product.id}`)
  await page.getByLabel('Warehouse').selectOption({ label: 'NORTH · North Depot' })
  await page.getByLabel(/^Quantity/).fill('25')
  await page.getByRole('button', { name: 'Record shipment' }).click()
  await expect(page.getByText('Only 20 case of BEV-001 available in NORTH.')).toBeVisible()
  await page.getByLabel(/^Quantity/).fill('5')
  await page.getByRole('button', { name: 'Record shipment' }).click()
  await expect(page.getByText(/Recorded: −5 case/)).toBeVisible()

  // A count finds 14, not 15.
  await page.goto(`/stock/record/adjust?product=${product.id}`)
  await page.getByLabel('Warehouse').selectOption({ label: 'NORTH · North Depot' })
  await page.getByLabel(/^Counted quantity/).fill('14')
  await page.getByRole('button', { name: 'Record adjustment' }).click()
  await expect(page.getByText(/Recorded: −1 case/)).toBeVisible()

  // The shipment was a mistake: reverse it from the ledger.
  await page.getByRole('link', { name: 'See the ledger' }).click()
  await expect(page.getByRole('heading', { name: 'Stock' })).toBeVisible()
  const shipment = page.getByRole('listitem').filter({ hasText: 'Shipped' })
  await shipment.getByRole('button', { name: 'Reverse…' }).click()
  await shipment.getByLabel(/^Why\?/).fill('Order was cancelled before loading')
  await shipment.getByRole('button', { name: 'Reverse −5 case' }).click()
  await expect(page.getByRole('listitem').filter({ hasText: 'Reversal' })).toContainText('19 case')
  await expect(shipment.getByText('Reversed')).toBeVisible()

  // Send 4 to the South Depot; it shows as in transit until confirmed.
  await page.getByRole('link', { name: 'Transfers' }).click()
  await page.getByRole('button', { name: 'New transfer' }).click()
  await page.getByLabel('Product', { exact: true }).selectOption({ label: 'BEV-001 · Sparkling Water' })
  await page.getByLabel('From').selectOption({ label: 'NORTH · North Depot' })
  await page.getByLabel('To', { exact: true }).selectOption({ label: 'SOUTH · South Depot' })
  await page.getByLabel(/^Quantity/).fill('4')
  await page.getByRole('button', { name: 'Send' }).click()
  await expect(page.getByRole('listitem').filter({ hasText: 'Sparkling Water' })).toContainText('4 case')
  await page.getByRole('link', { name: 'Balances' }).click()
  const southRow = page.getByRole('row', { name: /Sparkling Water.*SOUTH/ })
  await expect(southRow.getByRole('cell').nth(5)).toHaveText('4')
  await page.getByRole('link', { name: 'Transfers' }).click()
  await page.getByRole('button', { name: 'Confirm BEV-001 arrived in SOUTH' }).click()
  await expect(page.getByText('Nothing in transit')).toBeVisible()

  // The product page sums it up.
  await page.goto(`/products/${product.id}`)
  await expect(page.getByRole('region', { name: 'Stock' })).toContainText('19 case on hand')
})
