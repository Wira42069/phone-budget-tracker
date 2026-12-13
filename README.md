# Budget Tracker (Android)

Paste a screenshot of your bank app's transaction list (or a receipt) and every transaction in it is read,
sorted and ready to tag. **Everything stays on your phone**: the app has no internet permission at all,
its database and screenshots are encrypted, and it's locked behind your fingerprint or screen lock.

## Install on your phone

1. On your Android phone, open **https://github.com/Wira42069/phone-budget-tracker/releases/latest**
2. Tap `PhoneBudgetTracker-v1.0.X.apk` to download it.
3. Open the download and tap **Install**. The first time, Android asks you to allow your browser to *install unknown apps*. Allow it.
4. To update later, repeat the same steps. The new version installs over the old one and keeps your data.

Every push to `main` builds a signed APK, runs the tests (including real on-device OCR on an emulator),
checks the APK has no network permission, and publishes it as a GitHub Release with a `SHA256SUMS.txt`.

## How to use it

1. In your bank app (BCA, Livin' by Mandiri, BRImo, BNI, e-wallets…), take a screenshot of the transaction history
   or a transfer receipt, and **copy** it (screenshot preview → Copy, or long-press in Gallery → Copy).
2. Open Budget Tracker and tap **Paste**. You can also tap **Photo** to pick screenshots, or **Share** one to the app.
3. The **Review & tag** screen lists every transaction it found. Tap a row and the screenshot scrolls to it and highlights it.
   - Untick rows you don't want. Rows that look already saved are unticked for you.
   - Each row has a type: **Expense**, **Fee** (bank/admin fees, linked to their payment), **Income**, or
     **Own transfer** (e-wallet top-ups, moving money to savings; never counted as spending).
   - Fix anything: amount, name, *what it was for*, category, tags, date. Merge rows the app split, or add one it missed.
   - If a single receipt was read as a list (or the other way round), switch *Read as*.
4. Tap **Save N transactions**. Transfers to people that still need a "what was it for" go to the **To tag** tab.
   Tick *remember* and the same recipient is categorized automatically next time.

**Dashboard.** Spending per budget period (start it on your payday), budget progress, a category breakdown with
per-category budgets, daily spending and recent transactions. Fees are counted as spending by default (Settings to change).

## Privacy & security

- **No network.** The INTERNET permission is stripped from the app, and CI fails the build if it ever comes back.
  OCR runs with an on-device model bundled in the APK.
- **Encrypted at rest.** The database uses SQLCipher (AES-256); screenshots are AES-256-GCM encrypted. The keys live
  in the Android Keystore (secure hardware where available). Screenshots are only decrypted in memory to display them.
- **App lock** with fingerprint/face/PIN (immediately, after 1 or 5 minutes, or off).
- **Screenshot blocking** of the app itself (also hides it in Recent apps), on by default.
- **Clipboard cleared** after pasting, on by default.
- **No cloud backup.** Android auto-backup and device-transfer are disabled.
- **Backups are yours.** *Encrypted backup* writes a `.pbtbackup` file protected by a passphrase you choose
  (PBKDF2-SHA256, 210,000 rounds → AES-256-GCM). CSV export is available but plain text, and the app warns you.

## Tech

Kotlin · Jetpack Compose (Material 3) · Room + SQLCipher · DataStore · ML Kit Text Recognition (bundled, offline) ·
Coil (in-memory decrypt) · AndroidX Biometric. See [SPEC.md](SPEC.md) for the full design.

## Building it yourself

Open the folder in Android Studio (JDK 17), or run `./gradlew assembleDebug`.
Release signing uses `keystore.properties` locally (not committed) or the `KEYSTORE_*` GitHub secrets in CI.
`tools/make_fixture.py` regenerates the synthetic test screenshot (all data in it is fake).
