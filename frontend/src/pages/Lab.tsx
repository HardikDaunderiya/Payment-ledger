import { useEffect, useRef, useState } from 'react'
import { Link } from 'react-router'
import { api } from '../api'
import { useAccounts, useIssuer, useRefreshLedger } from '../api/queries'
import { useLive } from '../app/live'
import { ApiError, type Account, type TransactionStatus } from '../api/types'
import { Button, BreakerBadge, ErrorNotice, Field, Glyph, Money, MoneyInput, StatusBadge } from '../components/ui'
import { describeError, type ErrorCopy } from '../lib/errors'
import { formatInr, parseRupees } from '../lib/money'
import { PageHeader } from './shared'

export function Lab() {
  return (
    <div className="page">
      <PageHeader title="Resilience lab" />
      <p className="lead">
        Break things on purpose and watch the guarantees hold: a failing issuer, a burst of concurrent payments, a capture that
        can't settle.
      </p>
      <div className="lab-grid">
        <IssuerPanel />
        <TestCapturePanel />
        <RacePanel />
      </div>
    </div>
  )
}

// ---------- issuer ----------

function IssuerPanel() {
  const issuer = useIssuer()
  const refresh = useRefreshLedger()
  const [rate, setRate] = useState<string>('')
  const [latency, setLatency] = useState<string>('')
  const [errors, setErrors] = useState<{ rate?: string; latency?: string }>({})
  const [pending, setPending] = useState<'update' | 'reset' | null>(null)
  const [failure, setFailure] = useState<ErrorCopy | null>(null)

  useEffect(() => {
    if (issuer.data && rate === '' && latency === '') {
      setRate(String(Math.round(issuer.data.failureRate * 100)))
      setLatency(String(issuer.data.latencyMs))
    }
  }, [issuer.data, rate, latency])

  async function update() {
    const r = Number(rate)
    const l = Number(latency)
    const next: typeof errors = {}
    if (rate === '' || !Number.isInteger(r) || r < 0 || r > 100) next.rate = 'Enter a whole number from 0 to 100'
    if (latency === '' || !Number.isInteger(l) || l < 0 || l > 10_000) next.latency = 'Enter a whole number of milliseconds, 0 to 10000'
    setErrors(next)
    if (Object.keys(next).length) return
    setPending('update')
    setFailure(null)
    try {
      await api.updateIssuer(l, r / 100)
      await refresh()
    } catch (e) {
      setFailure(describeError(e))
    } finally {
      setPending(null)
    }
  }

  async function reset() {
    setPending('reset')
    setFailure(null)
    try {
      await api.resetBreaker()
      await refresh()
    } catch (e) {
      setFailure(describeError(e))
    } finally {
      setPending(null)
    }
  }

  const now = issuer.data
  return (
    <section className="panel lab-issuer" aria-labelledby="issuer-title">
      <h2 id="issuer-title" className="panel__title">
        Issuer
      </h2>
      <p className="muted">
        The issuer is a stub that settles captured payments. Make it fail and see what PayLedger does.
      </p>
      <div className="lab-issuer__now">
        <BreakerBadge state={now?.breakerState} />
        <span className="meta">
          {now ? `Now failing ${Math.round(now.failureRate * 100)}% of calls, ${now.latencyMs} ms each` : 'Reading issuer settings'}
        </span>
      </div>

      <div className="field">
        <label htmlFor="issuer-rate">Failure rate</label>
        <div className="rate-row">
          <div className="rate-input">
            <input
              id="issuer-rate"
              className="input num"
              inputMode="numeric"
              value={rate}
              aria-describedby="issuer-rate-message"
              aria-invalid={Boolean(errors.rate) || undefined}
              onChange={(e) => setRate(e.target.value.replace(/[^\d]/g, ''))}
            />
            <span aria-hidden="true">%</span>
          </div>
          <input
            type="range"
            min={0}
            max={100}
            step={5}
            value={Number(rate) || 0}
            aria-label="Failure rate slider"
            onChange={(e) => setRate(e.target.value)}
          />
        </div>
        <div className="presets" role="group" aria-label="Failure rate presets">
          {[0, 50, 100].map((p) => (
            <Button key={p} variant="tertiary" onClick={() => setRate(String(p))} aria-pressed={rate === String(p)}>
              {p === 0 ? 'Healthy 0%' : p === 100 ? 'Down 100%' : 'Flaky 50%'}
            </Button>
          ))}
        </div>
        <p className={errors.rate ? 'field__message is-error' : 'field__message'} id="issuer-rate-message">
          {errors.rate ?? 'Share of settlement calls that fail'}
        </p>
      </div>
      <Field id="issuer-latency" label="Latency" error={errors.latency} hint="Delay per settlement call">
        <div className="rate-input">
          <input
            id="issuer-latency"
            className="input num"
            inputMode="numeric"
            value={latency}
            aria-describedby="issuer-latency-message"
            onChange={(e) => setLatency(e.target.value.replace(/[^\d]/g, ''))}
          />
          <span aria-hidden="true">ms</span>
        </div>
      </Field>
      <div className="button-row">
        <Button variant="primary" loading={pending === 'update'} onClick={update}>
          Update issuer
        </Button>
        <Button loading={pending === 'reset'} onClick={reset}>
          Reset breaker
        </Button>
      </div>
      {failure && <ErrorNotice error={failure} />}
      <div className="explain">
        <h3>What happens when it fails</h3>
        <ul>
          <li>
            Each settlement call is tried <strong>3 times</strong>, and Kafka redelivers the event <strong>3 times</strong>. After 9
            failed calls the event goes to the <strong>dead-letter topic</strong> and the payment stays Captured.
          </li>
          <li>
            Once the breaker has seen <strong>10 calls</strong> with at least half failing, it <strong>opens</strong>. Payments
            then wait in Pending settlement and the issuer isn't called at all.
          </li>
          <li>
            Which of the two you see depends on the breaker's recent calls: earlier successes count too. To watch a dead-letter
            first, <strong>reset the breaker</strong>, then capture.
          </li>
        </ul>
      </div>
    </section>
  )
}

