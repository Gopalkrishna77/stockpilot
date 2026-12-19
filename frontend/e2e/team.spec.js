import { expect, test } from '@playwright/test'

const PASSWORD = 'correct horse battery'

/** A fresh address per run, so tests never collide with earlier data. */
function uniqueEmail(name) {
  return `${name}.${Date.now()}.${Math.floor(Math.random() * 1e6)}@example.test`
}

/** A link in the main menu (other links on the page may share its words). */
function menuLink(page, name) {
  return page.getByRole('navigation', { name: 'Main' }).getByRole('link', { name, exact: true })
}

async function linkFromMailbox(page, to) {
  await page.goto('/dev/mailbox')
  const message = page
    .getByRole('listitem')
    .filter({ hasText: `To ${to}` })
    .first()
  return message.getByRole('link').getAttribute('href')
}

test('an owner builds a team and the audit log records it', async ({ page, browser }) => {
  const ownerEmail = uniqueEmail('ada')
  const colleagueEmail = uniqueEmail('bo')

  // Register a new organisation.
  await page.goto('/register')
  await expect(page.getByRole('heading', { name: 'Create your account' })).toBeVisible()
  await page.getByLabel('Organisation name').fill('Acme Foods')
  await page.getByLabel('Your name').fill('Ada Owner')
  await page.getByLabel('Email address').fill(ownerEmail)
  await page.getByLabel(/^Password/).fill(PASSWORD)
  await page.getByRole('button', { name: 'Create account' }).click()
  await expect(page.getByRole('heading', { name: 'Welcome, Ada' })).toBeVisible()

  // Invite a colleague as an analyst.
  await menuLink(page, 'Team').click()
  await expect(page.getByRole('heading', { name: 'Team' })).toBeVisible()
  const invite = page.getByRole('region', { name: 'Invite someone' })
  await invite.getByLabel('Email address').fill(colleagueEmail)
  await invite.getByLabel('Role').selectOption('ANALYST')
  await invite.getByRole('button', { name: 'Send invitation' }).click()
  await expect(invite.getByText(`Invitation sent to ${colleagueEmail}`)).toBeVisible()
  await expect(page.getByRole('region', { name: 'Waiting to join' })).toContainText(colleagueEmail)

  // The colleague accepts in their own browser.
  const inviteLink = await linkFromMailbox(page, colleagueEmail)
  const colleague = await (await browser.newContext()).newPage()
  await colleague.goto(inviteLink)
  await expect(colleague.getByRole('heading', { name: 'Join Acme Foods' })).toBeVisible()
  await colleague.getByLabel('Your name').fill('Bo Clerk')
  await colleague.getByLabel('Choose a password').fill(PASSWORD)
  await colleague.getByLabel('Repeat the password').fill(PASSWORD)
  await colleague.getByRole('button', { name: 'Join Acme Foods' }).click()
  await expect(colleague.getByRole('heading', { name: 'Welcome, Bo' })).toBeVisible()
  await menuLink(colleague, 'Team').click()
  await expect(colleague.getByRole('heading', { name: 'Team' })).toBeVisible()
  await expect(colleague.getByRole('region', { name: 'Invite someone' })).toHaveCount(0)

  // The owner promotes them, and the colleague sees it on their next page load.
  await page.goto('/settings/team')
  await expect(page.getByRole('heading', { name: 'Team' })).toBeVisible()
  await page.getByLabel('Role for Bo Clerk').selectOption('INVENTORY_MANAGER')
  await expect(page.getByLabel('Role for Bo Clerk')).toHaveValue('INVENTORY_MANAGER')
  await colleague.reload()
  await expect(colleague.getByRole('complementary').getByText('Inventory manager', { exact: true })).toBeVisible()

  // The audit log tells the story.
  await menuLink(page, 'Audit log').click()
  await expect(page.getByText(`invited ${colleagueEmail} as an Analyst`)).toBeVisible()
  await expect(page.getByText('changed Bo Clerk’s role from Analyst to Inventory manager')).toBeVisible()

  // Removing access signs the colleague out on their next request.
  await menuLink(page, 'Team').click()
  await page.getByRole('button', { name: 'Remove access for Bo Clerk' }).click()
  await page.getByRole('button', { name: /Confirm removal/ }).click()
  await expect(page.getByText('No access')).toBeVisible()
  await colleague.reload()
  await expect(colleague.getByRole('heading', { name: 'Sign in' })).toBeVisible()
})

test('a forgotten password can be reset from the emailed link', async ({ page }) => {
  const email = uniqueEmail('cy')
  await page.goto('/register')
  await expect(page.getByRole('heading', { name: 'Create your account' })).toBeVisible()
  await page.getByLabel('Organisation name').fill('Cy Consulting')
  await page.getByLabel('Your name').fill('Cy Lee')
  await page.getByLabel('Email address').fill(email)
  await page.getByLabel(/^Password/).fill(PASSWORD)
  await page.getByRole('button', { name: 'Create account' }).click()
  await page.getByRole('button', { name: 'Sign out' }).click()

  // Wait for each new page before typing, or the text can land in the page that is leaving.
  await page.getByRole('link', { name: 'Forgot your password?' }).click()
  await expect(page.getByRole('heading', { name: 'Reset your password' })).toBeVisible()
  await page.getByLabel('Email address').fill(email)
  await page.getByRole('button', { name: 'Send reset link' }).click()
  await expect(page.getByRole('heading', { name: 'Check your email' })).toBeVisible()

  await page.goto(await linkFromMailbox(page, email))
  await expect(page.getByRole('heading', { name: 'Choose a new password' })).toBeVisible()
  await page.getByLabel('New password', { exact: true }).fill('a brand new passphrase')
  await page.getByLabel('Repeat the new password').fill('a brand new passphrase')
  await page.getByRole('button', { name: 'Change password' }).click()
  await expect(page.getByText('Your password has been changed.')).toBeVisible()
  await expect(page.getByRole('heading', { name: 'Sign in' })).toBeVisible()

  await page.getByLabel('Email address').fill(email)
  await page.getByLabel('Password', { exact: true }).fill('a brand new passphrase')
  await page.getByRole('button', { name: 'Sign in' }).click()
  await expect(page.getByRole('heading', { name: 'Welcome, Cy' })).toBeVisible()
})
