import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it } from 'vitest'

import { dashboardHandlers, mockApi, ownerMe, problem, renderRoute } from '../../test/render.jsx'

const notSignedIn = () => problem(401, 'Please sign in.')

describe('signing in', () => {
  it('sends visitors who are not signed in to the sign-in page, then back', async () => {
    let signedIn = false
    const calls = mockApi({
      'GET /api/v1/auth/me': () => (signedIn ? ownerMe : notSignedIn()),
      'GET /api/v1/status': () => {
        document.cookie = 'XSRF-TOKEN=t; path=/'
        return {}
      },
      'POST /api/v1/auth/login': () => {
        signedIn = true
        return ownerMe
      },
      'GET /api/v1/members': { items: [], totalItems: 3 },
      'GET /api/v1/invitations': [],
    })
    const router = renderRoute('/settings/team')

    expect(await screen.findByRole('heading', { name: 'Sign in' })).toBeInTheDocument()
    await userEvent.type(screen.getByLabelText('Email address'), ' Ada@Example.test ')
    await userEvent.type(screen.getByLabelText('Password'), 'correct horse battery')
    await userEvent.click(screen.getByRole('button', { name: 'Sign in' }))

    expect(await screen.findByRole('heading', { name: 'Team' })).toBeInTheDocument()
    expect(router.state.location.pathname).toBe('/settings/team')
    expect(calls.find((c) => c.key === 'POST /api/v1/auth/login').body).toEqual({
      email: 'Ada@Example.test',
      password: 'correct horse battery',
    })
  })

  it('checks the fields before calling the server', async () => {
    const calls = mockApi({ 'GET /api/v1/auth/me': notSignedIn })
    renderRoute('/login')
    await userEvent.click(await screen.findByRole('button', { name: 'Sign in' }))

    expect(await screen.findByText('Enter your email address.')).toBeInTheDocument()
    expect(screen.getByText('Enter your password.')).toBeInTheDocument()
    expect(screen.getByLabelText('Email address')).toHaveAttribute('aria-invalid', 'true')
    expect(calls.filter((c) => c.key.startsWith('POST'))).toHaveLength(0)
  })

  it('shows the server’s message when the password is wrong', async () => {
    document.cookie = 'XSRF-TOKEN=t; path=/'
    mockApi({
      'GET /api/v1/auth/me': notSignedIn,
      'POST /api/v1/auth/login': problem(401, 'Email or password is incorrect.', { code: 'invalid_credentials' }),
    })
    renderRoute('/login')
    await userEvent.type(await screen.findByLabelText('Email address'), 'ada@example.test')
    await userEvent.type(screen.getByLabelText('Password'), 'nope nope nope')
    await userEvent.click(screen.getByRole('button', { name: 'Sign in' }))

    expect(await screen.findByRole('alert')).toHaveTextContent('Email or password is incorrect.')
  })

  it('sends people who are already signed in past the sign-in page', async () => {
    mockApi({ 'GET /api/v1/auth/me': ownerMe, ...dashboardHandlers })
    const router = renderRoute('/login')
    expect(await screen.findByRole('heading', { name: 'Welcome, Ada' })).toBeInTheDocument()
    expect(router.state.location.pathname).toBe('/')
  })
})

describe('registering', () => {
  it('shows field errors returned by the server', async () => {
    document.cookie = 'XSRF-TOKEN=t; path=/'
    mockApi({
      'GET /api/v1/auth/me': notSignedIn,
      'POST /api/v1/auth/register': problem(409, 'An account with this email already exists. Sign in instead.', {
        code: 'email_taken',
      }),
    })
    renderRoute('/register')
    await userEvent.type(await screen.findByLabelText('Organisation name'), 'Acme')
    await userEvent.type(screen.getByLabelText('Your name'), 'Ada')
    await userEvent.type(screen.getByLabelText('Email address'), 'ada@example.test')
    await userEvent.type(screen.getByLabelText(/^Password/), 'short')
    await userEvent.click(screen.getByRole('button', { name: 'Create account' }))
    expect(await screen.findByText('Use at least 12 characters.')).toBeInTheDocument()

    await userEvent.type(screen.getByLabelText(/^Password/), ' but longer now')
    await userEvent.click(screen.getByRole('button', { name: 'Create account' }))
    await waitFor(() => expect(screen.getByRole('alert')).toHaveTextContent('already exists'))
  })
})
