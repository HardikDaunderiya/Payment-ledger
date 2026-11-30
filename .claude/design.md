# Design — PayLedger console

## Settings
Design system: no. Values below are the system; every padding, colour and size must be one of them.
References: none. Direction picked by the owner from three proposals: "C. Modern fintech" (light,
card-based, clean sans-serif, one strong accent, rounded surfaces, like Stripe or Mercury), degree
of character: "Loud". 2026-11-28.
Figma file: none. The owner chose "Skip Figma": the design is built straight in code
(`frontend/`), reviewed as a published clickable prototype, then wired to the live API.
Models: default from the skill.
Rules in force for every screen: `.claude/design-brief.md`.

### Tokens
Colour (one accent; status colours appear only inside status badges):
- paper `#F4F6FA` (page), surface `#FFFFFF`, line `#E2E6EE`, line-strong `#C9D0DC`
- ink `#101935` (text, deep navy), ink-muted `#56607A` (secondary text, placeholders), ink-faint `#8A93A8` (disabled text only)
- accent cobalt `#2B3BFF` (primary actions, flow rails, the balance slab, focus ring on light surfaces), accent-press `#1E2BD6`, accent-active `#1722B0` (pressed), accent-wash `#ECEEFF`, accent-wash-press `#DFE2FF`
- interaction and surface helpers: row-hover `#F8F9FF`, skeleton-hi `#F3F5F9`, backdrop `rgba(16,25,53,.36)`, scroll-shadow `rgba(16,25,53,.2)` (cut edge of a sideways-scrolling table), failed-hover `#8F1B12`, control-border `#7A849A` (3.75:1, form-control boundaries)
- on-accent `#FFFFFF` (text and marks on cobalt and other filled surfaces), on-accent-muted `rgba(255,255,255,.72)` (the "=" on the balance band)
- focus ring on cobalt fills: `#FFFFFF` inner + ink outer
- status: settled `#0B7A4B` on `#E2F5EB`; pending `#8A5A00` on `#FFF1D6`; failed `#B42318` on `#FDE8E7`; neutral (reversed, refunded) `#3E4A63` on `#EAEDF3`; authorized/captured use ink on accent-wash
- status colours appear only where they state a status or a consequence: badges, the "Balanced" check (settled green), the pending stepper dot (pending amber), and destructive confirmations (failed red on Refund / Reverse confirm buttons and the discard bar). Never as decoration or a second accent.
Type:
- display: Bricolage Grotesque (variable; money and headings at wght 750–800, wdth 75 for figures)
- interface: Schibsted Grotesk (400 / 500 / 600 / 700), tabular figures in every numeric cell
- scale (px): 13 meta · 15 body · 18 lead · 24 h2 · 36 h1 · 56 money-large · 88 hero; below 640 px: h1 30, money-large 44, hero 64; line-height 1.5 body, 1.15 headings, 1.0 figures
- tabular figures only where numbers line up in columns (amounts, numeric inputs); never on dates or text inputs
Spacing: 8-base scale 8 / 16 / 24 / 32 / 48 / 64; 4 only between an icon and its label.
Radius: panels 16, controls 10, badges and pills 999, the balance slab 20.
Elevation: panels are flat (1px line, no shadow). Only overlays (sheet, modal, combobox panel) get `0 16px 40px rgba(16,25,53,.18)`.
Formats: money `₹1,00,000.00` (en-IN grouping, always 2 decimals, ₹ always shown); dates `28 Nov 2026, 14:32` (24-hour).
Targets: minimum 40×40 px for every control (inline links exempt).
Copy: sentence case everywhere; terms are fixed: Idempotency key, Available, Held, Merchant, Reverse (never "void"), Refund, Capture, Settle.
Required fields: every field is required unless its label ends "(optional)".
Copy controls: an icon button 8 px after the ID or key it copies; visible on hover/focus with a pointer, always visible on touch.

## Signature traits
- Money is set large in Bricolage Grotesque, condensed and heavy. That density is the voice of the product, not a crowded layout.
- The flow rail: every ledger posting is drawn debit account → thick cobalt rail with the amount on it → credit account. Use it wherever a movement is shown.
- The Overview opens with the ledger equation (money in + available + held + merchants) in 4, 2 or 1 columns (never 3 and 1), then a full-width cobalt band "= ₹0.00" with the count of transactions out of balance. It replaces KPI tiles; don't add a tile row above it.
- Cobalt is the only accent. Loudness comes from scale, weight and the cobalt slabs, never from a second accent colour or gradients.
- Panels are flat with 1px lines; whitespace groups things before borders do. No shadow under panels.
- No all-caps labels, no eyebrow labels over headings, no middle-dot meta strings, no arrows appended to button text.

## Approved
| Screen | Where | Screenshot | Date |
|---|---|---|---|

## Rejected — do not suggest again

## In progress
All five screens built and wired (live API and mock). Design check round 1: FIX-FIRST (equation overflow, size-shifting slots, test capture ignoring pause, four missing brief items, key not rotated after a refusal); all fixed. Round 2: FIX-FIRST (Payments page overflow from the new Refunded column, progress panel height while polling, wrapping error message); fixed. Round 3: FIX-FIRST (race result collapsing when fired again at <= 480 px); fixed with a never-shrinking result area. Round 4: all round-3 fixes held; FIX-FIRST on an older issue (phone top bar stretched on short pages: shell rows now auto 1fr). Content side padding is 32 px below 1360 px so the full payments table fits at 1280. Round 5 (final, focused) running; on SHOW: merge PR #2, publish the prototype.
Rounds 5 and the polish PR #3 done; prototype republished 2026-11-29.
Deploy (2026-11-29, branch deploy-free-tier): hosted builds show a "Waking the API" toast once any request has waited 5 s (fixed bottom-right, 400 px max, info notice with the overlay shadow, role=status, pointer-events none, so it moves no content); hosted error copy for network/502/503/504 says the API is still starting. Measured at 1512 and 375: no layout shift, no horizontal overflow. Since 2026-11-30 it also shows while the hosted API answers 502/503/504 (Render's cold start), and queries retry every 5 s for 2 min instead of showing an error; verified with 15 s of fake 502s: toast, skeletons, no error notices, then data. Not yet through the independent design check.
Known, not changed: the stepper shows Authorized → Captured → Refunded after a refund, dropping Settled (settlement history isn't recorded); skeletons are simpler than the 375 px card layout.

## Project pitfalls
- The Bash tool's shell is zsh: `${var:+-H "x"}` does not split into two arguments. Use bash scripts with arrays for curl.
- The app on :8081 may be the Docker container (`payledger-app`), built from an older commit; rebuild it after backend changes.
- The Claude in Chrome extension disconnects after the machine sleeps; the Chrome DevTools MCP keeps working. The Chrome window is maximized and can't be resized: use DevTools `emulate` with a viewport (e.g. 375x812x1,mobile,touch) for narrow widths.
- Ports 5173 and 5174 are taken by other projects on this machine: the console uses 5180 (live) and 5199 (prototype).
