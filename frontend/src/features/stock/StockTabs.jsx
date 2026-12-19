import { NavLink } from 'react-router'

const TABS = [
  { to: '/stock', label: 'Balances', end: true },
  { to: '/stock/movements', label: 'Movements' },
  { to: '/stock/transfers', label: 'Transfers' },
  { to: '/stock/reservations', label: 'Reservations' },
]

/** Moves between the stock pages. */
export function StockTabs() {
  return (
    <nav aria-label="Stock" className="mb-6 flex flex-wrap gap-1 border-b border-line">
      {TABS.map((t) => (
        <NavLink
          key={t.to}
          to={t.to}
          end={t.end}
          className={({ isActive }) =>
            `-mb-px border-b-2 px-3 py-2 text-sm font-medium ${
              isActive ? 'border-brand text-brand' : 'border-transparent text-ink-soft hover:text-ink'
            }`
          }
        >
          {t.label}
        </NavLink>
      ))}
    </nav>
  )
}
