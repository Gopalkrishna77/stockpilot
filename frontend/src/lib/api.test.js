import { describe, expect, it } from 'vitest'

import { mockApi, problem } from '../test/render.jsx'
import { api, ApiError } from './api.js'

describe('api', () => {
  it('sends the CSRF cookie back as a header on changes', async () => {
    document.cookie = 'XSRF-TOKEN=abc-123; path=/'
    const calls = mockApi({ 'POST /api/v1/things': { ok: true } })
    await api('/api/v1/things', { method: 'POST', body: { a: 1 } })
    expect(calls[0].headers['X-XSRF-TOKEN']).toBe('abc-123')
    expect(calls[0].body).toEqual({ a: 1 })
  })

  it('fetches a CSRF cookie first when there is none', async () => {
    const calls = mockApi({
      'GET /api/v1/status': () => {
        document.cookie = 'XSRF-TOKEN=fresh; path=/'
        return { api: 'UP' }
      },
      'POST /api/v1/things': null,
    })
    await api('/api/v1/things', { method: 'POST' })
    expect(calls.map((c) => c.key)).toEqual(['GET /api/v1/status', 'POST /api/v1/things'])
    expect(calls[1].headers['X-XSRF-TOKEN']).toBe('fresh')
  })

  it('does not send a CSRF header on reads', async () => {
    document.cookie = 'XSRF-TOKEN=abc; path=/'
    const calls = mockApi({ 'GET /api/v1/things': [] })
    await api('/api/v1/things')
    expect(calls[0].headers['X-XSRF-TOKEN']).toBeUndefined()
  })

  it('turns problem responses into ApiError with field errors', async () => {
    document.cookie = 'XSRF-TOKEN=abc; path=/'
    mockApi({
      'POST /api/v1/things': problem(400, 'Some fields need attention.', {
        code: 'validation_failed',
        errors: [{ field: 'email', message: 'Enter a valid email address.' }],
      }),
    })
    const error = await api('/api/v1/things', { method: 'POST', body: {} }).catch((e) => e)
    expect(error).toBeInstanceOf(ApiError)
    expect(error.status).toBe(400)
    expect(error.code).toBe('validation_failed')
    expect(error.fieldErrors).toEqual([{ field: 'email', message: 'Enter a valid email address.' }])
  })

  it('gives a readable message when the server sends no details', async () => {
    mockApi({ 'GET /api/v1/things': new Response(null, { status: 503 }) })
    await expect(api('/api/v1/things')).rejects.toThrow('Something went wrong on our side')
  })
})
