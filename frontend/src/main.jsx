import '@fontsource-variable/instrument-sans'
import './index.css'

import { MutationCache, QueryCache, QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import { z } from 'zod'

import { App } from './app/App.jsx'

// Zod normally compiles validators with eval, which our Content Security Policy forbids.
z.config({ jitless: true })

// When the session ends (signed out elsewhere, timed out, access removed), show the sign-in page.
function onError(error) {
  if (error?.status === 401) queryClient.setQueryData(['me'], null)
}

const queryClient = new QueryClient({
  queryCache: new QueryCache({ onError }),
  mutationCache: new MutationCache({ onError }),
  defaultOptions: { queries: { retry: 1 } },
})

createRoot(document.getElementById('root')).render(
  <StrictMode>
    <QueryClientProvider client={queryClient}>
      <App />
    </QueryClientProvider>
  </StrictMode>,
)
