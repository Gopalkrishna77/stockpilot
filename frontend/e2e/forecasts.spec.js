import { expect, test } from '@playwright/test'

test('the demo forecasts every product, explains the choice and charts it', async ({ page }) => {
  test.setTimeout(120_000)
  await page.goto('/login')
  await page.getByRole('button', { name: 'Try the live demo' }).click()
  await expect(page.getByRole('heading', { name: 'Welcome, Demo' })).toBeVisible({ timeout: 30_000 })

  await page.getByRole('link', { name: 'Forecasts' }).first().click()
  await expect(page.getByRole('heading', { name: 'Forecasts' })).toBeVisible()
  // The demo's first forecast runs in the background; it finishes on its own.
  await expect(page.getByText('Done', { exact: true })).toBeVisible({ timeout: 60_000 })
  await page.getByRole('link', { name: /Auto, 13 weeks ahead/ }).click()
  await expect(page.getByText('Typical error (median WAPE)')).toBeVisible()

  await page.getByRole('searchbox', { name: 'Search products' }).fill('FRZ-001')
  await page.getByRole('combobox', { name: 'Warehouse' }).selectOption({ label: 'NORTH · North Depot' })
  // Wait for both filters to apply: one product in one warehouse.
  await expect(page.getByRole('link', { name: 'Vanilla Ice Cream 2 L' })).toHaveCount(1)
  await page.getByRole('link', { name: 'Vanilla Ice Cream 2 L' }).click()
  await expect(page.getByRole('heading', { name: 'Vanilla Ice Cream 2 L' })).toBeVisible()
  await expect(page.getByRole('figure', { name: /Weekly demand and forecast/ })).toBeVisible()
  await expect(page.getByText('How accurate it has been')).toBeVisible()
  await expect(page.getByRole('row', { name: /Chosen/ })).toBeVisible()

  await page.getByRole('button', { name: 'Show as table' }).click()
  await expect(page.getByRole('row', { name: /\(estimate\)/ }).first()).toBeVisible()
})
