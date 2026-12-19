import { Sparkles } from 'lucide-react'
import { useState } from 'react'

import { Alert, Button } from '../../components/ui.jsx'
import { api } from '../../lib/api.js'
import { useApplySignIn } from './session.js'

/** Starts a private sandbox full of sample data and signs the visitor in as its owner. */
export function DemoButton({ lifetimeHours = 24 }) {
  const applySignIn = useApplySignIn()
  const [starting, setStarting] = useState(false)
  const [error, setError] = useState(null)

  async function start() {
    setStarting(true)
    setError(null)
    try {
      await api('/api/v1/demo/start', { method: 'POST' })
      applySignIn(await api('/api/v1/auth/me'))
    } catch (e) {
      setError(e.message)
      setStarting(false)
    }
  }

  return (
    <section aria-labelledby="demo-title" className="rounded-xl border border-brand/30 bg-brand/5 p-4">
      <h2 id="demo-title" className="flex items-center gap-2 font-semibold">
        <Sparkles aria-hidden="true" className="size-4 text-brand" /> Explore without signing up
      </h2>
      <p className="mt-1 text-sm text-ink-soft">
        Get your own copy of a sample grocery wholesaler, with its products, warehouses and team. It’s private to you
        and deleted after {lifetimeHours === 1 ? '1 hour' : `${lifetimeHours} hours`}.
      </p>
      {error && (
        <Alert tone="error" className="mt-3">
          {error}
        </Alert>
      )}
      <Button className="mt-3 w-full" loading={starting} onClick={start}>
        {starting ? 'Preparing your demo…' : 'Try the live demo'}
      </Button>
      <p role="status" className="mt-2 text-sm text-ink-soft empty:hidden">
        {starting && 'Filling it with sample data. This can take about 15 seconds on this free server.'}
      </p>
    </section>
  )
}
