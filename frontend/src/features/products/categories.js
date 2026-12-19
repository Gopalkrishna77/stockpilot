import { useQuery } from '@tanstack/react-query'

import { api } from '../../lib/api.js'

export function useCategories() {
  return useQuery({ queryKey: ['categories'], queryFn: () => api('/api/v1/categories') })
}
