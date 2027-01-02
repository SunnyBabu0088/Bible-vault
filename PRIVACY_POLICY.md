# Privacy Policy for BibleNova AI

**Last updated:** January 2, 2027  
**Effective date:** January 2, 2027  
**Audience:** Adults **18 years of age and older (18+)**  
**Developer:** BibleNova AI Team  
**Support Contact:** support@biblenovaai.website  
**Official Website:** https://biblenovaai.website (redirects to https://www.biblenovaai.website)

> **18+ Adult-Only & Release Status Notice:**  
> BibleNova AI is designed exclusively for **adults aged 18+**. Google Play Store access uses **Target Audience: 18+ with Restrict Minor Access** where supported, and server-side adult age verification guards all live Gemini requests (`ADULT_POLICY_MODE=manual_review` on the backend; `LIVE_AI_ENABLED=true` is enabled exclusively for server-verified 18+ adult accounts). New paid subscriptions are temporarily paused (`NEW_PURCHASES_ENABLED=false`) until Google Play Developer API billing verification is active. Offline Bible reading, search, bookmarks, highlights, and notes never require an account.

---

## 1. Developer Identity & Contact
- **Application Name:** BibleNova AI
- **Android Package Name:** `com.biblevault.app`
- **Canonical Domain:** `biblenovaai.website`
- **Support & Privacy Email:** `support@biblenovaai.website`

---

## 2. Information We Collect & Process

### 2.1 Account & Authentication Information (Firebase Authentication & Google Sign-In)
- **When required:** Creating an account or signing in is **optional** for offline Bible reading, verse search, bookmarks, highlights, and notes. Sign-in is **required** in the updated app to use online **Ask AI** features, rewarded ad unlocks, and **BibleNova AI Pro** subscriptions.
- **Data processed:** Firebase User ID (`uid`), email address, display name, email verification status, authentication provider identifiers (Email/Password and/or Google Sign-In), and optional profile photo URL returned by Google Sign-In via Android Credential Manager.
- **Token handling:** Firebase ID tokens are sent securely over HTTPS in the `Authorization` header to authenticate requests to the BibleNova AI backend. Passwords and ID tokens are never logged by the app or backend.

### 2.2 AI Study Questions & Responses (Gemini via Server-Side Proxy — 18+ Only)
- **What is sent:** Normal questions check local Bible references and prepared answers first. Only when an **age-verified 18+ adult** explicitly taps **`Ask AI`** is the question, optional scripture verse context, and limited recent conversation history transmitted over HTTPS to the BibleNova AI backend server.
- **Third-party AI processing:** The backend proxies live enhancement requests exclusively to **Google Gemini** (`gemini-3.5-flash-lite`; Groq and DeepSeek are disabled). API keys remain strictly server-side using single-key compliance mode (never rotated to evade limits).
- **Unpaid-tier data notice & PII redaction:** When operating on unpaid Gemini Developer API quotas, Google's terms allow submitted prompts and outputs to be used to improve Google products/ML and reviewed by human reviewers. The backend automatically strips common PII patterns (emails, phone numbers, card/ID-like digit groups) before forwarding prompts, and users are warned **not** to share personal, financial, or health details in live AI prompts.
- **Local storage:** Your Ask AI conversation history is stored **locally on your device** in a sandboxed Room SQLite database (`biblevault_db`), scoped to your Firebase UID so other accounts on the same device cannot view or delete it. Normal sign-out hides your conversations in memory without deleting them from your device so they restore when you sign back in.
- **Privacy guarantee:** Your AI questions, Bible notes, bookmarks, and highlights are **never** sent to Firebase Analytics, sold, or used to build third-party advertising profiles.

### 2.3 Cloud Firestore (Backend Operational & Quota Records)
The BibleNova AI backend uses **Google Cloud Firestore** (Admin SDK) to enforce fair usage and ad-reward integrity:
- Daily AI answer quota counts and active reservations per Firebase UID (resets daily at `00:00:00 UTC`).
- Single-use AdMob Server-Side Verification (SSV) reward intents (`rewardNonce`, bound `userId`, `clientMessageId`, hashed message digest, status, expiration, and AdMob `transactionId` replay-protection records).
- Aggregate provider-wide daily usage counts (no prompt text or personal study notes are stored in Firestore).

