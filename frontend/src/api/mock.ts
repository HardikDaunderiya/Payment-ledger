// In-browser stand-in for the PayLedger backend, used by the published prototype (`vite --mode mock`).
// It follows the backend's rules so the prototype never shows a guarantee the real API doesn't have:
// balanced postings, no overdraft, the payment state machine, idempotency replay and conflict,
// settlement after capture (3 in-process attempts x 3 deliveries, then dead-letter) and the issuer
// circuit breaker (opens at >= 50% failures once it has seen 10 calls).

import {
  ApiError,
  type Account,
  type AccountKind,
  type AuthorizeRequest,
  type BreakerState,
  type CreateAccountRequest,
  type Direction,
  type IssuerSettings,
  type LedgerEntry,
  type PayLedgerApi,
  type Payment,
  type PaymentDetail,
  type Result,
  type SettlementCounters,
  type Stats,
  type TransactionStatus,
  type TransactionType,
} from './types'

interface Options {
  /** Add demo users, merchants and payments. Default true. */
  seed?: boolean
  /** Simulated network time per call. Default 180 ms; 0 answers synchronously (tests). */
  responseDelayMs?: number
  /** Time from capture to settlement, before issuer latency. Default 1200 ms. */
  settleDelayMs?: number
  random?: () => number
}

interface Acc {
  id: string
  ownerRef: string | null
  kind: AccountKind
  currency: string
  balance: number
  createdAt: number
}

interface Txn {
  id: string
  type: TransactionType
  status: TransactionStatus
  payer: string
  payee: string
  amount: number
  currency: string
  parent: string | null
  createdAt: number
  seq: number
}

interface Entry {
  id: string
  transactionId: string
  accountId: string
  direction: Direction
  amountMinor: number
  createdAt: number
  seq: number
}

const NEXT: Record<TransactionStatus, TransactionStatus[]> = {
  AUTHORIZED: ['CAPTURED', 'REVERSED'],
  CAPTURED: ['REFUNDED', 'SETTLED', 'PENDING_SETTLEMENT'],
  PENDING_SETTLEMENT: ['SETTLED', 'REFUNDED'],
  SETTLED: ['REFUNDED'],
  REVERSED: [],
  REFUNDED: [],
  FAILED: [],
}

const fail = (status: number, code: string, message: string) => new ApiError(status, code, message)

