# Udhaar — Reality Check & Architectural Audit (v35.0 Spark Mode)

**Document Version:** `35.0.0-AUDIT`  
**Version Audited:** `versionName = "35.0"`, `versionCode = 35` (`app/build.gradle.kts`, `version.properties`, `package.json`)  
**Scope:** End-to-end audit of `app/`, `baselineprofile/`, `firestore.rules`, `firestore.indexes.json`, `rules-tests/`, `web/`, `webapp/`, `.github/`, `docs/`, and `archive/`.

---

## 1. Executive Summary

Udhaar v35.0 runs strictly on **local-first encrypted SQLCipher Room storage (`v14`)** plus the **Firebase Spark (Free) Tier** (Authentication, Firestore Security Rules & Indexes, and Firebase Hosting), and is published in **Production on Google Play** (`com.jyotirmoyb.udhaar`). End-to-end cloud sync (`schemaVersion = 2`) is wired directly into every normal Room write path (`LedgerRepository`, `PaymentRepository`, `PartyRepository`, `InstallmentRepository`, and `GuestWebRepository`) through a single `SyncEnqueuer` inside atomic Room `@Transaction`s.

---

## 2. v33 → v34 End-to-End Cloud Sync Verification Matrix

| # | Requirement | Proving Code / Config | Proving Automated Test | Status |
| :--- | :--- | :--- | :--- | :--- |
| **1** | **Unified Atomic Write Path via `SyncEnqueuer` in Room `@Transaction`s** (records, partial payments, installment plans & installments, people, edits, settle, delete tombstones; dead `createTransactionLocalFirst` / `updateTransactionLocalFirst` / `recordPartialPaymentLocalFirst` removed) | `UdhaarDao.kt`, `SyncEnqueuer.kt`, `LedgerRepository.kt`, `PaymentRepository.kt`, `PartyRepository.kt`, `InstallmentRepository.kt`, `GuestWebRepository.kt`, `SyncRepository.kt` | `TwoDeviceSyncTest.kt` (`every normal write path enqueues a mutation in sync_outbox in the same Room transaction`) | **Verified** |
| **2** | **Initial Backfill & Sync Now** (`LOCAL_ONLY` rows previewed via `countLocalOnlyBackfillCandidates()`, enqueued via `enqueueAllLocalOnlyRows()`, uploaded, and marked `SyncStatus.SYNCED`) | `SyncEnqueuer.kt`, `UdhaarDao.kt`, `SyncRepository.kt`, `AccountAndWebAccessSection.kt`, `AccountSignedInPanel.kt` | `TwoDeviceSyncTest.kt` (`when sync is turned on existing LOCAL_ONLY rows are previewed enqueued and marked SYNCED`) | **Verified** |
| **3** | **Complete v2 Payloads (`schemaVersion = 2`), Updated `firestore.rules` Allow-Lists, & Lossless Rebuild on Pull** (direction, currency, amountPaid, interest type/rate/period/compounding, start/due dates, installment plan + installments, payment mode/date, notes, party fields, deletions; unknown fields ignored) | `SyncEnqueuer.kt`, `SyncConflictPolicy.kt`, `FirestoreSyncTransport.kt`, `SyncRepository.kt`, `firestore.rules` | `TwoDeviceSyncTest.kt` (`two devices sync full v2 payloads including direction currency interest payments installment plans people edits and tombstones`), `rules-tests/firestore-rules.test.js` (`D3`) | **Verified** |
| **4** | **Typed `SyncError` Values, Outbox Retry/Backoff & Settings Status UI** (`Unauthenticated`, `EmailNotVerified`, `PermissionDenied`, `ResourceExhausted`, `Network`, `Conflict`, `Unknown`; exceptions never turned into `CONFLICT`; Settings displays last sync time, waiting count, and plain-language error + fix) | `SyncModels.kt`, `FirestoreSyncTransport.kt`, `SyncRepository.kt`, `TokenStore.kt`, `AccountSignedInPanel.kt`, `AccountAndWebAccessSection.kt` | `TwoDeviceSyncTest.kt` (`transport errors produce typed SyncError values keep mutation in outbox with backoff and do not mark record as CONFLICT`) | **Verified** |
| **5** | **Pre-Sync & Resume Auth Reload (`user.reload()` + `getIdToken(true)`)** (refreshes `email_verified` before each sync and on app resume, displaying clear guidance when unverified) | `FirestoreSyncTransport.kt` (`reloadAndVerifyAuthUser`), `SyncTriggerManager.kt`, `SparkAuthController.kt`, `AccountAndWebAccessSection.kt` | `TwoDeviceSyncTest.kt`, `AccountAndWebAccessSectionTest.kt` | **Verified** |
| **6** | **Automatic Sync Triggers** (debounced immediate sync after local writes, on app start, on foreground resume, on network connectivity return, plus periodic `SyncWorker`) | `SyncTriggerManager.kt`, `SyncModels.kt` (`SyncTriggerRegistry`), `MainActivity.kt`, `SyncWorker.kt` | `TwoDeviceSyncTest.kt` | **Verified** |
| **7** | **Real-Time Foreground Snapshot Listeners & Composite Indexes** (live listeners on `people`, `records`, `plans`, `events` ordered by `updatedAtMs` while app is open + periodic pull + tombstone handling + `firestore.indexes.json`) | `SyncTriggerManager.kt`, `FirestoreSyncTransport.kt`, `SyncRepository.kt`, `firestore.indexes.json` | `TwoDeviceSyncTest.kt` | **Verified** |
| **8** | **Debug Sync Diagnostics Screen (`SyncDiagnosticsSheet`)** (signed-in `uid`, `email_verified` claim, Firestore database ID, outbox size, `LOCAL_ONLY` count, last errors, last cursor) | `SyncDiagnosticsSheet.kt`, `SyncModels.kt` (`SyncDiagnosticsSnapshot`), `AccountAndWebAccessSection.kt`, `AccountSignedInPanel.kt` | `AccountAndWebAccessSectionTest.kt` | **Verified** |
| **9** | **Comprehensive Unit, Fake-Transport, Two-Device & Firestore Rules Tests** | `TwoDeviceSyncTest.kt`, `RoomMigration12To13Test.kt`, `ReleaseSmokeInstrumentedTest.kt`, `rules-tests/firestore-rules.test.js` | `./gradlew :app:testDebugUnitTest`, `npm run test:rules` | **Verified** |
| **10** | **Version Bump to `35.0` & Production Release** | `app/build.gradle.kts` (`versionCode = 35`, `versionName = "35.0"`), `version.properties`, `package.json`, `web/site-config.js`, `docs/REALITY_CHECK.md` | `ReleaseSmokeTest.kt`, `web-tests/landing_privacy_page.test.js` | **Verified** |

