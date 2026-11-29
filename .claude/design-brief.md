# PayLedger console — brief

Product, audience, job: a web console for the PayLedger payments backend. It is shown to engineers
and interviewers to demonstrate the backend's guarantees, and used by its owner to drive the demo.
Its job is to make money movement and those guarantees visible in a few clicks: the books always
balance, a retried request never charges twice, concurrent requests never overspend, settlement
survives a failing issuer.

Style: `.claude/design.md` (Settings, Tokens, Signature traits). Build in code, desktop-first, down to 375 px.

## Screens and what each must contain (Completeness counts against this list)

1. **Overview** (`/`)
   - Ledger equation hero from `GET /api/v1/stats` `balanceByKind`: Money in (EXTERNAL_CLEARING), Available (USER_AVAILABLE), Held (USER_HELD), Merchants (MERCHANT), "= ₹0.00" slab; plus "N transactions out of balance" (expected 0).
   - Figures: captured volume, refunded volume, payments by status (settled, pending settlement, authorized, captured).
   - Recent payments (8 rows) linking to detail; empty state with "Create payment".
   - Issuer and breaker status.
2. **Payments** (`/payments`)
   - Table: payment id (short, copy), status, amount, captured, refunded, created. Row opens detail.
   - "New payment" side sheet: user (combobox, shows available), merchant (combobox), amount in rupees, currency INR as text, idempotency key (generated, visible, copy, "New key"). Submit "Authorize payment".
   - Success step in the sheet: payment id, status, key; "Open payment" (primary) and "Send again with same key" (secondary) which shows the replay result (same payment id, `Idempotent-Replayed: true`, balance unchanged).
   - Error placement per the rules (INSUFFICIENT_FUNDS at the amount field, IDEMPOTENCY_CONFLICT at the key).
3. **Payment detail** (`/payments/:id`)
   - Big amount, status badge, id with copy; captured / refunded amounts.
   - Stepper oldest → newest: Authorized → Captured → Settled, with branches Reversed / Refunded / Pending settlement.
   - Actions: next step is the only primary (Capture when Authorized; Refund once captured). Capture and Refund default to the full amount, "Partial amount" one step away. Reverse is tertiary, separated, and confirms in a modal stating the amount; Refund also confirms.
   - Postings: one flow rail per step (AUTHORIZE, CAPTURE, REVERSE, REFUND) with Dr/Cr amounts and a "Balanced" check.
   - Live polling while settlement is in flight (status CAPTURED), stops on a final state.
4. **Accounts** (`/accounts`, `/accounts/:id`)
   - Table: users (owner, available, held), merchants (balance), system account (money in). "Fund" on user rows.
   - "Create account" side sheet: type (User / Merchant radios), owner reference, currency INR as text.
   - Fund side sheet: amount in rupees, prefilled account.
   - Account detail: balances, ledger entries table (Dr / Cr columns, transaction, time), newest first.
5. **Resilience lab** (`/lab`)
   - Issuer: failure rate (0–100 %, typed number + slider + presets), latency (ms, typed), one "Update issuer" action; breaker state (word + shape, not colour alone) and "Reset breaker".
   - Race: starting balance, number of authorizations, amount each; "Fire N authorizations"; live progress "13 of 20 returned"; result grid (each attempt: authorized / refused), counts, and the proof line "Held ₹X = N × ₹Y, available ₹0.00".
   - Test capture: "Capture a test payment" under the current issuer settings, showing its status live (Settled / Pending settlement / dead-lettered).

Global: left navigation (Overview, Payments, Accounts, Resilience lab), one active item marked by more than colour; issuer breaker state always visible; a "Live updates" switch that pauses all polling (B8).

## Rules in force

Digest of the design-screens UX rules applied to these screens. R = verify by reading values; L = verify on the render; BLOCKING = the screen does not ship with it.

### Blocking
B1. Every slow button has a loading state: same size and place, not pressable (Authorize payment, Send again with same key, Capture, Refund, Reverse, Fund, Create account, Update issuer, Reset breaker, Fire N authorizations, Capture a test payment). R
B2. The screen never shows a state the backend rejected; any optimistic change reverts with a message; polled status shows what the server holds. R
B3. Nothing shifts under the pointer: figures, badges, breaker state, race counts, polled status and error slots keep their size from first paint. R
B4. No amount is ever cut; no name is cut so far it can't be told from its neighbours. R
B5. No exit silently throws away a half-filled form (Esc, backdrop, close, Cancel all agree). R
B6. Nothing present at desktop is unreachable at 375 px. R
B7. Failure rate and latency can be set without dragging (typed number field). R
B8. Anything that updates by itself can be paused (the Live updates switch). R

