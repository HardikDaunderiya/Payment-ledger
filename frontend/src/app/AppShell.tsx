import { useRef, useState } from 'react'
import { NavLink, Outlet, ScrollRestoration } from 'react-router'
import { apiMode, hostedApi } from '../api'
import { useIssuer } from '../api/queries'
import { useSlowRequests } from '../api/slow'
import { Sheet } from '../components/overlays'
import { BreakerBadge, Glyph, Switch } from '../components/ui'
import { useLive } from './live'

const items = [
  { to: '/', label: 'Overview', end: true },
  { to: '/payments', label: 'Payments' },
  { to: '/accounts', label: 'Accounts' },
  { to: '/lab', label: 'Resilience lab' },
]

function Brand() {
  return (
    <span className="brand">
      <span className="brand__mark" aria-hidden="true">
        =0
      </span>
      <span className="brand__text">PayLedger</span>
    </span>
  )
}

/**
 * The hosted API sleeps when idle, so the first visit waits about a minute on skeletons. Say why,
 * once a request has waited 5 s. Fixed to the viewport so it moves no content when it comes and goes.
 */
function WakeNotice() {
  const slow = useSlowRequests()
  return (
    <div className="wake-toast" role="status">
      {slow && (
        <div className="notice notice--info">
          <span className="notice__title">Waking the API</span>
          <span>It sleeps after 15 minutes without visitors, so the first request takes about a minute.</span>
        </div>
      )}
    </div>
  )
}

export function AppShell() {
  const [menuOpen, setMenuOpen] = useState(false)
  const main = useRef<HTMLElement>(null)
  const issuer = useIssuer()
  const { live, setLive } = useLive()

  const nav = (
    <nav aria-label="Main">
      <ul className="nav">
        {items.map((item) => (
          <li key={item.to}>
            <NavLink to={item.to} end={item.end} className="nav__link" onClick={() => setMenuOpen(false)}>
              {item.label}
            </NavLink>
          </li>
        ))}
      </ul>
    </nav>
  )

  const status = (
    <div className="rail__status">
      <div className="rail__issuer">
        <span className="meta">Issuer</span>
        <BreakerBadge state={issuer.data?.breakerState} />
      </div>
      <Switch checked={live} onChange={setLive} label="Live updates" />
      {apiMode === 'mock' && (
        <p className="meta">Prototype with sample data. Changes stay in this browser tab until you reload.</p>
      )}
    </div>
  )

  return (
    <div className="shell">
      <button type="button" className="skip" onClick={() => main.current?.focus()}>
        Skip to content
      </button>
      <aside className="rail">
        <Brand />
        {nav}
        {status}
      </aside>
      <header className="topbar">
        <Brand />
        <span className="topbar__end">
          <BreakerBadge state={issuer.data?.breakerState} />
        <button
          type="button"
          className="icon-btn"
          aria-label="Open menu"
          aria-expanded={menuOpen}
          onClick={() => setMenuOpen(true)}
        >
          <Glyph name="menu" />
        </button>
        </span>
      </header>
      <Sheet open={menuOpen} title="Menu" side="left" onClose={() => setMenuOpen(false)}>
        {nav}
        {status}
      </Sheet>
      <main id="main" ref={main} tabIndex={-1} className="main">
        <Outlet />
      </main>
      {hostedApi && <WakeNotice />}
      <ScrollRestoration />
    </div>
  )
}
