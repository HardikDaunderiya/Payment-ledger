import { useSyncExternalStore } from 'react'

/** How long a request runs before it counts as slow: well past a normal answer, well before a cold start ends. */
export const SLOW_AFTER_MS = 5000

let slowCount = 0
/** The hosted API answered as if it were still starting (502/503/504, or no answer at all). */
let waking = false
const listeners = new Set<() => void>()
const emit = () => listeners.forEach((listener) => listener())

const subscribe = (listener: () => void) => {
  listeners.add(listener)
  return () => {
    listeners.delete(listener)
  }
}

/** Whether the API looks asleep: a request has waited past SLOW_AFTER_MS, or it answered "starting". */
export const anySlow = () => slowCount > 0 || waking

/** Render answers 502 while a sleeping free instance boots; the next successful answer clears it. */
export function markWaking(isWaking: boolean) {
  if (waking === isWaking) return
  waking = isWaking
  emit()
}

/** Waits for `request`, counting it as slow from SLOW_AFTER_MS until it settles. */
export async function trackSlow<T>(request: Promise<T>, afterMs = SLOW_AFTER_MS): Promise<T> {
  let slow = false
  const timer = setTimeout(() => {
    slow = true
    slowCount += 1
    emit()
  }, afterMs)
  try {
    return await request
  } finally {
    clearTimeout(timer)
    if (slow) {
      slowCount -= 1
      emit()
    }
  }
}

/** Re-renders when requests become slow or stop being slow. */
export function useSlowRequests(): boolean {
  return useSyncExternalStore(subscribe, anySlow)
}
