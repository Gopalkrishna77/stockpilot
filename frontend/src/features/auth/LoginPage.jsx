import { zodResolver } from '@hookform/resolvers/zod'
import { useState } from 'react'
import { useForm } from 'react-hook-form'
import { Link, useLocation } from 'react-router'
import { z } from 'zod'

import { Alert, Button, TextField } from '../../components/ui.jsx'
import { api } from '../../lib/api.js'
import { applyServerErrors, emailField } from '../../lib/forms.js'
import { useFeatures } from '../status/features.js'
import { AuthLayout } from './AuthLayout.jsx'
import { DemoButton } from './DemoButton.jsx'
import { useApplySignIn } from './session.js'

const schema = z.object({
  email: emailField,
  password: z.string().min(1, 'Enter your password.'),
})

export function LoginPage() {
  const location = useLocation()
  const features = useFeatures()
  const applySignIn = useApplySignIn()
  const [formError, setFormError] = useState(null)
  const {
    register,
    handleSubmit,
    setError,
    formState: { errors, isSubmitting },
  } = useForm({ resolver: zodResolver(schema), defaultValues: { email: '', password: '' } })

  async function onSubmit(values) {
    setFormError(null)
    try {
      // Signing in re-renders this page's guard, which then moves on to the page the person wanted.
      applySignIn(await api('/api/v1/auth/login', { method: 'POST', body: values }))
    } catch (error) {
      setFormError(applyServerErrors(error, setError))
    }
  }

  return (
    <AuthLayout
      title="Sign in"
      description="Welcome back."
      footer={
        features.registration && (
          <>
            New to StockPilot?{' '}
            <Link to="/register" className="font-medium text-brand underline">
              Create an account
            </Link>
          </>
        )
      }
    >
      {features.demo && (
        <div className="mb-6 space-y-6">
          <DemoButton lifetimeHours={features.demoLifetimeHours} />
          <p className="flex items-center gap-3 text-xs tracking-wide text-ink-soft uppercase">
            <span aria-hidden="true" className="h-px flex-1 bg-line" />
            or sign in
            <span aria-hidden="true" className="h-px flex-1 bg-line" />
          </p>
        </div>
      )}
      <form onSubmit={handleSubmit(onSubmit)} noValidate className="space-y-5">
        {location.state?.notice && <Alert tone="success">{location.state.notice}</Alert>}
        {formError && <Alert tone="error">{formError}</Alert>}
        <TextField
          label="Email address"
          type="email"
          autoComplete="email"
          error={errors.email?.message}
          {...register('email')}
        />
        <div>
          <TextField
            label="Password"
            type="password"
            autoComplete="current-password"
            error={errors.password?.message}
            {...register('password')}
          />
          <Link to="/forgot-password" className="mt-2 inline-block text-sm text-brand underline">
            Forgot your password?
          </Link>
        </div>
        <Button type="submit" loading={isSubmitting} className="w-full">
          Sign in
        </Button>
      </form>
    </AuthLayout>
  )
}
