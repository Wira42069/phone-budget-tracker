# Phone Budget Tracker — Technical Specification (v2)

## 1. Product Overview & Design Principles

**Phone Budget Tracker** is a 100% offline, local-only, security-hardened native Android app (Kotlin + Jetpack Compose) for tracking personal spending and budgets from receipt and bank-app screenshots.

### Core Goals
- **Paste-first photo ingestion:** Copy a screenshot (e.g., a bank app transaction history list, e-wallet activity screen, or itemized receipt) and tap **Paste Photo** inside the app — zero storage permissions required.
- **Multi-transaction & detailed extraction:** A single pasted photo can contain **one receipt/transfer OR many transactions** (e.g., 5–15 rows in a bank history screenshot), including fees, dates, counterparties, and extra line details.
- **Accurate money classification:** Distinguish **Expenses**, **Fees** (linked to their parent payment when applicable), **Income**, and **Own-Account Transfers** (e.g., e-money/e-wallet top-ups) so moving money between your own accounts never double-counts as spending.
- **Fast tagging & editing for vague transfers:** Easily add a short description ("What was this for?"), category, and `#tags` to bank transfers whose screenshots don't state what was purchased — either immediately during batch review or later from the **Needs Tagging** inbox.
- **Spending & budget dashboard:** Track monthly/payday-cycle budgets, category breakdowns, daily spending trends, and searchable transaction history.
- **Zero-network & defense-in-depth security:** Data never leaves the phone. The app has **no `INTERNET` permission at the OS level**, encrypts the database and saved photos at rest with hardware-backed keys, locks behind biometrics/PIN, and blocks cloud auto-backup and screen capture.
- **Simple phone installation via GitHub Releases:** GitHub Actions builds a signed `.apk` (with an automated zero-network permission audit) and publishes it to GitHub Releases for one-tap sideloading on Android.

### Explicit Non-Goals
- No WhatsApp integration (no folder watcher, no chat bot, no notification listener).
- No cloud backend, user accounts, telemetry, crash reporting, analytics, or third-party AI APIs.
- No Google Play Store distribution or direct bank-account API linking.
- No multi-device cloud sync.

---

## 2. Core User Flows

### Flow A: Paste or Import a Photo
1. User takes a screenshot of a bank transaction list, transfer receipt, or store receipt and copies it (or keeps it in gallery).
2. User opens **Phone Budget Tracker** (unlocking via Biometric/PIN if locked) and taps **Paste Photo** (or **Pick Photo** via Android Photo Picker, or **Share → Budget Tracker** from another app).
3. The app immediately encrypts a copy of the image into app-private storage (`filesDir/receipts/<uuid>.enc`), optionally clears the system clipboard (if enabled in Settings), and runs on-device ML Kit OCR.
4. The **Batch Review & Tag** screen opens with all extracted candidate transactions.

### Flow B: Multi-Transaction Batch Review
Example bank-history screenshot containing 5–6 entries:
- `Dec 8` — Transfer `Rp25,000` + Admin fee `Rp2,500`
- `Dec 6` — QR Payment `Rp15,000` + E-money top-up `Rp50,000`
- `Dec 4` — Tokopedia payment `Rp19,490` + Fee `Rp1,000`

