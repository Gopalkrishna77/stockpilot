import { createBrowserRouter, RouterProvider } from 'react-router'

import { WakeGate } from '../features/status/WakeGate.jsx'
import { routes } from './routes.jsx'

const router = createBrowserRouter(routes)

export function App() {
  return (
    <WakeGate>
      <RouterProvider router={router} />
    </WakeGate>
  )
}
