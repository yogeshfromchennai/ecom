# UI/UX design: REQ-003 KAN-12: Angular login, register and logout UI

<!-- Format: short. Keep this document under 700 words. Refer to other documents by ID (AC-3, BR-2, Q4, a file path) instead of copying them. A section that does not apply gets one line: "n/a: <reason>". Prefer tables and one-line bullets to prose. Ask only questions that block approval or change scope. -->

## Screens and navigation
| Screen | Route | Arrive from | Leave to |
| --- | --- | --- | --- |
| Shop (existing look) | `/` | direct, logout (D3), "Back to shop", successful login or register | `/login`, `/register` |
| Login | `/login?returnUrl=` | header Log in, "Add to cart" or panel link when logged out, 401 (AC-14) | return target or `/` (AC-17), `/register`, `/` |
| Register | `/register` | header Sign up, Login link | `/` (AC-1), `/login` (AC-7) |

Navigation flow: spec section 4 diagram. Logged in, `/login` and `/register` redirect to `/` (AC-18). Header shows username (lower-cased, BR-2) and Logout, or Log in and Sign up.

## Wireframes
```
Shop, logged out                              Shop, logged in
+--------------------------------------------+ +--------------------------------------------+
| ShopKube  meta text      [Log in] [Sign up]| | ShopKube  meta text      alice  [Logout]   |
+--------------------------------------------+ +--------------------------------------------+
| [card][card][card]      | Your cart        | | [card][card][card]      | Your cart        |
| [Add to cart]           |  Log in to see   | | [Add to cart]           |  items, Total    |
|                         |  your cart (link)| |                         |  [Checkout] msg  |
|                         | Your orders      | |                         | Your orders      |
|                         |  Log in to see.. | |                         |  rows / No orders|
+--------------------------------------------+ +--------------------------------------------+

Login / Register (centred card, max 380px)
+------------------------------+
| Log in  (h2: Create account) |
| [! error summary, role=alert]|
| Username                     |
| [alice____________]          |
|  field error text            |
| Password                     |
| [**********] [Show]          |
|  field error text            |
| [ Log in ]  (Create account) |
| New here? Sign up            |
| Back to shop                 |
+------------------------------+
```
Server message appears above the fields; field messages sit under their input.

## States
| Screen | Empty | Loading | Error | Success |
| --- | --- | --- | --- | --- |
| Login | blank form; after AC-14 or AC-7 a notice line above | button disabled, label "Logging in...", fields kept (AC-19) | API `error` text above form (AC-3, AC-6); username kept, password cleared; focus to summary | redirect to target |
| Register | blank form | button disabled, "Creating account..." | field messages; API 400/409 text above form (AC-5); login fallback goes to `/login` (AC-7) | auto login, `/`, empty cart |
| Shop cart/orders, logged out | link "Log in to see your cart." / "...your orders." (AC-8) | n/a: no request is sent | n/a | n/a |
| Shop cart/orders, logged in | "Cart is empty." / "No orders yet." | keep previous panel content, no flicker; late responses dropped (AC-16) | existing `.msg.err` with `error` text, still logged in (AC-20) | existing `.msg.ok` |
| Shop products | n/a: unchanged | unchanged | unchanged | unchanged |

No-permission: n/a: no role-specific screens; access is by login only (BR-1). Session ended by 401: login notice "Your session has expired. Please log in again." (AC-14). Notices use `role="status"`, errors `role="alert"`.

## Validation and messages
Validate on blur and on submit; clear a message when the field becomes valid. Rules from REQ-001 BR-1, BR-2 (BR-6); texts from spec section 4.

| Field / action | Rule | Message |
| --- | --- | --- |
| Login username, password | required only | `Username is required` / `Password is required` |
| Register username | 3-32 chars, letters, digits, `. _ -` | `Username must be 3-32 characters: letters, digits, . _ -` |
| Register password | 8-72 chars, a letter and a digit | `Password must be 8-72 characters and contain a letter and a digit` |
| Login 401 | AC-3 | `Invalid username or password` |
| Register 400/409, 429, 503 | AC-5, AC-6 | API `error` text |
| No response, other | AC-6 | `Backend error (<status>)` |
| Registered, login failed | AC-7 | `Account created. Please log in.` |
| Add to cart, logged out | AC-9 | none; goes to `/login` |

## Responsive, accessibility and localisation
- Breakpoints: existing 800px (shop to one column); auth card fluid from 360px, no horizontal scroll; header wraps (username truncates with ellipsis, full name in `title`); buttons at least 44px tall on touch (target size 2.5.8).
- Accessibility (WCAG 2.2 AA):
  - Semantic `<form>`, `<label for>` on each input, `<h1>` is ShopKube, `<h2>` per screen; Enter submits.
  - `autocomplete`: `username`, `current-password` (login), `new-password` (register); paste allowed.
  - Errors: `aria-invalid`, `aria-describedby` to the message; on failed submit focus the first invalid field, or the server error summary. After route change focus the `<h2>`; announce route titles.
  - Visible focus ring (2px accent outline, 3:1) on inputs, buttons, links; tab order follows reading order; header Logout reachable first; no keyboard traps.
  - Show/Hide password is a real button with `aria-pressed`; password hidden by default.
  - Logout and "Add to cart" outcomes announced via the existing message area (`aria-live="polite"`).
  - No information by colour alone: errors carry text, not only red.
  - Disabled submit while pending uses `aria-disabled` plus text label change so the state is announced.
  - No motion beyond the existing UI.
- Localisation: English only; currency pipe and `createdAt` as today; no new dates or numbers. Usernames shown lower-cased.

## Design system
- Reuse: tokens in `frontend/src/styles.css`, `.card` for the auth card, primary `button`, `.link` button style, `.msg.ok/.err`, `.meta`, header layout (replace `.user` label with username text and buttons).
- New (small, local, not a library): `AuthFormFieldComponent` is not needed; use shared CSS classes `.field`, `.field-error`, `.notice` in `styles.css` for the two auth forms. Header link-buttons reuse `button` styling via `routerLink` anchors.
- Contrast risks to fix in these new styles: input border `--line` (#e5e7eb) is below 3:1 on white, so inputs use a darker border (about #6b7280); `--muted` text on `--bg` is near 4.5:1, so use `--ink` for field hints; white on `--accent` (#2f6fed) is about 4.5:1, check at build.
