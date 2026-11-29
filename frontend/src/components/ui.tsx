import {
  useEffect,
  useId,
  useRef,
  useState,
  type ButtonHTMLAttributes,
  type InputHTMLAttributes,
  type ReactNode,
} from 'react'
import type { BreakerState, TransactionStatus } from '../api/types'
import { formatInr, shortId } from '../lib/money'
import type { ErrorCopy } from '../lib/errors'

// ---------- Button ----------

type Variant = 'primary' | 'secondary' | 'tertiary' | 'danger'

export function Button({
  variant = 'secondary',
  size,
  loading = false,
  className,
  onClick,
  children,
  ...rest
}: ButtonHTMLAttributes<HTMLButtonElement> & { variant?: Variant; size?: 'large'; loading?: boolean }) {
  return (
    <button
      type="button"
      {...rest}
      className={['btn', `btn--${variant}`, size && `btn--${size}`, loading && 'is-loading', className]
        .filter(Boolean)
        .join(' ')}
      aria-busy={loading || undefined}
      aria-disabled={loading || undefined}
      onClick={(event) => {
        if (loading) {
          event.preventDefault()
          return
        }
        onClick?.(event)
      }}
    >
      <span className="btn__label">{children}</span>
      {loading && <span className="btn__spinner" aria-hidden="true" />}
    </button>
  )
}

// ---------- Money ----------

export function Money({ paise, size }: { paise: number; size?: 'hero' | 'large' | 'figure' }) {
  return <span className={size ? `money money--${size}` : 'money'}>{formatInr(paise)}</span>
}

// ---------- Ids with copy ----------

export function CopyButton({ value, label }: { value: string; label: string }) {
  const [copied, setCopied] = useState(false)
  useEffect(() => {
    if (!copied) return
    const t = setTimeout(() => setCopied(false), 1500)
    return () => clearTimeout(t)
  }, [copied])
  return (
    <button
      type="button"
      className="icon-btn"
      aria-label={copied ? `${label}: copied` : label}
      title={copied ? 'Copied' : label}
      data-copied={copied}
      onClick={async (event) => {
        event.stopPropagation()
        try {
          await navigator.clipboard.writeText(value)
          setCopied(true)
        } catch {
          // clipboard blocked (e.g. insecure context); the full value stays in the title
        }
      }}
    >
      {copied ? <Glyph name="check" /> : <Glyph name="copy" />}
      <span className="sr-only" aria-live="polite">
        {copied ? 'Copied' : ''}
      </span>
    </button>
  )
}

export function IdText({ value, label, full = false }: { value: string; label: string; full?: boolean }) {
  return (
    <span className="id">
      <span title={value}>{full ? value : shortId(value)}</span>
      <CopyButton value={value} label={label} />
    </span>
  )
}

// ---------- glyphs (always next to a word; never the only signal) ----------

type GlyphName = 'copy' | 'check' | 'ring' | 'half' | 'clock' | 'undo' | 'cross' | 'close' | 'menu' | 'circuit' | 'circuit-open'

export function Glyph({ name, size = 16 }: { name: GlyphName; size?: number }) {
  const common = { width: size, height: size, viewBox: '0 0 16 16', fill: 'none', 'aria-hidden': true } as const
  const stroke = { stroke: 'currentColor', strokeWidth: 1.75, strokeLinecap: 'round', strokeLinejoin: 'round' } as const
  switch (name) {
    case 'copy':
      return (
        <svg {...common}>
          <rect x="5.5" y="5.5" width="8" height="8" rx="1.5" {...stroke} />
          <path d="M3.5 10.5h-.5a1 1 0 0 1-1-1V3a1 1 0 0 1 1-1h6.5a1 1 0 0 1 1 1v.5" {...stroke} />
        </svg>
      )
    case 'check':
      return (
        <svg {...common}>
          <path d="M3 8.5l3.2 3L13 4.5" {...stroke} strokeWidth={2} />
        </svg>
      )
    case 'ring':
      return (
        <svg {...common}>
          <circle cx="8" cy="8" r="5" {...stroke} />
        </svg>
      )
    case 'half':
      return (
        <svg {...common}>
          <circle cx="8" cy="8" r="5" {...stroke} />
          <path d="M8 3a5 5 0 0 1 0 10z" fill="currentColor" />
        </svg>
      )
    case 'clock':
      return (
        <svg {...common}>
          <circle cx="8" cy="8" r="5.5" {...stroke} strokeDasharray="2.4 1.6" />
          <path d="M8 5v3.2l2 1.3" {...stroke} />
        </svg>
      )
    case 'undo':
      return (
        <svg {...common}>
          <path d="M5.5 4L2.5 7l3 3" {...stroke} />
          <path d="M3 7h6.5a4 4 0 0 1 0 8H8" {...stroke} />
        </svg>
      )
    case 'cross':
      return (
        <svg {...common}>
          <path d="M4 4l8 8M12 4l-8 8" {...stroke} strokeWidth={2} />
        </svg>
      )
    case 'close':
      return (
        <svg {...common} width={20} height={20} viewBox="0 0 16 16">
          <path d="M4 4l8 8M12 4l-8 8" {...stroke} />
        </svg>
      )
    case 'menu':
      return (
        <svg {...common} width={20} height={20} viewBox="0 0 16 16">
          <path d="M2.5 4.5h11M2.5 8h11M2.5 11.5h11" {...stroke} />
        </svg>
      )
    case 'circuit':
      return (
        <svg {...common}>
          <circle cx="3" cy="8" r="1.8" fill="currentColor" />
          <circle cx="13" cy="8" r="1.8" fill="currentColor" />
          <path d="M4.5 8h7" {...stroke} strokeWidth={2} />
        </svg>
      )
    case 'circuit-open':
      return (
        <svg {...common}>
          <circle cx="3" cy="8" r="1.8" fill="currentColor" />
          <circle cx="13" cy="8" r="1.8" fill="currentColor" />
          <path d="M4.5 8l5.5-4" {...stroke} strokeWidth={2} />
        </svg>
      )
  }
}

