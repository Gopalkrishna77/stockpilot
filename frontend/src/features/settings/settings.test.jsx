import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it } from 'vitest'

import { analystMe, mockApi, organization, ownerMe, reference, renderRoute } from '../../test/render.jsx'

describe('organisation settings', () => {
  it('is read-only for roles that cannot change settings', async () => {
    mockApi({
      'GET /api/v1/auth/me': analystMe,
      'GET /api/v1/organization': organization,
      'GET /api/v1/reference': reference,
    })
    renderRoute('/settings/organization')
    expect(await screen.findByLabelText('Trading name')).toBeDisabled()
    expect(screen.queryByRole('button', { name: 'Save changes' })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /Upload logo/ })).not.toBeInTheDocument()
  })

  it('checks the purchase order prefix before saving', async () => {
    const calls = mockApi({
      'GET /api/v1/auth/me': ownerMe,
      'GET /api/v1/organization': organization,
      'GET /api/v1/reference': reference,
    })
    renderRoute('/settings/organization')
    const prefix = await screen.findByLabelText(/^Purchase order prefix/)
    await userEvent.clear(prefix)
    await userEvent.type(prefix, 'PO 1!')
    await userEvent.click(screen.getByRole('button', { name: 'Save changes' }))
    expect(await screen.findByText('Use up to 10 letters, digits, - or /.')).toBeInTheDocument()
    expect(calls.some((c) => c.key.startsWith('PUT'))).toBe(false)
  })
})
