import { z } from 'zod'

import { ApiError } from './api.js'

export const emailField = z
  .string()
  .trim()
  .min(1, 'Enter your email address.')
  .pipe(z.email('Enter a valid email address.'))

export const newPasswordField = z
  .string()
  .min(12, 'Use at least 12 characters.')
  .max(128, 'Use 128 characters or fewer.')

/** Whole days from 0 to 365, typed into a text box. Empty is not allowed. */
export const daysField = z
  .string()
  .trim()
  .regex(/^\d{1,3}$/, 'Enter a whole number of days.')
  .refine((v) => Number(v) <= 365, 'Use 0 to 365 days.')
  .transform(Number)

/** Like daysField, but empty means "use the default" and becomes null. */
export const optionalDaysField = z
  .string()
  .trim()
  .regex(/^(\d{1,3})?$/, 'Enter a whole number of days, or leave it empty.')
  .refine((v) => v === '' || Number(v) <= 365, 'Use 0 to 365 days.')
  .transform((v) => (v === '' ? null : Number(v)))

/** An email address that may be left empty. */
export const optionalEmailField = z.union([
  z.literal(''),
  z.string().trim().pipe(z.email('Enter a valid email address.')),
])

/**
 * Shows the server's field errors next to the matching inputs. Returns a message for the
 * whole form when the error is not about particular fields.
 */
export function applyServerErrors(error, setError) {
  if (error instanceof ApiError && error.fieldErrors.length > 0) {
    for (const { field, message } of error.fieldErrors) setError(field, { type: 'server', message })
    return null
  }
  return error?.message ?? 'Something went wrong. Please try again.'
}
