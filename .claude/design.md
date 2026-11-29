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
- accent cobalt `#2B3BFF` (primary actions, flow rails, the balance slab, focus ring on light surfaces), accent-press `#1E2BD6`, accent-wash `#ECEEFF`
- focus ring on cobalt fills: `#FFFFFF` inner + ink outer
- status: settled `#0B7A4B` on `#E2F5EB`; pending `#8A5A00` on `#FFF1D6`; failed `#B42318` on `#FDE8E7`; neutral (reversed, refunded) `#3E4A63` on `#EAEDF3`; authorized/captured use ink on accent-wash
Type:
- display: Bricolage Grotesque (variable; money and headings at wght 750–800, wdth 75 for figures)
- interface: Schibsted Grotesk (400 / 500 / 600 / 700), tabular figures in every numeric cell
- scale (px): 13 meta · 15 body · 18 lead · 24 h2 · 36 h1 · 56 money-large · 88 hero; line-height 1.5 body, 1.15 headings, 1.0 figures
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
- The Overview opens with the ledger equation (money in + available + held + merchants) ending in a cobalt "= ₹0.00" slab. It replaces KPI tiles; don't add a tile row above it.
- Cobalt is the only accent. Loudness comes from scale, weight and the cobalt slabs, never from a second accent colour or gradients.
- Panels are flat with 1px lines; whitespace groups things before borders do. No shadow under panels.
- No all-caps labels, no eyebrow labels over headings, no middle-dot meta strings, no arrows appended to button text.

## Approved
| Screen | Where | Screenshot | Date |
|---|---|---|---|

## Rejected — do not suggest again

## In progress
Building all five screens in code (Overview, Payments + New payment, Payment detail, Accounts, Resilience lab), mock-backed prototype first, then the live API.

## Project pitfalls
- The Bash tool's shell is zsh: `${var:+-H "x"}` does not split into two arguments. Use bash scripts with arrays for curl.
- The app on :8081 may be the Docker container (`payledger-app`), built from an older commit; rebuild it after backend changes.
