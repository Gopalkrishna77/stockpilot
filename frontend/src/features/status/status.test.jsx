import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen } from '@testing-library/react'
import { describe, expect, it, vi } from 'vitest'

import { mockApi } from '../../test/render.jsx'
import { fetchStatus } from './status-api.js'
import { WakeGate } from './WakeGate.jsx'

const up = { api: 'UP', database: 'UP', version: 'abc1234', serverTime: '2026-12-09T10:00:00Z' }

function renderGate() {
  render(
    <QueryClientProvider client={new QueryClient()}>
      <WakeGate>
        <p>The app</p>
      </WakeGate>
    </QueryClientProvider>,
  )
}

describe('fetchStatus', () => {
  it('wakes the API directly before using the proxy', async () => {
    const calls = mockApi({ 'GET https://api.example.test/health': { status: 'UP' }, 'GET /api/v1/status': up })
    await fetchStatus('https://api.example.test')
    expect(calls.map((c) => c.key)).toEqual(['GET https://api.example.test/health', 'GET /api/v1/status'])
  })

  it('skips the wake-up call when no API address is set', async () => {
    const calls = mockApi({ 'GET /api/v1/status': up })
    await fetchStatus('')
    expect(calls).toHaveLength(1)
  })

  it('rejects when the database is down', async () => {
    mockApi({ 'GET /api/v1/status': Response.json({ ...up, database: 'DOWN' }, { status: 503 }) })
    await expect(fetchStatus('')).rejects.toThrow('503')
  })

  it('rejects an unexpected response', async () => {
    mockApi({ 'GET /api/v1/status': { hello: 'world' } })
    await expect(fetchStatus('')).rejects.toThrow()
  })
})

describe('WakeGate', () => {
  it('shows the app once the server answers', async () => {
    mockApi({ 'GET /api/v1/status': up })
    renderGate()
    expect(await screen.findByText('The app')).toBeInTheDocument()
  })

  it('explains the wait while the server is asleep', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(() => Promise.reject(new TypeError('Failed to fetch'))),
    )
    renderGate()
    expect(screen.getByRole('heading', { name: 'Connecting to the server' })).toBeInTheDocument()
    expect(await screen.findByRole('heading', { name: 'Waking the server' }, { timeout: 4_500 })).toBeInTheDocument()
    expect(screen.queryByText('The app')).not.toBeInTheDocument()
  })

  it('offers a retry after giving up, and recovers', async () => {
    let working = false
    vi.stubGlobal(
      'fetch',
      vi.fn(async () => (working ? Response.json(up) : Promise.reject(new TypeError('Failed to fetch')))),
    )
    const clock = vi.spyOn(Date, 'now')
    const realNow = performance.timeOrigin + performance.now()
    clock.mockReturnValueOnce(realNow).mockReturnValue(realNow + 300_000)

    renderGate()
    const button = await screen.findByRole('button', { name: 'Try again' })
    clock.mockRestore()
    working = true
    button.click()
    expect(await screen.findByText('The app')).toBeInTheDocument()
  })
})
