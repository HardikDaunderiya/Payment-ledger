import { describe, expect, it } from 'vitest'
import { ApiError } from '../api/types'
import { describeError } from './errors'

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

  it('apologises only when the product is at fault', () => {
    expect(describeError(new ApiError(0, 'NETWORK', 'x')).title).toBe('Sorry, PayLedger is not reachable')
    expect(describeError(new ApiError(422, 'INSUFFICIENT_FUNDS', 'x')).title).not.toMatch(/sorry/i)
  })
})
