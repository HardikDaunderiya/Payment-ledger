import { useMemo } from 'react'
import { Link, useNavigate } from 'react-router'
import { useAccounts } from '../api/queries'
import type { AccountKind, Payment } from '../api/types'
import { accountName } from '../components/ledger'
import { CopyButton, Money, Skeleton, StatusBadge } from '../components/ui'
import { formatDate } from '../lib/money'

/** id → display name for every account, held accounts included (they carry their user's name). */
export function useAccountNames() {
  const accounts = useAccounts()
  return useMemo(() => {
    const names = new Map<string, { name: string; kind: AccountKind }>()
    for (const a of accounts.data ?? []) {
      names.set(a.id, { name: accountName(a.ownerRef, a.kind), kind: a.kind })
      if (a.heldAccountId) names.set(a.heldAccountId, { name: accountName(a.ownerRef), kind: 'USER_HELD' })
    }
    return names
  }, [accounts.data])
}

export function PageHeader({ title, children }: { title: string; children?: React.ReactNode }) {
  return (
    <div className="page-head">
      <h1>{title}</h1>
      {children}
    </div>
  )
}

/** "28 Nov 2026, 14:32" may wrap only after the comma, never inside the date. */
const wrapAfterComma = (date: string) => {
  const [day, time] = date.split(', ')
  return time ? `${day.replace(/ /g, '\u00a0')}, ${time}` : date
}

/** Payments table. Row click opens the payment; the copy button sits outside that target. */
export function PaymentsTable({
  payments,
  loading,
  rows = 6,
  compact = false,
}: {
  payments: Payment[] | undefined
  loading: boolean
  rows?: number
  /** Overview: drops Captured and Authorized so the table fits beside the side column. */
  compact?: boolean
}) {
  const names = useAccountNames()
  const navigate = useNavigate()
  if (loading) {
    return (
      <div aria-busy="true" aria-label="Loading payments" style={{ display: 'grid', gap: 20, paddingTop: 12 }}>
        {Array.from({ length: rows }, (_, i) => (
          <Skeleton key={i} width="100%" height={20} />
        ))}
      </div>
    )
  }
  return (
    <div className="table-wrap">
    <table className="table table--stack">
      <thead>
        <tr>
          <th scope="col">Payment</th>
          <th scope="col">User</th>
          <th scope="col">Merchant</th>
          <th scope="col">Status</th>
          <th scope="col" className="is-num">
            Amount
          </th>
          {!compact && (
            <th scope="col" className="is-num">
              Captured
            </th>
          )}
          {!compact && (
            <th scope="col" className="is-num">
              Refunded
            </th>
          )}
          {!compact && <th scope="col">Authorized</th>}
        </tr>
      </thead>
      <tbody>
        {payments!.map((p) => (
          <tr key={p.transactionId} className="is-link" onClick={() => navigate(`/payments/${p.transactionId}`)}>
            <td data-label="Payment">
              <span className="id nowrap">
                <Link className="row-link num" to={`/payments/${p.transactionId}`} onClick={(e) => e.stopPropagation()} title={p.transactionId}>
                  {p.transactionId.slice(0, 6)}…{p.transactionId.slice(-4)}
                </Link>
                <CopyButton value={p.transactionId} label="Copy payment id" />
              </span>
            </td>
            <td data-label="User">{names.get(p.payerAccountId)?.name ?? '…'}</td>
            <td data-label="Merchant">{names.get(p.payeeAccountId)?.name ?? '…'}</td>
            <td data-label="Status">
              <StatusBadge status={p.status} />
            </td>
            <td data-label="Amount" className="is-num">
              <Money paise={p.amountMinor} />
            </td>
            {!compact && (
              <td data-label="Captured" className="is-num">
                <Money paise={p.capturedMinor} />
              </td>
            )}
            {!compact && (
              <td data-label="Refunded" className="is-num">
                <Money paise={p.refundedMinor} />
              </td>
            )}
            {!compact && (
              <td data-label="Authorized" className="date-cell">
                {wrapAfterComma(formatDate(p.createdAt))}
              </td>
            )}
          </tr>
        ))}
      </tbody>
    </table>
    </div>
  )
}
