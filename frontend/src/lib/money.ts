const grouping = new Intl.NumberFormat('en-IN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })

/** Paise → "₹1,00,000.00". Negative amounts use a true minus sign: "−₹4,52,100.00". */
export function formatInr(paise: number): string {
  const sign = paise < 0 ? '−' : ''
  return `${sign}₹${grouping.format(Math.abs(paise) / 100)}`
}

export type ParsedAmount = { ok: true; paise: number } | { ok: false; error: string }

/**
 * Rupee input → integer paise, parsed as text so 19.9 becomes exactly 1990 paise.
 * Accepts "2500", "2,500.50", "₹ 25.5"; rejects zero, negatives and more than two decimals.
 */
export function parseRupees(input: string): ParsedAmount {
  const cleaned = input.replace(/[₹,\s]/g, '')
  if (cleaned === '') return { ok: false, error: 'Enter an amount' }
  if (/^-/.test(cleaned)) return { ok: false, error: 'Enter an amount above ₹0.00' }
  const match = /^(\d*)(?:\.(\d*))?$/.exec(cleaned)
  if (!match || (match[1] === '' && (match[2] ?? '') === '')) {
    return { ok: false, error: 'Enter the amount in rupees, like 2500 or 2500.50' }
  }
  const fraction = match[2] ?? ''
  if (fraction.length > 2) return { ok: false, error: 'Use at most two digits after the decimal point' }
  const paise = Number(match[1] || '0') * 100 + Number(fraction.padEnd(2, '0'))
  if (paise <= 0) return { ok: false, error: 'Enter an amount above ₹0.00' }
  if (!Number.isSafeInteger(paise)) return { ok: false, error: 'Enter a smaller amount' }
  return { ok: true, paise }
}

/** Paise → the plain rupee string a form field is prefilled with: 250050 → "2500.50". */
export function toRupeeInput(paise: number): string {
  return (paise / 100).toFixed(2)
}

const dateFormat = new Intl.DateTimeFormat('en-GB', {
  day: 'numeric',
  month: 'short',
  year: 'numeric',
  hour: '2-digit',
  minute: '2-digit',
  hour12: false,
})

/** Epoch seconds → "28 Nov 2026, 14:32" in the viewer's time zone. */
export function formatDate(epochSeconds: number): string {
  return dateFormat.format(new Date(epochSeconds * 1000))
}

/** "7f3a1c22-…-1234abcd9b21" → "7f3a1c…9b21"; the full value stays one copy away. */
export function shortId(id: string): string {
  return id.length <= 12 ? id : `${id.slice(0, 6)}…${id.slice(-4)}`
}
