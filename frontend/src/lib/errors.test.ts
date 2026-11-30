import { describe, expect, it } from 'vitest'
import { ApiError } from '../api/types'
import { describeError, keyIsSpent, queryRetry, queryRetryDelay } from './errors'

describe('describeError', () => {
  it('starts from the next move for a business error', () => {
    expect(describeError(new ApiError(422, 'INSUFFICIENT_FUNDS', 'x'))).toEqual({
      title: 'Not enough available balance',
      body: 'Fund the user or lower the amount',
      code: 'INSUFFICIENT_FUNDS',
    })
  })

  it('names the current state for an invalid move', () => {
    expect(describeError(new ApiError(409, 'INVALID_STATE', 'x'), { status: 'REVERSED' }).body)
      .toBe('This payment is reversed. Reload to see what it can do next.')
  })

  it('explains a cold start on the hosted API instead of pointing at port 8081', () => {
    const starting = 'The API is still starting'
    expect(describeError(new ApiError(0, 'NETWORK', 'x'), { hosted: true }).title).toBe(starting)
    expect(describeError(new ApiError(502, 'HTTP_502', 'x'), { hosted: true }).title).toBe(starting)
    expect(describeError(new ApiError(504, 'HTTP_504', 'x'), { hosted: true }).title).toBe(starting)
    // A real server error and a business refusal keep their own copy.
    expect(describeError(new ApiError(500, 'INTERNAL_ERROR', 'x'), { hosted: true }).title).toMatch(/failed on the server/)
    expect(describeError(new ApiError(422, 'INSUFFICIENT_FUNDS', 'x'), { hosted: true }).title).toBe('Not enough available balance')
    // Local dev still says where the API should be running.
    expect(describeError(new ApiError(0, 'NETWORK', 'x'), { hosted: false }).body).toMatch(/port 8081/)
  })

  it('apologises only when the product is at fault', () => {
    expect(describeError(new ApiError(0, 'NETWORK', 'x')).title).toBe('Sorry, PayLedger is not reachable')
    expect(describeError(new ApiError(422, 'INSUFFICIENT_FUNDS', 'x')).title).not.toMatch(/sorry/i)
  })
})

describe('queryRetry', () => {
  it('keeps retrying a waking hosted API for two minutes, every 5 s', () => {
    const bad = new ApiError(502, 'HTTP_502', 'x')
    expect(queryRetry(0, bad, true)).toBe(true)
    expect(queryRetry(23, bad, true)).toBe(true)
    expect(queryRetry(24, bad, true)).toBe(false)
    expect(queryRetryDelay(3, bad, true)).toBe(5000)
    expect(queryRetry(5, new ApiError(0, 'NETWORK', 'x'), true)).toBe(true)
  })

  it('retries once otherwise: locally, and for real failures on the hosted API', () => {
    expect(queryRetry(0, new ApiError(502, 'HTTP_502', 'x'), false)).toBe(true)
    expect(queryRetry(1, new ApiError(502, 'HTTP_502', 'x'), false)).toBe(false)
    expect(queryRetry(1, new ApiError(500, 'INTERNAL_ERROR', 'x'), true)).toBe(false)
    expect(queryRetry(1, new ApiError(404, 'NOT_FOUND', 'x'), true)).toBe(false)
  })
})

describe('keyIsSpent', () => {
  it('spends the key on a refusal the server stored under it', () => {
    expect(keyIsSpent(new ApiError(422, 'INSUFFICIENT_FUNDS', 'x'))).toBe(true)
    expect(keyIsSpent(new ApiError(409, 'INVALID_STATE', 'x'))).toBe(true)
    expect(keyIsSpent(new ApiError(409, 'IDEMPOTENCY_CONFLICT', 'x'))).toBe(true)
  })

  it('keeps the key when retrying it is the safe move', () => {
    expect(keyIsSpent(new ApiError(0, 'NETWORK', 'x'))).toBe(false) // may have been processed: retry with the same key
    expect(keyIsSpent(new ApiError(500, 'INTERNAL_ERROR', 'x'))).toBe(false)
    expect(keyIsSpent(new ApiError(409, 'CONCURRENT_MODIFICATION', 'x'))).toBe(false)
    expect(keyIsSpent(new ApiError(409, 'IDEMPOTENCY_IN_PROGRESS', 'x'))).toBe(false)
  })
})