---

## 3. Earlier v31 → v32 Baseline Verification Matrix

| # | Requirement | Proving Code / Config | Proving Automated Test | Status |
| :--- | :--- | :--- | :--- | :--- |
| **1** | **Cloud Verification Gate (`BuildConfig.REQUIRE_CLOUD_VERIFICATION`, default `false`)** with 5-language wording & updated docs | `app/build.gradle.kts`, `CloudVerificationGateScreen.kt`, `UdhaarScreenRouter.kt`, `UdhaarViewModel.kt`, `docs/PLAY_DATA_SAFETY.md`, `docs/STORE_LISTING.md`, `README.md` | `VerificationAndMessagingV31Test.kt`, `ExampleUnitTest.kt` | **Verified** |
| **2** | **Chat Safety (Report, Block & Mute for User and Thread)** stored locally + in Firestore & enforced in `firestore.rules` | `UdhaarEntities.kt` (`UserChatSafetyEntity`), `ChatRepository.kt`, `VerificationCloudRepository.kt`, `ChatSafetyDialogs.kt`, `CommunicationSheets.kt`, `firestore.rules` (`isUserBlockedBy`, `parentThreadAllowsMessage`) | `rules-tests/firestore-rules.test.js` (`A8`, `C8`), `VerificationAndMessagingV31Test.kt` | **Verified** |
| **3** | **Firestore Rules: Verified Email Everywhere + Fuzz Tests + Per-Rule Coverage** | `firestore.rules` (`isVerifiedSignedIn()` across `/users/**`, `/guestLinks/**`, `/user_profiles/**`, `/shared_records/**`, `/chat_threads/**`) | `rules-tests/firestore-rules.test.js` (`A1–A8`, `B1–B6`, `C1–C8`, `D1–D3`) | **Verified** |
| **4** | **Performance, Accessibility, 5-Language Translations (`en`, `hi`, `bn`, `as`, `ne`) & Modular Files** | `UdhaarDao.kt`, `DashboardScreen.kt`, `app/src/main/res/values*/strings.xml`, `SafeLogger.kt` | `ColdStartPerformanceAndStrictModeTest.kt`, `AccessibilityTalkBackFontScaleTest.kt`, `AppLoggerAndSecurityHardeningTest.kt` | **Verified** |

---

## 4. Security & Privacy Invariants

1. **Local Storage Encryption:** 256-bit SQLCipher Room database (`UdhaarDatabase` v14) with fail-closed Android Keystore key wrapping (`EncryptedStorageManager.kt`).
2. **Zero-Knowledge Backups:** PBKDF2-HMAC-SHA256 (600,000 iterations) + AES-256-GCM (`DriveBackupCrypto.kt`) for local `.udhaar` and Google Drive `appDataFolder` backups.
3. **Zero Unverified Cloud Access:** Every Firestore match rule in `firestore.rules` requires `request.auth != null && request.auth.token.email_verified == true`.
4. **Zero-PII Logging:** All application log statements use `SafeLogger`, which scrubs phone numbers, emails, UPI IDs, amounts, and secrets before forwarding to `AppLogger`.
5. **No Server-Side Cloud Functions or Cloud KMS in Production:** Production deployments exclusively deploy `hosting`, `firestore:rules`, and `firestore:indexes` on Firebase Spark.
