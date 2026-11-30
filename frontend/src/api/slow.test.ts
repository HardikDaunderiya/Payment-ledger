import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { anySlow, markWaking, trackSlow } from './slow'

describe('trackSlow', () => {
  beforeEach(() => {
    vi.useFakeTimers()
  })
  afterEach(() => {
    vi.useRealTimers()
  })

  it('counts a request as slow only after the threshold, until it settles', async () => {
    let finish!: (value: string) => void
    const request = trackSlow(new Promise<string>((resolve) => (finish = resolve)), 5000)

    await vi.advanceTimersByTimeAsync(4999)
    expect(anySlow()).toBe(false)
    await vi.advanceTimersByTimeAsync(1)
    expect(anySlow()).toBe(true)

    finish('ok')
    await expect(request).resolves.toBe('ok')
    expect(anySlow()).toBe(false)
  })

  it('reports a waking API until a request succeeds', () => {
    markWaking(true)
    expect(anySlow()).toBe(true)
    markWaking(false)
    expect(anySlow()).toBe(false)
  })

  it('never marks a quick request, and clears a slow one that fails', async () => {
    await trackSlow(Promise.resolve(1), 5000)
    await vi.advanceTimersByTimeAsync(10_000)
    expect(anySlow()).toBe(false)

    let fail!: (reason: Error) => void
    const request = trackSlow(new Promise<never>((_, reject) => (fail = reject)), 5000)
    await vi.advanceTimersByTimeAsync(5000)
    expect(anySlow()).toBe(true)
    fail(new Error('down'))
    await expect(request).rejects.toThrow('down')
    expect(anySlow()).toBe(false)
  })
})
