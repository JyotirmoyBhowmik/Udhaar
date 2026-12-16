# Udhaar v35.0 (Spark Mode) — Offline-First Personal Ledger & Khata

[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)
[![Google Play](https://img.shields.io/badge/Google_Play-Live_in_Production-34a853?logo=googleplay)](https://play.google.com/store/apps/details?id=com.jyotirmoyb.udhaar)
[![Udhaar CI/CD](https://github.com/JyotirmoyBhowmik/Udhaar/actions/workflows/ci.yml/badge.svg)](https://github.com/JyotirmoyBhowmik/Udhaar/actions/workflows/ci.yml)
[![Firebase Spark](https://img.shields.io/badge/Firebase_Plan-Spark_(Free)-039be5?logo=firebase)](docs/OPERATIONS.md)
[![Security: SQLCipher](https://img.shields.io/badge/Security-Fail--Closed_SQLCipher-2e7d32)](SECURITY.md)

**Udhaar - Personal Ledger & Khata** (`com.jyotirmoyb.udhaar`, `versionName = "35.0"`, `versionCode = 35` via `version.properties`, Room Schema `v14`) is an open-source, offline-first personal ledger and Khata app for **Android** and the **Web**, live on [Google Play](https://play.google.com/store/apps/details?id=com.jyotirmoyb.udhaar) and [udhaar.jyotirmoyb.com](https://udhaar.jyotirmoyb.com/).

It helps individuals track **Given / Owed** and **Taken / Borrowed** records in **Indian Rupees (`INR ₹`)** and **Nepalese Rupees (`NPR रू`)** across **5 languages** (`English`, `Hindi`, `Bengali`, `Assamese`, and `Nepali`) and **8 visual themes**.

> **Not a Lender or Payment Processor:** Udhaar is strictly a personal bookkeeping and record-keeping utility. It does **not** lend money, issue credit, or process payments.
>
> Udhaar runs 100% on the **Firebase Spark (Free) Tier** (`UDHAAR_TIER = "spark"`, `BLAZE_FEATURES_ENABLED = false`) using only Firebase Authentication, Cloud Firestore Security Rules & Indexes, and Firebase Hosting. Legacy Cloud Functions / Blaze prototypes have been archived under `archive/`.

---

## 1. Key Capabilities (v35.0)

- **Local-First & Explicit Cloud Verification Gate (`BuildConfig.REQUIRE_CLOUD_VERIFICATION`):**
  - Defaults to `false` (`-Pudhaar.requireCloudVerification=false`), allowing users to either sign in with a verified Google/Email account for two-party cloud verification and in-app chat, or tap **Continue locally without cloud sync** to use the encrypted on-device Khata with zero account requirement.
  - Setting `-Pudhaar.requireCloudVerification=true` enforces mandatory cloud verification before entering the ledger, with matching localized copy in all 5 languages (`en`, `hi`, `bn`, `as`, `ne`).
- **End-to-End Offline-to-Cloud Sync (`SyncEnqueuer` + Real-Time Listeners):**
  - Atomic Room `@Transaction` outbox enqueuing across records, partial payments, installment plans, people, edits, settlements, and deletions, paired with foreground Firestore snapshot listeners and pull-to-refresh cloud sync.
- **Quick Access & Daily Usability:**
  - Home screen quick shortcuts, dismissible quick tips banner, unified cross-tab search jumps, and a compact in-app **Help & Contact** sheet.
- **Two-Party Verification & Chat Safety (Mute, Block, Report):**
  - Share private guest confirmation links (`/u/`) with custom expiry (`7`, `30`, or `90` days) or coordinate inside two-party chat threads (`user_chat_safety` in Room + `/users/{uid}/blocked_users/{targetUid}` and `/chat_threads/{threadId}` in Firestore).
  - `firestore.rules` strictly rejects message creation whenever a participant is blocked at either the thread level or the recipient's user block list.
- **Verified Email Enforcement Across Every Cloud Path:**
  - `firestore.rules` enforces `request.auth != null && request.auth.token.email_verified == true` (`isVerifiedSignedIn()`) across user ledgers, shared records, chat threads/messages, and guest link/action paths, verified by automated emulator rules and fuzz tests (`rules-tests/firestore-rules.test.js`).
- **Performance, R8 Optimization & Native Symbols:**
  - Full R8 DEX bytecode optimization and resource shrinking (`proguard-android-optimize.txt` + `proguard-rules.pro`) with release native symbol tables (`ndk { debugSymbolLevel = "SYMBOL_TABLE" }`).
  - Stable keys across Compose lists, **Paging 3** narrow projection queries for history/search, and baseline profile helpers under `baselineprofile/`.
- **Accessibility & 5-Language Localization:**
  - Audited `contentDescription` labels, semantic `Role` annotations, `>= 48 dp` touch targets, and automated Robolectric TalkBack + `fontScale = 2.0f` UI tests across core screens.
  - 100% localized across English, Hindi, Bengali, Assamese, and Nepali with CI checks failing on missing or untranslated keys.
- **Modular Codebase & Strict CI:**
  - Zero-PII logging through `SafeLogger`.
  - GitHub Actions CI (`ci.yml`) runs Detekt (`--max-issues 0`), Android Lint, JVM/Robolectric unit tests, Gradle Managed Device (`pixel6Api34`) smoke tests, Firestore Rules Emulator tests, and Secret Scan, with `.github/dependabot.yml` keeping dependencies updated.

---

## 2. Architecture Overview

```text
┌──────────────────────────────────────────────────────────────────────────────┐
│                        ANDROID APP (com.jyotirmoyb.udhaar)                   │
│                     versionCode = 35 | versionName = "35.0"                  │
│   REQUIRE_CLOUD_VERIFICATION = false (default) | CLOUD_FEATURES = true       │
│                                                                              │
│  ┌──────────────────────────────┐      ┌──────────────────────────────────┐  │
│  │ Jetpack Compose UI (M3)      │      │ Hardware-Backed Local Security   │  │
│  │ • Paging 3 Projections       │      │ • BiometricPrompt + PBKDF2 PIN   │  │
│  │ • >= 600 dp Two-Pane Layout  │      │ • SQLCipher 256-bit Room DB v14  │  │
│  │ • >= 48 dp Touch Targets     │      │ • EncryptedSharedPreferences     │  │
│  └──────────────┬───────────────┘      └─────────────────┬────────────────┘  │
│                 │                                        │                   │
│                 ▼                                        ▼                   │
│  ┌──────────────────────────────┐      ┌──────────────────────────────────┐  │
│  │ Exact Paise Engine (Long)    │      │ AES-256-GCM Backup Engine        │  │
│  │ • 100 paise = ₹1.00 / रू1.00 │      │ • Local .udhaar / JSON / PDF     │  │
│  │ • Simple/Compound Interest   │      │ • Google Drive appDataFolder     │  │
│  │ • Installments & Group Split │      │ • 24-char Recovery Key           │  │
│  └──────────────┬───────────────┘      └──────────────────────────────────┘  │
└─────────────────┼────────────────────────────────────────────────────────────┘
                  │  (Optional unless REQUIRE_CLOUD_VERIFICATION = true;
                  │   requires Firebase Auth email_verified == true)
                  ▼
┌──────────────────────────────────────────────────────────────────────────────┐
│                     FIREBASE SPARK (FREE TIER) BACKEND                       │
│     Deployed via: firebase deploy --only hosting,firestore:rules,indexes     │
│                                                                              │
│  ┌─────────────────────────┐  ┌───────────────────────────────────────────┐  │
│  │ Firebase Authentication │  │ Cloud Firestore (firestore.rules)         │  │
│  │ • Google Sign-In        │  │ • /users/{uid}/records|people|plans|      │  │
│  │ • Email/Password +      │  │   events|attachments|blocked_users        │  │
│  │   Verified Email Only   │  │ • /shared_records/{remoteId}/...          │  │
│  │                         │  │ • /chat_threads/{threadId}/messages/...   │  │
│  │                         │  │ • /guestLinks/{linkId}/actions/...        │  │
│  └─────────────────────────┘  └───────────────────────────────────────────┘  │
└──────────────────────────────────────────────────────────────────────────────┘
```

---

## 3. Repository Structure

| Directory / File | Description |
| :--- | :--- |
| `app/` | Native Android application (Kotlin, Jetpack Compose M3, Room + SQLCipher `v14`, WorkManager, Firebase Auth & Firestore). |
| `baselineprofile/` | Startup benchmark and Baseline Profile generator module (`StartupBenchmarks`, `BaselineProfileGenerator`). |
| `web/` | Static site hosted on Firebase Hosting: landing page, 12-screen App Guide (`/guide/`), Trust Center (`/trust/`), Changelog (`/updates/`), Guest Confirmation Portal (`/u/`), Privacy Policy (`/privacy.html`), Terms of Service (`/terms.html`), and Account Deletion (`/delete-account`). |
| `webapp/` | Browser-based Web Ledger (`webapp/src/`) compiled into `web/ledger/` by `scripts/build-webapp.js`. |
| `rules-tests/` | Automated unit & adversarial fuzz tests for `firestore.rules` (`firestore-rules.test.js`). |
| `web-tests/` | Web landing, CSP, legal page, calculator math, OpenAPI contract, and Playwright E2E test suites. |
| `sync-conformance/` | Cross-platform offline-to-cloud sync conformance fixtures (`ts-runner.js`). |
| `scripts/` | Build, asset integrity, CSP audit, and launch-checklist verification scripts. |
| `docs/` | Architecture audits, Play Data Safety mappings, operational runbooks, and release guides. |
| `infra/` | Firebase Hosting target configurations (`infra/firebase.prod.json`, `infra/firebase.staging.json`). |
| `archive/` | Historical Blaze/Cloud Functions prototypes kept strictly for reference (`BLAZE_FEATURES_ENABLED = false`). |

---

## 4. Open-Source Setup (Forks & Self-Hosting)

Because this repository is published publicly under the **MIT License**, maintainer-only secrets (production signing keystores, `local.properties`, and `.env` credentials) are excluded via `.gitignore`:

1. **Android Local Build:**
   - Debug builds work out of the box without a release keystore (`app/build.gradle.kts` falls back to `debug.keystore`).
   - For your own Play / Firebase distribution, replace `app/google-services.json` (and `app/src/debug` / `app/src/release` configs) with files from your own Firebase Spark project, and provide release signing via environment variables (`KEYSTORE_PATH`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`).
2. **Web & Firebase Spark Backend:**
   - Update `.firebaserc` with your Firebase project ID.
   - Update Firebase client configuration in `web/u/firebase-init.js` and `webapp/src/api/firebaseSdk.js`, and configure `web/site-config.js` as needed.

---

## 5. Build, Test & Deploy Commands

### Build
```bash
# 1. Build Web Landing, Legal Pages, Guest Portal (/u/), and Web Ledger (/ledger/)
npm install --ignore-scripts
npm run build

# 2. Debug APK (local-first default: REQUIRE_CLOUD_VERIFICATION = false)
./gradlew :app:assembleDebug

# 3. Debug APK with mandatory cloud verification enabled
./gradlew :app:assembleDebug -Pudhaar.requireCloudVerification=true

# 4. Signed Release App Bundle (AAB) with R8, Resource Shrinking & Native Symbol Table
./gradlew :app:verifyReleaseR8 :app:bundleRelease
```

### Verification & Tests
```bash
# 1. Detekt static analysis (fails on any warning)
./gradlew :app:detekt

# 2. Android JVM & Robolectric tests (including TalkBack/fontScale 2.0 & 5-language i18n checks)
./gradlew :app:testDebugUnitTest

# 3. Gradle Managed Device instrumented smoke test
./gradlew :app:pixel6Api34DebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=com.jyotirmoyb.udhaar.ReleaseSmokeInstrumentedTest

# 4. Firestore Security Rules + Chat Safety + Fuzz Tests (Emulator)
npx firebase emulators:exec --project demo-udhaar-spark --only auth,firestore \
  "npm --prefix rules-tests test"

# 5. Web unit, contract & launch-checklist suites
npm run test:web
```

### Deploy (Firebase Spark)
```bash
npm run build
npx firebase deploy --only hosting,firestore:rules,firestore:indexes --project <YOUR_FIREBASE_PROJECT_ID>
```

---

## 6. Contributing, Security & License

- **Contributing:** Pull requests are welcome! Please read [`CONTRIBUTING.md`](CONTRIBUTING.md) for engineering invariants (offline-first default, exact integer paise math, `>= 48 dp` touch targets, and strict zero-inline web CSP).
- **Security Policy:** Please report security or Firestore rules vulnerabilities privately following [`SECURITY.md`](SECURITY.md).
- **License:** Released under the [**MIT License**](LICENSE) — Copyright (c) 2026 Jyotirmoy Bhowmik.

---

## 7. Documentation Index

| Topic | Canonical Document |
| :--- | :--- |
| **MIT License** | [`LICENSE`](LICENSE) |
| **Contributing Guide** | [`CONTRIBUTING.md`](CONTRIBUTING.md) |
| **Security & Vulnerability Policy** | [`SECURITY.md`](SECURITY.md) |
| **Architectural Truth Audit** | [`docs/REALITY_CHECK.md`](docs/REALITY_CHECK.md) |
| **Google Play Data Safety Declaration** | [`docs/PLAY_DATA_SAFETY.md`](docs/PLAY_DATA_SAFETY.md) |
| **Google Play Store Listing Copy** | [`docs/STORE_LISTING.md`](docs/STORE_LISTING.md) |
| **Firebase Hosting & Spark Deploy Guide** | [`FIREBASE_DEPLOY.md`](FIREBASE_DEPLOY.md) |
| **Google Drive Backup Setup Guide** | [`DRIVE_SETUP.md`](DRIVE_SETUP.md) |
| **Launch Readiness Checklist** | [`docs/launch-checklist.md`](docs/launch-checklist.md) |
| **Operations & Spark Monitoring** | [`docs/OPERATIONS.md`](docs/OPERATIONS.md) |
| **Google Play Store Listing** | [`https://play.google.com/store/apps/details?id=com.jyotirmoyb.udhaar`](https://play.google.com/store/apps/details?id=com.jyotirmoyb.udhaar) |
| **Privacy Policy (5 Languages)** | [`https://udhaar.jyotirmoyb.com/privacy.html`](https://udhaar.jyotirmoyb.com/privacy.html) |
| **Terms of Service (5 Languages)** | [`https://udhaar.jyotirmoyb.com/terms.html`](https://udhaar.jyotirmoyb.com/terms.html) |
| **Account & Data Deletion Portal** | [`https://udhaar.jyotirmoyb.com/delete-account`](https://udhaar.jyotirmoyb.com/delete-account) |
| **Support & Grievance Contact** | Support: `admin@jyotirmoyb.com` · Grievance Officer: `grievance@jyotirmoyb.com` |
