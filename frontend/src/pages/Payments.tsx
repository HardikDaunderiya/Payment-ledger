import { useState } from 'react'
import { useNavigate, useSearchParams } from 'react-router'
import { api } from '../api'
import { useAccounts, usePayments, useRefreshLedger } from '../api/queries'
import { ApiError, type Payment } from '../api/types'
import { Sheet } from '../components/overlays'
import { Button, Combobox, EmptyState, ErrorNotice, Field, IdText, Money, MoneyInput, StatusBadge } from '../components/ui'
import { describeError, keyIsSpent, type ErrorCopy } from '../lib/errors'
import { formatInr, parseRupees } from '../lib/money'
import { PageHeader, PaymentsTable } from './shared'

export function Payments() {
  const payments = usePayments(100)
  const [params, setParams] = useSearchParams()
  const sheetOpen = params.get('new') === '1'
  const setSheetOpen = (open: boolean) => setParams(open ? { new: '1' } : {}, { replace: true })

  return (
    <div className="page">
      <PageHeader title="Payments">
        <Button variant="primary" onClick={() => setSheetOpen(true)}>
          New payment
        </Button>
      </PageHeader>
      <section className="panel" aria-label="All payments, newest first">
        {payments.error ? (
          <ErrorNotice error={describeError(payments.error)} action={<Button onClick={() => payments.refetch()}>Try again</Button>} />
        ) : payments.data?.length === 0 ? (
          <EmptyState
            text="No payments yet. A payment starts as a hold on a user's available balance."
            action={
              <Button variant="primary" onClick={() => setSheetOpen(true)}>
                Create payment
              </Button>
            }
          />
        ) : (
          <PaymentsTable payments={payments.data} loading={payments.isPending} rows={8} />
        )}
      </section>
      <NewPaymentSheet open={sheetOpen} onClose={() => setSheetOpen(false)} />
    </div>
  )
}

type FieldErrors = Partial<Record<'user' | 'merchant' | 'amount' | 'key', string>>

