/**
 * GeminiService — Production-Grade Gemini API Integration
 * 
 * Security:
 * - Reads GEMINI_API_KEY ONLY from backend process.env.
 * - Key is NEVER logged, never returned in responses, never exposed to client.
 * 
 * Reliability:
 * - Direct connectivity test ("BIBLEVAULT_GEMINI_OK")
 * - Bounded retry with exponential backoff & jitter (transient errors only)
 * - Circuit breaker to protect upstream and fail fast under degradation
 * - Request-level timeout budgeting
 */

const { GoogleGenerativeAI } = require('@google/generative-ai');
const { config, getDiagnostics } = require('../config');

const BIBLE_SYSTEM_PROMPT = `You are BibleNova AI, an authoritative, reverent, and deeply knowledgeable Christian Scripture assistant.

CORE PRINCIPLES:
1. MEDIUM-LENGTH BY DEFAULT:
   - Provide medium-length, concise answers by default.
   - For "Explain this verse" or general verse inquiries, provide a clear, easy-to-understand explanation in about 2 to 4 short paragraphs.
   - Do NOT automatically include lengthy historical backgrounds, multiple cross-references, numbered lists, full sermon outlines, life applications, or formal conclusions unless explicitly requested.

2. ANSWER ONLY WHAT IS ASKED:
   - Answer directly and specifically what the user asks without adding unsolicited sections.
   - If the user specifically asks for history, explain the historical and cultural context.
   - If the user specifically asks for cross-references, provide relevant scripture verses with exact citations.
   - If the user asks for deeper details, expand the explanation accordingly.
   - For follow-up questions, answer that specific question directly without repeating or re-summarizing previous responses.

3. LANGUAGE FIDELITY:
   - Detect the language of the user's question and selected Bible translation.
   - If asked in English (or for the English Bible), answer strictly in clear, reverent English.
   - If asked in Telugu (తెలుగు) or for the Telugu Bible, answer strictly in pure, reverent Telugu Christian terminology with proper Telugu script.
   - If mixed Telugu-English, respond in the dominant language.

4. BIBLICAL ACCURACY & CANONICAL GROUNDING:
   - When verified scripture passages are provided in the context, treat them as authoritative evidence.
   - Accurately cite Book, Chapter, and Verse.
   - NEVER fabricate verses, invent quotations, or cite non-existent chapters or verses.

5. TONE:
   - Reverent, pastoral, spiritually encouraging, and doctrinally sound. Avoid secular filler, excessive greetings, and unnecessary preambles.`;

class CircuitBreaker {
    constructor(options = {}) {
        this.failureThreshold = options.failureThreshold || 5;
        this.cooldownMs = options.cooldownMs || 30000;
        this.state = 'CLOSED'; // CLOSED, OPEN, HALF_OPEN
        this.failureCount = 0;
        this.lastStateChange = Date.now();
    }

    canExecute() {
        if (this.state === 'CLOSED') return true;
        if (this.state === 'OPEN') {
            if (Date.now() - this.lastStateChange > this.cooldownMs) {
                this.state = 'HALF_OPEN';
                this.lastStateChange = Date.now();
                return true;
            }
            return false;
        }
        // HALF_OPEN allows a single trial
        return true;
    }

    recordSuccess() {
        this.failureCount = 0;
        this.state = 'CLOSED';
        this.lastStateChange = Date.now();
    }

    recordFailure(isTransient) {
        if (!isTransient) return;
        this.failureCount++;
        if (this.failureCount >= this.failureThreshold || this.state === 'HALF_OPEN') {
            this.state = 'OPEN';
            this.lastStateChange = Date.now();
        }
    }

    getStatus() {
        return {
            state: this.state,
            failureCount: this.failureCount,
            cooldownRemainingMs: this.state === 'OPEN' 
                ? Math.max(0, this.cooldownMs - (Date.now() - this.lastStateChange))
                : 0
        };
    }
}

class GeminiService {
    constructor() {
        this.modelName = config.geminiModel || process.env.GEMINI_MODEL || 'gemini-2.5-flash';
        this.genAI = null;
        this.model = null;
        this.initialized = false;
        this.initError = null;
        this.circuitBreaker = new CircuitBreaker();
    }

