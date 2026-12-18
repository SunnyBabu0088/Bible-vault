# Google Play Data Safety Preparation Report

**App:** BibleNova AI (`com.biblevault.app`)  
**Target SDK:** 36 (Android 16)  
**Min SDK:** 26 (Android 8.0)  
**Date:** September 25, 2026  

---

## Overview

Google Play's Data Safety form requires developers to declare what data is collected, whether it is shared with third parties, encryption status, and whether users can request data deletion.

BibleNova AI is an **offline-first** application with an **optional Bible AI study assistant**.

---

## 1. Data Collection & Sharing Summary

| Question | Answer | Notes |
|:---|:---|:---|
| **Does your app collect or share any user data?** | **Yes** | Ephemeral AI prompts sent to backend for answer generation, and crash logs/diagnostics via Google Play. |
| **Is all user data collected by your app encrypted in transit?** | **Yes** | All network traffic uses HTTPS (TLS 1.3). Cleartext is disallowed. |
| **Do you provide a way for users to request that their data be deleted?** | **Yes** | Both **in-app** (Settings → Delete All Account Data & Reset) and **external web resource** (`https://biblevault.app/data-deletion`). |
| **Does your app require user account creation?** | **No** | App can be fully used without any registration or account creation. |

---

## 2. Detailed Data Types Breakdown

### A. Location
- **Collected:** No
- **Shared:** No

### B. Personal Info (Name, Email, Phone, Address, User IDs)
- **Collected:** No (optional anonymous Firebase App Check / device verification token used only for abuse prevention)
- **Shared:** No

### C. Financial Info
- **Collected:** No
- **Shared:** No

### D. Health & Fitness
- **Collected:** No
- **Shared:** No

### E. Messages / Social Content
- **Emails:** No
- **SMS/MMS:** No
- **In-App Messages / Chat with other users:** No (BibleNova AI has NO user-to-user chat, social feeds, stories, or reels)

### F. Photos & Videos
- **Collected:** No
- **Shared:** No

### G. Audio Files (Voice / Speech Input)
- **Voice or Sound Recordings:**
  - **Collected:** Yes (Ephemeral audio input only when user explicitly activates the microphone for speech-to-text query entry in the AI assistant).
  - **Stored:** No (processed in real-time by Android Speech Recognition services and immediately discarded; never saved to disk or uploaded to developer servers).
  - **Shared:** No.
  - **Purpose:** App functionality (Voice search & voice input).
  - **Optional or Required:** Optional (user can always type queries manually).

### H. Files & Documents
- **Collected:** No (user notes and bookmarks are stored in local SQLite database on device, never uploaded)
- **Shared:** No

### I. App Activity
- **In-app search history / AI prompts:**
  - **Collected:** Yes (ephemerally processed by backend AI proxy to return scripture explanation)
  - **Shared:** Yes (passed securely to AI models: Google Gemini / Groq Cloud APIs for response generation)
  - **Purpose:** App functionality (Bible AI study assistant)
  - **Optional or Required:** Optional (user only uses when asking questions in "Ask" tab)
  - **Encrypted in transit:** Yes (HTTPS)
  - **Can user request deletion:** Yes (in-app "Clear AI History" & web deletion request)

### J. App Info & Performance
- **Crash logs:**
  - **Collected:** Yes
  - **Shared:** Yes (with Google Play / Firebase Crashlytics)
  - **Purpose:** Analytics & Diagnostics (fixing crashes)
  - **Optional or Required:** Required for crash monitoring
  - **Encrypted in transit:** Yes (HTTPS)
- **Diagnostics:**
  - **Collected:** Yes (performance metrics)
  - **Shared:** No

### K. Device or Other IDs
- **Collected:** Yes (Firebase App Check token / installation ID for fraud prevention and rate limiting; Google Advertising ID accessed by Google Mobile Ads SDK subject to UMP consent)
- **Shared:** Yes (Google Firebase & Google Mobile Ads / AdMob infrastructure)
- **Purpose:** Fraud prevention, security, integrity, and advertising/analytics
- **Encrypted in transit:** Yes

---

## 3. Play Console Form Quick Reference

When completing the Google Play Console Data Safety section:

1. **Data transfer on behalf of user:** Yes
2. **Data encrypted in transit:** Yes
3. **Data deletion mechanism:**
   - URL: `https://biblevault.app/data-deletion`
   - In-app deletion: Yes
4. **Target Audience:** All ages / 13+ (compliant with UMP consent, no children's data collection)
5. **Ads Declaration:**
   - Select: **"Yes, my app contains ads"** (Google AdMob + User Messaging Platform)
6. **Government / News / COVID-19 Declarations:** Not applicable (None)
7. **App Access:**
   - Select: **"All functionality is available without special access restrictions"** (no credentials required)
