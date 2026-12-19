import { z } from 'zod'

const statusSchema = z.object({
  api: z.literal('UP'),
  database: z.enum(['UP', 'DOWN']),
  version: z.string(),
  serverTime: z.string(),
  // Older servers don't send this; assume the defaults of a local install.
  features: z
    .object({
      registration: z.boolean(),
      demo: z.boolean(),
      demoLifetimeHours: z.number().int().positive().default(24),
    })
    .default({ registration: true, demo: false, demoLifetimeHours: 24 }),
})

const WAKE_TIMEOUT_MS = 90_000
const STATUS_TIMEOUT_MS = 20_000

/**
 * The free host holds a request open while the server starts, which takes longer than
 * the web host's proxy allows. So we wake the API directly first, then use the proxy.
 */
export async function fetchStatus(apiOrigin = import.meta.env.VITE_API_ORIGIN) {
  if (apiOrigin) {
    const wake = await fetch(`${apiOrigin}/health`, { signal: AbortSignal.timeout(WAKE_TIMEOUT_MS) })
    if (!wake.ok) throw new Error(`Wake-up check returned ${wake.status}`)
  }

  const response = await fetch('/api/v1/status', { signal: AbortSignal.timeout(STATUS_TIMEOUT_MS) })
  if (!response.ok) throw new Error(`Status check returned ${response.status}`)
  return statusSchema.parse(await response.json())
}
