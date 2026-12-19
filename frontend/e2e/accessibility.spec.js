import { AxeBuilder } from '@axe-core/playwright'
import { expect, test } from '@playwright/test'

const PAGES = [
  '/',
  '/analytics',
  '/reorder',
  '/reorder/settings',
  '/purchase-orders',
  '/purchase-orders/new',
  '/settings/organization',
  '/settings/team',
  '/settings/emails',
  '/settings/audit',
]

/** Serious accessibility problems (WCAG 2.1 A and AA) on the page that is open. */
async function problems(page) {
  const { violations } = await new AxeBuilder({ page }).withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa']).analyze()
  return violations.map((v) => `${v.id}: ${v.nodes.map((n) => n.target.join(' ')).join(' | ')}`)
}

for (const colorScheme of ['light', 'dark']) {
  test(`every page passes the accessibility checks in ${colorScheme} mode`, async ({ page }) => {
    test.setTimeout(180_000)
    await page.emulateMedia({ colorScheme, reducedMotion: 'reduce' })
    await page.goto('/login')
    await expect(page.getByRole('heading', { name: 'Sign in' })).toBeVisible()
    expect.soft(await problems(page), '/login').toEqual([])
    await page.getByRole('button', { name: 'Try the live demo' }).click()
    await expect(page.getByRole('heading', { name: 'Welcome, Demo' })).toBeVisible({ timeout: 30_000 })

    const products = await (await page.request.get('/api/v1/products?size=1')).json()
    const suppliers = await (await page.request.get('/api/v1/suppliers?size=1')).json()
    const warehouses = await (await page.request.get('/api/v1/warehouses')).json()
    const imports = await (await page.request.get('/api/v1/imports')).json()
    // The demo's first forecast runs in the background; wait for it.
    let runs = []
    for (let i = 0; i < 60 && runs[0]?.status !== 'DONE'; i++) {
      runs = await (await page.request.get('/api/v1/forecasts')).json()
      if (runs[0]?.status !== 'DONE') await page.waitForTimeout(1000)
    }
    const series = await (await page.request.get(`/api/v1/forecasts/${runs[0].id}/series?q=FRZ-001`)).json()
    let latest = null
    for (let i = 0; i < 60 && !latest; i++) {
      const response = await page.request.get('/api/v1/replenishment/runs/latest')
      if (response.status() === 200) latest = await response.json()
      else await page.waitForTimeout(1000)
    }
    const suggestions = await (await page.request.get(`/api/v1/replenishment/runs/${latest.id}/recommendations`)).json()
    const orders = await (await page.request.get('/api/v1/purchase-orders?status=ALL&size=100')).json()
    const details = [
      `/reorder/${suggestions.items[0].id}`,
      `/purchase-orders/${orders.items.find((o) => o.status === 'PARTLY_RECEIVED').id}`,
      `/purchase-orders/${orders.items.find((o) => o.late).id}`,
      `/purchase-orders/${orders.items.find((o) => o.status === 'DRAFT').id}`,
      `/forecasts/${runs[0].id}`,
      `/forecasts/series/${series.items[0].id}`,
      `/imports/${imports[0].id}`,
      `/products/${products.items[0].id}`,
      `/suppliers/${suppliers.items[0].id}`,
      `/warehouses/${warehouses[0].id}`,
    ]
    for (const path of [...PAGES, ...details]) {
      await page.goto(path)
      await expect(page.getByRole('heading', { level: 1 })).toBeVisible()
      await page.waitForLoadState('networkidle')
      expect.soft(await problems(page), path).toEqual([])
    }
  })
}