// ---------- shared lab helpers ----------

async function ensureMerchant(accounts: Account[] | undefined): Promise<Account> {
  return (
    accounts?.find((a) => a.kind === 'MERCHANT') ??
    (await api.createAccount({ ownerRef: 'Lab merchant', kind: 'MERCHANT', currency: 'INR' }))
  )
}

async function freshUser(prefix: string, fundPaise: number): Promise<Account> {
  const user = await api.createAccount({ ownerRef: `${prefix}-${Date.now().toString(36)}`, kind: 'USER_AVAILABLE', currency: 'INR' })
  return api.fund(user.id, fundPaise)
}

// ---------- test capture ----------

type CaptureOutcome = { paymentId: string; status: TransactionStatus; verdict: string; done: boolean; seconds: number }

function TestCapturePanel() {
  const accounts = useAccounts()
  const refresh = useRefreshLedger()
  const [outcome, setOutcome] = useState<CaptureOutcome | null>(null)
  const [pending, setPending] = useState(false)
  const [failure, setFailure] = useState<ErrorCopy | null>(null)
  const { live } = useLive()
  // Read inside the polling loop, so pausing Live updates or pressing Stop takes effect on the next tick.
  const liveRef = useRef(live)
  liveRef.current = live
  const stopRef = useRef(false)

  async function run() {
    setPending(true)
    setFailure(null)
    setOutcome(null)
    stopRef.current = false
    try {
      const merchant = await ensureMerchant(accounts.data)
      const user = await freshUser('lab', 1_000)
      const before = await api.settlementCounters()
      const auth = await api.authorize({ payerAccountId: user.id, payeeAccountId: merchant.id, amountMinor: 1_000, currency: 'INR' }, crypto.randomUUID())
      const id = auth.data.transactionId
      await api.capture(id, undefined, crypto.randomUUID())
      const started = Date.now()
      for (;;) {
        const seconds = Math.round((Date.now() - started) / 1000)
        const status = (await api.getPayment(id)).payment.status
        const counters = await api.settlementCounters()
        let verdict = 'Settling with the issuer'
        let done = false
        if (status === 'SETTLED') {
          verdict = 'Settled. The issuer confirmed it.'
          done = true
        } else if (status === 'PENDING_SETTLEMENT') {
          verdict = "Pending settlement. The breaker is open, so the issuer wasn't called."
          done = true
        } else if (counters.deadLettered > before.deadLettered) {
          verdict = 'Dead-lettered after 9 failed calls. The event is on payledger.transactions.DLT and the payment stays Captured.'
          done = true
        } else if (seconds >= 20) {
          verdict = 'Still settling after 20 seconds. Check the issuer latency, then open the payment.'
          done = true
        } else if (stopRef.current) {
          verdict = 'Stopped following. Open the payment to see where it ends up.'
          done = true
        } else if (!liveRef.current) {
          verdict = 'Live updates are paused, so this stopped following. Open the payment to see where it ends up.'
          done = true
        }
        setOutcome({ paymentId: id, status, verdict, done, seconds })
        if (done) break
        await new Promise((r) => setTimeout(r, 500))
      }
      await refresh()
    } catch (e) {
      setFailure(describeError(e))
    } finally {
      setPending(false)
    }
  }

  return (
    <section className="panel" aria-labelledby="capture-title">
      <h2 id="capture-title" className="panel__title">
        Test capture
      </h2>
      <p className="muted">Authorizes and captures {formatInr(1_000)} for a new test user, then follows its settlement under the issuer settings above.</p>
      <div className="button-row">
        <Button variant="primary" loading={pending} onClick={run}>
          Capture a test payment
        </Button>
        {/* Always laid out, shown only while following, so the panel never changes height (B3). */}
        <Button
          variant="tertiary"
          onClick={() => (stopRef.current = true)}
          className={pending && outcome && !outcome.done ? undefined : 'is-reserved'}
          aria-hidden={pending && outcome && !outcome.done ? undefined : true}
          tabIndex={pending && outcome && !outcome.done ? undefined : -1}
        >
          Stop following
        </Button>
      </div>
      <div className="outcome" aria-live="polite">
        {outcome && (
          <>
            <div className="outcome__row">
              <StatusBadge status={outcome.status} />
              <span className="meta num">{outcome.seconds} s</span>
              <Link className="place-link" to={`/payments/${outcome.paymentId}`}>
                Payment {outcome.paymentId.slice(0, 6)}
              </Link>
            </div>
            <p className={outcome.done ? 'outcome__verdict' : 'outcome__verdict muted'}>{outcome.verdict}</p>
          </>
        )}
      </div>
      {failure && <ErrorNotice error={failure} />}
    </section>
  )
}

