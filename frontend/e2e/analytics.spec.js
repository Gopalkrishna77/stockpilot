import { readFile } from 'node:fs/promises'

import { expect, test } from '@playwright/test'

test('the dashboard and analytics show what needs attention, and the lists download as CSV', async ({ page }) => {
  test.setTimeout(120_000)
  await page.goto('/login')
  await page.getByRole('button', { name: 'Try the live demo' }).click()
  await expect(page.getByRole('heading', { name: 'Welcome, Demo' })).toBeVisible({ timeout: 30_000 })
  // The demo's forecast finishes in the background; the figures use it once it has.
  await expect
    .poll(async () => (await page.request.get('/api/v1/replenishment/runs/latest')).status(), { timeout: 60_000 })
    .toBe(200)
  await page.reload()

  await expect(page.getByText('Stock value').first()).toBeVisible()
  await expect(page.getByRole('region', { name: 'Arriving next' })).toContainText('PO-')
  await page.getByRole('link', { name: 'Analytics', exact: true }).first().click()
  await expect(page.getByRole('heading', { name: 'Analytics', exact: true })).toBeVisible()
  await expect(page.getByRole('figure', { name: 'By category', exact: true })).toContainText('Dairy & Eggs')
  await expect(page.getByRole('region', { name: 'Forecast accuracy' })).toContainText('median tested WAPE')
  await expect(page.getByRole('region', { name: 'Arriving', exact: true })).toContainText('Harvest Valley Foods')

  // One warehouse at a time, and the download follows the choice.
  await page.getByLabel('Warehouse').selectOption({ label: 'South Depot (SOUTH)' })
  await expect(page).toHaveURL(/warehouse=/)
  const downloads = page.getByRole('region', { name: 'Downloads' })
  const [download] = await Promise.all([
    page.waitForEvent('download'),
    downloads.getByRole('link', { name: /Stock on hand/ }).click(),
  ])
  expect(download.suggestedFilename()).toMatch(/^stockpilot-stock-\d{4}-\d{2}-\d{2}\.csv$/)
  const csv = await readFile(await download.path(), 'utf8')
  expect(csv.split('\r\n')[0]).toContain('SKU,Product,Category,Unit,Warehouse,On hand')
  expect(csv).toContain(',SOUTH,')
  expect(csv).not.toContain(',NORTH,')

  await page.goto('/settings/audit')
  await expect(page.getByText(/downloaded the stock list/)).toBeVisible()
})
