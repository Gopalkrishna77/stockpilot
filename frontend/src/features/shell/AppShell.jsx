import { useMutation } from '@tanstack/react-query'
import {
  Boxes,
  Building2,
  LayoutDashboard,
  LineChart,
  LogOut,
  Mail,
  Menu,
  Package,
  ScrollText,
  ShoppingCart,
  ClipboardList,
  ChartColumn,
  Sparkles,
  TrendingUp,
  Truck,
  Upload,
  Users,
  Warehouse,
  X,
} from 'lucide-react'
import { useEffect, useRef, useState } from 'react'
import { Navigate, NavLink, Outlet, useLocation, useNavigate } from 'react-router'

import { Button, FullPageLoader } from '../../components/ui.jsx'
import { api } from '../../lib/api.js'
import { formatDateTime, roleLabel } from '../../lib/labels.js'
import { Brand } from '../auth/AuthLayout.jsx'
import { can, useApplySignIn, useMe, useSignOut } from '../auth/session.js'

/** Everything behind sign-in. Sends visitors who aren't signed in to the sign-in page. */
export function RequireAuth() {
  const { data: me, isPending, isError, refetch } = useMe()
  const location = useLocation()

  if (isPending) return <FullPageLoader />
  if (isError) {
    return (
      <div className="grid min-h-dvh place-items-center px-5 text-center">
        <div>
          <p className="text-lg font-semibold">We couldn’t load your account.</p>
          <Button className="mt-4" onClick={() => refetch()}>
            Try again
          </Button>
        </div>
      </div>
    )
  }
  if (!me) return <Navigate to="/login" replace state={{ from: location.pathname }} />
  return <AppShell me={me} />
}

function navigationFor(me) {
  return [
    {
      // Purchase orders join this list in milestone 7.
      items: [
        { to: '/', label: 'Dashboard', icon: LayoutDashboard, end: true },
        { to: '/stock', label: 'Stock', icon: Boxes },
        { to: '/reorder', label: 'Reorder', icon: ShoppingCart },
        { to: '/purchase-orders', label: 'Purchase orders', icon: ClipboardList },
        { to: '/forecasts', label: 'Forecasts', icon: TrendingUp },
        { to: '/analytics', label: 'Analytics', icon: ChartColumn },
        { to: '/sales', label: 'Sales history', icon: LineChart },
        { to: '/imports', label: 'Imports', icon: Upload },
        { to: '/products', label: 'Products', icon: Package },
        { to: '/suppliers', label: 'Suppliers', icon: Truck },
        { to: '/warehouses', label: 'Warehouses', icon: Warehouse },
      ],
    },
    {
      title: 'Settings',
      items: [
        { to: '/settings/organization', label: 'Organisation', icon: Building2 },
        { to: '/settings/team', label: 'Team', icon: Users },
        can(me, 'MANAGE_SETTINGS') && { to: '/settings/emails', label: 'Sent emails', icon: Mail },
        can(me, 'VIEW_AUDIT_LOG') && { to: '/settings/audit', label: 'Audit log', icon: ScrollText },
      ].filter(Boolean),
    },
  ]
}

function AppShell({ me }) {
  const [menuOpen, setMenuOpen] = useState(false)

  return (
    <div className="min-h-dvh lg:grid lg:grid-cols-[16rem_minmax(0,1fr)] print:block">
      <a
        href="#main"
        className="sr-only focus:not-sr-only focus:absolute focus:top-3 focus:left-3 focus:z-50 focus:rounded-lg focus:bg-surface focus:px-4 focus:py-2"
      >
        Skip to content
      </a>

      <aside className="sticky top-0 hidden h-dvh border-r border-line bg-surface lg:block print:hidden">
        <Sidebar me={me} />
      </aside>

      <header className="sticky top-0 z-30 flex items-center justify-between border-b border-line bg-surface px-4 py-3 lg:hidden print:hidden">
        <Brand />
        <Button variant="ghost" aria-label="Open menu" aria-expanded={menuOpen} onClick={() => setMenuOpen(true)}>
          <Menu aria-hidden="true" className="size-5" />
        </Button>
      </header>
      {menuOpen && <MobileMenu me={me} onClose={() => setMenuOpen(false)} />}

      <main id="main" className="mx-auto w-full max-w-5xl min-w-0 px-5 py-8 sm:px-8 lg:py-10">
        {me.organization.demoExpiresAt && (
          <div className="print:hidden">
            <DemoBanner expiresAt={me.organization.demoExpiresAt} canSeeEmails={can(me, 'MANAGE_SETTINGS')} />
          </div>
        )}
        <Outlet />
      </main>
    </div>
  )
}

