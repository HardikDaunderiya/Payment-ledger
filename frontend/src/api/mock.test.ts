import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { createMockApi } from './mock'
import { ApiError, type PayLedgerApi } from './types'

async function errorOf(promise: Promise<unknown>): Promise<ApiError> {
  try {
    await promise
  } catch (e) {
    return e as ApiError
  }
  throw new Error('expected the call to fail')
}

describe('mock PayLedger API', () => {
  let api: PayLedgerApi & { flush(): Promise<void> }
  let user: string
  let merchant: string

  beforeEach(async () => {
    vi.useFakeTimers()
    api = createMockApi({ seed: false, responseDelayMs: 0, random: () => 0.99 })
    user = (await api.createAccount({ ownerRef: 'asha', kind: 'USER_AVAILABLE', currency: 'INR' })).id
    merchant = (await api.createAccount({ ownerRef: 'shop', kind: 'MERCHANT', currency: 'INR' })).id
    await api.fund(user, 10_000)
  })

  afterEach(() => {
    vi.useRealTimers()
  })

  const authorize = (amountMinor: number, key: string) =>
    api.authorize({ payerAccountId: user, payeeAccountId: merchant, amountMinor, currency: 'INR' }, key)

  it('authorize moves the amount from available to held', async () => {
    const { data, replayed } = await authorize(2_500, 'k1')

    expect(data.status).toBe('AUTHORIZED')
    expect(replayed).toBe(false)
    expect(await api.getAccount(user)).toMatchObject({ available: 7_500, held: 2_500 })
  })

  it('a repeat with the same key returns the stored payment and moves nothing', async () => {
    const first = await authorize(2_500, 'k1')
    const replay = await authorize(2_500, 'k1')

    expect(replay.replayed).toBe(true)
    expect(replay.data).toEqual(first.data)
    expect(await api.getAccount(user)).toMatchObject({ available: 7_500, held: 2_500 })
  })

  it('the same key with a different request is a conflict', async () => {
    await authorize(2_500, 'k1')

    expect((await errorOf(authorize(9, 'k1'))).code).toBe('IDEMPOTENCY_CONFLICT')
  })

  it('overspending is refused, and the refusal is what the key replays', async () => {
    expect((await errorOf(authorize(10_001, 'k1'))).code).toBe('INSUFFICIENT_FUNDS')
    await api.fund(user, 100_000)
    expect((await errorOf(authorize(10_001, 'k1'))).code).toBe('INSUFFICIENT_FUNDS')
  })

  it('a capture settles asynchronously', async () => {
    const id = (await authorize(2_500, 'k1')).data.transactionId
    await api.capture(id, undefined, 'k2')
    expect((await api.getPayment(id)).payment.status).toBe('CAPTURED')

    await api.flush()

    expect((await api.getPayment(id)).payment.status).toBe('SETTLED')
    expect(await api.getAccount(merchant)).toMatchObject({ balanceMinor: 2_500 })
  })

  it('a partial capture releases the rest, and every posting balances', async () => {
    const id = (await authorize(3_000, 'k1')).data.transactionId
    await api.capture(id, 2_000, 'k2')

    const detail = await api.getPayment(id)

    expect(detail.steps.map((s) => s.type)).toEqual(['AUTHORIZE', 'CAPTURE', 'REVERSE'])
    for (const step of detail.steps) {
      const net = step.legs.reduce((sum, leg) => sum + (leg.direction === 'CREDIT' ? 1 : -1) * leg.amountMinor, 0)
      expect(net).toBe(0)
    }
    expect(await api.getAccount(user)).toMatchObject({ available: 8_000, held: 0 })
  })

  it('reverse after capture is an invalid state', async () => {
    const id = (await authorize(1_000, 'k1')).data.transactionId
    await api.capture(id, undefined, 'k2')

    expect((await errorOf(api.reverse(id, 'k3'))).code).toBe('INVALID_STATE')
  })

  it('a failing issuer dead-letters the first event, then the breaker opens and parks the next', async () => {
    await api.updateIssuer(0, 1)
    const first = (await authorize(1_000, 'k1')).data.transactionId
    await api.capture(first, undefined, 'k2')
    await api.flush()

    expect((await api.getPayment(first)).payment.status).toBe('CAPTURED')
    expect((await api.settlementCounters()).deadLettered).toBe(1)
    expect((await api.getIssuer()).breakerState).toBe('CLOSED')

    const second = (await authorize(1_000, 'k3')).data.transactionId
    await api.capture(second, undefined, 'k4')
    await api.flush()

    expect((await api.getPayment(second)).payment.status).toBe('PENDING_SETTLEMENT')
    expect((await api.getIssuer()).breakerState).toBe('OPEN')
    expect((await api.resetBreaker()).breakerState).toBe('CLOSED')
  })

  it('thirty parallel authorizations against a balance for ten: exactly ten succeed', async () => {
    const results = await Promise.allSettled(
      Array.from({ length: 30 }, (_, i) => authorize(1_000, `race-${i}`)),
    )

    expect(results.filter((r) => r.status === 'fulfilled')).toHaveLength(10)
    expect(await api.getAccount(user)).toMatchObject({ available: 0, held: 10_000 })
  })

  it('the books balance: balances by kind add up to zero', async () => {
    const id = (await authorize(4_000, 'k1')).data.transactionId
    await api.capture(id, undefined, 'k2')
    await api.refund(id, 1_000, 'k3')

    const stats = await api.stats()
    const sum = Object.values(stats.balanceByKind).reduce((a, b) => a + b, 0)

    expect(sum).toBe(0)
    expect(stats.systemBalanceMinor).toBe(0)
    expect(stats.balanceByKind.EXTERNAL_CLEARING).toBe(-10_000)
  })
})