### 2.4 Advertising & Consent (Google AdMob & UMP)
- **Free users (verified 18+ adults with ad eligibility/consent):** The app uses **Google Mobile Ads (AdMob)** to display optional SSV-verified rewarded ads (up to **3 Live AI answers/day**, **5 prepared Bible answers/day**, and **3 Story unlocks/day**, resetting daily at `00:00 UTC` / `5:30 AM IST`), frequency-capped interstitials, and native ads beneath non-empty answers. Banner ads are currently disabled in the release build configuration.
- **Pro subscribers:** Active, server-verified **BibleNova AI Pro** subscribers do not see ads anywhere in the app (up to 30 AI answers/day without rewarded ads).
- **Server-Side Verification (SSV):** For rewarded ads, Google AdMob sends a cryptographically signed callback to the BibleNova AI backend containing the bound `user_id` and single-use `custom_data` nonce to prevent fraud and replay.
- **Consent & Advertising ID:** The app integrates Google's **User Messaging Platform (UMP)** to obtain consent where required (such as EEA/UK). *(Note: Ensure your GDPR/UMP consent form is published in AdMob Console before distributing to EEA/UK users.)* The Google Mobile Ads SDK may access the Google Advertising ID and diagnostic/device signals for ad serving, measurement, and fraud prevention under Google's Privacy Policy.

### 2.5 Subscriptions & Payments (Google Play Billing)
- **In-app subscriptions:** BibleNova AI Pro subscriptions (`biblenova_pro_monthly`, `biblenova_pro_six_months`, `biblenova_pro_yearly`) are processed exclusively through **Google Play Billing** (v8+).
- **Data processed:** The app sends the Google Play `purchaseToken` and `productId` over HTTPS to the BibleNova AI backend for server-side verification with the Google Play Android Publisher API.
- **No payment card storage:** BibleNova AI never receives or stores your credit card, bank account, or billing address details.

### 2.6 Local Study Data & App Preferences
Stored locally on your device in sandboxed Room SQLite (`biblevault_db`) and Jetpack DataStore:
- Bookmarks, highlights, personal notes, and reading position/history.
- Ask AI conversation history (scoped by Firebase UID).
- Theme, color palette, reading mode, and cached subscription entitlement state.

These personal study items remain on your device unless you delete them or uninstall the app. BibleNova AI does **not** upload your bookmarks, notes, or highlights to our servers.

### 2.7 Voice Input & Text-to-Speech
- **Permission:** `android.permission.RECORD_AUDIO` (optional; requested only when you use voice input).
- **Processing:** Voice input uses Android's on-device / system Speech Recognition service to convert speech to text for search or Ask AI input. BibleNova AI does not record, store, or upload raw audio files to its servers.

### 2.8 Analytics & Services Not Currently Integrated
- **Firebase Analytics:** Integrated via the Firebase Android SDK for basic, aggregated app usage/event diagnostics. Bible notes, prayers, and AI conversation contents are never sent to Analytics.
- **Services NOT currently included in this Android build:** Firebase Crashlytics and Firebase App Check are **not** integrated in the current `app/build.gradle.kts` dependencies.

---

## 3. Permissions Used
- `android.permission.INTERNET` — Communicate with BibleNova AI backend, Firebase Authentication, AdMob, and Google Play Billing.
- `android.permission.ACCESS_NETWORK_STATE` — Detect offline/online state so the app fails gracefully when offline.
- `android.permission.RECORD_AUDIO` — Optional microphone access for voice search and voice input in Ask AI.
- `com.android.vending.BILLING` — Google Play Billing subscriptions.

---