export function createMockApi(options: Options = {}): PayLedgerApi & { flush(): Promise<void> } {
  const random = options.random ?? Math.random
  const responseDelay = options.responseDelayMs ?? 180
  const settleDelay = options.settleDelayMs ?? 1200

  const accounts = new Map<string, Acc>()
  const txns = new Map<string, Txn>()
  const entries: Entry[] = []
  const keys = new Map<string, { hash: string; result?: Result<Payment>; error?: ApiError }>()
  const issuer = { latencyMs: 50, failureRate: 0 }
  const breaker = { state: 'CLOSED' as BreakerState, window: [] as boolean[], trials: [] as boolean[], openedAt: 0 }
  const counters: SettlementCounters = { settled: 0, deferred: 0, failed: 0, deadLettered: 0 }
  const jobs = new Set<{ timer: ReturnType<typeof setTimeout>; run: () => void }>()
  let seq = 0
  let clockOffset = 0 // lets the seed place history in the past

  const now = () => Math.floor(Date.now() / 1000) - clockOffset
  const uuid = () => crypto.randomUUID()

  // --- ledger core --------------------------------------------------------------

  function account(id: string): Acc {
    const found = accounts.get(id)
    if (!found) throw fail(404, 'ACCOUNT_NOT_FOUND', `Account not found: ${id}`)
    return found
  }

  function heldOf(available: Acc): Acc {
    for (const a of accounts.values()) {
      if (a.kind === 'USER_HELD' && a.ownerRef === available.ownerRef && a.currency === available.currency) return a
    }
    throw fail(404, 'ACCOUNT_NOT_FOUND', `No held account for ${available.ownerRef}`)
  }

  function availableOf(held: Acc): Acc {
    for (const a of accounts.values()) {
      if (a.kind === 'USER_AVAILABLE' && a.ownerRef === held.ownerRef && a.currency === held.currency) return a
    }
    throw fail(404, 'ACCOUNT_NOT_FOUND', `No available account for ${held.ownerRef}`)
  }

  /** One balanced posting: debit `from`, credit `to`. Nothing but clearing may go below zero. */
  function post(type: TransactionType, status: TransactionStatus, from: string, to: string, amount: number,
                currency: string, parent: string | null): Txn {
    const debit = account(from)
    const credit = account(to)
    if (debit.kind !== 'EXTERNAL_CLEARING' && debit.balance - amount < 0) {
      throw fail(422, 'INSUFFICIENT_FUNDS', `Account ${debit.id} has insufficient funds: balance would be ${debit.balance - amount}`)
    }
    debit.balance -= amount
    credit.balance += amount
    const txn: Txn = { id: uuid(), type, status, payer: from, payee: to, amount, currency, parent, createdAt: now(), seq: ++seq }
    txns.set(txn.id, txn)
    entries.push(
      { id: uuid(), transactionId: txn.id, accountId: from, direction: 'DEBIT', amountMinor: amount, createdAt: txn.createdAt, seq: ++seq },
      { id: uuid(), transactionId: txn.id, accountId: to, direction: 'CREDIT', amountMinor: amount, createdAt: txn.createdAt, seq: ++seq },
    )
    return txn
  }

  function transition(payment: Txn, next: TransactionStatus) {
    if (!NEXT[payment.status].includes(next)) {
      throw fail(409, 'INVALID_STATE', `Transaction ${payment.id} is ${payment.status} and cannot move to ${next}`)
    }
    payment.status = next
  }

  function paymentTxn(id: string): Txn {
    const txn = txns.get(id)
    if (!txn) throw fail(404, 'TRANSACTION_NOT_FOUND', `Transaction not found: ${id}`)
    if (txn.type !== 'AUTHORIZE') throw fail(409, 'INVALID_STATE', `Transaction ${id} is a ${txn.type}, not a payment`)
    return txn
  }

  const children = (paymentId: string) =>
    [...txns.values()].filter((t) => t.parent === paymentId).sort((a, b) => a.seq - b.seq)

  const sumOf = (paymentId: string, type: TransactionType) =>
    children(paymentId).filter((t) => t.type === type).reduce((s, t) => s + t.amount, 0)

  function paymentView(p: Txn): Payment {
    return {
      transactionId: p.id,
      status: p.status,
      payerAccountId: p.payer,
      payeeAccountId: p.payee,
      amountMinor: p.amount,
      capturedMinor: sumOf(p.id, 'CAPTURE'),
      refundedMinor: sumOf(p.id, 'REFUND'),
      currency: p.currency,
      createdAt: p.createdAt,
    }
  }

  function accountView(a: Acc): Account {
    if (a.kind === 'USER_AVAILABLE' || a.kind === 'USER_HELD') {
      const available = a.kind === 'USER_AVAILABLE' ? a : availableOf(a)
      const held = a.kind === 'USER_HELD' ? a : heldOf(a)
      return {
        id: available.id, ownerRef: available.ownerRef, kind: 'USER_AVAILABLE', currency: available.currency,
        status: 'ACTIVE', available: available.balance, held: held.balance, heldAccountId: held.id,
      }
    }
    return { id: a.id, ownerRef: a.ownerRef, kind: a.kind, currency: a.currency, status: 'ACTIVE', balanceMinor: a.balance }
  }

  // --- idempotency ----------------------------------------------------------------

  function idempotent(key: string, operation: string, request: unknown, run: () => Payment): Result<Payment> {
    if (!key.trim()) throw fail(400, 'VALIDATION_FAILED', 'Idempotency-Key header must not be blank')
    const hash = operation + JSON.stringify(request)
    const stored = keys.get(key)
    if (stored) {
      if (stored.hash !== hash) throw fail(409, 'IDEMPOTENCY_CONFLICT', 'Idempotency-Key was already used for a different request')
      if (stored.error) throw stored.error
      return { data: structuredClone(stored.result!.data), replayed: true }
    }
    try {
      const data = run()
      keys.set(key, { hash, result: { data, replayed: false } })
      return { data: structuredClone(data), replayed: false }
    } catch (e) {
      if (e instanceof ApiError && e.status < 500) keys.set(key, { hash, error: e })
      throw e
    }
  }

  // --- settlement and the issuer breaker -------------------------------------------

  function breakerState(): BreakerState {
    if (breaker.state === 'OPEN' && Date.now() - breaker.openedAt >= 30_000) {
      breaker.state = 'HALF_OPEN'
      breaker.trials = []
    }
    return breaker.state
  }

  function openBreaker() {
    breaker.state = 'OPEN'
    breaker.openedAt = Date.now()
    breaker.window = []
  }

  function closeBreaker() {
    breaker.state = 'CLOSED'
    breaker.window = []
    breaker.trials = []
  }

  function record(failed: boolean) {
    if (breaker.state === 'HALF_OPEN') {
      breaker.trials.push(failed)
      if (failed) openBreaker()
      else if (breaker.trials.length >= 3) closeBreaker()
      return
    }
    breaker.window.push(failed)
    if (breaker.window.length > 20) breaker.window.shift()
    const failures = breaker.window.filter(Boolean).length
    if (breaker.window.length >= 10 && failures / breaker.window.length >= 0.5) openBreaker()
  }

  function settle(paymentId: string) {
    const p = txns.get(paymentId)
    if (!p || (p.status !== 'CAPTURED' && p.status !== 'PENDING_SETTLEMENT')) return
    for (let delivery = 0; delivery < 3; delivery++) {
      for (let attempt = 0; attempt < 3; attempt++) {
        if (breakerState() === 'OPEN') {
          counters.deferred++
          if (p.status !== 'PENDING_SETTLEMENT') p.status = 'PENDING_SETTLEMENT'
          return
        }
        const failed = random() < issuer.failureRate
        record(failed)
        if (!failed) {
          counters.settled++
          p.status = 'SETTLED'
          return
        }
      }
      counters.failed++
    }
    counters.deadLettered++ // stays CAPTURED; the event waits on the dead-letter topic
  }

  function scheduleSettlement(paymentId: string) {
    const job = {
      run: () => settle(paymentId),
      timer: setTimeout(() => {
        jobs.delete(job)
        settle(paymentId)
      }, settleDelay + issuer.latencyMs),
    }
    jobs.add(job)
  }

  // --- operations (synchronous; wrapped with simulated latency below) --------------

  const ops = {
    createAccount(req: CreateAccountRequest): Account {
      const ownerRef = req.ownerRef.trim()
      if (!ownerRef) throw fail(400, 'VALIDATION_FAILED', 'ownerRef is required')
      if (req.kind === 'USER_AVAILABLE') {
        const exists = [...accounts.values()].some((a) => a.kind === 'USER_AVAILABLE' && a.ownerRef === ownerRef && a.currency === req.currency)
        if (exists) throw fail(409, 'ACCOUNT_ALREADY_EXISTS', `User ${ownerRef} already has a ${req.currency} account`)
        const available: Acc = { id: uuid(), ownerRef, kind: 'USER_AVAILABLE', currency: req.currency, balance: 0, createdAt: now() }
        const held: Acc = { id: uuid(), ownerRef, kind: 'USER_HELD', currency: req.currency, balance: 0, createdAt: now() }
        accounts.set(available.id, available)
        accounts.set(held.id, held)
        return accountView(available)
      }
      const merchant: Acc = { id: uuid(), ownerRef, kind: 'MERCHANT', currency: req.currency, balance: 0, createdAt: now() }
      accounts.set(merchant.id, merchant)
      return accountView(merchant)
    },

    fund(accountId: string, amountMinor: number): Account {
      if (amountMinor <= 0) throw fail(400, 'VALIDATION_FAILED', 'amountMinor must be positive')
      const destination = account(accountId)
      if (destination.kind !== 'USER_AVAILABLE') {
        throw fail(409, 'INVALID_STATE', `Only USER_AVAILABLE accounts can be funded directly, got: ${destination.kind}`)
      }
      let clearing = [...accounts.values()].find((a) => a.kind === 'EXTERNAL_CLEARING' && a.currency === destination.currency)
      if (!clearing) {
        clearing = { id: uuid(), ownerRef: null, kind: 'EXTERNAL_CLEARING', currency: destination.currency, balance: 0, createdAt: now() }
        accounts.set(clearing.id, clearing)
      }
      post('FUND', 'CAPTURED', clearing.id, destination.id, amountMinor, destination.currency, null)
      return accountView(destination)
    },

    authorize(req: AuthorizeRequest): Payment {
      const payer = account(req.payerAccountId)
      const payee = account(req.payeeAccountId)
      if (payer.kind !== 'USER_AVAILABLE') throw fail(400, 'VALIDATION_FAILED', `payerAccountId must be a USER_AVAILABLE account, got ${payer.kind}`)
      if (payee.kind !== 'MERCHANT') throw fail(400, 'VALIDATION_FAILED', `payeeAccountId must be a MERCHANT account, got ${payee.kind}`)
      if (payer.currency !== req.currency || payee.currency !== req.currency) {
        throw fail(422, 'CURRENCY_MISMATCH', `Currency mismatch: ${payer.currency} vs ${req.currency}`)
      }
      const held = heldOf(payer)
      const txn = post('AUTHORIZE', 'AUTHORIZED', payer.id, held.id, req.amountMinor, req.currency, null)
      txn.payee = payee.id // the payment records the merchant as payee; the hold lands in `held`
      return paymentView(txn)
    },

    capture(id: string, amountMinor: number | undefined): Payment {
      const p = paymentTxn(id)
      transition(p, 'CAPTURED')
      const capture = amountMinor ?? p.amount
      try {
        if (capture > p.amount) throw fail(400, 'VALIDATION_FAILED', `Capture amount ${capture} exceeds authorized amount ${p.amount}`)
        const held = heldOf(account(p.payer))
        post('CAPTURE', 'CAPTURED', held.id, p.payee, capture, p.currency, p.id)
        if (p.amount - capture > 0) post('REVERSE', 'REVERSED', held.id, p.payer, p.amount - capture, p.currency, p.id)
      } catch (e) {
        p.status = 'AUTHORIZED' // the backend's transaction rolls back; so does the mock
        throw e
      }
      scheduleSettlement(p.id)
      return paymentView(p)
    },

    reverse(id: string): Payment {
      const p = paymentTxn(id)
      transition(p, 'REVERSED')
      post('REVERSE', 'REVERSED', heldOf(account(p.payer)).id, p.payer, p.amount, p.currency, p.id)
      return paymentView(p)
    },

    refund(id: string, amountMinor: number | undefined): Payment {
      const p = paymentTxn(id)
      const before = p.status
      transition(p, 'REFUNDED')
      try {
        const captured = sumOf(p.id, 'CAPTURE')
        const refund = amountMinor ?? captured
        if (refund > captured) throw fail(400, 'VALIDATION_FAILED', `Refund amount ${refund} exceeds captured amount ${captured}`)
        post('REFUND', 'REFUNDED', p.payee, p.payer, refund, p.currency, p.id)
      } catch (e) {
        p.status = before
        throw e
      }
      return paymentView(p)
    },
  }

  // --- seed -----------------------------------------------------------------------

  function seed() {
    const hour = 3600
    const at = (secondsAgo: number) => {
      clockOffset = secondsAgo
    }
    at(9 * hour)
    const asha = ops.createAccount({ ownerRef: 'asha.kapoor', kind: 'USER_AVAILABLE', currency: 'INR' }).id
    const rohan = ops.createAccount({ ownerRef: 'rohan.mehta', kind: 'USER_AVAILABLE', currency: 'INR' }).id
    const meera = ops.createAccount({ ownerRef: 'meera.iyer', kind: 'USER_AVAILABLE', currency: 'INR' }).id
    const cafe = ops.createAccount({ ownerRef: 'Kettle Street Café', kind: 'MERCHANT', currency: 'INR' }).id
    const books = ops.createAccount({ ownerRef: 'Brightwater Books', kind: 'MERCHANT', currency: 'INR' }).id
    const music = ops.createAccount({ ownerRef: 'Tanpura Music House', kind: 'MERCHANT', currency: 'INR' }).id
    ops.fund(asha, 5_000_000)
    ops.fund(rohan, 1_200_000)
    ops.fund(meera, 250_000)

    const pay = (payer: string, payee: string, amount: number) =>
      ops.authorize({ payerAccountId: payer, payeeAccountId: payee, amountMinor: amount, currency: 'INR' }).transactionId

    at(6 * hour)
    const p1 = pay(asha, cafe, 48_000)
    ops.capture(p1, undefined)
    settle(p1)
    at(5 * hour)
    const p2 = pay(rohan, books, 129_900)
    ops.capture(p2, undefined)
    settle(p2)
    at(4 * hour)
    ops.refund(p2, 29_900)
    at(3 * hour)
    const p3 = pay(rohan, music, 320_000)
    ops.capture(p3, 300_000)
    settle(p3)
    at(2 * hour)
    const p4 = pay(meera, cafe, 22_000)
    ops.reverse(p4)
    at(hour)
    const p5 = pay(asha, books, 64_900)
    ops.capture(p5, undefined)
    txns.get(p5)!.status = 'PENDING_SETTLEMENT' // parked earlier while the issuer was down
    counters.deferred++
    at(20 * 60)
    pay(asha, music, 850_000)
    for (const job of jobs) clearTimeout(job.timer)
    jobs.clear()
    clockOffset = 0
  }

  if (options.seed !== false) seed()

  // --- the async API surface ---------------------------------------------------------

  async function respond<T>(run: () => T): Promise<T> {
    if (responseDelay > 0) await new Promise((resolve) => setTimeout(resolve, responseDelay))
    return structuredClone(run())
  }

  const issuerView = (): IssuerSettings => ({ ...issuer, breakerState: breakerState() })

  return {
    stats: () =>
      respond((): Stats => {
        const paymentsByStatus = Object.fromEntries(
          (['AUTHORIZED', 'CAPTURED', 'REVERSED', 'REFUNDED', 'SETTLED', 'PENDING_SETTLEMENT', 'FAILED'] as TransactionStatus[])
            .map((s) => [s, 0]),
        ) as Record<TransactionStatus, number>
        const balanceByKind: Record<AccountKind, number> = { USER_AVAILABLE: 0, USER_HELD: 0, MERCHANT: 0, EXTERNAL_CLEARING: 0 }
        for (const t of txns.values()) if (t.type === 'AUTHORIZE') paymentsByStatus[t.status]++
        for (const a of accounts.values()) balanceByKind[a.kind] += a.balance
        const volume = (type: TransactionType) => [...txns.values()].filter((t) => t.type === type).reduce((s, t) => s + t.amount, 0)
        const net = new Map<string, number>()
        for (const e of entries) net.set(e.transactionId, (net.get(e.transactionId) ?? 0) + (e.direction === 'CREDIT' ? e.amountMinor : -e.amountMinor))
        return {
          paymentsByStatus,
          capturedVolumeMinor: volume('CAPTURE'),
          refundedVolumeMinor: volume('REFUND'),
          systemBalanceMinor: Object.values(balanceByKind).reduce((a, b) => a + b, 0),
          balanceByKind,
          unbalancedTransactions: [...net.values()].filter((v) => v !== 0).length,
        }
      }),
    listPayments: (limit = 50) =>
      respond(() =>
        [...txns.values()]
          .filter((t) => t.type === 'AUTHORIZE')
          .sort((a, b) => b.seq - a.seq)
          .slice(0, Math.max(1, Math.min(limit, 200)))
          .map(paymentView),
      ),
    getPayment: (id) =>
      respond((): PaymentDetail => {
        const p = txns.get(id)
        if (!p || p.type !== 'AUTHORIZE') throw fail(404, 'TRANSACTION_NOT_FOUND', `Payment not found: ${id}`)
        return {
          payment: paymentView(p),
          steps: [p, ...children(id)].map((t) => ({
            transactionId: t.id,
            type: t.type,
            status: t.status,
            amountMinor: t.amount,
            createdAt: t.createdAt,
            legs: entries
              .filter((e) => e.transactionId === t.id)
              .sort((a, b) => (a.direction === b.direction ? 0 : a.direction === 'DEBIT' ? -1 : 1))
              .map((e) => {
                const a = account(e.accountId)
                return { accountId: a.id, accountKind: a.kind, ownerRef: a.ownerRef, direction: e.direction, amountMinor: e.amountMinor }
              }),
          })),
        }
      }),
    authorize: (req, key) => {
      if (req.amountMinor <= 0) return Promise.reject(fail(400, 'VALIDATION_FAILED', 'amountMinor must be positive'))
      return respond(() => idempotent(key, 'authorize', req, () => ops.authorize(req)))
    },
    capture: (id, amount, key) => respond(() => idempotent(key, 'capture', [id, amount ?? null], () => ops.capture(id, amount))),
    refund: (id, amount, key) => respond(() => idempotent(key, 'refund', [id, amount ?? null], () => ops.refund(id, amount))),
    reverse: (id, key) => respond(() => idempotent(key, 'reverse', [id], () => ops.reverse(id))),
    listAccounts: () =>
      respond(() =>
        [...accounts.values()]
          .filter((a) => a.kind !== 'USER_HELD')
          .sort((a, b) => b.createdAt - a.createdAt)
          .map(accountView),
      ),
    getAccount: (id) => respond(() => accountView(account(id))),
    getLedger: (accountId) =>
      respond((): LedgerEntry[] => {
        account(accountId)
        return entries
          .filter((e) => e.accountId === accountId)
          .sort((a, b) => b.seq - a.seq)
          .map(({ seq: _seq, ...entry }) => entry)
      }),
    createAccount: (req) => respond(() => ops.createAccount(req)),
    fund: (id, amount) => respond(() => ops.fund(id, amount)),
    getIssuer: () => respond(issuerView),
    updateIssuer: (latencyMs, failureRate) =>
      respond(() => {
        if (latencyMs < 0 || latencyMs > 10_000) throw fail(400, 'VALIDATION_FAILED', 'latencyMs must be at most 10000')
        if (failureRate < 0 || failureRate > 1) throw fail(400, 'VALIDATION_FAILED', 'failureRate must be at most 1.0')
        issuer.latencyMs = latencyMs
        issuer.failureRate = failureRate
        return issuerView()
      }),
    resetBreaker: () =>
      respond(() => {
        closeBreaker()
        return issuerView()
      }),
    settlementCounters: () => respond(() => ({ ...counters })),
    async flush() {
      while (jobs.size > 0) {
        for (const job of [...jobs]) {
          clearTimeout(job.timer)
          jobs.delete(job)
          job.run()
        }
      }
    },
  }
}
