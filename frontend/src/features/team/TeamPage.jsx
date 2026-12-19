import { zodResolver } from '@hookform/resolvers/zod'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Send } from 'lucide-react'
import { useEffect, useState } from 'react'
import { useForm, useWatch } from 'react-hook-form'
import { Link } from 'react-router'
import { z } from 'zod'

import { Alert, Badge, Button, Card, InlineLoader, PageHeader, SelectField, TextField } from '../../components/ui.jsx'
import { api } from '../../lib/api.js'
import { applyServerErrors, emailField } from '../../lib/forms.js'
import { formatDate, ROLES, roleLabel } from '../../lib/labels.js'
import { can, ME_KEY, useMe } from '../auth/session.js'

export function TeamPage() {
  const { data: me } = useMe()
  const manager = can(me, 'MANAGE_TEAM')

  return (
    <>
      <PageHeader
        title="Team"
        description={
          manager
            ? 'Invite people, choose what each person can do, and remove access when someone leaves.'
            : 'Everyone with access to this organisation. Only owners can change the team.'
        }
      />
      <div className="space-y-6">
        {manager && <InviteCard />}
        <MembersCard me={me} manager={manager} />
        {manager && <InvitationsCard />}
      </div>
    </>
  )
}

const inviteSchema = z.object({ email: emailField, role: z.string() })

function InviteCard() {
  const queryClient = useQueryClient()
  const [sentTo, setSentTo] = useState(null)
  const [formError, setFormError] = useState(null)
  const {
    register,
    handleSubmit,
    setError,
    reset,
    control,
    formState: { errors, isSubmitting },
  } = useForm({ resolver: zodResolver(inviteSchema), defaultValues: { email: '', role: 'WAREHOUSE_OPERATOR' } })
  const role = useWatch({ control, name: 'role' })
  const selectedRole = ROLES.find((r) => r.value === role)

  async function onSubmit(values) {
    setFormError(null)
    setSentTo(null)
    try {
      await api('/api/v1/invitations', { method: 'POST', body: values })
      setSentTo(values.email)
      reset({ email: '', role: values.role })
      queryClient.invalidateQueries({ queryKey: ['invitations'] })
    } catch (error) {
      setFormError(applyServerErrors(error, setError))
    }
  }

  return (
    <Card title="Invite someone" description="They’ll get an email with a link that works for 7 days.">
      <form onSubmit={handleSubmit(onSubmit)} noValidate className="space-y-4">
        {formError && <Alert tone="error">{formError}</Alert>}
        {sentTo && (
          <Alert tone="success">
            Invitation sent to <strong>{sentTo}</strong>.
            {import.meta.env.DEV && (
              <>
                {' '}
                Emails aren’t sent yet, so open the <Link to="/dev/mailbox">local mailbox</Link> to copy the link.
              </>
            )}
          </Alert>
        )}
        <div className="grid gap-4 sm:grid-cols-[minmax(0,1fr)_14rem]">
          <TextField label="Email address" type="email" error={errors.email?.message} {...register('email')} />
          <SelectField label="Role" {...register('role')}>
            {ROLES.map((r) => (
              <option key={r.value} value={r.value}>
                {r.label}
              </option>
            ))}
          </SelectField>
        </div>
        <p className="text-sm text-ink-soft">
          <strong className="font-medium text-ink">{selectedRole?.label}:</strong> {selectedRole?.description}
        </p>
        <Button type="submit" loading={isSubmitting}>
          <Send aria-hidden="true" className="size-4" />
          Send invitation
        </Button>
      </form>
    </Card>
  )
}

function MembersCard({ me, manager }) {
  const queryClient = useQueryClient()
  const [error, setError] = useState(null)
  const members = useQuery({ queryKey: ['members'], queryFn: () => api('/api/v1/members') })
  const update = useMutation({
    mutationFn: ({ id, change }) => api(`/api/v1/members/${id}`, { method: 'PATCH', body: change }),
    onMutate: () => setError(null),
    onError: (e) => setError(e.message),
    onSettled: () => {
      queryClient.invalidateQueries({ queryKey: ['members'] })
      queryClient.invalidateQueries({ queryKey: ME_KEY })
      queryClient.invalidateQueries({ queryKey: ['audit'] })
    },
  })

  return (
    <Card title="Members" description={members.data && `${members.data.totalItems} in total`}>
      {error && (
        <Alert tone="error" className="mb-4">
          {error}
        </Alert>
      )}
      {members.isPending ? (
        <InlineLoader />
      ) : (
        <ul className="-my-3 divide-y divide-line">
          {members.data.items.map((m) => (
            <MemberRow
              key={m.id}
              member={m}
              isMe={m.userId === me.user.id}
              manager={manager}
              busy={update.isPending && update.variables?.id === m.id}
              onChange={(change) => update.mutate({ id: m.id, change })}
            />
          ))}
        </ul>
      )}
    </Card>
  )
}

