const FALLBACK_MESSAGES = {
  401: 'Please sign in.',
  403: 'Your role does not allow this action.',
  404: 'We could not find that.',
  429: 'Too many attempts. Wait a few minutes and try again.',
}

/** An error response from the API, carrying its RFC 9457 problem details. */
export class ApiError extends Error {
  constructor(status, problem) {
    super(problem?.detail || FALLBACK_MESSAGES[status] || 'Something went wrong on our side. Please try again.')
    this.name = 'ApiError'
    this.status = status
    this.code = problem?.code
    this.fieldErrors = problem?.errors ?? []
  }
}

function readCookie(name) {
  const entry = document.cookie.split('; ').find((c) => c.startsWith(`${name}=`))
  return entry ? decodeURIComponent(entry.slice(name.length + 1)) : null
}

/**
 * Changes must echo the XSRF-TOKEN cookie in a header. Any API response sets that cookie,
 * so if it is missing we make one harmless request first.
 */
async function csrfToken() {
  let token = readCookie('XSRF-TOKEN')
  if (!token) {
    await fetch('/api/v1/status', { credentials: 'same-origin' })
    token = readCookie('XSRF-TOKEN')
  }
  return token
}

/** Calls the API. Pass `body` for JSON, or `form` (a FormData) for file uploads. */
export async function api(path, { method = 'GET', body, form, signal } = {}) {
  const headers = { Accept: 'application/json' }
  if (body !== undefined) headers['Content-Type'] = 'application/json'
  if (method !== 'GET') {
    const token = await csrfToken()
    if (token) headers['X-XSRF-TOKEN'] = token
  }

  const response = await fetch(path, {
    method,
    headers,
    body: form ?? (body === undefined ? undefined : JSON.stringify(body)),
    credentials: 'same-origin',
    signal,
  })

  const isJson = response.headers.get('content-type')?.includes('json')
  const data = response.status === 204 || !isJson ? null : await response.json()
  if (!response.ok) throw new ApiError(response.status, data)
  return data
}