On the **Batch Review & Tag** screen:
- **Top pane (collapsible & pinch-to-zoom):** Displays the pasted screenshot decrypted in memory. Tapping any extracted row highlights its OCR bounding box on the photo so the user can visually verify amounts and details.
- **Mode toggle:** Automatically selects **Multi-Transaction List** vs. **Single Receipt / Transfer**, with a one-tap switch in case the auto-classifier guessed wrong.
- **Bottom pane (extracted rows):**
  - Each row has an include/exclude checkbox, parsed **Amount**, **Type** (`Expense`, `Fee`, `Income`, `Own Transfer`), **Date**, **Merchant / Counterparty**, **Extracted Details** (subtext/reference/line items), and inline fields for **Description ("What was this for?")**, **Category**, and **Tags**.
  - **Linked fees:** Detected fee rows (e.g., `Biaya Admin Rp2.500`) are visually linked to their adjacent transaction, with a toggle to keep as a separate linked `Fee` entry or fold into the parent total.
  - **Own-account transfer detection:** E-wallet/e-money top-ups (e.g., `Top Up e-Money Rp50.000`, `Isi Saldo GoPay/OVO/Dana`) are suggested as `Own Transfer` (excluded from budget spend totals by default so later e-wallet spending isn't double-counted).
  - **Overlap duplicate warning:** If an extracted row matches an already-saved transaction (same amount + date window + similar counterparty from an overlapping scrolling screenshot), it is unchecked by default with a **"Possible duplicate"** badge.
  - **Manual fixes:** Users can **merge** two accidentally split rows, **delete** false positives, or tap **+ Add Row** while viewing the screenshot.
  - **Save:** Tapping **Save Selected** commits all checked rows to the encrypted database. Any rows still missing a description or category are saved with `needsReview = true` and appear in the **Needs Tagging** inbox.

### Flow C: Tagging & Editing Bank Transfers
1. User opens the **Needs Tagging** inbox (badged with the count of unreviewed items) or taps any transaction in **History**.
2. The **Transaction Detail & Tag Editor** shows the zoomable source screenshot (highlighted to the transaction's region) alongside editable fields:
   - Type (`Expense` / `Fee` / `Income` / `Own Transfer`)
   - Amount & Date
   - Merchant / Counterparty
   - **Description ("What was this for?")** — with quick suggestion chips from past descriptions for the same recipient
   - **Category** chips + **Tags** (`#friends`, `#work`, `#reimbursable`, etc.)
   - **Remember for this recipient** toggle (saves a local auto-categorization rule)
   - Collapsible **Extracted Details / Raw OCR** section
3. Saving clears `needsReview = false` and immediately updates the Dashboard.

### Flow D: Dashboard & Budget Tracking
- **Cycle selector:** Supports calendar month or custom payday cycle (e.g., 25th to 24th).
- **Budget summary card:** Total spent (Expenses + Fees, excluding Own Transfers) vs. overall cycle budget, remaining amount, and pace indicator.
- **Needs Tagging banner:** Quick jump to untagged transfers (`"3 transfers need a description"`).
- **Category breakdown:** Donut/bar chart + per-category progress bars against optional per-category budgets.
- **Daily spending chart & top tags:** Visualizes spending spikes and tag totals.
- **History & search:** Filter by text (merchant, description, extracted details), `#tag`, category, type (`Expense` / `Fee` / `Income` / `Own Transfer`), or date range.

---

## 3. System Architecture (Native Android)

### Tech Stack
| Layer | Technology | Purpose |
|---|---|---|
| Language & UI | Kotlin + Jetpack Compose (Material 3) | Native UI, small APK, smooth gestures/zoom |
| Navigation | Navigation Compose | Single-activity navigation graph |
| DI | Hilt | Dependency injection |
| Database | Room + **SQLCipher for Android** (`net.zetetic:sqlcipher-android`) | AES-256 encrypted local SQLite database |
| Preferences | Jetpack DataStore (Preferences) + Tink/Keystore wrapper | Local settings & budget config |
| Security | Android Keystore (`AES-256-GCM`) + AndroidX `BiometricPrompt` | Hardware-backed keys, app lock, image encryption |
| OCR | Google ML Kit Text Recognition v2 (`com.google.mlkit:text-recognition`) | Bundled offline Latin OCR with 2D bounding boxes |
| Image Loading | Coil + Custom `EncryptedImageFetcher` | In-memory decryption & display (no disk cache) |

### Component Architecture
```mermaid
flowchart TD
    UI["Compose UI Layer\n(Lock, Dashboard, Paste/Batch Review, Inbox, History, Settings)"]
    VM["ViewModels\n(StateFlow + One-shot Events)"]

    subgraph Domain["Domain Layer (Pure Kotlin where possible)"]
        Ingest["ImageIngestManager\n(Clipboard / Photo Picker / Share Intent)"]
        OCR["LayoutAwareOcrParser\n(ML Kit 2D Row Clustering, Fee Linker, Classifier)"]
        Dup["DuplicateDetector\n(Image SHA-256 + Soft Row Matching)"]
        Cat["RuleBasedCategorizer\n(Learned Rules + Keyword Profiles)"]
    end

    subgraph Security["Security Layer"]
        KS["KeystoreKeyManager\n(Hardware-backed Master Key)"]
        ImgEnc["EncryptedImageStore\n(AES-256-GCM filesDir/receipts/*.enc)"]
        Lock["AppLockManager\n(BiometricPrompt + Inactivity Timeout)"]
    end

    subgraph Data["Encrypted Local Data Layer"]
        DB["SQLCipher Room Database\n(SourceImage, Transaction, Category, Tag, AutoRule)"]
        Prefs["Local Preferences\n(Budget, Cycle Day, Currency, Security Toggles)"]
    end

    UI --> VM
    UI --> Lock
    VM --> Ingest
    VM --> OCR
    VM --> Dup
    VM --> Cat
    VM --> DB
    VM --> Prefs
    Ingest --> ImgEnc
    ImgEnc --> KS
    DB --> KS
```

---

## 4. Privacy & Security Architecture (Defense-in-Depth)

Because this app stores sensitive banking screenshots and personal financial history, security and privacy are enforced at the OS, storage, UI, and CI levels.

### 4.1 OS-Level Zero-Network Enforcement
- **Manifest stripping:** The app MUST NOT hold network permissions. Because bundled ML Kit transitively includes Play Services/Firebase transport components that may declare `INTERNET`, `app/src/main/AndroidManifest.xml` MUST explicitly strip them:
  ```xml
  <uses-permission android:name="android.permission.INTERNET" tools:node="remove" />
  <uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" tools:node="remove" />
  <uses-permission android:name="android.permission.ACCESS_WIFI_STATE" tools:node="remove" />
  ```
- **Kernel guarantee:** Without `android.permission.INTERNET`, the Android OS kernel refuses any outbound socket (`EACCES`), guaranteeing zero telemetry, zero silent uploads, and zero exfiltration even if a third-party dependency attempts to phone home.
- **Automated CI permission gate:** The GitHub Actions build runs `apkanalyzer manifest permissions <apk>` and **fails the build** if `INTERNET`, `ACCESS_NETWORK_STATE`, `READ_EXTERNAL_STORAGE`, `WRITE_EXTERNAL_STORAGE`, `MANAGE_EXTERNAL_STORAGE`, or any unexpected permission appears in the final APK.

### 4.2 Encryption at Rest
- **Master key in Android Keystore:** A hardware-backed (TEE / StrongBox where available) AES-256-GCM master key (`KeyGenParameterSpec` with `PURPOSE_ENCRYPT | PURPOSE_DECRYPT`, `BLOCK_MODE_GCM`, `ENCRYPTION_PADDING_NONE`) is generated on first launch inside `AndroidKeyStore`.
- **Encrypted SQLite database (SQLCipher):**
  - On first launch, a cryptographically random 32-byte passphrase (`SecureRandom`) is generated, encrypted with the Keystore master key, and stored in app-private storage.
  - Room opens the database via SQLCipher's `SupportOpenHelperFactory`, encrypting all tables (transactions, amounts, descriptions, counterparties, OCR text, tags, rules) with AES-256.
  - The raw passphrase is held in a `ByteArray` only during open and zeroed (`Arrays.fill(passphrase, 0)`) immediately after.
- **Encrypted receipt photos (`EncryptedImageStore`):**
  - Pasted/picked images are **never** written to disk in plaintext.
  - Streams from `ContentResolver` are compressed/normalized in memory, hashed (SHA-256) for deduplication, and encrypted with **AES-256-GCM** (unique 12-byte random IV per file) before writing to `filesDir/receipts/<uuid>.enc`.
  - Viewing a photo uses a custom Coil `Fetcher` that decrypts the file **in memory only**, with `DiskCachePolicy.DISABLED` so decrypted bitmaps are never cached to disk.
  - Deleting a source image (or all transactions referencing it) securely deletes the `.enc` file.

### 4.3 App Access Control & Anti-Snooping
- **Biometric / Device Credential Lock (`BiometricPrompt`):**
  - Enabled by default (configurable in Settings: `Immediate`, `1 minute`, `5 minutes`, or `Off` if the user explicitly disables it).
  - Supports `BIOMETRIC_STRONG | DEVICE_CREDENTIAL` (fingerprint, face unlock, or phone PIN/pattern).
  - Locks automatically when the app moves to the background past the configured timeout.
- **Screen Capture & Recent Apps Protection (`FLAG_SECURE`):**
  - `WindowManager.LayoutParams.FLAG_SECURE` is set on `MainActivity` by default:
    - Blanks/hides financial data in the Android Recent Apps switcher.
    - Blocks screenshots and screen-recording malware.
  - Optional toggle in Settings (`Allow screenshots of this app`, off by default) for users who want to screenshot their own budget chart.
- **Tapjacking Defense:**
  - `filterTouchesWhenObscured = true` on root window / sensitive action buttons so malicious overlay apps cannot hijack taps.

### 4.4 Preventing Android System & Backup Leakage
- **Disable Cloud Auto Backup & D2D Transfer:**
  - `android:allowBackup="false"` in `AndroidManifest.xml`.
  - Strict `android:dataExtractionRules` (`res/xml/data_extraction_rules.xml`) and `android:fullBackupContent` excluding `root`, `database`, `file`, `sharedpref`, and `external` so Google Drive Auto Backup and unencrypted cable transfers never copy financial data.
- **Clipboard Hygiene:**
  - Setting **`Auto-clear clipboard after paste`** (enabled by default on Android 13+ via `ClipboardManager.clearPrimaryClip()`, or writing an empty clip on older APIs) so copied banking screenshots don't remain readable by other apps.
- **Encrypted Local Backup & Export:**
  - **Backup (`.pbtbackup`):** Exports database JSON + receipt images into a single archive encrypted with a user-chosen passphrase (`PBKDF2WithHmacSHA256` with ≥ 210,000 iterations + random 16-byte salt → `AES-256-GCM`), saved via Android SAF (`ACTION_CREATE_DOCUMENT`).
  - **CSV Export:** Allowed for personal spreadsheet use, preceded by an explicit warning dialog that CSV files are unencrypted plaintext.
- **Release Build Hardening:**
  - `isMinifyEnabled = true` and `isShrinkResources = true` (R8 obfuscation).
  - ProGuard/R8 rules strip all `android.util.Log.v/d/i` calls in release builds; code never logs OCR text, amounts, or descriptions.
  - `android:debuggable="false"` on release builds; `android:exported="false"` on all components except `MainActivity` (launcher + optional `ACTION_SEND` image receiver).
  - GitHub Releases include a `SHA256SUMS.txt` file alongside the `.apk` so the user can verify file integrity before installing.

---

## 5. Image Paste & Media Ingestion Spec

Zero storage permissions are needed for any ingestion path:

| Ingestion Path | Android Mechanism | Behavior |
|---|---|---|
| **Paste Photo (Primary)** | `ClipboardManager.primaryClip` (`image/*` URI) + Compose `contentReceiver` (keyboard image paste) | Reads image bytes via `ContentResolver.openInputStream(uri)` immediately (before temporary clipboard URI grant expires), encrypts to `filesDir/receipts/`, optionally clears clipboard, runs OCR, opens Batch Review. |
| **Photo Picker** | `ActivityResultContracts.PickVisualMedia` / `PickMultipleVisualMedia` | System-managed picker; zero storage permissions. Supports picking 1 or multiple screenshots in sequence. |
| **Share Sheet (Bonus)** | `ACTION_SEND` / `ACTION_SEND_MULTIPLE` (`image/*`) on `MainActivity` | Allows sharing directly from a banking app or screenshot toolbar into Budget Tracker. |
| **Manual Entry** | `+ Add` button | Opens Transaction Editor without an attached image. |

### Image-Level Deduplication
- Compute SHA-256 of the normalized image bytes before saving.
- If the exact `sha256Hash` already exists in `source_images`, display a non-blocking banner: *"This exact screenshot was already imported on [Date]. Import again or view existing?"* rather than silently duplicating all rows.

---

## 6. On-Device OCR & Multi-Transaction Parsing Engine

All OCR and parsing runs 100% on-device in pure Kotlin (`domain/parser/`), making it fast, private, and thoroughly unit-testable with fixture OCR dumps.

### 6.1 OCR Extraction (ML Kit v2 Bundled)
- Uses `TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)` (bundled Latin model, zero runtime download).
- Extracts every `Text.Line` along with its normalized bounding box (`left, top, right, bottom` scaled `0f..1f` relative to image width/height).

### 6.2 Spatial 2D Layout Parsing Pipeline
1. **Visual Row Clustering:**
   - Sort all OCR lines by vertical center `yCenter`.
   - Group lines whose vertical overlap exceeds 45% (or `|yCenterA - yCenterB| < 0.6 * avgLineHeight`) into the same **Visual Row**, sorted left-to-right by `left`.
   - This keeps left-aligned merchant names and right-aligned amounts on the exact same row (e.g., `[Transfer ke BCA ...]  [-Rp25.000]`).
2. **Document Mode Classification (`MULTI_LIST` vs. `SINGLE_RECEIPT`):**
   - Count visual rows containing a valid currency/amount token.
   - Classify as **`MULTI_LIST`** if ≥ 2 distinct transaction-like rows appear with separate merchant/time context and without receipt summary structure (`Subtotal` + `Tax/PPN` + `Grand Total`).
   - Classify as **`SINGLE_RECEIPT`** if receipt summary keywords dominate or only 1 primary transaction amount is detected (preserving itemized lines inside `extractedDetails`).
   - Users can always override the classification on the Batch Review screen.
3. **Date Header Propagation (for `MULTI_LIST`):**
   - Detect section headers like `Hari ini / Today`, `Kemarin / Yesterday`, `8 Des 2026`, `08 Dec`, `04/12/2026`.
   - Every transaction row beneath a date header inherits that date (combined with any row-level `HH:mm` timestamp) until the next date header appears.
4. **Multi-Line Item Grouping:**
   - Bank history lists often put a title on line 1 (`Transfer BI-FAST`, `-Rp25.000`) and details on line 2 (`Ke: BUDI SANTOSO • 14:32` or `Biaya Transaksi`).
   - Non-amount sublines vertically close below a transaction row (within `1.4x` line height and before the next amount row or date header) attach to that transaction's `merchantOrRecipient` / `extractedDetails`.
5. **Amount & Currency Parser (Configurable Profiles):**
   - Supports configurable default currency (default `IDR`, plus `USD`, `THB`, `SGD`, `MYR`, `EUR`, etc.).
   - Handles regional separators accurately:
     - `Rp25.000`, `Rp 25.000,00`, `25,000` (IDR) → `25000.00`
     - `$12.50`, `1,250.00` → `12.50` / `1250.00`
   - Sign & direction cues: `-`, `DB`, `Keluar`, `Debit`, `Bayar`, `Transfer ke` → outflow; `+`, `CR`, `Masuk`, `Kredit`, `Diterima` → `INCOME`.
   - Filters out account numbers, reference IDs (long bare digit runs ≥ 9 digits without currency markers), and balance lines (`Saldo`).
6. **Transaction Type & Fee Linking:**
   - **`FEE`**: Matches keywords (`Biaya Admin`, `Biaya Transaksi`, `Admin Fee`, `BI-FAST Fee`, `Service Fee`). If immediately adjacent to a main transaction on the same date/time, sets `parentTransactionId` (or draft link) so the UI shows it paired with the main payment.
   - **`OWN_TRANSFER`**: Matches e-wallet/self-transfer keywords (`Top Up e-Money`, `Isi Saldo`, `Top Up GoPay/OVO/Dana/ShopeePay/Flazz`, `Transfer ke Rekening Sendiri`, `Move to Pocket/Kantong`). Flagged for confirmation so it doesn't double-count as spending.
   - **`INCOME`**: Matches credit/incoming markers (`+`, `CR`, `Masuk`, `Transfer Masuk`, `Cashback`, `Refund`, `Gaji`).
   - **`EXPENSE`**: Default for purchases, QRIS/QR payments, e-commerce (`Tokopedia`, `Shopee`, `Grab`, `Gojek`), and outgoing transfers to other people.
7. **Auto-Categorization & Needs-Review Flagging:**
   - Checks user-learned `AutoRuleEntity` (exact/contains match on normalized counterparty) first, then editable category keyword lists.
   - Sets `needsReview = true` when:
     - Amount is missing or low-confidence, OR
     - Category is unassigned, OR
     - It's an outgoing person-to-person transfer with no description and no learned rule, OR
     - It's a suggested `OWN_TRANSFER` awaiting user confirmation.

### 6.3 Overlapping Screenshot Soft-Duplicate Detection
When a user pastes sequential screenshots of a bank activity list, 1–2 rows often appear in both images.
- For each extracted row, query saved transactions within `±24 hours` (or exact date if no time) with the exact same `amountMinorUnits` and `type`:
  - If normalized `merchantOrRecipient` similarity ≥ 0.7 (or both empty), mark as **`possibleDuplicate = true`** and uncheck it by default in Batch Review.

---

## 7. Data Model (Encrypted Room Schema — 1-to-Many)

All monetary values are stored as `Long` minor units (`amountMinorUnits`, e.g., `Rp 25,000` → `2500000` at 2 decimal places) to avoid floating-point rounding errors.

### Entity Relationship Diagram
```mermaid
erDiagram
    SOURCE_IMAGES ||--o{ TRANSACTIONS : "contains 1..N"
    CATEGORIES ||--o{ TRANSACTIONS : "categorizes"
    TRANSACTIONS ||--o{ TRANSACTIONS : "parent_fee_link"
    TRANSACTIONS ||--o{ TRANSACTION_TAGS : "has"
    TAGS ||--o{ TRANSACTION_TAGS : "applied_to"
    CATEGORIES ||--o{ AUTO_RULES : "maps_to"
```

### Tables
1. **`source_images` (`SourceImageEntity`)**
   - `id: String` (UUID, PK)
   - `encryptedFilePath: String` (relative path inside `filesDir/receipts/`)
   - `ivBase64: String` (AES-256-GCM IV)
   - `sha256Hash: String` (indexed, for exact-image duplicate warning)
   - `widthPx: Int`, `heightPx: Int`
   - `ocrFullText: String`
   - `parseMode: String` (`MULTI_LIST` | `SINGLE_RECEIPT`)
   - `importedAt: Long` (epoch ms)

2. **`transactions` (`TransactionEntity`)**
   - `id: String` (UUID, PK)
   - `sourceImageId: String?` (FK → `source_images.id`, `ON DELETE SET NULL`)
   - `parentTransactionId: String?` (FK → `transactions.id`, `ON DELETE SET NULL` — links a `FEE` row to its main payment)
   - `amountMinorUnits: Long`
   - `currencyCode: String` (default from preferences, e.g., `"IDR"`)
   - `type: String` (`EXPENSE` | `FEE` | `INCOME` | `OWN_TRANSFER`)
   - `merchantOrRecipient: String` (extracted counterparty / merchant)
   - `description: String` (user's note: *"What was this for?"*)
   - `extractedDetails: String` (extra OCR lines, reference codes, itemized receipt lines)
   - `categoryId: String?` (FK → `categories.id`, `ON DELETE SET NULL`)
   - `timestamp: Long` (epoch ms)
   - `boundingBoxJson: String?` (normalized `{l, t, r, b}` rect on source image for highlight overlay)
   - `source: String` (`CLIPBOARD_PASTE` | `PHOTO_PICKER` | `SHARE_INTENT` | `MANUAL`)
   - `needsReview: Boolean`
   - `confidence: Float` (`0.0f..1.0f`)
   - `createdAt: Long`, `updatedAt: Long`

3. **`categories` (`CategoryEntity`)**
   - `id: String` (PK), `name: String`, `icon: String`, `colorHex: String`, `monthlyBudgetMinorUnits: Long?`, `keywordsCsv: String`, `sortOrder: Int`, `isDefault: Boolean`
   - Pre-seeded defaults: Food & Dining, Groceries, Transport, Shopping, Bills & Utilities, Entertainment, Health, Subscriptions, Bank Fees, Transfers / Personal, Income, Other.

4. **`tags` (`TagEntity`) & `transaction_tags` (`TransactionTagCrossRef`)**
   - `tags`: `id: String` (PK), `name: String` (unique, normalized lowercase without `#`)
   - `transaction_tags`: composite PK `(transactionId, tagId)` with `ON DELETE CASCADE`.

5. **`auto_rules` (`AutoRuleEntity`)**
   - `id: String` (PK), `merchantPattern: String` (normalized, unique), `defaultType: String?`, `categoryId: String?`, `defaultDescription: String?`, `defaultTagsCsv: String`

6. **`AppPreferences` (Local DataStore)**
   - `defaultCurrency: String` (default `"IDR"`)
   - `monthlyBudgetMinorUnits: Long`
   - `cycleStartDay: Int` (1–28, default `1`)
   - `includeFeesInBudget: Boolean` (default `true`)
   - `lockTimeoutSeconds: Int` (`0` = immediate, `60`, `300`, `-1` = off; default `60`)
   - `flagSecureEnabled: Boolean` (default `true`)
   - `autoClearClipboardOnPaste: Boolean` (default `true`)

---

## 8. UI / UX & Screen Specifications

### Navigation Structure
Bottom navigation bar with 4 primary destinations + a prominent **Paste / Import** action:
1. **Dashboard** — Spending overview, budget progress, category chart, daily trend, "Needs Tagging" banner, and a prominent **"Paste Photo"** CTA button (plus photo picker & manual add).
2. **Inbox (Needs Tagging)** — Badged count of `needsReview = true` items; cards show thumbnail, amount, merchant, and a one-tap quick-tag sheet.
3. **History** — Chronological day-grouped ledger with search (merchant, description, details, `#tag`), type chips (`All`, `Expenses & Fees`, `Income`, `Own Transfers`), and category filters.
4. **Budgets & Settings** — Overall & per-category budgets, payday cycle day, currency, learned rules manager, **Security & Privacy** (Biometric Lock timeout, `FLAG_SECURE`, Auto-clear clipboard), and **Encrypted Backup / Restore / CSV Export**.

### Key Screen: Batch Review & Tag
- **Split layout:**
  - Top (~38% height, collapsible): Pinch-to-zoom receipt/screenshot viewer with a translucent highlight rectangle around the currently focused row's `boundingBoxJson`.
  - Toolbar strip: `Multi-List (5 found)` / `Single Receipt` segmented switch + `+ Add Row`.
  - Bottom (~62% height): Scrollable list of editable transaction cards:
    - Checkbox (unchecked automatically if flagged `Possible duplicate`)
    - Type pill (`Expense` / `Fee` / `Income` / `Own Transfer` — tap to cycle)
    - Editable Amount & Merchant/Counterparty
    - Inline **"What was this for?"** text field (auto-focused on untagged transfers)
    - Category chip picker + `#tag` chips
    - Overflow menu per card: `Link as fee to row above`, `Merge with row above`, `View extracted details`, `Remove`
  - Sticky bottom bar: **`Save N Transactions (Total Rp ...)`**.

### Key Screen: Lock Screen
- Full-screen privacy shield shown on cold launch and when returning after the inactivity timeout.
- Immediately triggers `BiometricPrompt` (fingerprint / face / device PIN) with a fallback **"Unlock"** button. No transaction data is composed into the UI tree until unlocked.

---

## 9. GitHub Repository & Phone Installation Pipeline

### Workflow: `.github/workflows/release-apk.yml`
Triggered on version tags (`v*.*.*`), push to `main` (optional), or manual `workflow_dispatch`:
1. **Unit Tests:** `./gradlew testDebugUnitTest` (includes comprehensive `LayoutAwareOcrParser` multi-transaction test fixtures and `DuplicateDetector` tests).
2. **Signed Release Build:** `./gradlew assembleRelease` using GitHub Actions Secrets:
   - `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`
   - Consistent signing key ensures future updates install cleanly over the existing app without losing encrypted local data.
3. **Security Audit Gate (Mandatory):**
   - Inspects the compiled release APK with `apkanalyzer manifest permissions` and **fails the workflow** if `android.permission.INTERNET`, `ACCESS_NETWORK_STATE`, or any storage permission is present.
   - Verifies `android:debuggable` is `false` and `android:allowBackup` is `false`.
4. **Checksum & GitHub Release:**
   - Computes `sha256sum` into `SHA256SUMS.txt`.
   - Publishes `PhoneBudgetTracker-<version>.apk` and `SHA256SUMS.txt` to **GitHub Releases**.

### Phone Installation Flow
1. On your Android phone, open the GitHub repository's **Releases** page in your browser.
2. Tap `PhoneBudgetTracker-vX.Y.Z.apk` to download and install (Android will prompt once to allow installing from your browser).
3. Future updates install directly on top of the existing app while keeping your encrypted local database and photos intact.

---

## 10. Phased Implementation Roadmap & Acceptance Criteria

### Phase 1: Security Foundation & Encrypted Data Layer (v1 → v2 Migration)
- Strip `INTERNET` / `ACCESS_NETWORK_STATE` with `tools:node="remove"` and remove all WhatsApp SAF/WorkManager code and preferences.
- Integrate `KeystoreKeyManager`, SQLCipher Room DB, `EncryptedImageStore` (AES-256-GCM + in-memory Coil fetcher), `BiometricPrompt` lock screen, `FLAG_SECURE`, and `allowBackup="false"` / `dataExtractionRules`.
- Migrate Room schema to 1-to-Many `SourceImageEntity` → `TransactionEntity` with `parentTransactionId`, `type` (`EXPENSE`, `FEE`, `INCOME`, `OWN_TRANSFER`), `extractedDetails`, and `boundingBoxJson`.
- **Acceptance:** `apkanalyzer` confirms zero network/storage permissions; DB and `.enc` image files on disk are unreadable ciphertext; app locks on resume and blanks in Recent Apps.

### Phase 2: Clipboard Paste & Multi-Transaction OCR Engine
- Implement **Paste Photo** (`ClipboardManager` + optional auto-clear), Photo Picker, and Share Sheet ingestion.
- Implement `LayoutAwareOcrParser` with 2D visual-row clustering, date-header propagation, multi-line item grouping, fee linking, own-account transfer detection, and `MULTI_LIST` / `SINGLE_RECEIPT` mode classification.
- Implement `DuplicateDetector` for image SHA-256 and overlapping-screenshot soft row duplicates.
- **Acceptance:** Unit tests pass on multi-row bank history fixtures (including Indonesian Rupiah transfers + admin fees + QR payments + e-money top-ups) and single itemized receipts.

### Phase 3: Batch Review, Tagging Inbox & Learned Rules
- Build the **Batch Review & Tag** split screen with zoomable in-memory photo, bounding-box highlight, row merge/delete/add, duplicate checkboxes, and fee linking.
- Build **Needs Tagging** inbox and **Transaction Detail & Tag Editor** with recipient description suggestions and learned `AutoRuleEntity` creation.
- **Acceptance:** Pasting a 5-transaction screenshot extracts all 5 rows, flags an e-money top-up as `Own Transfer`, links fees, lets the user add descriptions/tags, and saves cleanly in one batch.

### Phase 4: Dashboard, Budgets & Encrypted Local Backup
- Update **Dashboard** to exclude `OWN_TRANSFER` from spend totals, display cycle budget progress, category breakdowns, daily bars, and "Needs Tagging" banner.
- Implement passphrase-encrypted `.pbtbackup` export/restore and plaintext CSV export (with warning).
- **Acceptance:** Own-account transfers never inflate spending totals; encrypted backup restores cleanly onto a fresh install with the correct passphrase and fails with a wrong passphrase.

### Phase 5: Hardened GitHub Releases CI
- Update `.github/workflows/release-apk.yml` with R8 release build, unit tests, automated APK permission/manifest security audit gate, `SHA256SUMS.txt`, and GitHub Release publishing.
- **Acceptance:** Workflow succeeds on GitHub Actions, fails if `INTERNET` is ever introduced, and produces a signed APK that installs cleanly on Android.

---

## 11. Implementation Notes (as built)

- **DI:** a small hand-written `AppContainer` instead of Hilt (fewer moving parts for a single-module app).
- **Tags:** stored as a normalized comma-separated column on the transaction rather than separate tag tables.
- **IDs:** `Long` auto-increment ids; the parent link is `TransactionEntity.parentId`; the bounding box is stored as `"l,t,r,b"` (normalized).
- **Parser:** `StatementParser` (visual-row clustering + list/receipt detection) wraps the v1 `ReceiptParser` for single receipts.
- **Duplicates:** exact-image SHA-256 check plus soft row match (same amount and type, similar name, within 36 h).
- **v1 data:** migrated automatically on first launch (plain DB + JPEGs → encrypted DB + encrypted vault, then the originals are wiped).
- **Interrupted reviews:** photos of reviews that never finished are deleted at next launch.
- **CI:** an emulator job runs real ML Kit OCR on a synthetic bank-history screenshot and smoke-launches the minified release APK before publishing.
