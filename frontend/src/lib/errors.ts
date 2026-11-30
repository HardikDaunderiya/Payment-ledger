import { hostedApi } from '../api/env'
import { ApiError, type TransactionStatus } from '../api/types'

export interface ErrorCopy {
  /** What happened. */
  title: string
  /** What to do next. */
  body: string
  /** The API code, shown as secondary detail. */
  code: string
}

const statusWords: Record<TransactionStatus, string> = {
  AUTHORIZED: 'authorized',
  CAPTURED: 'captured',
  SETTLED: 'settled',
  PENDING_SETTLEMENT: 'pending settlement',
  REVERSED: 'reversed',
  REFUNDED: 'refunded',
  FAILED: 'failed',
}

/** Statuses Vercel's proxy and Render answer with while the free instance is still starting. */
const STARTING_STATUSES = [502, 503, 504]

/** Whether an error means "the hosted API is still waking up" rather than a real failure. */
export function isStarting(error: unknown, hosted: boolean = hostedApi): boolean {
  return hosted && error instanceof ApiError && (error.code === 'NETWORK' || STARTING_STATUSES.includes(error.status))
}

/** Waking retries: every 5 s for 2 minutes, which covers Render's cold start and Vercel's 120 s proxy limit. */
const WAKING_RETRY_MS = 5000
const WAKING_RETRIES = 24

/** Query retry policy: keep polling a waking hosted API; otherwise retry once, as before. */
export function queryRetry(failureCount: number, error: unknown, hosted: boolean = hostedApi): boolean {
  return isStarting(error, hosted) ? failureCount < WAKING_RETRIES : failureCount < 1
}

export function queryRetryDelay(failureCount: number, error: unknown, hosted: boolean = hostedApi): number {
  return isStarting(error, hosted) ? WAKING_RETRY_MS : Math.min(1000 * 2 ** failureCount, 30_000)
}

/**
 * Copy for an error, written from the next move. `context.status` is the payment's status when
 * known; `context.hosted` says the API is the free hosted one (defaults to this build's setting).
 */
export function describeError(
  error: unknown,
  context: { status?: TransactionStatus; hosted?: boolean } = {},
): ErrorCopy {
  const e = error instanceof ApiError ? error : new ApiError(0, 'UNKNOWN', String(error))
  const copy = (title: string, body: string): ErrorCopy => ({ title, body, code: e.code })
  if (isStarting(e, context.hosted ?? hostedApi)) {
    return copy(
      'The API is still starting',
      'The free server sleeps when nobody uses it and can take a minute or two to wake. Try again in a moment.',
    )
  }
  switch (e.code) {
    case 'INSUFFICIENT_FUNDS':
      return copy('Not enough available balance', 'Fund the user or lower the amount')
    case 'INVALID_STATE':
      return copy(
        'This step no longer applies',
        context.status
          ? `This payment is ${statusWords[context.status]}. Reload to see what it can do next.`
          : 'The payment moved on. Reload to see what it can do next.',
      )
    case 'IDEMPOTENCY_CONFLICT':
      return copy('This key was used for a different request', 'Generate a new idempotency key and send again')
    case 'IDEMPOTENCY_IN_PROGRESS':
      return copy('The first request with this key is still running', 'Send again in a moment to get its result')
    case 'CONCURRENT_MODIFICATION':
      return copy('The payment changed while this was sent', 'Reload and try again')
    case 'CURRENCY_MISMATCH':
      return copy('The accounts use different currencies', 'Pick a user and merchant in the same currency')
    case 'ACCOUNT_ALREADY_EXISTS':
      return copy('That owner reference is taken', 'Use a different owner reference')
    case 'ACCOUNT_NOT_FOUND':
    case 'TRANSACTION_NOT_FOUND':
    case 'NOT_FOUND':
      return copy('Not found', 'It may belong to a different database. Go back to the list and pick again.')
    case 'VALIDATION_FAILED':
      return copy('Check the highlighted field', e.message)
    case 'NETWORK':
      return copy('Sorry, PayLedger is not reachable', 'Start the API on port 8081, then try again')
    default:
      return e.status >= 500
        ? copy('Sorry, something failed on the server', 'Try again. If it keeps failing, check the API log.')
        : copy('The request was refused', e.message)
  }
}

/**
 * Whether a failed money request used up its idempotency key, so the next attempt needs a new one.
 * The server stores a 4xx refusal under the key and replays it forever (and a changed request with
 * the same key is a conflict). It frees or keeps the key on network failures, 5xx, lost races and
 * a request still in flight: there, retrying with the same key is exactly what makes a retry safe.
 */
export function keyIsSpent(error: unknown): boolean {
  if (!(error instanceof ApiError)) return false
  if (error.status < 400 || error.status >= 500) return false
  return error.code !== 'CONCURRENT_MODIFICATION' && error.code !== 'IDEMPOTENCY_IN_PROGRESS'
}
