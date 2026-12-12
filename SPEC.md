# Budget Tracker: Specification

## 1. Goals
- Turn receipt and bank-transfer screenshots shared via WhatsApp into tracked expenses with minimal typing.
- Let the user tag transfers (which rarely say what they were for) with a description, category and tags.
- Show a spending and budget dashboard.
- 100% on-device: no backend, no accounts, no network access needed (the app has no INTERNET permission).
- Install straight from GitHub Releases on the phone.

**Non-goals:** Play Store distribution, bank API integration, multi-device sync, reading WhatsApp messages.

## 2. Ingestion
| Path | How | Filter |
|---|---|---|
| Share sheet | `ACTION_SEND` / `ACTION_SEND_MULTIPLE` for `image/*` on `MainActivity` | Always imported (user intent); single image opens editor |
| Gallery picker | Photo Picker from History screen | Same as share |
| WhatsApp Sent folder | SAF `ACTION_OPEN_DOCUMENT_TREE` on `Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/Sent` (the folder has `.nomedia`, so MediaStore can't see it). `WorkManager` periodic job (15 min) + scan on app resume + "Scan now" | Only images modified after a watermark; only imported if the parser says `looksFinancial` |
| Manual | "Add manually" button | — |

Each image is SHA-256 hashed (unique index → no duplicates), copied into `filesDir/receipts/<hash>.jpg`
so deleting it from WhatsApp doesn't break history, then OCR'd and parsed.

## 3. OCR & parsing (`domain/ReceiptParser.kt`, pure Kotlin, unit-tested)
- ML Kit Text Recognition v2, bundled Latin model.
- Lines are rebuilt into visual rows from bounding boxes so "Nominal ...... Rp 50.000" stays on one line.
- **Kind**: TRANSFER / RECEIPT / OTHER by keyword sets (Indonesian and English).
- **Amount**: every number token is scored: currency marker (+5), thousand grouping (+2), total keywords on the line or the label above it
  (`total, nominal, jumlah, amount, grand total…` +6), negative context (`subtotal, diskon, ppn, tunai, kembali, saldo, biaya admin…` −6),
  reference / account context (−5), long bare digit runs (−6), small values without currency (−3). Ties go to the larger value
  (so "Total incl. admin fee" beats "Nominal"). Accept if score ≥ 2.
- Separator logic: `45.000` → 45000, `45.000,00` → 45000, `1,250,000.00` → 1250000, `12.50` → 12.5.
- **Counterparty**: labelled fields (`Nama Penerima, Penerima, Nama Tujuan, Rekening Tujuan, Transfer ke, Kepada, To, Merchant…`),
  value inline or on the next lines, skipping account numbers and bare bank names. Receipts fall back to the first name-like header line.
- **Note**: `Berita, Keterangan, Catatan, Remark, Notes…` (an explicit `-` counts as empty).
- **Date**: `dd/mm/yyyy`, `yyyy-mm-dd`, `dd Mon yyyy` (Indonesian and English month names), `Mon dd, yyyy` + time. Falls back to the file timestamp, then to now.
- **Auto-category**: learned recipient rules first, then per-category keyword lists (editable in the app).
- **Needs review** if the amount or category is missing, or it's a transfer with no description and no learned rule.

## 4. Data (Room, `data/Database.kt`)
- `transactions`: amountCents (Long, value×100), currency, type (EXPENSE/INCOME), kind, merchant, description, categoryId, tags (csv),
  timestamp, imagePath, imageHash (unique), ocrText, source, needsReview, confidence, createdAt, updatedAt.
- `categories`: name, emoji, color, budgetCents, keywords, sortOrder (13 defaults seeded).
- `rules`: pattern (normalized merchant, unique) → categoryId + tags. Created via "Always use this category for X".
- DataStore: currency (default IDR), monthly budget, cycle start day (1–28), folder URI, auto-scan, scan watermark.

## 5. Screens
- **Overview**: period selector (cycle based on payday), spent vs budget bar, "N need tagging" banner, donut chart and per-category budget bars, daily bars, recent list.
- **Inbox**: needs-review items with screenshot thumbnails and what's missing.
- **History**: search (merchant, note, #tag, category), category filters, grouped by day; import screenshot / add manually.
- **Review & tag**: screenshot (tap to zoom), Spent/Received, amount, paid to, "What was this for?" (with suggestions from past transfers to the same person),
  category chips, tags (with suggestions), date, "remember for this recipient", raw OCR text.
- **Settings**: budget, cycle day, currency, categories and budgets, learned recipients, WhatsApp folder, background scan, CSV export, ZIP backup/restore, version and update link.

## 6. Release pipeline
`.github/workflows/release-apk.yml`: on push to `main` (or manually), run unit tests, build `assembleRelease` signed with the
`KEYSTORE_BASE64 / KEYSTORE_PASSWORD / KEY_ALIAS / KEY_PASSWORD` secrets, set `versionCode = run_number`, publish
`BudgetTracker-v1.0.<run>.apk` as the latest GitHub Release. Using the same key every time means updates install over the old version.

## 7. Future ideas
- Recurring transactions and monthly reports.
- Home-screen widget with remaining budget.
- Optional on-device LLM parsing for unusual receipt layouts.
