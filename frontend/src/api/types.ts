// Mirrors the Spring Boot API's JSON. Amounts are integer paise; times are epoch seconds.

export type TransactionStatus =
  | 'AUTHORIZED'
  | 'CAPTURED'
  | 'REVERSED'
  | 'REFUNDED'
  | 'SETTLED'
  | 'PENDING_SETTLEMENT'
  | 'FAILED'
export type TransactionType = 'FUND' | 'AUTHORIZE' | 'CAPTURE' | 'REFUND' | 'REVERSE'
export type AccountKind = 'USER_AVAILABLE' | 'USER_HELD' | 'MERCHANT' | 'EXTERNAL_CLEARING'
export type Direction = 'DEBIT' | 'CREDIT'
export type BreakerState = 'CLOSED' | 'OPEN' | 'HALF_OPEN' | 'DISABLED' | 'METRICS_ONLY' | 'FORCED_OPEN'

export interface Payment {
  transactionId: string
  status: TransactionStatus
  payerAccountId: string
  payeeAccountId: string
  amountMinor: number
  capturedMinor: number
  refundedMinor: number
  currency: string
  createdAt: number
}

export interface Leg {
  accountId: string
  accountKind: AccountKind
  ownerRef: string | null
  direction: Direction
  amountMinor: number
}

export interface Step {
  transactionId: string
  type: TransactionType
  status: TransactionStatus
  amountMinor: number
  createdAt: number
  legs: Leg[]
}

export interface PaymentDetail {
  payment: Payment
  steps: Step[]
}

export interface Account {
  id: string
  ownerRef: string | null
  kind: AccountKind
  currency: string
  status: string
  /** Single accounts (merchant, clearing). */
  balanceMinor?: number
  /** Users only. */
  available?: number
  held?: number
  heldAccountId?: string
}

export interface LedgerEntry {
  id: string
  transactionId: string
  accountId: string
  direction: Direction
  amountMinor: number
  createdAt: number
}

export interface Stats {
  paymentsByStatus: Record<TransactionStatus, number>
  capturedVolumeMinor: number
  refundedVolumeMinor: number
  systemBalanceMinor: number
  balanceByKind: Record<AccountKind, number>
  unbalancedTransactions: number
}

export interface IssuerSettings {
  latencyMs: number
  failureRate: number
  breakerState: BreakerState
}

/** Settlement outcomes counted since the backend started. */
export interface SettlementCounters {
  settled: number
  deferred: number
  failed: number
  deadLettered: number
}

export interface AuthorizeRequest {
  payerAccountId: string
  payeeAccountId: string
  amountMinor: number
  currency: string
}

export interface CreateAccountRequest {
  ownerRef: string
  kind: 'USER_AVAILABLE' | 'MERCHANT'
  currency: string
}

/** A money call's result; `replayed` is true when the API returned a stored response for a reused key. */
export interface Result<T> {
  data: T
  replayed: boolean
}

export type ErrorCode =
  | 'INSUFFICIENT_FUNDS'
  | 'ACCOUNT_NOT_FOUND'
  | 'TRANSACTION_NOT_FOUND'
  | 'CURRENCY_MISMATCH'
  | 'IDEMPOTENCY_CONFLICT'
  | 'IDEMPOTENCY_IN_PROGRESS'
  | 'INVALID_STATE'
  | 'CONCURRENT_MODIFICATION'
  | 'VALIDATION_FAILED'
  | 'ACCOUNT_ALREADY_EXISTS'
  | 'NOT_FOUND'
  | 'INTERNAL_ERROR'
  | 'NETWORK'
  | string

export class ApiError extends Error {
  readonly status: number
  readonly code: ErrorCode

  constructor(status: number, code: ErrorCode, message: string) {
    super(message)
    this.name = 'ApiError'
    this.status = status
    this.code = code
  }
}

export interface PayLedgerApi {
  stats(): Promise<Stats>
  listPayments(limit?: number): Promise<Payment[]>
  getPayment(id: string): Promise<PaymentDetail>
  authorize(request: AuthorizeRequest, idempotencyKey: string): Promise<Result<Payment>>
  /** `amountMinor` undefined captures the full authorized amount. */
  capture(id: string, amountMinor: number | undefined, idempotencyKey: string): Promise<Result<Payment>>
  /** `amountMinor` undefined refunds everything captured. */
  refund(id: string, amountMinor: number | undefined, idempotencyKey: string): Promise<Result<Payment>>
  reverse(id: string, idempotencyKey: string): Promise<Result<Payment>>
  listAccounts(): Promise<Account[]>
  getAccount(id: string): Promise<Account>
  /** Newest first. */
  getLedger(accountId: string): Promise<LedgerEntry[]>
  createAccount(request: CreateAccountRequest): Promise<Account>
  fund(accountId: string, amountMinor: number): Promise<Account>
  getIssuer(): Promise<IssuerSettings>
  updateIssuer(latencyMs: number, failureRate: number): Promise<IssuerSettings>
  resetBreaker(): Promise<IssuerSettings>
  settlementCounters(): Promise<SettlementCounters>
}