function NewPaymentSheet({ open, onClose }: { open: boolean; onClose: () => void }) {
  const accounts = useAccounts()
  const refresh = useRefreshLedger()
  const navigate = useNavigate()
  const [user, setUser] = useState<string | null>(null)
  const [merchant, setMerchant] = useState<string | null>(null)
  const [amount, setAmount] = useState('')
  const [key, setKey] = useState(() => crypto.randomUUID())
  const [errors, setErrors] = useState<FieldErrors>({})
  const [failure, setFailure] = useState<ErrorCopy | null>(null)
  const [pending, setPending] = useState(false)
  const [created, setCreated] = useState<Payment | null>(null)
  const [replay, setReplay] = useState<{ payment: Payment; replayed: boolean; available: number } | 'pending' | null>(null)

  const users = (accounts.data ?? []).filter((a) => a.kind === 'USER_AVAILABLE')
  const merchants = (accounts.data ?? []).filter((a) => a.kind === 'MERCHANT')
  const dirty = !created && (user !== null || merchant !== null || amount !== '')

  function reset() {
    setUser(null)
    setMerchant(null)
    setAmount('')
    setKey(crypto.randomUUID())
    setErrors({})
    setFailure(null)
    setCreated(null)
    setReplay(null)
  }

  function close() {
    reset()
    onClose()
  }

  const request = () => {
    const parsed = parseRupees(amount)
    return parsed.ok && user && merchant
      ? { payerAccountId: user, payeeAccountId: merchant, amountMinor: parsed.paise, currency: 'INR' }
      : null
  }

  async function submit() {
    const parsed = parseRupees(amount)
    const next: FieldErrors = {}
    if (!user) next.user = 'Choose the user who pays'
    if (!merchant) next.merchant = 'Choose the merchant who gets paid'
    if (!parsed.ok) next.amount = parsed.error
    setErrors(next)
    setFailure(null)
    const body = request()
    if (Object.keys(next).length > 0 || !body) return
    setPending(true)
    try {
      const result = await api.authorize(body, key)
      setCreated(result.data)
      refresh()
    } catch (e) {
      // A refusal the server stored is what this key will replay from now on: the next attempt is a new request.
      if (keyIsSpent(e)) setKey(crypto.randomUUID())
      if (e instanceof ApiError && e.code === 'INSUFFICIENT_FUNDS') {
        const payer = users.find((u) => u.id === user)
        setErrors({
          amount: `Only ${payer ? formatInr(payer.available ?? 0) : 'less'} available. Lower the amount or add funds.`,
        })
      } else if (e instanceof ApiError && e.code === 'IDEMPOTENCY_CONFLICT') {
        setErrors({ key: 'That key was already used for a different request. A new key is ready; send again.' })
      } else {
        setFailure(describeError(e))
      }
    } finally {
      setPending(false)
    }
  }

  async function sendAgain() {
    const body = request()
    if (!body) return
    setReplay('pending')
    try {
      const result = await api.authorize(body, key)
      const payer = await api.getAccount(body.payerAccountId)
      setReplay({ payment: result.data, replayed: result.replayed, available: payer.available ?? 0 })
      refresh()
    } catch (e) {
      setReplay(null)
      setFailure(describeError(e))
    }
  }

  const parsed = parseRupees(amount)

  return (
    <Sheet
      open={open}
      title="New payment"
      onClose={close}
      dirty={dirty}
      footer={(requestClose) =>
        created ? (
          <Button variant="primary" onClick={() => navigate(`/payments/${created.transactionId}`)}>
            Open payment
          </Button>
        ) : (
          <>
            <Button onClick={requestClose}>Cancel</Button>
            <Button variant="primary" loading={pending} onClick={submit} className="btn--amount">
              {parsed.ok ? `Authorize ${formatInr(parsed.paise)}` : 'Authorize payment'}
            </Button>
          </>
        )
      }
    >
      <div className="sheet-stage">
        {created ? (
          <div className="success">
            <p className="success__eyebrow">
              <StatusBadge status={created.status} />
            </p>
            <Money paise={created.amountMinor} size="large" />
            <p>
              Held on {users.find((u) => u.id === created.payerAccountId)?.ownerRef ?? 'the user'}'s balance for{' '}
              {merchants.find((m) => m.id === created.payeeAccountId)?.ownerRef ?? 'the merchant'}. Capture it from the
              payment page.
            </p>
            <dl className="pairs">
              <div>
                <dt>Payment</dt>
                <dd>
                  <IdText value={created.transactionId} label="Copy payment id" />
                </dd>
              </div>
              <div>
                <dt>Idempotency key</dt>
                <dd>
                  <IdText value={key} label="Copy idempotency key" />
                </dd>
              </div>
            </dl>
            <div className="replay">
              <h3>Retry safely</h3>
              <p className="muted">
                Send the same request with the same key, as a client would after a timeout. PayLedger returns the stored
                payment instead of holding the money twice.
              </p>
              <Button loading={replay === 'pending'} onClick={sendAgain}>
                Send again with same key
              </Button>
              <div className="replay__result" aria-live="polite">
                {replay && replay !== 'pending' && (
                  <div className={replay.payment.transactionId === created.transactionId ? 'notice notice--info' : 'notice'}>
                    <span className="notice__title">
                      {replay.payment.transactionId === created.transactionId
                        ? 'Same payment returned. Nothing was held twice.'
                        : 'A different payment came back'}
                    </span>
                    <span>
                      Response header Idempotent-Replayed: {String(replay.replayed)}. Available balance still{' '}
                      {formatInr(replay.available)}.
                    </span>
                    <span className="key-line">
                      Returned payment <IdText value={replay.payment.transactionId} label="Copy returned payment id" />
                    </span>
                  </div>
                )}
              </div>
            </div>
            {failure && <ErrorNotice error={failure} />}
          </div>
        ) : (
          <>
            <Field
              id="np-user"
              label="User"
              error={errors.user}
              hint={
                user
                  ? `${formatInr(users.find((u) => u.id === user)?.available ?? 0)} available to spend`
                  : 'Pays from their available balance'
              }
            >
              <Combobox
                id="np-user"
                placeholder="Search users"
                value={user}
                invalid={Boolean(errors.user)}
                onChange={(v) => {
                  setUser(v)
                  setErrors((e) => ({ ...e, user: undefined, amount: undefined }))
                }}
                options={users.map((u) => ({ value: u.id, label: u.ownerRef ?? u.id, detail: `${formatInr(u.available ?? 0)} available` }))}
              />
            </Field>
            <Field id="np-merchant" label="Merchant" error={errors.merchant}>
              <Combobox
                id="np-merchant"
                placeholder="Search merchants"
                value={merchant}
                invalid={Boolean(errors.merchant)}
                onChange={(v) => {
                  setMerchant(v)
                  setErrors((e) => ({ ...e, merchant: undefined }))
                }}
                options={merchants.map((m) => ({ value: m.id, label: m.ownerRef ?? m.id }))}
              />
            </Field>
            <Field id="np-amount" label="Amount" error={errors.amount} hint="Rupees, up to two decimals">
              <MoneyInput
                id="np-amount"
                placeholder="0.00"
                value={amount}
                invalid={Boolean(errors.amount)}
                onChange={(e) => setAmount(e.target.value)}
                onBlur={() => {
                  if (amount !== '') {
                    const p = parseRupees(amount)
                    setErrors((e) => ({ ...e, amount: p.ok ? undefined : p.error }))
                  }
                }}
              />
            </Field>
            <div className="field">
              <span className="field__label">Currency</span>
              <span className="field__static">INR</span>
            </div>
            <div className={errors.key ? 'field has-error' : 'field'}>
              <span className="field__label">Idempotency key</span>
              <span className="key-row">
                <IdText value={key} label="Copy idempotency key" />
                <Button variant="tertiary" onClick={() => {
                  setKey(crypto.randomUUID())
                  setErrors((e) => ({ ...e, key: undefined }))
                }}>
                  New key
                </Button>
              </span>
              <p className="field__message">
                {errors.key ?? 'Sent with the request. Retrying with this key can never hold the money twice.'}
              </p>
            </div>
            {failure && <ErrorNotice error={failure} />}
          </>
        )}
      </div>
    </Sheet>
  )
}
