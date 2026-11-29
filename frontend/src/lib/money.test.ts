import { describe, expect, it } from 'vitest'
import { formatDate, formatInr, parseRupees, shortId } from './money'

describe('formatInr', () => {
  it('shows rupees with Indian digit grouping and two decimals', () => {
    expect(formatInr(10_000_000)).toBe('₹1,00,000.00')
    expect(formatInr(250_050)).toBe('₹2,500.50')
    expect(formatInr(5)).toBe('₹0.05')
    expect(formatInr(0)).toBe('₹0.00')
  })

  it('puts a true minus sign before the rupee sign', () => {
    expect(formatInr(-45_210_000)).toBe('−₹4,52,100.00')
  })
})

describe('parseRupees', () => {
  it('converts rupee input to integer paise without floating-point error', () => {
    expect(parseRupees('2500')).toEqual({ ok: true, paise: 250_000 })
    expect(parseRupees('0.29')).toEqual({ ok: true, paise: 29 })
    expect(parseRupees('19.9')).toEqual({ ok: true, paise: 1_990 })
    expect(parseRupees(' ₹1,00,000.05 ')).toEqual({ ok: true, paise: 10_000_005 })
  })

  it('rejects empty, zero, negative, non-numeric and over-precise input with a reason', () => {
    expect(parseRupees('')).toEqual({ ok: false, error: 'Enter an amount' })
    expect(parseRupees('0')).toEqual({ ok: false, error: 'Enter an amount above ₹0.00' })
    expect(parseRupees('-5')).toEqual({ ok: false, error: 'Enter an amount above ₹0.00' })
    expect(parseRupees('abc')).toEqual({ ok: false, error: 'Enter the amount in rupees, like 2500 or 2500.50' })
    expect(parseRupees('1.234')).toEqual({ ok: false, error: 'Use at most two digits after the decimal point' })
  })
})

describe('formatDate', () => {
  it('prints an unambiguous day, month name, year and 24-hour time', () => {
    const local = new Date(2026, 10, 28, 14, 32).getTime() / 1000
    expect(formatDate(local)).toBe('28 Nov 2026, 14:32')
  })
})

describe('shortId', () => {
  it('keeps the start and end of an id, cut in the middle', () => {
    expect(shortId('7f3a1c22-5b1e-4c8d-9a0f-1234abcd9b21')).toBe('7f3a1c…9b21')
  })
})
