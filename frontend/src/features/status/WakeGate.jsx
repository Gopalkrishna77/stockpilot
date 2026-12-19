import { useQuery } from '@tanstack/react-query'
import { useEffect, useState } from 'react'

import { fetchStatus } from './status-api.js'

const RETRY_EVERY_MS = 3_000
const GIVE_UP_AFTER_MS = 240_000
// A server that is already awake answers sooner than this, so don't claim it was asleep.
const ASSUME_ASLEEP_AFTER_S = 3

/**
 * Shows the app only once the server and database answer. On free hosting the server sleeps
 * when idle, so the first visit may wait a minute or two; this explains that wait.
 */
export function WakeGate({ children }) {
  const [startedAt, setStartedAt] = useState(() => Date.now())
  const { data, isError, refetch } = useQuery({
    queryKey: ['status'],
    queryFn: () => fetchStatus(),
    retry: () => Date.now() - startedAt < GIVE_UP_AFTER_MS,
    retryDelay: RETRY_EVERY_MS,
    refetchOnWindowFocus: false,
    staleTime: Infinity,
  })

  if (data) return children

  function tryAgain() {
    setStartedAt(Date.now())
    refetch()
  }

  return (
    <div className="grid min-h-dvh place-items-center px-5">
      <section aria-live="polite" className="w-full max-w-md rounded-xl border border-line bg-surface p-6">
        {isError ? <Failed onRetry={tryAgain} /> : <Waking startedAt={startedAt} />}
      </section>
    </div>
  )
}

function Waking({ startedAt }) {
  const seconds = useSecondsSince(startedAt)
  if (seconds < ASSUME_ASLEEP_AFTER_S) return <Title tone="text-ink-soft">Connecting to the server</Title>

  return (
    <>
      <Title tone="text-wait">Waking the server</Title>
      <p className="mt-3 leading-relaxed text-ink-soft">
        This demo runs on free hosting that sleeps when nobody is using it. The first visit can take a minute or two.
      </p>
      {/* Hidden from screen readers so the count is not announced every second. */}
      <p aria-hidden="true" className="mt-5 text-3xl font-semibold tabular-nums">
        {seconds}s
      </p>
    </>
  )
}

function Failed({ onRetry }) {
  return (
    <>
      <Title tone="text-bad">The server didn’t respond</Title>
      <p className="mt-3 leading-relaxed text-ink-soft">
        It may be restarting or over its free limit. Wait a moment, then try again.
      </p>
      <button
        type="button"
        onClick={onRetry}
        className="mt-5 min-h-11 cursor-pointer rounded-lg bg-brand px-5 font-medium text-on-brand hover:opacity-90"
      >
        Try again
      </button>
    </>
  )
}

function Title({ tone, children }) {
  return <h1 className={`text-xl font-semibold ${tone}`}>{children}</h1>
}

function useSecondsSince(startedAt) {
  const [now, setNow] = useState(() => Date.now())
  useEffect(() => {
    const timer = setInterval(() => setNow(Date.now()), 1_000)
    return () => clearInterval(timer)
  }, [])
  return Math.max(0, Math.floor((now - startedAt) / 1_000))
}