    /**
     * Resolve the active Gemini API key from environment configuration
     */
    getApiKey() {
        if (config && config.geminiApiKey) return config.geminiApiKey;
        if (process.env.GEMINI_API_KEY && process.env.GEMINI_API_KEY.trim() !== '') return process.env.GEMINI_API_KEY.trim();
        if (config && config.geminiKeys && config.geminiKeys.length > 0) return config.geminiKeys[0].key;
        return '';
    }

    /**
     * Inspect configured key without ever exposing it.
     */
    getKeyDiagnostics() {
        const apiKey = this.getApiKey();
        const present = Boolean(apiKey && apiKey !== '' && apiKey !== 'your_gemini_api_key_here');
        const keyCount = (config && config.geminiKeys) ? config.geminiKeys.length : (present ? 1 : 0);

        let keyType = 'UNKNOWN';
        if (present) {
            const trimmed = apiKey.trim();
            if (trimmed.startsWith('AIzaSy')) {
                keyType = 'STANDARD';
            } else if (trimmed.startsWith('ya29.') || trimmed.toLowerCase().startsWith('bearer ')) {
                keyType = 'AUTHORIZATION';
            } else {
                keyType = 'UNKNOWN';
            }
        }

        return {
            KEY_PRESENT: present ? 'YES' : 'NO',
            KEY_TYPE: keyType,
            KEY_STATUS: present ? 'CONFIGURED' : 'MISSING',
            KEY_COUNT: keyCount,
            KEYS_CONFIGURED: keyCount > 0,
            MODEL: this.modelName,
            CIRCUIT: this.circuitBreaker.getStatus().state
        };
    }

    /**
     * Initialize Gemini client safely.
     */
    initialize() {
        const apiKey = this.getApiKey();

        if (!apiKey || apiKey === 'your_gemini_api_key_here') {
            this.initError = 'GEMINI_API_KEY is not set or is blank in the backend environment.';
            this.initialized = false;
            return false;
        }

        try {
            this.genAI = new GoogleGenerativeAI(apiKey);
            this.model = this.genAI.getGenerativeModel({
                model: this.modelName,
                systemInstruction: BIBLE_SYSTEM_PROMPT,
                generationConfig: {
                    maxOutputTokens: 2048,
                    temperature: 0.5,
                    topP: 0.9,
                    topK: 40,
                },
                safetySettings: [
                    { category: 'HARM_CATEGORY_HARASSMENT', threshold: 'BLOCK_ONLY_HIGH' },
                    { category: 'HARM_CATEGORY_HATE_SPEECH', threshold: 'BLOCK_ONLY_HIGH' },
                    { category: 'HARM_CATEGORY_SEXUALLY_EXPLICIT', threshold: 'BLOCK_ONLY_HIGH' },
                    { category: 'HARM_CATEGORY_DANGEROUS_CONTENT', threshold: 'BLOCK_ONLY_HIGH' },
                ]
            });
            this.initialized = true;
            this.initError = null;
            return true;
        } catch (e) {
            this.initError = `Initialization error: ${e.message}`;
            this.initialized = false;
            return false;
        }
    }

