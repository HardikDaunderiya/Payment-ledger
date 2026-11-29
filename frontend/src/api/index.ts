import { createLiveApi } from './live'
import { createMockApi } from './mock'
import type { PayLedgerApi } from './types'

/**
 * `--mode mock` (local prototype) and `--mode prototype` (the published build) run against the
 * in-browser mock; everything else hits the real API.
 */
export const apiMode: 'mock' | 'live' =
  import.meta.env.MODE === 'mock' || import.meta.env.MODE === 'prototype' ? 'mock' : 'live'

/** The published prototype runs in a sandboxed frame that only passes a plain #name, so it routes in memory. */
export const routesInMemory = import.meta.env.MODE === 'prototype'

export const api: PayLedgerApi = apiMode === 'mock' ? createMockApi() : createLiveApi()
