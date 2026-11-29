/**
 * `--mode mock` (local prototype) and `--mode prototype` (the published build) run against the
 * in-browser mock; everything else hits the real API.
 */
export const apiMode: 'mock' | 'live' =
  import.meta.env.MODE === 'mock' || import.meta.env.MODE === 'prototype' ? 'mock' : 'live'

/** The published prototype runs in a sandboxed frame that only passes a plain #name, so it routes in memory. */
export const routesInMemory = import.meta.env.MODE === 'prototype'

/**
 * A production build on the real API: the console on Vercel in front of the free Render instance,
 * which sleeps after 15 minutes without traffic. Local dev talks to the API on :8081 instead.
 */
export const hostedApi = apiMode === 'live' && import.meta.env.PROD