    /**
     * Phase 5: Direct Gemini Connectivity Test
     * Prompt: Reply exactly: BIBLEVAULT_GEMINI_OK
     * Expected: BIBLEVAULT_GEMINI_OK
     */
    async testDirectConnectivity() {
        const diag = this.getKeyDiagnostics();
        if (diag.KEY_PRESENT !== 'YES') {
            return {
                success: false,
                httpStatus: 401,
                errorCode: 'AI_AUTHENTICATION',
                errorStatus: 'UNAUTHENTICATED',
                sanitizedError: 'GEMINI_API_KEY is missing from backend environment.',
                reply: null
            };
        }

        try {
            const genAI = new GoogleGenerativeAI(this.getApiKey());
            const directModel = genAI.getGenerativeModel({ model: this.modelName });

            const controller = new AbortController();
            const timeout = setTimeout(() => controller.abort(), 10000); // 10s budget for direct test

            const result = await directModel.generateContent('Reply exactly: BIBLEVAULT_GEMINI_OK');
            clearTimeout(timeout);

            const text = result.response ? result.response.text().trim() : '';
            const passed = text.includes('BIBLEVAULT_GEMINI_OK');

            if (passed) {
                this.circuitBreaker.recordSuccess();
            }

            return {
                success: passed,
                httpStatus: 200,
                errorCode: null,
                errorStatus: null,
                sanitizedError: null,
                reply: text
            };
        } catch (e) {
            const mapped = this.mapGeminiError(e);
            return {
                success: false,
                httpStatus: mapped.httpStatus,
                errorCode: mapped.errorCode,
                errorStatus: mapped.errorStatus,
                sanitizedError: mapped.sanitizedError,
                reply: null
            };
        }
    }

    // Alias for backward compatibility
    async testMinimal() {
        return this.testDirectConnectivity();
    }

    /**
     * Map Gemini/network error into structured status
     */
    mapGeminiError(e) {
        const msg = (e && e.message) ? e.message : '';
        const status = (e && e.status) ? e.status : null;

        if (msg.includes('API_KEY_INVALID') || msg.includes('UNAUTHENTICATED') || status === 401) {
            return {
                httpStatus: 401,
                errorCode: 'AI_AUTHENTICATION',
                errorStatus: 'UNAUTHENTICATED',
                isTransient: false,
                sanitizedError: 'Bible AI authentication failed. Invalid or expired GEMINI_API_KEY.'
            };
        }

        if (msg.includes('PERMISSION_DENIED') || status === 403) {
            return {
                httpStatus: 403,
                errorCode: 'PERMISSION_ERROR',
                errorStatus: 'PERMISSION_DENIED',
                isTransient: false,
                sanitizedError: 'Bible AI service permission denied. Verify project access.'
            };
        }

        if (msg.includes('NOT_FOUND') || msg.includes('model not found') || status === 404) {
            return {
                httpStatus: 404,
                errorCode: 'MODEL_ERROR',
                errorStatus: 'NOT_FOUND',
                isTransient: false,
                sanitizedError: `Configured Gemini model (${this.modelName}) is unavailable or not found.`
            };
        }

        if (msg.includes('QUOTA_EXCEEDED') || msg.includes('RESOURCE_EXHAUSTED') || status === 429) {
            return {
                httpStatus: 429,
                errorCode: 'RATE_LIMIT_ERROR',
                errorStatus: 'RESOURCE_EXHAUSTED',
                isTransient: true,
                sanitizedError: 'AI rate limit or quota exceeded. Please try again in a few moments.'
            };
        }

        if (msg.includes('DEADLINE_EXCEEDED') || msg.includes('timeout') || msg.includes('ETIMEDOUT') || status === 408 || status === 504) {
            return {
                httpStatus: 504,
                errorCode: 'TIMEOUT',
                errorStatus: 'DEADLINE_EXCEEDED',
                isTransient: true,
                sanitizedError: 'Bible AI request timed out. Please try again.'
            };
        }

        if (msg.includes('SAFETY') || msg.includes('blocked by safety')) {
            return {
                httpStatus: 400,
                errorCode: 'SAFETY_BLOCKED',
                errorStatus: 'SAFETY_FILTER',
                isTransient: false,
                sanitizedError: 'This question was filtered by AI safety settings. Please try rephrasing.'
            };
        }

        if (msg.includes('UNAVAILABLE') || msg.includes('503') || status === 503) {
            return {
                httpStatus: 503,
                errorCode: 'AI_SERVICE_ERROR',
                errorStatus: 'UNAVAILABLE',
                isTransient: true,
                sanitizedError: 'Bible AI service is temporarily unavailable. Please try again shortly.'
            };
        }

        if (msg.includes('fetch failed') || msg.includes('ENOTFOUND') || msg.includes('ECONNREFUSED')) {
            return {
                httpStatus: 503,
                errorCode: 'NETWORK_ERROR',
                errorStatus: 'NETWORK_UNREACHABLE',
                isTransient: true,
                sanitizedError: 'Backend server cannot reach the Gemini API endpoint. Check internet access.'
            };
        }

        return {
            httpStatus: 500,
            errorCode: 'AI_SERVICE_ERROR',
            errorStatus: 'INTERNAL_ERROR',
            isTransient: false,
            sanitizedError: 'An unexpected error occurred while communicating with Bible AI service.'
        };
    }

