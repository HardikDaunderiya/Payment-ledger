import {
  ApiError,
  type Account,
  type IssuerSettings,
  type LedgerEntry,
  type PayLedgerApi,
  type Payment,
  type PaymentDetail,
  type Result,
  type Stats,
} from './types'
import { hostedApi } from './env'
import { markWaking, trackSlow } from './slow'

const STARTING_STATUSES = [502, 503, 504]

/**
 * Talks to the Spring Boot API. In dev, Vite proxies /api and /actuator to :8081; on Vercel, its
 * rewrites (frontend/vercel.json) forward them to the Render service.
 */
export function createLiveApi(base = ''): PayLedgerApi {
  async function call<T>(method: string, path: string, body?: unknown, idempotencyKey?: string): Promise<Result<T>> {
    const headers = new Headers({ Accept: 'application/json' })
    if (body !== undefined) headers.set('Content-Type', 'application/json')
    if (idempotencyKey) headers.set('Idempotency-Key', idempotencyKey)
    let response: Response
    try {
      response = await trackSlow(
        fetch(`${base}/api/v1${path}`, {
          method,
          headers,
          body: body === undefined ? undefined : JSON.stringify(body),
        }),
      )
    } catch {
      if (hostedApi) markWaking(true)
      throw new ApiError(0, 'NETWORK', 'The PayLedger API did not answer')
    }
    if (hostedApi) markWaking(STARTING_STATUSES.includes(response.status))
    if (!response.ok) {
      let code = `HTTP_${response.status}`
      let message = response.statusText || 'Request failed'
      try {
        const json = await response.json()
        if (json?.error?.code) {
          code = json.error.code
          message = json.error.message
        }
      } catch {
        // not our JSON error contract (e.g. a proxy page); keep the HTTP status
      }
      throw new ApiError(response.status, code, message)
    }
    return { data: (await response.json()) as T, replayed: response.headers.get('Idempotent-Replayed') === 'true' }
  }

  const get = async <T>(path: string) => (await call<T>('GET', path)).data

  return {
    stats: () => get<Stats>('/stats'),
    listPayments: (limit = 50) => get<Payment[]>(`/payments?limit=${limit}`),
    getPayment: (id) => get<PaymentDetail>(`/payments/${id}`),
    authorize: (request, key) => call<Payment>('POST', '/payments/authorize', request, key),
    capture: (id, amountMinor, key) =>
      call<Payment>('POST', `/payments/${id}/capture`, amountMinor === undefined ? undefined : { amountMinor }, key),
    refund: (id, amountMinor, key) =>
      call<Payment>('POST', `/payments/${id}/refund`, amountMinor === undefined ? undefined : { amountMinor }, key),
    reverse: (id, key) => call<Payment>('POST', `/payments/${id}/reverse`, undefined, key),
    listAccounts: () => get<Account[]>('/accounts'),
    getAccount: (id) => get<Account>(`/accounts/${id}`),
    getLedger: async (id) => (await get<LedgerEntry[]>(`/accounts/${id}/ledger`)).reverse(),
    createAccount: async (request) => (await call<Account>('POST', '/accounts', request)).data,
    fund: async (id, amountMinor) => (await call<Account>('POST', `/accounts/${id}/fund`, { amountMinor })).data,
    getIssuer: () => get<IssuerSettings>('/demo/issuer'),
    updateIssuer: async (latencyMs, failureRate) =>
      (await call<IssuerSettings>('PUT', '/demo/issuer', { latencyMs, failureRate })).data,
    resetBreaker: async () => (await call<IssuerSettings>('POST', '/demo/issuer/breaker/reset')).data,
    settlementCounters: async () => {
      let response: Response
      try {
        response = await trackSlow(fetch(`${base}/actuator/prometheus`))
      } catch {
        if (hostedApi) markWaking(true)
        throw new ApiError(0, 'NETWORK', 'The PayLedger API did not answer')
      }
      if (hostedApi) markWaking(STARTING_STATUSES.includes(response.status))
      // A 502 page from a waking host would otherwise read as all-zero counters.
      if (!response.ok) throw new ApiError(response.status, `HTTP_${response.status}`, response.statusText)
      const text = await response.text()
      const count = (result: string) => {
        const line = text.split('\n').find((l) => l.startsWith(`payledger_settlement_total{result="${result}"`))
        return line ? Number(line.trim().split(/\s+/).pop()) : 0
      }
      return { settled: count('settled'), deferred: count('deferred'), failed: count('failed'), deadLettered: count('dlq') }
    },
  }
}
