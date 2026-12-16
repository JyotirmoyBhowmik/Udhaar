# Udhaar v35.0 — Firebase Hosting, Firestore Rules & App Links Deployment Guide

This guide walks through deploying the static web platform (`web/`), Authenticated Web Ledger (`web/ledger/`), Android Digital Asset Links (`web/.well-known/assetlinks.json`), Firestore security rules (`firestore.rules`), and Firestore indexes (`firestore.indexes.json`) on the **Firebase Spark (Free) Tier**.

> **Spark-Only Production Architecture:** Udhaar v35.0 runs strictly on Firebase Hosting, Firebase Authentication, Cloud Firestore Security Rules, and Firestore Indexes. Legacy Cloud Functions / Blaze prototypes are archived under `archive/`.

---

## 1. Single Source of Truth for Static Hosting (`web/`)

All Firebase Hosting assets live exclusively in `/web/`:
- `web/index.html` — Product landing page with interactive 4-step guest flow demo, integer-paise repayment calculator, and 5-language selector (`https://udhaar.jyotirmoyb.com/`)
- `web/site-config.js` — Single source of truth for Google Play availability (`PLAY_STORE_LIVE: true`), `APP_VERSION: "35.0"`, and `PLAY_STORE_URL` (`https://play.google.com/store/apps/details?id=com.jyotirmoyb.udhaar`)
- `web/calculator.js` — Client-side integer-paise repayment calculator with remainder absorption on the final installment, mirroring the Android app
- `web/u/index.html` — Guest verification, dispute, and payment claim flow (`https://udhaar.jyotirmoyb.com/u/<token>`)
- `web/ledger/` — Browser-based Web Ledger compiled from `webapp/` via `npm run build`
- `web/privacy.html`, `web/terms.html`, `web/delete-account.html` — 5-language legal, compliance, and account deletion pages (`https://udhaar.jyotirmoyb.com/privacy.html`, `/terms.html`, `/delete-account`)
- `web/.well-known/assetlinks.json` — Android Digital Asset Links (`delegate_permission/common.handle_all_urls`) for package `com.jyotirmoyb.udhaar`
- `web/design-tokens.css` — Unified CSS design system tokens
- `web/manifest.json` & `web/sw.js` — Web App Manifest and offline static shell service worker (`udhaar-shell-v35`)

---

## 2. Pre-Deployment Automated Verification Checklist

Before deploying changes to production, run the automated validation pipeline:

```bash
# 1. Build production assets, bundle Web Ledger (/ledger/), and verify CSP/budgets:
npm install --ignore-scripts
npm run build

# 2. Verify Launch Checklist references:
node scripts/verify-launch-checklist.js

# 3. Run web unit, contract & action-schema test suites:
npm run test:web

# 4. Run Firestore Security Rules tests in local Firebase Emulator:
npx firebase emulators:exec --project demo-udhaar-spark --only auth,firestore \
  "npm --prefix rules-tests test"

# 5. Run Android unit & Robolectric test suite:
./gradlew :app:testDebugUnitTest
```

All commands must complete with **0 errors and 0 failures**.

---

## 3. Deploy Hosting, Firestore Rules & Indexes (Google Cloud Shell)

### Step-by-Step Deployment

1. **Clone or pull your repository in Cloud Shell (or local terminal):**
   ```bash
   # First time:
   git clone https://github.com/JyotirmoyBhowmik/Udhaar.git
   cd Udhaar

   # Or update an existing clone:
   cd ~/Udhaar && git pull
   ```

2. **Build & Deploy Spark resources (`hosting`, `firestore:rules`, `firestore:indexes`):**
   ```bash
   npm install --ignore-scripts
   npm run build
   npx firebase-tools deploy --only hosting,firestore:rules,firestore:indexes --project <YOUR_FIREBASE_PROJECT_ID>
   ```

3. **Deploy Web Hosting Only (Fastest — updates landing, legal pages, and `/u/` portal immediately):**
   ```bash
   npm run build
   npx firebase-tools deploy --only hosting --project <YOUR_FIREBASE_PROJECT_ID>
   ```

---

## 4. Custom Domain (`udhaar.jyotirmoyb.com`) & App Links Verification

1. **Firebase Console -> Hosting -> Add custom domain:**
   - Enter `udhaar.jyotirmoyb.com`.
2. **DNS (`jyotirmoyb.com`):**
   - If using Cloudflare, set **Proxy status = DNS only (Grey Cloud)** on the verification `TXT` record and `CNAME`/`A` record so Firebase can provision SSL and Google Play can verify `.well-known/assetlinks.json` without proxy interference.
3. **Verify HTTP 200 & JSON Headers:**
   ```bash
   curl -I https://udhaar.jyotirmoyb.com/.well-known/assetlinks.json
   curl -I https://udhaar.jyotirmoyb.com/privacy.html
   curl -I https://udhaar.jyotirmoyb.com/terms.html
   ```
4. **Verify Android App Links on Device via ADB:**
   ```bash
   adb shell pm verify-app-links --re-verify com.jyotirmoyb.udhaar
   adb shell pm get-app-links com.jyotirmoyb.udhaar
   ```
