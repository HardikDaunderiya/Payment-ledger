import { apiMode } from './env'
import { createLiveApi } from './live'
import { createMockApi } from './mock'
import type { PayLedgerApi } from './types'

export { apiMode, hostedApi, routesInMemory } from './env'

export const api: PayLedgerApi = apiMode === 'mock' ? createMockApi() : createLiveApi()
