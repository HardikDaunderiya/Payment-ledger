import { afterEach, describe, expect, it, vi } from 'vitest'
import { createLiveApi } from './live'
import { ApiError } from './types'

function respond(status: number, body: unknown, headers: Record<string, string> = {}) {
  return vi.fn().mockResolvedValue(
    new Response(typeof body === 'string' ? body : JSON.stringify(body), {
      status,
      headers: { 'Content-Type': 'application/json', ...headers },
    }),
  )
}

afterEach(() => vi.unstubAllGlobals())

describe('live API client', () => {
  it('sends the idempotency key and reports a replayed response', async () => {
    const fetchMock = respond(201, { transactionId: 'p1', status: 'AUTHORIZED' }, { 'Idempotent-Replayed': 'true' })
    vi.stubGlobal('fetch', fetchMock)

    const result = await createLiveApi().authorize(
      { payerAccountId: 'u', payeeAccountId: 'm', amountMinor: 100, currency: 'INR' }, 'key-1')

    expect(result.replayed).toBe(true)
    expect(result.data.transactionId).toBe('p1')
    const [url, init] = fetchMock.mock.calls[0]
    expect(url).toBe('/api/v1/payments/authorize')
    expect(new Headers(init.headers).get('Idempotency-Key')).toBe('key-1')
  })

  it('turns the API error body into an ApiError with its code and message', async () => {
    vi.stubGlobal('fetch', respond(422, { error: { code: 'INSUFFICIENT_FUNDS', message: 'balance would be -1' } }))

    const error = await createLiveApi().reverse('p1', 'k').catch((e) => e)

    expect(error).toBeInstanceOf(ApiError)
    expect(error).toMatchObject({ status: 422, code: 'INSUFFICIENT_FUNDS', message: 'balance would be -1' })
  })

  it('reports an unreachable API as a NETWORK error', async () => {
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new TypeError('Failed to fetch')))

    expect(await createLiveApi().stats().catch((e) => e)).toMatchObject({ status: 0, code: 'NETWORK' })
  })

  it('reads settlement counters from the Prometheus text', async () => {
    vi.stubGlobal('fetch', respond(200, [
      '# TYPE payledger_settlement_total counter',
      'payledger_settlement_total{result="settled"} 7.0',
      'payledger_settlement_total{result="dlq"} 2.0',
      'payledger_settlement_total{result="failed"} 6.0',
    ].join('\n')))

    expect(await createLiveApi().settlementCounters()).toEqual({ settled: 7, deferred: 0, failed: 6, deadLettered: 2 })
  })
})
