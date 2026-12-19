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

test('a sales file with problems is checked, partly imported on purpose, and undone', async ({ page }) => {
  await page.goto('/register')
  await expect(page.getByRole('heading', { name: 'Create your account' })).toBeVisible()
  await page.getByLabel('Organisation name').fill('Acme Foods')
  await page.getByLabel('Your name').fill('Ada Owner')
  await page.getByLabel('Email address').fill(`ada.${Date.now()}.${Math.random()}@example.test`)
  await page.getByLabel(/^Password/).fill('correct horse battery')
  await page.getByRole('button', { name: 'Create account' }).click()
  await expect(page.getByRole('heading', { name: 'Welcome, Ada' })).toBeVisible()
  await api(page, 'POST', '/api/v1/products', { sku: 'BEV-001', name: 'Sparkling Water', unit: 'CASE' })
  await api(page, 'POST', '/api/v1/warehouses', { code: 'NORTH', name: 'North Depot' })

  await page.getByRole('link', { name: 'Imports' }).first().click()
  await expect(page.getByRole('heading', { name: 'Imports' })).toBeVisible()
  await page.getByRole('link', { name: 'New import' }).first().click()
  await expect(page.getByRole('heading', { name: 'New import' })).toBeVisible()
  await page.getByRole('radio', { name: 'Sales history' }).check()
  await page.getByLabel('File').setInputFiles({
    name: 'till-export.csv',
    mimeType: 'text/csv',
    buffer: Buffer.from(
      'Sale Date,Item Code,Depot,Qty Sold,Invoice No\n' +
        '2026-11-02,BEV-001,NORTH,24,INV-1\n' +
        '2026-11-03,BEV-999,NORTH,5,INV-2\n' +
        '2026-11-04,BEV-001,NORTH,1.5,INV-3\n' +
        '2026-11-05,BEV-001,NORTH,6,INV-1\n',
    ),
  })
  await page.getByRole('button', { name: 'Upload and continue' }).click()

  // Columns are matched from their names.
  await expect(page.getByRole('heading', { name: 'till-export.csv' })).toBeVisible()
  await expect(page.getByLabel('Date', { exact: true })).toHaveValue('Sale Date')
  await expect(page.getByLabel('SKU')).toHaveValue('Item Code')
  await expect(page.getByLabel('Warehouse code')).toHaveValue('Depot')
  await expect(page.getByLabel('Quantity sold')).toHaveValue('Qty Sold')
  await expect(page.getByLabel(/^Order or invoice number/)).toHaveValue('Invoice No')
  await page.getByLabel(/^Where these figures came from/).fill('Till export')
  await page.getByRole('button', { name: 'Check every row' }).click()

  // Every problem is listed, and importing needs an explicit choice.
  const results = page.getByRole('region', { name: 'Results' })
  await expect(results.getByRole('row', { name: /^3 sku BEV-999/ })).toContainText('There is no product with this SKU')
  await expect(results.getByRole('row', { name: /^4 quantity 1.5/ })).toContainText('Use a whole number')
  await expect(results.getByRole('row', { name: /^5 reference INV-1/ })).toContainText('Duplicate')
  const importButton = results.getByRole('button', { name: 'Import 1 row' })
  await expect(importButton).toBeDisabled()
  await results.getByLabel(/^Skip the 3 rows with problems/).check()
  await importButton.click()
  await expect(results.getByText(/^Imported .*\d/)).toBeVisible()
  await expect(results).toContainText('Skipped on purpose')

  // The sale is in the history, but stock is untouched.
  await page.getByRole('link', { name: 'Sales history' }).first().click()
  await expect(page.getByRole('heading', { name: 'Sales history' })).toBeVisible()
  await expect(page.getByRole('row', { name: /Sparkling Water/ })).toContainText('Till export')

  // Undo it.
  await page.getByRole('link', { name: 'till-export.csv' }).click()
  await page.getByRole('button', { name: 'Undo this import…' }).click()
  await page.getByRole('button', { name: 'Undo the import' }).click()
  await expect(page.getByText(/Undone .*The same file can be imported again/)).toBeVisible()
  await page.getByRole('link', { name: 'Sales history' }).first().click()
  await expect(page.getByText('No sales here')).toBeVisible()
})
