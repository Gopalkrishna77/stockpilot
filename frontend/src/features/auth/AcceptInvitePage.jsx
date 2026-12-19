import { zodResolver } from '@hookform/resolvers/zod'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { useForm } from 'react-hook-form'
import { Link, useNavigate } from 'react-router'
import { z } from 'zod'

import { Alert, Button, InlineLoader, TextField } from '../../components/ui.jsx'
import { api } from '../../lib/api.js'
import { applyServerErrors, newPasswordField } from '../../lib/forms.js'
import { roleLabel } from '../../lib/labels.js'
import { AuthLayout } from './AuthLayout.jsx'
import { useHashToken } from './PasswordResetPages.jsx'
import { useApplySignIn } from './session.js'

const UNUSABLE = {
  EXPIRED: 'This invitation has expired. Ask the person who invited you to send a new one.',
  ACCEPTED: 'This invitation has already been used. Sign in to continue.',
  REVOKED: 'This invitation was cancelled. Ask the person who invited you to send a new one.',
}

const signInLink = (
  <Link to="/login" className="font-medium text-brand underline">
    Go to sign in
  </Link>
)

export function AcceptInvitePage() {
  const token = useHashToken()
  const invitation = useQuery({
    queryKey: ['invitation', token],
    queryFn: () => api('/api/v1/invitations/lookup', { method: 'POST', body: { token } }),
    enabled: Boolean(token),
    retry: false,
  })

  if (!token || invitation.isError) {
    return (
      <AuthLayout title="This invitation link isn’t valid" footer={signInLink}>
        <Alert tone="error">Check that you opened the whole link from your email, or ask for a new invitation.</Alert>
      </AuthLayout>
    )
  }
  if (invitation.isPending) {
    return (
      <AuthLayout title="Join your team">
        <InlineLoader label="Checking your invitation" />
      </AuthLayout>
    )
  }

  const details = invitation.data
  if (details.status !== 'VALID') {
    return (
      <AuthLayout title={`Join ${details.organizationName}`} footer={signInLink}>
        <Alert tone="error">{UNUSABLE[details.status]}</Alert>
      </AuthLayout>
    )
  }
  return <AcceptForm token={token} invitation={details} />
}

const newAccountSchema = z
  .object({
    fullName: z.string().trim().min(1, 'Enter your name.').max(100, 'Use 100 characters or fewer.'),
    password: newPasswordField,
    confirm: z.string(),
  })
  .refine((v) => v.password === v.confirm, { path: ['confirm'], message: 'The passwords don’t match.' })

const existingAccountSchema = z.object({ password: z.string().min(1, 'Enter your password.') })

function AcceptForm({ token, invitation }) {
  const navigate = useNavigate()
  const applySignIn = useApplySignIn()
  const [formError, setFormError] = useState(null)
  const existing = invitation.accountExists
  const {
    register,
    handleSubmit,
    setError,
    formState: { errors, isSubmitting },
  } = useForm({
    resolver: zodResolver(existing ? existingAccountSchema : newAccountSchema),
    defaultValues: existing ? { password: '' } : { fullName: '', password: '', confirm: '' },
  })

  async function onSubmit({ fullName, password }) {
    setFormError(null)
    try {
      applySignIn(await api('/api/v1/invitations/accept', { method: 'POST', body: { token, fullName, password } }))
      navigate('/', { replace: true })
    } catch (error) {
      setFormError(applyServerErrors(error, setError))
    }
  }

  return (
    <AuthLayout
      title={`Join ${invitation.organizationName}`}
      description={`You’ve been invited as ${roleLabel(invitation.role)}.`}
    >
      <form onSubmit={handleSubmit(onSubmit)} noValidate className="space-y-5">
        {formError && <Alert tone="error">{formError}</Alert>}
        <TextField label="Email address" value={invitation.email} readOnly disabled />
        {existing ? (
          <>
            <Alert tone="info">You already have an StockPilot account. Enter its password to join.</Alert>
            <TextField
              label="Password"
              type="password"
              autoComplete="current-password"
              error={errors.password?.message}
              {...register('password')}
            />
          </>
        ) : (
          <>
            <TextField
              label="Your name"
              autoComplete="name"
              error={errors.fullName?.message}
              {...register('fullName')}
            />
            <TextField
              label="Choose a password"
              type="password"
              autoComplete="new-password"
              hint="At least 12 characters."
              error={errors.password?.message}
              {...register('password')}
            />
            <TextField
              label="Repeat the password"
              type="password"
              autoComplete="new-password"
              error={errors.confirm?.message}
              {...register('confirm')}
            />
          </>
        )}
        <Button type="submit" loading={isSubmitting} className="w-full">
          Join {invitation.organizationName}
        </Button>
      </form>
    </AuthLayout>
  )
}
