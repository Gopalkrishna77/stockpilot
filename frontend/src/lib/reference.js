import { useQuery } from '@tanstack/react-query'

import { api } from './api.js'

/** Countries, currencies and time zones, from the same lists the server checks against. */
export function useReference() {
  return useQuery({ queryKey: ['reference'], queryFn: () => api('/api/v1/reference'), staleTime: Infinity })
}

/** The organisation's profile and defaults. */
export function useOrganization() {
  return useQuery({ queryKey: ['organization'], queryFn: () => api('/api/v1/organization') })
}
