# Budget Tracker (Android)

Track your spending from the receipt and bank-transfer screenshots you already send on WhatsApp.
Everything runs **on your phone**: no account, no cloud, no paid APIs. The OCR model ships inside the app.

## Install on your phone

1. On your Android phone, open **https://github.com/Wira42069/phone-budget-tracker/releases/latest**
2. Tap `BudgetTracker-v1.0.X.apk` to download it.
3. Open the download and tap **Install**. The first time, Android asks you to allow your browser to *install unknown apps*. Allow it.
4. To update later, repeat the same steps. The new version installs over the old one and keeps your data.
   (In the app: **Settings → Get the latest version** opens the same page.)

Every push to `main` builds a new signed APK and publishes it as a GitHub Release automatically.

## How to use it

**Option A: share a screenshot (fastest)**
In WhatsApp (or your Gallery), open the receipt or transfer screenshot → **Share** → **Budget Tracker**.
The app reads the amount, recipient and date, then opens the *Review & tag* screen so you can add
**what it was for**, a **category** and **#tags**.

**Option B: automatic import from WhatsApp**
1. In the app: **Settings → WhatsApp auto-import → Choose Sent folder**.
2. In the picker go to `Android › media › com.whatsapp › WhatsApp › Media › WhatsApp Images › Sent` and tap **Use this folder**.
3. From then on, send screenshots to yourself on WhatsApp (the *Message yourself* chat). The app checks the
   folder about every 15 minutes and whenever you open it. Images that look like receipts or transfers are imported. Other photos are ignored.
   Anything missing a category or description lands in the **Inbox** with a notification.

**Tagging transfers.** Bank transfer screenshots (BCA, Livin' by Mandiri, BRImo, BNI Mobile, and others) usually don't say what the money was for.
They go to the **Inbox**, where you add a description like "Split dinner" and pick a category.
Tick *Always use this category for “Budi Santoso”* and the next transfer to that person is categorized automatically.

**Dashboard.** Spending per budget period (set the start day to your payday), budget progress, a category breakdown
with per-category budgets, daily spending, and recent transactions.

**Backup.** Settings → *Back up everything (ZIP)* saves your transactions and screenshots to a file you keep
(Google Drive, etc.). *Export spreadsheet (CSV)* opens in Excel or Google Sheets.

## Tech

Kotlin · Jetpack Compose (Material 3) · Room · DataStore · WorkManager · ML Kit Text Recognition (bundled, offline) · Coil.
See [SPEC.md](SPEC.md) for the full design.

## Building it yourself

Open the folder in Android Studio (JDK 17), or run `./gradlew assembleDebug`.
Release signing uses `keystore.properties` locally (not committed) or the `KEYSTORE_*` GitHub secrets in CI.
