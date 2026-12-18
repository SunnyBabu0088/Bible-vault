# BibleNova AI
> **Personal Bible Study & AI Assistant**

BibleNova AI is a modern, privacy-focused, and intelligent personal Bible study platform. Built as a high-performance native Android application paired with a robust AI-powered backend, BibleNova AI empowers believers, students, and scholars to read scripture, explore cross-references, track reading journeys, take rich study notes, and ask deep theological questions backed by Scripture-grounded AI models.

---

## 🌟 Major Features

- **📖 Scripture Reader**: Seamless reading experience across Old and New Testaments with quick navigation and reading progress tracking.
- **🤖 Faith AI Assistant**: Scripture-grounded theological question answering powered by Google Gemini and Groq failover intelligence.
- **📚 Smart Study & Trace**: Interactive Bible study workflows, topical cross-referencing, and character/event tracing.
- **📝 Notes & Bookmarks**: Local-first annotations, verse highlighting, study reflections, and bookmark management.
- **🔒 Privacy & Security**: No unnecessary telemetry; API keys and secrets stay securely on the backend with client-side rate limits and app integrity checks.
- **⚡ Offline-First Architecture**: Core scripture browsing and local annotations remain functional without network connectivity.

---

## 🏗️ Architecture Overview

The BibleVault repository encompasses both the mobile client and the dedicated AI proxy backend:

```
BibleVault/
├── app/                           # Native Android Application (Jetpack Compose + Kotlin)
│   ├── src/main/java/com/biblevault/app/
│   │   ├── core/                  # Design system, common components, network helpers
│   │   ├── data/                  # Repositories, Room DB, local data sources
│   │   ├── di/                    # Dependency Injection (Hilt)
│   │   ├── domain/                # Use cases, models, domain logic
│   │   └── feature/               # UI features: bible, ask, study, notes, bookmarks, settings
│   └── src/main/res/              # Android resources, themes, drawables
├── backend/                       # Node.js AI Proxy & Study Services
│   ├── middleware/                # Rate limiting, CORS, auth, error handling
│   ├── services/                  # Gemini & Groq AI orchestration & failover
│   ├── config.js                  # Centralized configuration & environment loader
│   ├── server.js                  # Express API gateway
│   ├── Dockerfile                 # Production container image
│   └── render.yaml                # Infrastructure-as-code for Render deployment
├── .gitignore                     # Git ignore rules protecting keys and build outputs
├── .env.example                   # Root environment configuration template
└── README.md                      # Project documentation
```

---

## 📱 Frontend / Mobile (Android)

- **Language & Framework**: 100% Kotlin with modern Jetpack Compose declarative UI.
- **Architecture**: MVI / MVVM Clean Architecture with Unidirectional Data Flow (UDF).
- **Dependency Injection**: Google Dagger / Hilt.
- **Local Storage**: Room / SQLite for local database persistence and cached scripture data.
- **Networking**: Ktor / Retrofit HTTP client with Coroutines and Kotlin Flows.

### Building & Running Mobile

1. Open the project in **Android Studio (Ladybug or newer)**.
2. Ensure you have the Android SDK 34/35 installed.
3. Configure `keystore.properties` (see `keystore.properties.example`) if signing a release APK/AAB.
4. Run `./gradlew assembleDebug` or click **Run** in Android Studio.

---

## 🖥️ Backend AI Service

The backend functions as a secure gateway for AI features, preventing exposure of API keys on mobile clients and enforcing strict rate limits and caching.

- **Runtime**: Node.js (v18+) with Express.
- **AI Integrations**:
  - **Google Gemini**: Primary model provider (e.g., `gemini-2.5-flash`).
  - **Groq Cloud**: High-speed secondary/failover model provider.
- **Resilience**: In-memory response caching, multi-key rotation pools, and request concurrency throttling.

### Setting Up Backend Locally

1. Navigate to the backend directory:
   ```bash
   cd backend
   ```
2. Install dependencies:
   ```bash
   npm install
   ```
3. Copy environment configuration:
   ```bash
   cp .env.example .env
   ```
4. Fill in your `GEMINI_API_KEY` (and optional `GROQ_API_KEY_1`) in `backend/.env`.
5. Start development server:
   ```bash
   npm run dev
   ```

---

## 🔐 Environment Variables

Never commit real keys or `.env` files to version control. Reference the provided `.env.example` templates:

| Variable | Description | Default |
|---|---|---|
| `PORT` | Backend listening port | `3000` |
| `NODE_ENV` | Application environment (`development` / `production`) | `production` |
| `ALLOWED_ORIGINS` | Comma-separated allowed origins for CORS | `https://biblevault.app` |
| `GEMINI_API_KEY` | Google AI Studio API key | *Required* |
| `GEMINI_MODEL` | Google Gemini model identifier | `gemini-2.5-flash` |
| `GROQ_API_KEY_1` | Groq API key for failover pool | *Optional* |
| `GROQ_MODEL` | Groq model identifier | `openai/gpt-oss-20b` |
| `AI_RPM_LIMIT` | Per-client rate limit for AI queries | `60` |

---

## 🚀 Deployment

The backend is fully containerized and includes native deployment descriptors:
- **Render**: Connect the repository and deploy using `backend/render.yaml` or Docker runtime.
- **Railway**: Native `backend/railway.json` configuration included.
- **Docker**:
  ```bash
  docker build -t biblevault-backend ./backend
  docker run -p 3000:3000 --env-file ./backend/.env biblevault-backend
  ```

---

## 🛡️ Security & Privacy

- All sensitive keys (`.env`, `*.jks`, `keystore.properties`, service account credentials) are strictly excluded via `.gitignore`.
- API endpoints are protected with rate limiting and origin verification.
- Mobile client communicates only with authorized endpoints using HTTPS.

---

## 📄 License & Legal

Please review [PRIVACY_POLICY.md](PRIVACY_POLICY.md), [TERMS_OF_SERVICE.md](TERMS_OF_SERVICE.md), and [GOOGLE_PLAY_DATA_SAFETY.md](GOOGLE_PLAY_DATA_SAFETY.md) for compliance and governance details.