// ---------- status ----------

const statusLook: Record<TransactionStatus, { label: string; tone: string; glyph: GlyphName }> = {
  AUTHORIZED: { label: 'Authorized', tone: 'ink', glyph: 'ring' },
  CAPTURED: { label: 'Captured', tone: 'ink', glyph: 'half' },
  SETTLED: { label: 'Settled', tone: 'settled', glyph: 'check' },
  PENDING_SETTLEMENT: { label: 'Pending settlement', tone: 'pending', glyph: 'clock' },
  REVERSED: { label: 'Reversed', tone: 'neutral', glyph: 'undo' },
  REFUNDED: { label: 'Refunded', tone: 'neutral', glyph: 'undo' },
  FAILED: { label: 'Failed', tone: 'failed', glyph: 'cross' },
}

export const statusLabel = (status: TransactionStatus) => statusLook[status].label

export function StatusBadge({ status }: { status: TransactionStatus }) {
  const look = statusLook[status]
  return (
    <span className={`badge badge--${look.tone}`}>
      <Glyph name={look.glyph} size={14} />
      {look.label}
    </span>
  )
}

const breakerLook: Partial<Record<BreakerState, { label: string; tone: string; glyph: GlyphName }>> = {
  CLOSED: { label: 'Breaker closed', tone: 'settled', glyph: 'circuit' },
  OPEN: { label: 'Breaker open', tone: 'failed', glyph: 'circuit-open' },
  HALF_OPEN: { label: 'Breaker half-open', tone: 'pending', glyph: 'circuit-open' },
}

export function BreakerBadge({ state }: { state: BreakerState | undefined }) {
  if (!state) return <span className="badge badge--neutral badge--breaker">Breaker unknown</span>
  const look = breakerLook[state] ?? { label: `Breaker ${state.toLowerCase()}`, tone: 'neutral', glyph: 'ring' as GlyphName }
  return (
    <span className={`badge badge--${look.tone} badge--breaker`}>
      <Glyph name={look.glyph} size={14} />
      {look.label}
    </span>
  )
}

// ---------- notices ----------

export function ErrorNotice({ error, action }: { error: ErrorCopy; action?: ReactNode }) {
  return (
    <div className="notice" role="alert">
      <div className="notice__row">
        <span className="notice__title">{error.title}</span>
        {action}
      </div>
      <span>{error.body}</span>
      <span className="meta">Code {error.code}</span>
    </div>
  )
}

export function Skeleton({ width, height = 16, style }: { width: number | string; height?: number; style?: React.CSSProperties }) {
  return <span className="skeleton" style={{ width, height, ...style }} aria-hidden="true" />
}

export function EmptyState({ text, action }: { text: string; action: ReactNode }) {
  return (
    <div className="empty">
      <p className="muted">{text}</p>
      {action}
    </div>
  )
}

// ---------- form controls ----------

export function Field({
  id,
  label,
  hint,
  error,
  children,
}: {
  id: string
  label: ReactNode
  hint?: string
  error?: string
  children: ReactNode
}) {
  return (
    <div className={error ? 'field has-error' : 'field'}>
      <label htmlFor={id}>{label}</label>
      {children}
      <p className="field__message" id={`${id}-message`}>
        {error ?? hint ?? ''}
      </p>
    </div>
  )
}

export function MoneyInput({
  id,
  invalid,
  ...rest
}: InputHTMLAttributes<HTMLInputElement> & { id: string; invalid?: boolean }) {
  const input = useRef<HTMLInputElement>(null)
  return (
    // A press anywhere in the 40 px box (the ₹ too) focuses the input; the field keeps its one <label>.
    <div
      className="money-input"
      onMouseDown={(event) => {
        if (event.target !== input.current) {
          event.preventDefault()
          input.current?.focus()
        }
      }}
    >
      <span className="money-input__symbol" aria-hidden="true">
        ₹
      </span>
      <input
        {...rest}
        ref={input}
        id={id}
        className="input"
        inputMode="decimal"
        autoComplete="off"
        aria-invalid={invalid || undefined}
        aria-describedby={`${id}-message`}
      />
    </div>
  )
}

