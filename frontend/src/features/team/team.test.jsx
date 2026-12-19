import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it } from 'vitest'

import { analystMe, mockApi, ownerMe, renderRoute } from '../../test/render.jsx'

const members = {
  items: [
    { id: 'm1', userId: 'u1', fullName: 'Ada Owner', email: 'ada@example.test', role: 'OWNER', status: 'ACTIVE' },
    { id: 'm2', userId: 'u2', fullName: 'Bo Clerk', email: 'bo@example.test', role: 'ANALYST', status: 'ACTIVE' },
  ],
  totalItems: 2,
}

describe('team page', () => {
  it('lets owners invite people and change roles', async () => {
    document.cookie = 'XSRF-TOKEN=t; path=/'
    const calls = mockApi({
      'GET /api/v1/auth/me': ownerMe,
      'GET /api/v1/members': members,
      'GET /api/v1/invitations': [],
      'POST /api/v1/invitations': { id: 'i1' },
      'PATCH /api/v1/members/m2': { ...members.items[1], role: 'INVENTORY_MANAGER' },
    })
    renderRoute('/settings/team')

    const invite = await screen.findByRole('region', { name: 'Invite someone' })
    await userEvent.type(within(invite).getByLabelText('Email address'), 'cy@example.test')
    await userEvent.selectOptions(within(invite).getByLabelText('Role'), 'INVENTORY_MANAGER')
    await userEvent.click(within(invite).getByRole('button', { name: 'Send invitation' }))
    expect(await within(invite).findByRole('status')).toHaveTextContent('Invitation sent to cy@example.test')
    expect(calls.find((c) => c.key === 'POST /api/v1/invitations').body).toEqual({
      email: 'cy@example.test',
      role: 'INVENTORY_MANAGER',
    })

    await userEvent.selectOptions(screen.getByLabelText('Role for Bo Clerk'), 'INVENTORY_MANAGER')
    expect(calls.find((c) => c.key === 'PATCH /api/v1/members/m2').body).toEqual({ role: 'INVENTORY_MANAGER' })
  })

  it('asks for a second click before removing access', async () => {
    document.cookie = 'XSRF-TOKEN=t; path=/'
    const calls = mockApi({
      'GET /api/v1/auth/me': ownerMe,
      'GET /api/v1/members': members,
      'GET /api/v1/invitations': [],
      'PATCH /api/v1/members/m2': { ...members.items[1], status: 'DEACTIVATED' },
    })
    renderRoute('/settings/team')
    const remove = await screen.findByRole('button', { name: 'Remove access for Bo Clerk' })
    await userEvent.click(remove)
    expect(calls.some((c) => c.key.startsWith('PATCH'))).toBe(false)
    await userEvent.click(screen.getByRole('button', { name: /Confirm removal/ }))
    expect(calls.find((c) => c.key === 'PATCH /api/v1/members/m2').body).toEqual({ status: 'DEACTIVATED' })
  })

  it('shows other roles the team without any controls', async () => {
    mockApi({ 'GET /api/v1/auth/me': analystMe, 'GET /api/v1/members': members })
    renderRoute('/settings/team')
    expect(await screen.findByText('Bo Clerk')).toBeInTheDocument()
    expect(screen.queryByRole('region', { name: 'Invite someone' })).not.toBeInTheDocument()
    expect(screen.queryByLabelText('Role for Bo Clerk')).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /Remove access/ })).not.toBeInTheDocument()
  })
})