function MobileMenu({ me, onClose }) {
  const closeButton = useRef(null)
  useEffect(() => {
    closeButton.current?.focus()
    const onKey = (e) => e.key === 'Escape' && onClose()
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  }, [onClose])

  return (
    <div className="fixed inset-0 z-40 lg:hidden" role="dialog" aria-modal="true" aria-label="Menu">
      <button
        type="button"
        aria-hidden="true"
        tabIndex={-1}
        className="absolute inset-0 bg-black/40"
        onClick={onClose}
      />
      <div className="absolute inset-y-0 left-0 w-72 max-w-[85vw] bg-surface shadow-xl">
        <Button
          ref={closeButton}
          variant="ghost"
          aria-label="Close menu"
          className="absolute top-3 right-3"
          onClick={onClose}
        >
          <X aria-hidden="true" className="size-5" />
        </Button>
        {/* Choosing a page closes the menu. */}
        <Sidebar me={me} onNavigate={onClose} />
      </div>
    </div>
  )
}

function Sidebar({ me, onNavigate }) {
  const signOut = useSignOut()
  return (
    <div className="flex h-full flex-col px-4 py-5">
      <div className="px-2">
        <Brand />
      </div>
      <OrganizationSwitcher me={me} />

      <nav aria-label="Main" className="mt-6 min-h-0 flex-1 space-y-6 overflow-y-auto pb-4">
        {navigationFor(me).map((group) => (
          <div key={group.title ?? 'main'}>
            {group.title && (
              <p className="mb-1 px-3 text-xs font-semibold tracking-wide text-ink-soft uppercase">{group.title}</p>
            )}
            <ul className="space-y-1">
              {group.items.map(({ to, label, icon: Icon, end }) => (
                <li key={to}>
                  <NavLink
                    to={to}
                    end={end}
                    onClick={onNavigate}
                    className={({ isActive }) =>
                      `flex items-center gap-3 rounded-lg px-3 py-2 text-sm font-medium transition-colors ${
                        isActive ? 'bg-brand/10 text-brand' : 'text-ink-soft hover:bg-ground hover:text-ink'
                      }`
                    }
                  >
                    <Icon aria-hidden="true" className="size-4.5" />
                    {label}
                  </NavLink>
                </li>
              ))}
            </ul>
          </div>
        ))}
      </nav>

      <div className="shrink-0 border-t border-line px-2 pt-4">
        <p className="truncate text-sm font-medium">{me.user.fullName}</p>
        <p className="truncate text-sm text-ink-soft">{me.user.email}</p>
        <Button
          variant="ghost"
          className="mt-3 -ml-3 w-[calc(100%+1.5rem)] justify-start"
          loading={signOut.isPending}
          onClick={() => signOut.mutate()}
        >
          <LogOut aria-hidden="true" className="size-4" />
          Sign out
        </Button>
      </div>
    </div>
  )
}

function OrganizationSwitcher({ me }) {
  const navigate = useNavigate()
  const applySignIn = useApplySignIn()
  const switchTo = useMutation({
    mutationFn: (organizationId) =>
      api('/api/v1/auth/switch-organization', { method: 'POST', body: { organizationId } }),
    onSuccess: (next) => {
      applySignIn(next)
      navigate('/')
    },
  })

  return (
    <div className="mt-6 rounded-lg border border-line bg-ground px-3 py-2.5">
      {me.organizations.length > 1 ? (
        <>
          <label htmlFor="organization" className="text-xs font-medium text-ink-soft">
            Organisation
          </label>
          <select
            id="organization"
            value={me.organization.id}
            disabled={switchTo.isPending}
            onChange={(e) => switchTo.mutate(e.target.value)}
            className="mt-0.5 block w-full cursor-pointer truncate bg-transparent text-sm font-semibold"
          >
            {me.organizations.map((o) => (
              <option key={o.id} value={o.id}>
                {o.name}
              </option>
            ))}
          </select>
        </>
      ) : (
        <p className="flex items-center gap-2 truncate text-sm font-semibold">
          <Building2 aria-hidden="true" className="size-4 shrink-0 text-ink-soft" />
          {me.organization.name}
        </p>
      )}
      <p className="mt-0.5 text-xs text-ink-soft">{roleLabel(me.role)}</p>
    </div>
  )
}

/** Reminds visitors that this is a private sandbox with made-up data, and when it goes. */
function DemoBanner({ expiresAt, canSeeEmails }) {
  return (
    <aside
      aria-label="Demo"
      className="mb-6 flex items-start gap-2.5 rounded-lg border border-brand/30 bg-brand/5 px-3.5 py-3 text-sm"
    >
      <Sparkles aria-hidden="true" className="mt-0.5 size-4 shrink-0 text-brand" />
      <p>
        <strong className="font-semibold">Demo sandbox.</strong> Everything here is fictional and private to you. Try
        anything: it’s deleted on <time dateTime={expiresAt}>{formatDateTime(expiresAt)}</time>. Emails are never really
        sent
        {canSeeEmails ? (
          <>
            ; read them under{' '}
            <NavLink to="/settings/emails" className="font-medium text-brand underline">
              Sent emails
            </NavLink>
            .
          </>
        ) : (
          '.'
        )}
      </p>
    </aside>
  )
}
