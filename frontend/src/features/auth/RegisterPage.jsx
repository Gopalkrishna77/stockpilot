import { zodResolver } from '@hookform/resolvers/zod'
import { useState } from 'react'
import { useForm } from 'react-hook-form'
import { Link } from 'react-router'
import { z } from 'zod'

import { Alert, Button, TextField } from '../../components/ui.jsx'
import { api } from '../../lib/api.js'
import { applyServerErrors, emailField, newPasswordField } from '../../lib/forms.js'
import { useFeatures } from '../status/features.js'
import { AuthLayout } from './AuthLayout.jsx'
import { DemoButton } from './DemoButton.jsx'
import { useApplySignIn } from './session.js'

const schema = z.object({
  organizationName: z
    .string()
    .trim()
    .min(1, 'Enter your organisation’s name.')
    .max(120, 'Use 120 characters or fewer.'),
  fullName: z.string().trim().min(1, 'Enter your name.').max(100, 'Use 100 characters or fewer.'),
  email: emailField,
  password: newPasswordField,
})

export function RegisterPage() {
  const features = useFeatures()
  if (!features.registration)
    return <RegistrationClosed demo={features.demo} lifetimeHours={features.demoLifetimeHours} />
  return <RegistrationForm />
}

function RegistrationClosed({ demo, lifetimeHours }) {
  return (
    <AuthLayout
      title="Sign-ups are closed"
      description="This is a portfolio demo, so new accounts are switched off."
      footer={
        <>
          Already have an account?{' '}
          <Link to="/login" className="font-medium text-brand underline">
            Sign in
          </Link>
        </>
      }
    >
      {demo && <DemoButton lifetimeHours={lifetimeHours} />}
    </AuthLayout>
  )
}

function RegistrationForm() {
  const applySignIn = useApplySignIn()
  const [formError, setFormError] = useState(null)
  const {
    register,
    handleSubmit,
    setError,
    formState: { errors, isSubmitting },
  } = useForm({
    resolver: zodResolver(schema),
    defaultValues: { organizationName: '', fullName: '', email: '', password: '' },
  })

  async function onSubmit(values) {
    setFormError(null)
    try {
      applySignIn(await api('/api/v1/auth/register', { method: 'POST', body: values }))
    } catch (error) {
      setFormError(applyServerErrors(error, setError))
    }
  }

  return (
    <AuthLayout
      title="Create your account"
      description="You’ll be the owner of a new organisation and can invite your team afterwards."
      footer={
        <>
          Already have an account?{' '}
          <Link to="/login" className="font-medium text-brand underline">
            Sign in
          </Link>
        </>
      }
    >
      <form onSubmit={handleSubmit(onSubmit)} noValidate className="space-y-5">
        {formError && <Alert tone="error">{formError}</Alert>}
        <TextField
          label="Organisation name"
          autoComplete="organization"
          error={errors.organizationName?.message}
          {...register('organizationName')}
        />
        <TextField label="Your name" autoComplete="name" error={errors.fullName?.message} {...register('fullName')} />
        <TextField
          label="Email address"
          type="email"
          autoComplete="email"
          error={errors.email?.message}
          {...register('email')}
        />
        <TextField
          label="Password"
          type="password"
          autoComplete="new-password"
          hint="At least 12 characters. A short phrase is easy to remember."
          error={errors.password?.message}
          {...register('password')}
        />
        <Button type="submit" loading={isSubmitting} className="w-full">
          Create account
        </Button>
      </form>
    </AuthLayout>
  )
}
