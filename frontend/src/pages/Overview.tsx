import { Link } from 'react-router'
import { useIssuer, usePayments, useStats } from '../api/queries'
import type { Stats, TransactionStatus } from '../api/types'
import { BreakerBadge, Button, ErrorNotice, Money, Skeleton, StatusBadge, EmptyState } from '../components/ui'
import { describeError } from '../lib/errors'
import { formatInr } from '../lib/money'
import { PageHeader, PaymentsTable } from './shared'

const terms = [
  { kind: 'EXTERNAL_CLEARING', label: 'Money in', hint: 'Came in through Add funds' },
  { kind: 'USER_AVAILABLE', label: 'Available', hint: 'Users can spend it' },
  { kind: 'USER_HELD', label: 'Held', hint: 'Authorized, not captured' },
  { kind: 'MERCHANT', label: 'Merchants', hint: 'Captured to merchants' },
] as const

/** The hero: every account kind added up, ending in the balance of the whole ledger. */
function LedgerEquation({ stats }: { stats: Stats | undefined }) {
  const sentence = stats
    ? `${terms.map((t) => `${t.label} ${formatInr(stats.balanceByKind[t.kind])}`).join(' plus ')} equals ${formatInr(stats.systemBalanceMinor)}`
    : 'Loading the ledger balance'
  const balanced = stats && stats.systemBalanceMinor === 0 && stats.unbalancedTransactions === 0
  return (
    <section className="equation" aria-labelledby="equation-title" aria-busy={!stats}>
      <h2 id="equation-title" className="sr-only">
        Books balance
      </h2>
      <p className="sr-only" aria-live="polite">
        {sentence}
      </p>
      <div className="equation__terms" aria-hidden="true">
        {terms.map((t, i) => (
          <div className="equation__term" key={t.kind}>
            <span className="equation__op">{i === 0 ? '' : '+'}</span>
            <span className="equation__figure">
              {stats ? <Money paise={stats.balanceByKind[t.kind]} size="figure" /> : <Skeleton width="80%" height={36} />}
            </span>
            <span className="equation__label">{t.label}</span>
            <span className="meta">{t.hint}</span>
          </div>
        ))}
      </div>
      <div className={balanced === false ? 'equation__result is-off' : 'equation__result'} aria-hidden="true">
        <span className="equation__op equation__op--result">=</span>
        <span className="equation__total">
          {stats ? <Money paise={stats.systemBalanceMinor} size="hero" /> : <Skeleton width={152} height={88} style={{ opacity: 0.3 }} />}
        </span>
        <span className="equation__verdict">
          {stats === undefined
            ? 'Adding up every account'
            : `${balanced ? 'Books balance. ' : ''}${stats.unbalancedTransactions} ${
                stats.unbalancedTransactions === 1 ? 'transaction' : 'transactions'
              } out of balance${balanced ? '; every rupee that came in is in an account.' : '.'}`}
        </span>
      </div>
    </section>
  )
}

const statusOrder: TransactionStatus[] = ['AUTHORIZED', 'CAPTURED', 'SETTLED', 'PENDING_SETTLEMENT', 'REFUNDED', 'REVERSED']

export function Overview() {
  const stats = useStats()
  const payments = usePayments(8)
  const issuer = useIssuer()

  return (
    <div className="page">
      <PageHeader title="Overview" />
      {stats.error ? (
        <ErrorNotice error={describeError(stats.error)} action={<Button onClick={() => stats.refetch()}>Try again</Button>} />
      ) : (
        <LedgerEquation stats={stats.data} />
      )}

      <div className="overview-grid">
        <section className="panel" aria-labelledby="recent-title">
          <div className="panel__head">
            <h2 id="recent-title">Recent payments</h2>
            <Link to="/payments">Payments</Link>
          </div>
          {payments.error ? (
            <ErrorNotice error={describeError(payments.error)} action={<Button onClick={() => payments.refetch()}>Try again</Button>} />
          ) : payments.data?.length === 0 ? (
            <EmptyState
              text="Payments appear here once a user pays a merchant"
              action={
                <Link className="btn btn--primary" to="/payments?new=1">
                  Create payment
                </Link>
              }
            />
          ) : (
            <PaymentsTable payments={payments.data} loading={payments.isPending} rows={8} compact />
          )}
        </section>

        <aside className="overview-side">
          <section className="panel" aria-labelledby="status-title">
            <h2 id="status-title" className="panel__title">
              Payments by status
            </h2>
            <ul className="tally">
              {statusOrder.map((s) => (
                <li key={s}>
                  <StatusBadge status={s} />
                  <span className="tally__count num">{stats.data ? stats.data.paymentsByStatus[s] : <Skeleton width={24} />}</span>
                </li>
              ))}
            </ul>
          </section>
          <section className="panel" aria-labelledby="issuer-title">
            <div className="panel__head">
              <h2 id="issuer-title">Issuer</h2>
              <Link to="/lab">Resilience lab</Link>
            </div>
            <div className="issuer-status">
              <BreakerBadge state={issuer.data?.breakerState} />
              <span className="meta">
                {issuer.data
                  ? `Failing ${Math.round(issuer.data.failureRate * 100)}% of calls, ${issuer.data.latencyMs} ms each`
                  : 'Reading issuer settings'}
              </span>
            </div>
          </section>
          <section className="panel" aria-labelledby="volume-title">
            <h2 id="volume-title" className="panel__title">
              Volume
            </h2>
            <dl className="pairs">
              <div>
                <dt>Captured</dt>
                <dd>{stats.data ? <Money paise={stats.data.capturedVolumeMinor} /> : <Skeleton width={90} />}</dd>
              </div>
              <div>
                <dt>Refunded</dt>
                <dd>{stats.data ? <Money paise={stats.data.refundedVolumeMinor} /> : <Skeleton width={90} />}</dd>
              </div>
            </dl>
          </section>
        </aside>
      </div>
    </div>
  )
}
