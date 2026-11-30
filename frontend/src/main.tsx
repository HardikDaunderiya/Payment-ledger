import '@fontsource-variable/bricolage-grotesque/standard.css'
import '@fontsource-variable/schibsted-grotesk/wght.css'
import './styles/tokens.css'
import './styles/base.css'
import './styles/components.css'
import './styles/pages.css'

import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import { createHashRouter, createMemoryRouter, Link, RouterProvider, type RouteObject } from 'react-router'
import { routesInMemory } from './api'
import { AppShell } from './app/AppShell'
import { LiveProvider } from './app/live'
import { queryRetry, queryRetryDelay } from './lib/errors'
import { AccountDetail, Accounts } from './pages/Accounts'
import { Lab } from './pages/Lab'
import { Overview } from './pages/Overview'
import { PaymentDetail } from './pages/PaymentDetail'
import { Payments } from './pages/Payments'

function NotFound() {
  return (
    <div className="page">
      <h1>Page not found</h1>
      <p className="muted">This address isn't part of the console.</p>
      <Link className="place-link" to="/">
        Overview
      </Link>
    </div>
  )
}

// Hash routing: deep links like #/payments/<id> work on any static host. The published prototype
// routes in memory instead (see routesInMemory).
const routes: RouteObject[] = [
  {
    path: '/',
    element: <AppShell />,
    children: [
      { index: true, element: <Overview /> },
      { path: 'payments', element: <Payments /> },
      { path: 'payments/:id', element: <PaymentDetail /> },
      { path: 'accounts', element: <Accounts /> },
      { path: 'accounts/:id', element: <AccountDetail /> },
      { path: 'lab', element: <Lab /> },
      { path: '*', element: <NotFound /> },
    ],
  },
]
const router = routesInMemory ? createMemoryRouter(routes) : createHashRouter(routes)

const queryClient = new QueryClient({
  defaultOptions: {
    queries: {
      // Hosted: keep retrying while the free API wakes (502s); otherwise one retry.
      retry: (failureCount, error) => queryRetry(failureCount, error),
      retryDelay: (failureCount, error) => queryRetryDelay(failureCount, error),
      refetchOnWindowFocus: false,
      staleTime: 500,
    },
  },
})

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <QueryClientProvider client={queryClient}>
      <LiveProvider>
        <RouterProvider router={router} />
      </LiveProvider>
    </QueryClientProvider>
  </StrictMode>,
)