### Copy and labels
- One-sentence strings end without a full stop; two or more sentences each end with one. R
- Lead with the point; active voice except statuses ("Payment captured"). No must / should / need to / have to. R
- One term per concept (see design.md Copy). API codes are secondary detail, never the message. R
- Errors start from the next move; titled errors: what happened in the title, what to do in the body. INSUFFICIENT_FUNDS "Not enough available balance" + fund or lower the amount; INVALID_STATE names the current state and the valid next action; IDEMPOTENCY_CONFLICT "This key was used for a different request" + new key; IDEMPOTENCY_IN_PROGRESS retry in a moment; CONCURRENT_MODIFICATION reload and retry; VALIDATION_FAILED at the field. "Sorry" only for network/5xx. Never blame the user. R
- Headings are noun phrases; sentence case everywhere. Placeholders use ink-muted. R
- Buttons are verb + object and read alone; never OK / Submit / Yes. One primary per region. Navigation names the place. One dismissal word: "Cancel". Dialog buttons name both outcomes; destructive is not the default style. R

### Forms
- Submit stays enabled on an empty form; on press each missing field gets an outline and its own message at the field. Validate on blur or submit, not per keystroke. R
- Disabled styling uses dedicated colours at opacity 1. R
- Amount: decimal keypad, rupees with ≤ 2 decimals, converted to paise. Failure rate: integer 0–100 with "%". Latency: integer "ms". N: integer. R
- Never ask twice: capture prefilled with the authorized amount, refund with the refundable remainder, fund with the account in view; replay reuses the stored key. R
- The New payment sheet's success step sits in a container with min-height equal to the form's height. R

### Controls
- 1 option → plain text (currency INR); 2–6 → radios or segmented control (Full / Partial; User / Merchant); long lists → combobox you type into (user, merchant). R
- Lab issuer controls wait for one "Update issuer" (never a mix of instant and Apply). R
- Every id and key has a copy control 8 px after it, lowest tier, named ("Copy idempotency key"). R
- States for every control: default, hover, pressed, focus-visible, disabled, loading where slow. Gap between adjacent targets, especially Reverse vs Capture/Refund. Nothing means anything only on hover at 375 px. R/L

### Actions
- Reverse and Refund move money and can't be undone: confirm in a modal that states the amount. Fund, Reset breaker: no confirmation. R
- The race button states its count: "Fire 20 authorizations". R

### States and loading
- Each list has a "nothing yet" state: one sentence about what goes here and exactly one primary action. R
- Errors in place with cause and fix (e.g. a Capture INVALID_STATE error shows in the action panel with the current state). Toasts only for things needing no response. R
- Success state only where the result is otherwise invisible: new payment, race outcome. After capture/refund the stepper and postings are the confirmation. R
- Skeletons match the real layout, animated, first viewport only. No indicator under ~1 s; an indicator over 1 s; over 10 s progress plus a way out. Known totals show numbers ("13 of 20 returned"). R/L

### Content and tables
- Every amount shows ₹ and two decimals, en-IN grouping; decimals line up; tabular figures; numbers and their headers right-aligned, text left. R
- Dates as "28 Nov 2026, 14:32". IDs and keys truncate in the middle with the full value one step away (copy / title). R
- Debit and Credit are separate labelled columns (Dr / Cr), never colour alone. R
- Tables read without borders or fills (whitespace, no zebra); not stretched; one vertical scroll per screen; 375 px strategy recorded (cards for few columns, sideways scroll with a visible cut edge otherwise). Row click opens detail; copy sits outside the row target. R/L
- Stepper runs oldest → newest and never moves backward. Ledger tables newest first (stated). R

### Navigation, motion, responsive, spacing, accessibility
- Forms (New payment, Create account, Fund) go in a side sheet; confirmations are modals. Blocking panels close on outside click, Esc, close and Cancel; the page behind doesn't scroll. R
- Exactly one nav item active, marked by more than colour. `/payments/:id` and `/accounts/:id` work when opened directly. R
- Motion shows a relationship (sheet from its edge, stepper advances, new leg enters); small things tens of ms, sheets ~200 ms, enter ease-out / exit ease-in; every transition has a reduced-motion version. R/L
- Breakpoints where content fails; reflow, then stack in order of need (detail: stepper and primary action before postings; lab: controls before results). Content max width at wide screens. R
- 8-base spacing from design.md; 4 only icon-to-label. R
- Targets ≥ 40×40 (design.md). Contrast: text 4.5:1, non-text 3:1. Focus-visible on everything, visible on cobalt fills, never hidden under a sticky bar. Colour never the only signal (statuses, breaker, Dr/Cr, race outcomes, errors). Icon-only controls named. One h1 per screen, no skipped levels. R/L

### Principles (shape choices; not findings)
Hick (group >5 choices), Miller (split ≥7 items), Fitts (primary is the largest nearby; Reverse away from Capture/Refund), one accent per screen, serial position, proximity before boxes, progressive disclosure (full amount default, partial one step away), recognition over recall (pickers, visible key), peak-end (design the race result and payment success), goal gradient (stepper never moves back), labour illusion (polling shows real work, no fake delay), default bias (full capture, 0 % failure, N = 20), loss aversion (refund/reverse more careful), curse of knowledge (explain domain terms plainly).