export function Segmented<T extends string>({
  legend,
  value,
  options,
  onChange,
}: {
  legend: string
  value: T
  options: { value: T; label: string }[]
  onChange: (value: T) => void
}) {
  const name = useId()
  return (
    <fieldset className="field" style={{ border: 0, padding: 0, margin: 0 }}>
      <legend className="field__label" style={{ padding: 0, marginBottom: 8, fontWeight: 600 }}>
        {legend}
      </legend>
      <div className="segmented">
        {options.map((o) => (
          <label key={o.value}>
            <input type="radio" name={name} value={o.value} checked={value === o.value} onChange={() => onChange(o.value)} />
            {o.label}
          </label>
        ))}
      </div>
    </fieldset>
  )
}

export function Switch({ checked, onChange, label }: { checked: boolean; onChange: (v: boolean) => void; label: string }) {
  return (
    <button type="button" role="switch" aria-checked={checked} className="switch" onClick={() => onChange(!checked)}>
      <span className="switch__track" aria-hidden="true" />
      {label}
    </button>
  )
}

// ---------- combobox (type to filter; arrows, Enter, Esc) ----------

export interface ComboOption {
  value: string
  label: string
  detail?: string
}

export function Combobox({
  id,
  options,
  value,
  onChange,
  placeholder,
  invalid,
}: {
  id: string
  options: ComboOption[]
  value: string | null
  onChange: (value: string) => void
  placeholder?: string
  invalid?: boolean
}) {
  const selected = options.find((o) => o.value === value) ?? null
  const [query, setQuery] = useState(selected?.label ?? '')
  const [open, setOpen] = useState(false)
  const [active, setActive] = useState(0)
  const [up, setUp] = useState(false)
  const wrap = useRef<HTMLDivElement>(null)
  const listId = `${id}-list`

  useEffect(() => {
    setQuery(selected?.label ?? '')
  }, [selected?.label])

  const filtered = query && query !== selected?.label
    ? options.filter((o) => o.label.toLowerCase().includes(query.toLowerCase()))
    : options

  function openList() {
    const rect = wrap.current?.getBoundingClientRect()
    if (rect) setUp(window.innerHeight - rect.bottom < 280 && rect.top > 280)
    setOpen(true)
  }

  function choose(option: ComboOption) {
    onChange(option.value)
    setQuery(option.label)
    setOpen(false)
  }

  return (
    <div
      className="combobox"
      ref={wrap}
      onBlur={(e) => {
        if (!wrap.current?.contains(e.relatedTarget as Node)) {
          setOpen(false)
          setQuery(selected?.label ?? '')
        }
      }}
    >
      <input
        id={id}
        className="input"
        role="combobox"
        aria-expanded={open}
        aria-controls={listId}
        aria-autocomplete="list"
        aria-activedescendant={open && filtered[active] ? `${id}-opt-${active}` : undefined}
        aria-invalid={invalid || undefined}
        aria-describedby={`${id}-message`}
        autoComplete="off"
        placeholder={placeholder}
        value={query}
        onFocus={openList}
        onClick={openList}
        onChange={(e) => {
          setQuery(e.target.value)
          setActive(0)
          if (!open) openList()
        }}
        onKeyDown={(e) => {
          if (e.key === 'ArrowDown') {
            e.preventDefault()
            if (!open) openList()
            setActive((a) => Math.min(a + 1, filtered.length - 1))
          } else if (e.key === 'ArrowUp') {
            e.preventDefault()
            setActive((a) => Math.max(a - 1, 0))
          } else if (e.key === 'Enter' && open && filtered[active]) {
            e.preventDefault()
            choose(filtered[active])
          } else if (e.key === 'Escape' && open) {
            e.stopPropagation()
            setOpen(false)
          }
        }}
      />
      {open && (
        <ul className={up ? 'combobox__list is-up' : 'combobox__list'} id={listId} role="listbox">
          {filtered.length === 0 && <li className="combobox__empty">No match. Clear the text to see all.</li>}
          {filtered.map((o, i) => (
            <li
              key={o.value}
              id={`${id}-opt-${i}`}
              role="option"
              aria-selected={o.value === value}
              className={i === active ? 'combobox__option is-active' : 'combobox__option'}
              onMouseDown={(e) => {
                e.preventDefault()
                choose(o)
              }}
              onMouseEnter={() => setActive(i)}
            >
              <span>{o.label}</span>
              {o.detail && <span className="meta num">{o.detail}</span>}
            </li>
          ))}
        </ul>
      )}
    </div>
  )
}
