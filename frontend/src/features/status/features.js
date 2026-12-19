import { useQuery } from '@tanstack/react-query'

import { fetchStatus } from './status-api.js'

/** What this server offers, such as public sign-up or the demo. Loaded once by the wake-up screen. */
export function useFeatures() {
  const { data } = useQuery({
    queryKey: ['status'],
    queryFn: () => fetchStatus(),
    staleTime: Infinity,
    refetchOnWindowFocus: false,
  })
  return data?.features ?? { registration: true, demo: false, demoLifetimeHours: 24 }
}
