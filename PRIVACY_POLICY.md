# Privacy Policy for BibleVault

**Last updated:** September 25, 2026  
**Effective date:** September 25, 2026  
**Developer:** BibleVault Team (Contact: support@biblevault.app)

---

## 1. Introduction
Welcome to **BibleVault**. We are deeply committed to protecting your privacy and spiritual journey. This Privacy Policy details how BibleVault ("we", "us", or "our") collects, uses, and safeguards information when you use our mobile application (the "App") and associated backend services.

## 2. Developer Identity
- **Application Name:** BibleVault
- **Package Name:** `com.biblevault.app`
- **Developer/Publisher:** BibleVault Team
- **Official Contact:** support@biblevault.app
- **Official Website:** https://biblevault.app

## 3. Contact Information & Data Protection
If you have questions, data protection requests, or concerns regarding your privacy:
- **Email:** support@biblevault.app
- **Data Protection Officer / Privacy Lead:** privacy@biblevault.app
- **Postal Address:** [Physical business address placeholder for developer]

---

## 4. Information Collected
BibleVault is architected on an **offline-first and privacy-respecting** principle. We minimize data collection to the maximum extent possible.

### 5. Information Provided by Users
- **Verse Bookmarks & Favorites:** Scripture verses saved for reflection (stored locally on device).
- **Personal Notes:** Notes written on scripture passages (stored locally on device).
- **Verse Highlights:** Highlight colors applied to scripture verses (stored locally on device).
- **AI Prompts / Study Questions:** Theological and scripture questions you type in the "Ask" tab to query the Bible AI assistant.

### 6. Automatically Collected Information
- **Local Reading State:** Last viewed book, chapter, verse, and scroll offset to restore your reading progress upon opening the app.
- **Theme Preferences:** Selected color palette and light/dark theme preference.
- **Diagnostic & Crash Data:** Standard crash logs (stack traces without user PII) if reported via Google Play or Firebase Crashlytics.
- **Device & Network Information:** Basic connection state (online/offline) checked locally on the device to optimize network requests.

### 7. Account Information
- **No Mandatory Account:** BibleVault does NOT require account creation, registration, email address, password, or phone number to read Scripture, search verses, highlight text, save notes, or ask Bible AI questions.
- **Anonymous/Device Identity:** When communicating with the backend AI service, requests utilize ephemeral client identifiers or Firebase App Check tokens for rate limiting and bot prevention.

### 8. User-Generated Content
All user-generated study content (notes, bookmarks, highlights) remains on your physical device in an encrypted/sandboxed SQLite Room database (`BibleVaultDatabase`). We do NOT upload or index your personal study notes on our servers.

### 9. Messages, Stories, Posts, Reels, Calls, WebRTC
- **Not Present:** BibleVault is a sacred scripture reading and study application. It does not contain public social feeds, direct messaging between users, stories, reels, posts, video/audio calls, or WebRTC functionality.

### 12. Study Data
All reading plans, search queries, and reading progress reside locally on your device.

### 13. AI Conversations
When you submit a question in the "Ask" tab:
1. The question and contextually retrieved public-domain scripture verses are transmitted over an encrypted HTTPS connection to the BibleVault backend.
2. The backend verifies request integrity and queries Google Gemini / Groq API models to produce an authoritative theological reply.
3. AI responses and prompt history are saved locally on your device so you can view past answers offline.
4. AI queries are NEVER sold, shared for marketing, or used to build commercial advertising profiles.

### 14. Bible Content
- All Bible text data included in BibleVault consists of the King James Version (Public Domain) and Telugu Bible (licensed under the MIT License by Arul John). Bible text is stored on-device in application assets and Room database tables.

---

## 15. Third-Party Services & Integrations
BibleVault integrates only with reputable cloud infrastructure providers:
- **Google Play Services:** App distribution, in-app updates, and Play Integrity.
- **Google Firebase:**
  - Firebase App Check: Attests app integrity to block automated scraping.
  - Firebase Analytics & Crashlytics: Aggregated, anonymized crash reports.
- **AI Providers (Server-Side Proxy Only):**
  - Google Gemini API (`@google/generative-ai`)
  - Groq Cloud API
  *Note:* Android clients never interact directly with AI provider APIs; all interactions pass through the authenticated BibleVault backend proxy. API keys are strictly kept server-side.

### 17. Advertising & AdMob
- **BibleVault is 100% Ad-Free.**
- AdMob, advertising SDKs, and third-party ad networks are NOT included in BibleVault.
- We do NOT collect Advertising ID (AAID) for tracking.

---

## 22. Data Storage, Security & Retention
- **Local Storage:** All personal study data is stored locally in private application sandbox storage (`dataStore` and SQLite Room database).
- **Encryption in Transit:** All network communication with the BibleVault backend enforces Transport Layer Security (TLS 1.3 / HTTPS). Cleartext HTTP is disallowed by default.
- **Data Retention:**
  - Local notes, bookmarks, and chat history remain on your device until you choose to delete them or uninstall the app.
  - Ephemeral backend transit logs are retained for a maximum of 14 days solely for rate limiting, security monitoring, and debugging, after which they are automatically purged.

---

## 27. Account & Data Deletion
Users retain full control over their data at all times:

1. **In-App Data Deletion:**
   - Navigate to **Settings → Data Management & Privacy → Delete All Account Data & Reset**.
   - Confirming will permanently and irrevocably wipe all bookmarks, notes, highlights, AI chat conversations, and reading preferences from your device.
   - You may also clear AI chat history individually via **Settings → Clear AI Chat History**.

2. **External Web Data Deletion Resource:**
   - In compliance with Google Play requirements for data deletion, users may submit an external request to purge any associated backend logs or cached data at:  
     **https://biblevault.app/data-deletion**
   - Alternatively, email `privacy@biblevault.app` with the subject line "Data Deletion Request".

---

## 28. User Rights (GDPR / CCPA / DPDP)
Depending on your jurisdiction, you have the right to:
- Access the personal data held about you.
- Request erasure of your data ("Right to be Forgotten").
- Restrict or object to processing of your data.
- Withdraw consent at any time.

Because your study data is stored locally on your device, you can exercise your right to access or erase data directly within the app at any time without needing our intervention.

## 29. Children's Privacy
BibleVault is suitable for users of all ages interested in reading the Holy Bible. We do not knowingly collect personal identifiable information from children under 13 years of age.

## 30. Changes to this Policy
We may update this Privacy Policy from time to time. Any changes will be posted within the App under **Settings → Legal & Policies → Privacy Policy** with an updated revision date.

## 31. Contact
For any questions regarding this Privacy Policy:
- **Email:** support@biblevault.app / privacy@biblevault.app
- **Website:** https://biblevault.app
