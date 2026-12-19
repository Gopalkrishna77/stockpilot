import { useQuery } from '@tanstack/react-query'
import { Inbox } from 'lucide-react'
import { Link } from 'react-router'

import { Alert, InlineLoader, PageHeader } from '../../components/ui.jsx'
import { api } from '../../lib/api.js'
import { formatDateTime } from '../../lib/labels.js'
import { Brand } from '../auth/AuthLayout.jsx'

/** Local development only: shows emails the app would have sent, so their links can be used. */
export function MailboxPage() {
  const mail = useQuery({
    queryKey: ['dev-mailbox'],
    queryFn: () => api('/api/v1/dev/mailbox'),
    refetchInterval: 5_000,
    retry: false,
  })

  return (
    <div className="mx-auto max-w-3xl px-5 py-8 sm:px-8">
      <Link to="/" className="mb-8 inline-block">
        <Brand />
      </Link>
      <PageHeader
        title="Local mailbox"
        description="Emails StockPilot would have sent. Real sending arrives later; this page exists only on your computer."
      />
      {mail.isPending && <InlineLoader />}
      {mail.isError && (
        <Alert tone="error">
          The mailbox is switched off. Set <code>APP_DEV_MAILBOX=true</code> in <code>backend/.env</code> and restart
          the back end.
        </Alert>
      )}
      {mail.data?.length === 0 && (
        <p className="flex items-center gap-2 text-ink-soft">
          <Inbox aria-hidden="true" className="size-5" /> No emails yet.
        </p>
      )}
      <ol className="space-y-4">
        {mail.data?.map((m) => (
          <li key={m.id} className="rounded-xl border border-line bg-surface">
            <header className="border-b border-line px-5 py-3">
              <p className="font-semibold">{m.subject}</p>
              <p className="text-sm text-ink-soft">
                To {m.to} · <time dateTime={m.createdAt}>{formatDateTime(m.createdAt)}</time>
              </p>
            </header>
            <p className="px-5 py-4 text-sm leading-relaxed whitespace-pre-wrap">
              <Linkified text={m.body} />
            </p>
          </li>
        ))}
      </ol>
    </div>
  )
}

function Linkified({ text }) {
  return text.split(/(https?:\/\/\S+)/g).map((part, i) =>
    /^https?:\/\//.test(part) ? (
      <a key={i} href={part} className="font-medium break-all text-brand underline">
        {part}
      </a>
    ) : (
      part
    ),
  )
}
