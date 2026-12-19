import { expect, test } from '@playwright/test'

test('a visitor can open a private demo full of sample data', async ({ page }) => {
  await page.goto('/login')
  await expect(page.getByRole('heading', { name: 'Sign in' })).toBeVisible()
  await page.getByRole('button', { name: 'Try the live demo' }).click()

  await expect(page.getByRole('heading', { name: 'Welcome, Demo' })).toBeVisible({ timeout: 30_000 })
  await expect(page.getByText('Demo sandbox.')).toBeVisible()
  await expect(page.getByText('Greenleaf Wholesale Foods').first()).toBeVisible()

  await page.getByRole('link', { name: 'Team' }).first().click()
  await expect(page.getByRole('heading', { name: 'Team' })).toBeVisible()
  await expect(page.getByText('Maya Chen')).toBeVisible()
})
