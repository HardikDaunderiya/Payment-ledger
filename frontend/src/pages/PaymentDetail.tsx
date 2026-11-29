import { useState } from 'react'
import { Link, useParams } from 'react-router'
import { api } from '../api'
import { useLive } from '../app/live'
import { usePayment, useRefreshLedger } from '../api/queries'
import { ApiError, type Payment } from '../api/types'
import { FlowRail, Stepper } from '../components/ledger'
import { ConfirmModal } from '../components/overlays'
import { Button, ErrorNotice, Field, IdText, Money, MoneyInput, Segmented, Skeleton, StatusBadge, statusLabel } from '../components/ui'
import { describeError, keyIsSpent, type ErrorCopy } from '../lib/errors'
import { formatDate, formatInr, parseRupees, toRupeeInput } from '../lib/money'
import { useAccountNames } from './shared'

export function PaymentDetail() {
  const { id = '' } = useParams()
  const detail = usePayment(id)
  const names = useAccountNames()
  const { live } = useLive()

  if (detail.error) {
    return (
      <div className="page">
        <Link to="/payments" className="back">
          Payments
        </Link>
        <ErrorNotice error={describeError(detail.error)} action={<Button onClick={() => detail.refetch()}>Try again</Button>} />
      </div>
    )
  }

  const data = detail.data
  const payment = data?.payment
  const userName = payment ? names.get(payment.payerAccountId)?.name ?? 'the user' : ''
  const merchantName = payment ? names.get(payment.payeeAccountId)?.name ?? 'the merchant' : ''

  return (
    <div className="page detail">
      <Link to="/payments" className="back">
        Payments
      </Link>
      <header className="detail__head">
        <div className="detail__title">
          <h1>Payment</h1>
          {payment ? <IdText value={payment.transactionId} label="Copy payment id" full /> : <Skeleton width="min(300px, 100%)" height={20} />}
        </div>
        <div className="detail__money">
          {payment ? <Money paise={payment.amountMinor} size="large" /> : <Skeleton width={200} height={56} />}
          <span className="detail__badge">{payment ? <StatusBadge status={payment.status} /> : <Skeleton width={110} height={24} />}</span>
        </div>
        <p className="detail__parties">
          {payment ? (
            <>
              {userName} pays {merchantName}, authorized {formatDate(payment.createdAt)}
            </>
          ) : (
            <Skeleton width="min(360px, 100%)" height={18} />
          )}
        </p>
        <dl className="pairs pairs--inline">
          <div>
            <dt>Captured</dt>
            <dd>{payment ? <Money paise={payment.capturedMinor} /> : <Skeleton width={80} />}</dd>
          </div>
          <div>
            <dt>Refunded</dt>
            <dd>{payment ? <Money paise={payment.refundedMinor} /> : <Skeleton width={80} />}</dd>
          </div>
        </dl>
      </header>

      <div className="detail__grid">
        <section className="panel detail__progress" aria-labelledby="progress-title">
          <h2 id="progress-title" className="panel__title">
            Progress
          </h2>
          {payment ? <Stepper payment={payment} /> : <Skeleton width="100%" height={56} />}
          <p className="meta settling" aria-live="polite">
            {payment?.status === 'CAPTURED'
              ? live
                ? 'Checking settlement every second'
                : 'Live updates are paused; turn them on to watch settlement'
              : ''}
          </p>
        </section>

        <section className="panel detail__actions" aria-labelledby="actions-title">
          <h2 id="actions-title" className="panel__title">
            Next step
          </h2>
          {payment ? <Actions payment={payment} userName={userName} merchantName={merchantName} /> : <Skeleton width="100%" height={120} />}
        </section>

        <section className="detail__postings" aria-labelledby="postings-title">
          <div className="section-head">
            <h2 id="postings-title">Ledger postings</h2>
            <p className="meta">Oldest first. Every posting debits one account and credits another by the same amount.</p>
          </div>
          {data ? (
            data.steps.map((step) => <FlowRail key={step.transactionId} step={step} />)
          ) : (
            <Skeleton width="100%" height={120} />
          )}
        </section>
      </div>
    </div>
  )
}

function useMoneyAction(payment: Payment) {
  const refresh = useRefreshLedger()
  const [key, setKey] = useState(() => crypto.randomUUID())
  const [pending, setPending] = useState(false)
  const [failure, setFailure] = useState<ErrorCopy | null>(null)
  const [fieldError, setFieldError] = useState<string | undefined>()

  async function run(call: (key: string) => Promise<unknown>) {
    setPending(true)
    setFailure(null)
    setFieldError(undefined)
    try {
      await call(key)
      setKey(crypto.randomUUID()) // the next action is a new request
      await refresh()
      return true
    } catch (e) {
      if (keyIsSpent(e)) setKey(crypto.randomUUID()) // the server replays this refusal for the old key
      if (e instanceof ApiError && e.code === 'VALIDATION_FAILED') setFieldError(e.message)
      else setFailure(describeError(e, { status: payment.status }))
      await refresh()
      return false
    } finally {
      setPending(false)
    }
  }

  return { key, pending, failure, fieldError, setFieldError, run }
}

