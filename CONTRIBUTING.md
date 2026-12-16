# Contributing to Udhaar

Thank you for your interest in contributing to **Udhaar**! This open-source repository is published under the [**MIT License**](./LICENSE). This guide explains how to set up your development environment, run the test suites, and submit pull requests that meet our security, accessibility, and offline-first standards.

---

## 1. Prerequisites

- **JDK**: Java 17 or newer (Android Gradle Plugin compiles with Java 11 source/target compatibility).
- **Android SDK**: API Level 36 (`compileSdk 36`, `targetSdk 36`, `minSdk 24`).
- **Node.js**: Node.js 20+ and `npm` (for building the web assets, bundling the local Firebase SDK, and running Firestore rules & web tests).
- **Firebase CLI** *(optional, for local emulators)*: `npm install -g firebase-tools` (requires Java 17+ for the Firestore emulator).

---

## 2. Repository Structure

| Path | Description |
| :--- | :--- |
| `app/` | Native Android application (Kotlin, Jetpack Compose M3, Room + SQLCipher `v14`, WorkManager, Firebase Auth & Firestore). |
| `baselineprofile/` | Baseline Profile generator and startup benchmarks (`BaselineProfileGenerator`, `StartupBenchmarks`). |
| `web/` | Static landing page (`index.html`), 12-screen App Guide (`guide/`), Trust Center (`trust/`), What's New (`updates/`), Privacy Policy (`privacy.html`), Terms of Service (`terms.html`), Account Deletion (`delete-account.html`), and guest verification portal (`u/`). |
| `webapp/` | Browser-based Web Ledger (`webapp/src/`), bundled into `web/ledger/` via `scripts/build-webapp.js`. |
| `firestore.rules` | Zero-trust Firestore security rules for Spark Mode (`/users/{uid}/**`, `/shared_records/**`, `/chat_threads/**`, and `/guestLinks/{linkId}/**`). |
| `firestore.indexes.json` | Composite and collection-group indexes (including `actions` collection-group index on `ownerUid` + `createdAt`). |
| `rules-tests/` | Automated Firestore Security Rules unit & fuzz test suite (`rules-tests/firestore-rules.test.js`). |
| `web-tests/` | Landing page, CSP, legal pages, calculator math, OpenAPI contract, and Playwright E2E test suites. |
| `sync-conformance/` | Offline-to-cloud sync conformance fixtures (`ts-runner.js`). |
| `scripts/` | Build, asset integrity, CSP verification, and launch-checklist verification scripts. |
| `archive/` | Archived Blaze / Cloud Functions reference prototypes (disabled in Spark Mode). |

---

## 3. Core Engineering & Design Invariants

Every pull request must uphold these project rules:

1. **Offline-First & Spark Mode Default**:
   - The app must work 100% offline without an account.
   - In `app/build.gradle.kts`, `BuildConfig.UDHAAR_TIER` defaults to `"spark"`, `BuildConfig.BLAZE_FEATURES_ENABLED` defaults to `false`, and `BuildConfig.REQUIRE_CLOUD_VERIFICATION` defaults to `false`.
   - Never make `/api/v1` or paid Cloud Functions calls in Spark Mode.
   - Cloud sync must remain strictly disabled until the user's email address is verified (`email_verified == true`).
2. **Exact Integer Paise Math**:
   - All monetary values in Kotlin and JS must be stored and calculated in integer paise (`Long`, where `₹1.00 = 100L paise`). Never use floating-point types for ledger balances.
3. **Accessibility & Adaptive UI**:
   - Every interactive touch target (`Button`, `OutlinedButton`, `TextButton`, `IconButton`, `FilterChip`, `Checkbox`) must reserve at least **48 dp × 48 dp** (`Modifier.heightIn(min = 48.dp)` or `Modifier.minimumInteractiveComponentSize()`).
   - Never use fixed `.height(48.dp)` on text buttons if it prevents text from growing at `fontScale = 2.0f`; use `.heightIn(min = 48.dp)`.
   - Maintain adaptive two-pane list-detail layouts at `>= 600.dp`, centered `560.dp` max width on forms, and full scrollability in landscape.
4. **No Hardcoded UI Strings in Compose**:
   - All `Text(...)` composables under `app/src/main/java/com/jyotirmoyb/udhaar/ui/` must reference `stringResource(R.string....)` in `res/values/strings.xml`, with complete translations across `en`, `hi`, `bn`, `as`, and `ne`.
   - Keep screen and security files modular and cleanly under **600 lines** each.
5. **Strict Web CSP & Zero Inline Code**:
   - HTML files in `web/` and `webapp/` must contain **zero** inline `<style>` blocks, **zero** inline `style="..."` attributes, and **zero** inline `<script>` blocks (except `<script type="application/ld+json">`).
   - Do not load third-party scripts from external CDNs; bundle dependencies locally via `scripts/build-webapp.js`.

---

## 4. Building & Running Tests Locally

### Web Build, CSP & Contract Tests
```bash
npm install --ignore-scripts
npm run build
npm run test:web
node scripts/verify-launch-checklist.js
```

### Firestore Rules Tests (Emulator)
```bash
npx firebase emulators:exec --only auth,firestore --project demo-udhaar-spark \
  "npm --prefix rules-tests test"
```

### Android Unit & Robolectric Tests
```bash
./gradlew :app:testDebugUnitTest
```

---

## 5. Submitting a Pull Request

1. Create a feature or fix branch from `main` (e.g., `feat/short-description` or `fix/issue-description`).
2. Add or update unit/Robolectric/rules/web tests covering your changes.
3. Verify that `npm run build`, `npm run test:web`, `node scripts/verify-launch-checklist.js`, `rules-tests`, and `./gradlew :app:testDebugUnitTest` pass cleanly.
4. Open a Pull Request describing:
   - What problem is solved and why.
   - Screenshots for any Android Compose or Web UI changes (including tablet `>= 600.dp` or `fontScale = 2.0` if applicable).
   - Confirmation that Spark Mode constraints and `48 dp` touch targets are preserved.

---

## 6. License & Support

- **License**: By contributing, you agree that your contributions will be licensed under the [**MIT License**](./LICENSE).
- **General & Developer Support**: [admin@jyotirmoyb.com](mailto:admin@jyotirmoyb.com)
- **Security Reports**: See [SECURITY.md](./SECURITY.md)
