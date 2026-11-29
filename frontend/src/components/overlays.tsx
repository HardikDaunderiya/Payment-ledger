import { useEffect, useId, useRef, useState, type KeyboardEvent, type ReactNode } from 'react'
import { createPortal } from 'react-dom'
import { Button, Glyph } from './ui'

const FOCUSABLE = 'button:not([disabled]), [href], input:not([disabled]), select, textarea, [tabindex]:not([tabindex="-1"])'

function trapTab(event: KeyboardEvent<HTMLElement>, container: HTMLElement | null) {
  if (event.key !== 'Tab' || !container) return
  const items = [...container.querySelectorAll<HTMLElement>(FOCUSABLE)].filter((el) => el.offsetParent !== null)
  if (items.length === 0) return
  const first = items[0]
  const last = items[items.length - 1]
  if (event.shiftKey && document.activeElement === first) {
    event.preventDefault()
    last.focus()
  } else if (!event.shiftKey && document.activeElement === last) {
    event.preventDefault()
    first.focus()
  }
}

// The control a pointer last pressed. A click doesn't always move focus (Safari, synthesized clicks),
// so this is the fallback for "who opened this overlay" when focus is still on <body>.
let lastPressed: HTMLElement | null = null
if (typeof document !== 'undefined') {
  document.addEventListener(
    'pointerdown',
    (event) => {
      lastPressed = (event.target as Element | null)?.closest<HTMLElement>(FOCUSABLE) ?? null
    },
    true,
  )
}

/** Esc closes the overlay wherever focus is, not only when focus is inside the panel. */
function useEscape(open: boolean, onEscape: () => void) {
  const handler = useRef(onEscape)
  handler.current = onEscape
  useEffect(() => {
    if (!open) return
    const listener = (event: globalThis.KeyboardEvent) => {
      if (event.key === 'Escape') {
        event.preventDefault()
        handler.current()
      }
    }
    document.addEventListener('keydown', listener)
    return () => document.removeEventListener('keydown', listener)
  }, [open])
}

/** Locks page scroll and returns focus to the opener when the overlay goes away. */
function useOverlayLifecycle(open: boolean, panel: React.RefObject<HTMLElement | null>, initialFocus?: string) {
  useEffect(() => {
    if (!open) return
    const active = document.activeElement as HTMLElement | null
    const opener = active && active !== document.body ? active : lastPressed
    const previousOverflow = document.body.style.overflow
    document.body.style.overflow = 'hidden'
    const target = initialFocus
      ? panel.current?.querySelector<HTMLElement>(initialFocus)
      : panel.current?.querySelector<HTMLElement>('input, select, textarea') ?? panel.current?.querySelector<HTMLElement>(FOCUSABLE)
    target?.focus()
    return () => {
      document.body.style.overflow = previousOverflow
      opener?.focus?.()
    }
  }, [open, panel, initialFocus])
}

/**
 * Side sheet for forms. Every exit (Esc, backdrop, close button, a footer Cancel) goes through
 * `requestClose`: if the form is dirty it asks "Discard this form?" in place instead of losing input.
 */
export function Sheet({
  open,
  title,
  onClose,
  dirty = false,
  side = 'right',
  children,
  footer,
}: {
  open: boolean
  title: string
  onClose: () => void
  dirty?: boolean
  side?: 'right' | 'left'
  children: ReactNode
  footer?: (requestClose: () => void) => ReactNode
}) {
  const [closing, setClosing] = useState(false)
  const [confirmDiscard, setConfirmDiscard] = useState(false)
  const panel = useRef<HTMLDivElement>(null)
  const titleId = useId()
  useOverlayLifecycle(open, panel)
  useEscape(open, () => requestClose())

  function finishClose() {
    setClosing(true)
    setTimeout(() => {
      setClosing(false)
      setConfirmDiscard(false)
      onClose()
    }, 160)
  }

  function requestClose() {
    if (dirty && !confirmDiscard) setConfirmDiscard(true)
    else finishClose()
  }

  if (!open) return null
  return createPortal(
    <>
      <div className={closing ? 'backdrop is-closing' : 'backdrop'} onMouseDown={requestClose} />
      <div
        ref={panel}
        role="dialog"
        aria-modal="true"
        aria-labelledby={titleId}
        tabIndex={-1}
        className={['sheet', side === 'left' && 'sheet--left', closing && 'is-closing'].filter(Boolean).join(' ')}
        onKeyDown={(e) => trapTab(e, panel.current)}
      >
        <div className="sheet__head">
          <h2 id={titleId}>{title}</h2>
          <button type="button" className="icon-btn" aria-label={`Close ${title.toLowerCase()}`} onClick={requestClose}>
            <Glyph name="close" />
          </button>
        </div>
        <div className="sheet__body">{children}</div>
        {confirmDiscard ? (
          <div className="discard" role="alert">
            <span>
              <strong>Discard this form?</strong> What you entered will be lost.
            </span>
            <span style={{ display: 'flex', gap: 8 }}>
              <Button
                onClick={() => {
                  setConfirmDiscard(false)
                  // the bar's buttons are about to unmount; put focus back on the form
                  requestAnimationFrame(() =>
                    (panel.current?.querySelector<HTMLElement>('input, select, textarea') ?? panel.current)?.focus(),
                  )
                }}
              >
                Keep editing
              </Button>
              <Button variant="danger" onClick={finishClose}>
                Discard changes
              </Button>
            </span>
          </div>
        ) : (
          footer && <div className="sheet__foot">{footer(requestClose)}</div>
        )}
      </div>
    </>,
    document.body,
  )
}

/** Confirmation for money moves that can't be undone. Cancel is the default focus, never the destructive action. */
export function ConfirmModal({
  open,
  title,
  children,
  confirmLabel,
  onConfirm,
  onCancel,
  loading = false,
}: {
  open: boolean
  title: string
  children: ReactNode
  confirmLabel: string
  onConfirm: () => void
  onCancel: () => void
  loading?: boolean
}) {
  const panel = useRef<HTMLDivElement>(null)
  const titleId = useId()
  useOverlayLifecycle(open, panel, '[data-autofocus]')
  useEscape(open, () => {
    if (!loading) onCancel()
  })
  if (!open) return null
  return createPortal(
    <>
      <div className="backdrop" onMouseDown={() => !loading && onCancel()} />
      <div
        ref={panel}
        role="alertdialog"
        aria-modal="true"
        aria-labelledby={titleId}
        tabIndex={-1}
        className="modal"
        onKeyDown={(e) => trapTab(e, panel.current)}
      >
        <h2 id={titleId}>{title}</h2>
        <div style={{ display: 'grid', gap: 8 }}>{children}</div>
        <div className="modal__foot">
          <Button data-autofocus onClick={onCancel} disabled={loading}>
            Cancel
          </Button>
          <Button variant="danger" loading={loading} onClick={onConfirm}>
            {confirmLabel}
          </Button>
        </div>
      </div>
    </>,
    document.body,
  )
}