function MemberRow({ member, isMe, manager, busy, onChange }) {
  const active = member.status === 'ACTIVE'
  // People don't change their own role or access here; another owner does that for them.
  const editable = manager && !isMe
  return (
    <li className="grid gap-3 py-3 sm:grid-cols-[minmax(0,1fr)_12rem_9rem] sm:items-center">
      <div className="min-w-0">
        <p className="truncate font-medium">
          {member.fullName}
          {isMe && <span className="font-normal text-ink-soft"> (you)</span>}
        </p>
        <p className="truncate text-sm text-ink-soft">{member.email}</p>
      </div>

      <div>
        {editable && active ? (
          <select
            aria-label={`Role for ${member.fullName}`}
            value={member.role}
            disabled={busy}
            onChange={(e) => onChange({ role: e.target.value })}
            className="h-10 w-full cursor-pointer rounded-lg border border-line bg-surface px-2.5 text-sm"
          >
            {ROLES.map((r) => (
              <option key={r.value} value={r.value}>
                {r.label}
              </option>
            ))}
          </select>
        ) : (
          <span className="text-sm">{roleLabel(member.role)}</span>
        )}
      </div>

      <div className="flex items-center gap-2 sm:justify-end">
        {!active && <Badge tone="bad">No access</Badge>}
        {editable &&
          (active ? (
            <ConfirmButton
              label="Remove access"
              confirmLabel="Confirm removal"
              busy={busy}
              onConfirm={() => onChange({ status: 'DEACTIVATED' })}
              accessibleName={`Remove access for ${member.fullName}`}
            />
          ) : (
            <Button variant="secondary" loading={busy} onClick={() => onChange({ status: 'ACTIVE' })}>
              Restore
            </Button>
          ))}
      </div>
    </li>
  )
}

/** Asks for a second click before doing something hard to undo. */
function ConfirmButton({ label, confirmLabel, busy, onConfirm, accessibleName }) {
  const [armed, setArmed] = useState(false)
  useEffect(() => {
    if (!armed) return undefined
    const timer = setTimeout(() => setArmed(false), 4000)
    return () => clearTimeout(timer)
  }, [armed])

  return (
    <Button
      variant="danger"
      loading={busy}
      aria-label={armed ? `${confirmLabel}: ${accessibleName}` : accessibleName}
      onClick={() => (armed ? (setArmed(false), onConfirm()) : setArmed(true))}
    >
      {armed ? confirmLabel : label}
    </Button>
  )
}

function InvitationsCard() {
  const queryClient = useQueryClient()
  const invitations = useQuery({ queryKey: ['invitations'], queryFn: () => api('/api/v1/invitations') })
  const revoke = useMutation({
    mutationFn: (id) => api(`/api/v1/invitations/${id}`, { method: 'DELETE' }),
    onSettled: () => queryClient.invalidateQueries({ queryKey: ['invitations'] }),
  })

  if (invitations.isPending) return null
  if (invitations.data.length === 0) return null

  return (
    <Card title="Waiting to join" description="Invitations that haven’t been accepted yet.">
      {revoke.isError && (
        <Alert tone="error" className="mb-4">
          {revoke.error.message}
        </Alert>
      )}
      <ul className="-my-3 divide-y divide-line">
        {invitations.data.map((i) => (
          <li key={i.id} className="flex flex-wrap items-center justify-between gap-3 py-3">
            <div className="min-w-0">
              <p className="truncate font-medium">{i.email}</p>
              <p className="text-sm text-ink-soft">
                {roleLabel(i.role)} · {i.expired ? 'Expired' : `Link works until ${formatDate(i.expiresAt)}`}
              </p>
            </div>
            <div className="flex items-center gap-2">
              {i.expired && <Badge tone="wait">Expired</Badge>}
              <Button
                variant="secondary"
                loading={revoke.isPending && revoke.variables === i.id}
                onClick={() => revoke.mutate(i.id)}
                aria-label={`Cancel the invitation for ${i.email}`}
              >
                Cancel invitation
              </Button>
            </div>
          </li>
        ))}
      </ul>
    </Card>
  )
}
