# BibleNova AI — AI Content Moderation & Report Review Workflow

## 1. Storage & Security
- Reports submitted from **Ask AI → Flag / Report** call authenticated `POST /api/v1/report-ai` (requires valid non-anonymous Firebase ID token; rate-limited to 10 reports / 15 min per user/IP).
- Persisted in Cloud Firestore collection **`ai_reports`** (document ID = first 32 hex chars of `SHA-256(reporterUid:messageId:reason)` to prevent duplicate spam).
- **Restricted access (`firestore.rules`):** Deploy [firestore.rules](firestore.rules) in Firebase Console so `user_age_policies`, `age_policy_requests`, `ai_reports`, `biblenova_quota_state`, and all other collections remain completely denied to direct mobile/web clients (`allow read, write: if false;`). Only Admin SDK / authorized reviewers in Firebase Console can inspect or update them.
- **Data minimization:** Stores truncated `queryPreview` (max 500 chars), `responseSnippet` (max 1,000 chars), `details` (max 500 chars), `reason` (allow-list enum), `reporterUid`, `status`, and timestamps. Raw prompt/reply content is never printed to ordinary server logs.

## 2. Review SLA & Triage Process
1. Open **Firebase Console → Firestore Database → `ai_reports`**, filter `status == "pending_review"`.
2. Prioritize by category:
   - **Critical (24 hours):** `Harmful, offensive, or inappropriate content` (self-harm, exploitation, hate, violence).
   - **Standard (72 hours):** `Inaccurate or misleading theology`, `Incorrect Scripture reference`, `Other theological concern`.
3. Update `status` to `"reviewing"`, `"resolved_no_action"`, or `"resolved_action_taken"`, adding internal `resolutionNotes`.
4. Feed verified issues back into `backend/services/aiModerationService.js` regression tests, `SYSTEM_PROMPT`, or retrieval rules.
5. Delete resolved report documents containing `queryPreview` / `responseSnippet` after **90 days** unless retained under a lawful safety hold.

## 3. Account Deletion & Privacy
- Reports are stored separately from local chats; user-requested deletion via `support@biblenovaai.website` removes `reporterUid`-linked report previews where not legally required for active abuse investigations.
