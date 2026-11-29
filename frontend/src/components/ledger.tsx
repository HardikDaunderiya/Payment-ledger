import type { AccountKind, Leg, Payment, Step, TransactionType } from '../api/types'
import { formatDate, formatInr } from '../lib/money'
import { Glyph } from './ui'

export const kindLabel: Record<AccountKind, string> = {
  USER_AVAILABLE: 'Available',
  USER_HELD: 'Held',
  MERCHANT: 'Merchant',
  EXTERNAL_CLEARING: 'Money in',
}

export const accountName = (ownerRef: string | null | undefined, kind?: AccountKind) =>
  ownerRef ?? (kind === 'EXTERNAL_CLEARING' ? 'Outside PayLedger' : 'Unnamed account')

const stepTitle: Record<TransactionType, string> = {
  FUND: 'Fund',
  AUTHORIZE: 'Authorize',
  CAPTURE: 'Capture',
  REVERSE: 'Reverse',
  REFUND: 'Refund',
}

function Party({ leg, side }: { leg: Leg | undefined; side: 'debit' | 'credit' }) {
  if (!leg) return <div />
  return (
    <div className={`flow__party flow__party--${side}`}>
      <span className="flow__name">{accountName(leg.ownerRef, leg.accountKind)}</span>
      <span className="flow__kind">{kindLabel[leg.accountKind]}</span>
      <span className="flow__entry">
        {side === 'debit' ? 'Dr' : 'Cr'} {formatInr(leg.amountMinor)}
      </span>
    </div>
  )
}

/** The signature: debit account → cobalt rail carrying the amount → credit account. */
export function FlowRail({ step }: { step: Step }) {
  const debit = step.legs.find((l) => l.direction === 'DEBIT')
  const credit = step.legs.find((l) => l.direction === 'CREDIT')
  const net = step.legs.reduce((s, l) => s + (l.direction === 'CREDIT' ? l.amountMinor : -l.amountMinor), 0)
  return (
    <article className="posting">
      <header className="posting__head">
        <h3>{stepTitle[step.type]}</h3>
        <span className="meta">{formatDate(step.createdAt)}</span>
        <span className={net === 0 ? 'posting__check' : 'posting__check is-off'}>
          <Glyph name={net === 0 ? 'check' : 'cross'} size={14} />
          {net === 0 ? 'Balanced' : `Off by ${formatInr(Math.abs(net))}`}
        </span>
      </header>
      <div className="flow">
        <Party leg={debit} side="debit" />
        <div className="flow__rail" aria-hidden="true">
          <span className="flow__amount">{formatInr(step.amountMinor)}</span>
        </div>
        <Party leg={credit} side="credit" />
      </div>
      <p className="sr-only">
        {formatInr(step.amountMinor)} moved from {accountName(debit?.ownerRef, debit?.accountKind)} (
        {debit && kindLabel[debit.accountKind]}) to {accountName(credit?.ownerRef, credit?.accountKind)} (
        {credit && kindLabel[credit.accountKind]})
      </p>
    </article>
  )
}

interface Stage {
  label: string
  /** `final` = the payment's end state: drawn as complete and marked as the current step. */
  state: 'done' | 'current' | 'final' | 'todo'
  note?: string
  warning?: boolean
}

export function stagesFor(p: Payment): Stage[] {
  switch (p.status) {
    case 'AUTHORIZED':
      return [
        { label: 'Authorized', state: 'current', note: 'Held, not yet captured' },
        { label: 'Captured', state: 'todo' },
        { label: 'Settled', state: 'todo' },
      ]
    case 'CAPTURED':
      return [
        { label: 'Authorized', state: 'done' },
        { label: 'Captured', state: 'current', note: 'Settling with the issuer' },
        { label: 'Settled', state: 'todo' },
      ]
    case 'SETTLED':
      return [
        { label: 'Authorized', state: 'done' },
        { label: 'Captured', state: 'done' },
        { label: 'Settled', state: 'final', note: 'Issuer confirmed' },
      ]
    case 'PENDING_SETTLEMENT':
      return [
        { label: 'Authorized', state: 'done' },
        { label: 'Captured', state: 'done' },
        { label: 'Pending settlement', state: 'current', warning: true, note: 'Issuer unavailable; the breaker is holding it' },
      ]
    case 'REVERSED':
      return [
        { label: 'Authorized', state: 'done' },
        { label: 'Reversed', state: 'final', note: 'Hold released to the user' },
      ]
    case 'REFUNDED':
      return [
        { label: 'Authorized', state: 'done' },
        { label: 'Captured', state: 'done' },
        { label: 'Refunded', state: 'final', note: 'Returned to the user' },
      ]
    case 'FAILED':
      return [
        { label: 'Authorized', state: 'done' },
        { label: 'Failed', state: 'current', warning: true },
      ]
  }
}

/** Oldest → newest, left to right. */
export function Stepper({ payment }: { payment: Payment }) {
  const stages = stagesFor(payment)
  return (
    <ol className="stepper" aria-label="Payment progress, oldest first">
      {stages.map((s) => (
        <li
          key={s.label}
          className={[s.state === 'final' ? 'is-done' : `is-${s.state}`, s.warning && 'is-warning'].filter(Boolean).join(' ')}
          aria-current={s.state === 'current' || s.state === 'final' ? 'step' : undefined}
        >
          <span className="stepper__dot">{(s.state === 'done' || s.state === 'final') && <Glyph name="check" size={12} />}</span>
          <span className="stepper__label">{s.label}</span>
          {s.note && <span className="stepper__note">{s.note}</span>}
          <span className="sr-only">
            {s.state === 'done' ? 'completed' : s.state === 'final' ? 'completed, final step' : s.state === 'current' ? 'current step' : 'not reached'}
          </span>
        </li>
      ))}
    </ol>
  )
}