// ---------- race ----------

type Attempt = 'waiting' | 'authorized' | 'refused' | 'error'

function RacePanel() {
  const accounts = useAccounts()
  const refresh = useRefreshLedger()
  const [balance, setBalance] = useState('100.00')
  const [count, setCount] = useState('20')
  const [each, setEach] = useState('10.00')
  const [errors, setErrors] = useState<{ balance?: string; count?: string; each?: string }>({})
  const [attempts, setAttempts] = useState<Attempt[]>([])
  const [result, setResult] = useState<{ user: Account; ok: number; each: number; balance: number } | null>(null)
  const [pending, setPending] = useState(false)
  const [failure, setFailure] = useState<ErrorCopy | null>(null)
  const resultArea = useRef<HTMLDivElement>(null)

  const n = Number(count)
  const nValid = Number.isInteger(n) && n >= 1 && n <= 50
  const returned = attempts.filter((a) => a !== 'waiting').length

  async function fire() {
    const b = parseRupees(balance)
    const e = parseRupees(each)
    const next: typeof errors = {}
    if (!b.ok) next.balance = b.error
    if (!e.ok) next.each = e.error
    if (!nValid) next.count = 'Enter a whole number from 1 to 50'
    setErrors(next)
    if (!b.ok || !e.ok || !nValid) return
    // Hold the result area at its current height while the next run replaces it, so nothing jumps (B3).
    const area = resultArea.current
    if (area) area.style.minHeight = `${Math.max(area.offsetHeight, 360)}px`
    setPending(true)
    setFailure(null)
    setResult(null)
    try {
      const merchant = await ensureMerchant(accounts.data)
      const user = await freshUser('race', b.paise)
      const state: Attempt[] = Array(n).fill('waiting')
      setAttempts([...state])
      await Promise.all(
        state.map(async (_, i) => {
          try {
            await api.authorize({ payerAccountId: user.id, payeeAccountId: merchant.id, amountMinor: e.paise, currency: 'INR' }, crypto.randomUUID())
            state[i] = 'authorized'
          } catch (err) {
            state[i] = err instanceof ApiError && err.code === 'INSUFFICIENT_FUNDS' ? 'refused' : 'error'
          }
          setAttempts([...state])
        }),
      )
      const after = await api.getAccount(user.id)
      setResult({ user: after, ok: state.filter((s) => s === 'authorized').length, each: e.paise, balance: b.paise })
      await refresh()
    } catch (err) {
      setFailure(describeError(err))
    } finally {
      setPending(false)
    }
  }

  const ok = attempts.filter((a) => a === 'authorized').length
  const refused = attempts.filter((a) => a === 'refused').length
  const failed = attempts.filter((a) => a === 'error').length
  const proofHolds = result && (result.user.held ?? -1) === result.ok * result.each && (result.user.available ?? -1) >= 0

  return (
    <section className="panel lab-race" aria-labelledby="race-title">
      <h2 id="race-title" className="panel__title">
        Race
      </h2>
      <p className="muted">
        Fire many authorizations at once against one small balance. Without locking, several would spend the same money. Here
        exactly the affordable ones succeed.
      </p>
      <div className="race-inputs">
        <Field id="race-balance" label="Starting balance" error={errors.balance}>
          <MoneyInput id="race-balance" value={balance} invalid={Boolean(errors.balance)} onChange={(e) => setBalance(e.target.value)} />
        </Field>
        <Field id="race-count" label="Authorizations" error={errors.count}>
          <input id="race-count" className="input num" inputMode="numeric" value={count} aria-describedby="race-count-message"
            aria-invalid={Boolean(errors.count) || undefined} onChange={(e) => setCount(e.target.value.replace(/[^\d]/g, ''))} />
        </Field>
        <Field id="race-each" label="Amount each" error={errors.each}>
          <MoneyInput id="race-each" value={each} invalid={Boolean(errors.each)} onChange={(e) => setEach(e.target.value)} />
        </Field>
      </div>
      <Button variant="primary" size="large" loading={pending} onClick={fire}>
        {nValid ? `Fire ${n} authorizations` : 'Fire authorizations'}
      </Button>

      <div className="race-result" aria-live="polite" ref={resultArea}>
        {attempts.length > 0 && (
          <>
            <p className="race-progress num">
              {returned < attempts.length ? `${returned} of ${attempts.length} returned` : `All ${attempts.length} returned`}
            </p>
            <ol className="race-grid" aria-label="Each authorization">
              {attempts.map((a, i) => (
                <li key={i} className={`race-cell is-${a}`} title={`Authorization ${i + 1}: ${a}`}>
                  {a === 'authorized' ? <Glyph name="check" size={14} /> : a === 'waiting' ? null : <Glyph name="cross" size={14} />}
                  <span className="sr-only">
                    Authorization {i + 1}: {a}
                  </span>
                </li>
              ))}
            </ol>
            <p className="race-counts num">
              <span><Glyph name="check" size={14} /> {ok} authorized</span>
              <span><Glyph name="cross" size={14} /> {refused} refused for insufficient funds</span>
              {failed > 0 && <span>{failed} failed for another reason</span>}
            </p>
          </>
        )}
        {result && (
          <div className={proofHolds ? 'proof' : 'proof is-off'}>
            <p className="proof__line">
              Held <Money paise={result.user.held ?? 0} /> = {result.ok} × <Money paise={result.each} />
            </p>
            <p className="proof__line">
              Available <Money paise={result.user.available ?? 0} />
            </p>
            <p>
              {proofHolds
                ? 'No double-spend. Every success is in held, and the balance never went below zero.'
                : 'The numbers disagree. Check the account ledger.'}{' '}
              <Link to={`/accounts/${result.user.id}`}>{result.user.ownerRef}</Link>
            </p>
          </div>
        )}
      </div>
      {failure && <ErrorNotice error={failure} />}
    </section>
  )
}
