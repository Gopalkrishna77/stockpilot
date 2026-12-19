import { zodResolver } from '@hookform/resolvers/zod'
import { useState } from 'react'
import { useForm } from 'react-hook-form'
import { Link, useLocation, useNavigate } from 'react-router'
import { z } from 'zod'

import { Alert, Button, TextField } from '../../components/ui.jsx'
import { api } from '../../lib/api.js'
import { applyServerErrors, emailField, newPasswordField } from '../../lib/forms.js'
import { AuthLayout } from './AuthLayout.jsx'

const backToSignIn = (
  <Link to="/login" className="font-medium text-brand underline">
    Back to sign in
  </Link>
)

export function ForgotPasswordPage() {
  const [sentTo, setSentTo] = useState(null)
  const [formError, setFormError] = useState(null)
  const {
    register,
    handleSubmit,
    setError,
    formState: { errors, isSubmitting },
  } = useForm({ resolver: zodResolver(z.object({ email: emailField })), defaultValues: { email: '' } })

  async function onSubmit(values) {
    setFormError(null)
    try {
      await api('/api/v1/auth/forgot-password', { method: 'POST', body: values })
      setSentTo(values.email)
    } catch (error) {
      setFormError(applyServerErrors(error, setError))
    }
  }

  if (sentTo) {
    return (
      <AuthLayout title="Check your email" footer={backToSignIn}>
        <Alert tone="success">
          If an account exists for <strong>{sentTo}</strong>, we’ve sent a link to reset its password. It works for 30
          minutes.
        </Alert>
        <DevMailboxHint />
      </AuthLayout>
    )
  }

  return (
    <AuthLayout
      title="Reset your password"
      description="Enter your email address and we’ll send you a link to choose a new password."
      footer={backToSignIn}
    >
      <form onSubmit={handleSubmit(onSubmit)} noValidate className="space-y-5">
        {formError && <Alert tone="error">{formError}</Alert>}
        <TextField
          label="Email address"
          type="email"
          autoComplete="email"
          error={errors.email?.message}
          {...register('email')}
        />
        <Button type="submit" loading={isSubmitting} className="w-full">
          Send reset link
        </Button>
      </form>
    </AuthLayout>
  )
}

const resetSchema = z
  .object({ password: newPasswordField, confirm: z.string() })
  .refine((v) => v.password === v.confirm, { path: ['confirm'], message: 'The passwords don’t match.' })

export function ResetPasswordPage() {
  const navigate = useNavigate()
  const token = useHashToken()
  const [formError, setFormError] = useState(null)
  const {
    register,
    handleSubmit,
    setError,
    formState: { errors, isSubmitting },
  } = useForm({ resolver: zodResolver(resetSchema), defaultValues: { password: '', confirm: '' } })

  async function onSubmit({ password }) {
    setFormError(null)
    try {
      await api('/api/v1/auth/reset-password', { method: 'POST', body: { token, password } })
      navigate('/login', {
        replace: true,
        state: { notice: 'Your password has been changed. Sign in with your new password.' },
      })
    } catch (error) {
      setFormError(applyServerErrors(error, setError))
    }
  }

  if (!token) {
    return (
      <AuthLayout title="This link isn’t complete" footer={backToSignIn}>
        <Alert tone="error">
          Open the link from your email again, or <Link to="/forgot-password">ask for a new one</Link>.
        </Alert>
      </AuthLayout>
    )
  }

  return (
    <AuthLayout title="Choose a new password" description="You’ll be signed out everywhere else." footer={backToSignIn}>
      <form onSubmit={handleSubmit(onSubmit)} noValidate className="space-y-5">
        {formError && (
          <Alert tone="error">
            {formError} <Link to="/forgot-password">Ask for a new link</Link>.
          </Alert>
        )}
        <TextField
          label="New password"
          type="password"
          autoComplete="new-password"
          hint="At least 12 characters."
          error={errors.password?.message}
          {...register('password')}
        />
        <TextField
          label="Repeat the new password"
          type="password"
          autoComplete="new-password"
          error={errors.confirm?.message}
          {...register('confirm')}
        />
        <Button type="submit" loading={isSubmitting} className="w-full">
          Change password
        </Button>
      </form>
    </AuthLayout>
  )
}

/** Links carry their token after "#", so it is never sent to a server in the page request. */
export function useHashToken() {
  const { hash } = useLocation()
  return new URLSearchParams(hash.slice(1)).get('token')
}

export function DevMailboxHint() {
  if (!import.meta.env.DEV) return null
  return (
    <Alert tone="info" className="mt-4">
      Emails aren’t sent yet. In local development, open the <Link to="/dev/mailbox">mailbox</Link> to find the link.
    </Alert>
  )
}