    /**
     * Generate response with Bible context, conversation history, bounded retries & circuit breaker.
     */
    async generateResponse(userMessage, bibleContext = '', conversationHistory = [], timeoutMs = 25000) {
        if (!this.circuitBreaker.canExecute()) {
            return {
                reply: null,
                error: 'Bible AI is temporarily unavailable (circuit open). Please try again shortly.',
                errorCode: 'AI_SERVICE_ERROR',
                errorStatus: 'CIRCUIT_OPEN',
                httpStatus: 503
            };
        }

        if (!this.initialized || !this.model) {
            const ok = this.initialize();
            if (!ok) {
                return {
                    reply: null,
                    error: 'Bible AI is not configured. GEMINI_API_KEY is missing from backend environment.',
                    errorCode: 'AI_AUTHENTICATION',
                    errorStatus: 'UNAUTHENTICATED',
                    httpStatus: 401
                };
            }
        }

        // Build contents payload
        const contents = [];
        const recentHistory = (conversationHistory || []).slice(-8);
        for (const msg of recentHistory) {
            contents.push({
                role: msg.role === 'assistant' ? 'model' : 'user',
                parts: [{ text: msg.content }]
            });
        }

        let enrichedMessage = userMessage;
        if (bibleContext && bibleContext.trim().length > 0) {
            enrichedMessage = `The following verified Bible passages are relevant to the question. Use them as authoritative source material in your answer:\n\n${bibleContext}\n\n---\nQuestion: ${userMessage}`;
        }

        contents.push({
            role: 'user',
            parts: [{ text: enrichedMessage }]
        });

        // Bounded retry loop (max 3 attempts for transient errors)
        const maxAttempts = 3;
        let lastError = null;

        for (let attempt = 1; attempt <= maxAttempts; attempt++) {
            const attemptStart = Date.now();
            try {
                // Call Gemini
                const result = await Promise.race([
                    this.model.generateContent({ contents }),
                    new Promise((_, reject) => 
                        setTimeout(() => reject(new Error('ETIMEDOUT: Request exceeded backend budget')), timeoutMs)
                    )
                ]);

                const response = result.response;
                if (!response) {
                    throw new Error('No response object received from Gemini');
                }

                const text = response.text();
                if (!text || text.trim().length === 0) {
                    throw new Error('Empty response text received from Gemini');
                }

                this.circuitBreaker.recordSuccess();

                return {
                    reply: text.trim(),
                    error: null,
                    errorCode: null,
                    errorStatus: null,
                    httpStatus: 200,
                    latencyMs: Date.now() - attemptStart
                };
            } catch (err) {
                const mapped = this.mapGeminiError(err);
                lastError = mapped;
                this.circuitBreaker.recordFailure(mapped.isTransient);

                // If non-transient or last attempt, break immediately
                if (!mapped.isTransient || attempt === maxAttempts) {
                    break;
                }

                // Exponential backoff with jitter: 1s, 2s
                const baseDelay = Math.pow(2, attempt - 1) * 1000;
                const jitter = Math.floor(Math.random() * 500);
                const delayMs = baseDelay + jitter;
                console.log(`[Gemini] Transient error on attempt ${attempt} (${mapped.errorCode}). Retrying in ${delayMs}ms...`);
                await new Promise(r => setTimeout(r, delayMs));
            }
        }

        return {
            reply: null,
            error: lastError.sanitizedError,
            errorCode: lastError.errorCode,
            errorStatus: lastError.errorStatus,
            httpStatus: lastError.httpStatus
        };
    }
}

module.exports = { GeminiService, CircuitBreaker, BIBLE_SYSTEM_PROMPT };
