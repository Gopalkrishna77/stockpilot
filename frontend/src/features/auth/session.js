import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'

import { api } from '../../lib/api.js'

export const ME_KEY = ['me']

/** The signed-in member, or null when nobody is signed in. */
export function useMe() {
  return useQuery({
    queryKey: ME_KEY,
    queryFn: async () => {
      try {
        return await api('/api/v1/auth/me')
      } catch (error) {
        if (error.status === 401) return null
        throw error
      }
    },
    staleTime: 60_000,
    retry: false,
  })
}

export function can(me, permission) {
  return Boolean(me?.permissions?.includes(permission))
}

/** Cached data that belongs to a person or organisation (everything but who is signed in and server status). */
const accountData = { predicate: (q) => q.queryKey[0] !== 'me' && q.queryKey[0] !== 'status' }

/**
 * Stores a fresh sign-in. Other cached data is reset rather than removed: removing a query that
 * a screen is watching leaves that screen stuck, while resetting makes it load again for the
 * new person or organisation.
 */
export function useApplySignIn() {
  const queryClient = useQueryClient()
  return (me) => {
    queryClient.setQueryData(ME_KEY, me)
    queryClient.resetQueries(accountData)
  }
}

/**
 * Signs out. There is deliberately no redirect here: clearing the signed-in person makes the
 * page guard show the sign-in page. A redirect after the server replies could arrive late and
 * pull someone away from a page they had already moved to, such as "Forgot your password?".
 */
export function useSignOut() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: () => api('/api/v1/auth/logout', { method: 'POST' }),
    onSettled: () => {
      queryClient.setQueryData(ME_KEY, null)
      queryClient.removeQueries(accountData)
    },
  })
}
