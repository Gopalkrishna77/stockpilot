import { expect, test } from '@playwright/test'

test('reorder suggestions show their working and record decisions with reasons', async ({ page }) => {
  test.setTimeout(120_000)
  await page.goto('/login')
  await page.getByRole('button', { name: 'Try the live demo' }).click()
  await expect(page.getByRole('heading', { name: 'Welcome, Demo' })).toBeVisible({ timeout: 30_000 })

  // The demo works out its first suggestions once its forecast has finished.
  await expect
    .poll(async () => (await page.request.get('/api/v1/replenishment/runs/latest')).status(), { timeout: 60_000 })
    .toBe(200)
  await page.getByRole('link', { name: 'Reorder', exact: true }).first().click()
  await expect(page.getByRole('heading', { name: 'Reorder', exact: true })).toBeVisible()
  await expect(page.getByRole('region', { name: 'By supplier' })).toBeVisible()

  // Accept one straight from the list.
  const rows = page.getByRole('table', { name: 'Order suggestions' }).getByRole('row')
  await rows
    .nth(1)
    .getByRole('button', { name: /^Accept/ })
    .click()
  await expect(rows.nth(1)).toContainText('Accepted')

  // Open another and change it, with a reason.
  await rows.nth(2).getByRole('link').first().click()
  await expect(page.getByRole('heading', { name: 'How it was worked out' })).toBeVisible()
  await expect(page.getByText(/^3\.Safety stock/)).toBeVisible()
  await expect(page.getByText(/^4\.Reorder point/)).toBeVisible()
  await page.getByRole('button', { name: 'Change quantity…' }).click()
  await page.getByLabel(/^Quantity to order/).fill('1.5')
  await page.getByRole('button', { name: 'Save the change' }).click()
  await expect(page.getByText(/Use a whole number|Use at most 3 decimal places/)).toBeVisible()
  await page.getByLabel(/^Quantity to order/).fill('0')
  await page.getByRole('button', { name: 'Save the change' }).click()
  await expect(page.getByText(/Say why you are changing/)).toBeVisible()
  await page.getByLabel('Why?').fill('Supplier is closed for the holidays')
  await page.getByRole('button', { name: 'Save the change' }).click()
  await expect(page.getByText('“Supplier is closed for the holidays”')).toBeVisible()
  await expect(page.getByText('To order (changed)')).toBeVisible()

  await page.goto('/settings/audit')
  await expect(page.getByText(/changed the suggestion for .* Supplier is closed for the holidays/)).toBeVisible()
})