## 4. Data Security & Retention
- **Encryption in transit:** All Android network communication enforces HTTPS (`cleartextTrafficPermitted="false"` in `network_security_config.xml`).
- **Debug logging:** Debug builds log only HTTP method/URL/status (`BASIC`), not request bodies, prompts, or purchase tokens. Release builds disable HTTP logging (`NONE`).
- **Retention:**
  - **Local device data (notes, bookmarks, highlights, AI chats):** Retained on your device until you clear it in Settings or uninstall the app.
  - **Daily AI quota counters (Firestore):** Reset automatically every day at `00:00:00 UTC`.
  - **Reward intents & SSV transaction IDs (Firestore):** Unused intents expire after 15 minutes; consumed/expired entries are pruned periodically (within ~48 hours of expiration) once no longer needed for replay protection. If an account is deleted, its quota and reward intent records are removed, while only an anonymized, non-PII SHA-256 anti-replay hash of previously verified/consumed AdMob transaction IDs is retained for up to 7 days to prevent reward replay abuse.
  - **Server operational logs (Render):** Retained per hosting provider defaults strictly for debugging, abuse prevention, and security diagnostics; authorization headers, ID tokens, signatures, and prompt contents are excluded from diagnostic logs.

---

## 5. Account & Data Deletion
You can delete your account and data at any time:

1. **Delete your BibleNova AI sign-in account (In-App):**
   - Go to **Settings → Account → Delete Account** (reauthentication may be required).
   - This permanently deletes your Firebase Authentication account.
2. **Delete server-side account & quota data (API / Request):**
   - Authenticated users can invoke `POST /api/v1/user/delete` (requires a valid Firebase ID token; unauthenticated requests are rejected with HTTP `401`). This deletes the caller's Firebase Authentication account and associated Firestore daily quota, reward intent, and linked transaction records.
3. **Clear local device data (In-App):**
   - **Settings → Clear AI Chat History** — Deletes only the currently signed-in account's locally saved Ask AI conversations.
   - **Settings → Data Management & Privacy → Delete All Account Data & Reset** — Permanently clears local bookmarks, notes, highlights, AI conversations, and preferences on the device.
4. **External web / email deletion request:**
   - Email **`support@biblenovaai.website`** with the subject line `"Account & Data Deletion Request"`.
   - External URL: `https://www.biblenovaai.website/data-deletion` (canonical domain `https://biblenovaai.website/data-deletion` redirects here).

Note: Deleting your BibleNova AI account does **not** automatically cancel an active Google Play subscription. Cancel or manage subscriptions in **Google Play → Payments & subscriptions → Subscriptions**.

---

## 6. Adults-Only Audience (18+), Age Verification & User Rights
- **Adults-only product:** BibleNova AI is intended exclusively for **adults aged 18+**. Bible Stories are provided as study narratives, dramatic scripts, and discussion prompts for **adult Bible study, parents, and adult educators** — never marketed directly to children or minors.
- **Fail-closed age verification (including existing installations):** The app collects a neutral `DD/MM/YYYY` entry locally in memory only to classify a coarse age band (`UNDER_13`, `AGE_13_15`, `AGE_16_17`, `ADULT_18_PLUS`, or `UNKNOWN`). **Raw dates of birth, Aadhaar/government ID numbers, ID images, and selfies are never stored or transmitted.** Self-declared `18+` status alone never grants verified adult access.
- **Under-18 and unverified accounts:** Offline Scripture reading remains accessible, while **Live Gemini AI, ads, Analytics collection, and AI subscriptions remain strictly blocked** until independent server-side adult verification (`user_age_policies/{uid}`) is confirmed. This rule applies uniformly to new and existing installations.
- **AI Safety & Reporting:** User prompts and AI outputs (English, Telugu, and mixed-language), including cached responses, pass through server-side moderation before delivery. Flagged AI responses submitted from the app are persisted securely in Cloud Firestore (`ai_reports`) for moderation review.
- **Data Rights:** Depending on your jurisdiction (e.g., GDPR, CCPA, India DPDP Act), you may request access, correction, erasure, or withdrawal of consent by emailing **`support@biblenovaai.website`**.

---

## 7. Bible Content Attribution
- **English (KJV):** King James Version (Public Domain, standard 66 books / 1,189 chapters / 31,102 verses).
- **Telugu:** Telugu Bible (MIT License, Arul John).

---

## 8. Changes to This Policy & Contact
We may update this Privacy Policy as features or compliance requirements evolve. Updated versions will be published at `https://biblenovaai.website/privacy` (redirects to `https://www.biblenovaai.website/privacy`) with a revised "Last updated" date.

For privacy inquiries, data rights requests, or support:
- **Email:** `support@biblenovaai.website`
- **Website:** `https://biblenovaai.website`