function Actions({ payment, userName, merchantName }: { payment: Payment; userName: string; merchantName: string }) {
  switch (payment.status) {
    case 'AUTHORIZED':
      return (
        <>
          <AmountAction kind="capture" payment={payment} userName={userName} merchantName={merchantName} />
          <ReverseAction payment={payment} userName={userName} />
        </>
      )
    case 'CAPTURED':
    case 'SETTLED':
    case 'PENDING_SETTLEMENT':
      return <AmountAction kind="refund" payment={payment} userName={userName} merchantName={merchantName} />
    default:
      return <p className="muted">No further steps. This payment is {statusLabel(payment.status).toLowerCase()}.</p>
  }
}

/** Capture or refund: full amount by default, a partial amount one choice away. Refund confirms first. */
function AmountAction({
  kind,
  payment,
  userName,
  merchantName,
}: {
  kind: 'capture' | 'refund'
  payment: Payment
  userName: string
  merchantName: string
}) {
  const full = kind === 'capture' ? payment.amountMinor : payment.capturedMinor - payment.refundedMinor
  const [mode, setMode] = useState<'full' | 'partial'>('full')
  const [amount, setAmount] = useState(toRupeeInput(full))
  const [confirming, setConfirming] = useState(false)
  const action = useMoneyAction(payment)
  const parsed = parseRupees(amount)
  const value = mode === 'full' ? full : parsed.ok ? parsed.paise : null
  const verb = kind === 'capture' ? 'Capture' : 'Refund'
  const label = value !== null ? `${verb} ${formatInr(value)}` : `${verb} payment`

  async function go() {
    if (mode === 'partial') {
      if (!parsed.ok) return action.setFieldError(parsed.error)
      if (parsed.paise > full) {
        return action.setFieldError(`Enter at most ${formatInr(full)}, the ${kind === 'capture' ? 'authorized' : 'captured'} amount`)
      }
    }
    if (kind === 'refund' && !confirming) return setConfirming(true)
    const amountArg = mode === 'full' ? undefined : value!
    const ok = await action.run((key) =>
      kind === 'capture' ? api.capture(payment.transactionId, amountArg, key) : api.refund(payment.transactionId, amountArg, key),
    )
    setConfirming(false)
    if (ok) setMode('full')
  }

  return (
    <div className="action">
      <p className="muted">
        {kind === 'capture'
          ? `Moves the held money to ${merchantName}. A smaller amount releases the rest back to ${userName}.`
          : `Returns captured money from ${merchantName} to ${userName}'s available balance. One refund per payment.`}
      </p>
      <Segmented
        legend="Amount"
        value={mode}
        onChange={(m) => {
          setMode(m)
          action.setFieldError(undefined)
        }}
        options={[
          { value: 'full', label: `Full ${formatInr(full)}` },
          { value: 'partial', label: 'Partial amount' },
        ]}
      />
      {mode === 'partial' && (
        <Field id={`${kind}-amount`} label={`${verb} amount`} error={action.fieldError} hint={`At most ${formatInr(full)}`}>
          <MoneyInput
            id={`${kind}-amount`}
            value={amount}
            invalid={Boolean(action.fieldError)}
            onChange={(e) => setAmount(e.target.value)}
            onBlur={() => {
              const p = parseRupees(amount)
              action.setFieldError(p.ok ? undefined : p.error)
            }}
          />
        </Field>
      )}
      <Button variant="primary" size="large" loading={action.pending && !confirming} onClick={go}>
        {label}
      </Button>
      <p className="meta key-line">
        Idempotency key <IdText value={action.key} label="Copy idempotency key" />
      </p>
      {action.failure && <ErrorNotice error={action.failure} />}
      <ConfirmModal
        open={confirming}
        title={`Refund ${value !== null ? formatInr(value) : ''} to ${userName}?`}
        confirmLabel={label}
        loading={action.pending}
        onCancel={() => setConfirming(false)}
        onConfirm={go}
      >
        <p>
          The money moves from {merchantName} back to {userName}'s available balance. A refund can't be undone, and this payment
          can't be refunded again.
        </p>
      </ConfirmModal>
    </div>
  )
}

function ReverseAction({ payment, userName }: { payment: Payment; userName: string }) {
  const [confirming, setConfirming] = useState(false)
  const action = useMoneyAction(payment)
  return (
    <div className="action action--secondary">
      <Button variant="tertiary" onClick={() => setConfirming(true)}>
        Reverse authorization
      </Button>
      {action.failure && <ErrorNotice error={action.failure} />}
      <ConfirmModal
        open={confirming}
        title="Reverse this authorization?"
        confirmLabel="Reverse authorization"
        loading={action.pending}
        onCancel={() => setConfirming(false)}
        onConfirm={async () => {
          await action.run((key) => api.reverse(payment.transactionId, key))
          setConfirming(false)
        }}
      >
        <p>
          {formatInr(payment.amountMinor)} goes back from held to {userName}'s available balance, and the payment can no longer be
          captured. This can't be undone.
        </p>
      </ConfirmModal>
    </div>
  )
}
