/**
 * Unified AI Provider Router with Multi-Key Failover, Circuit Breakers, & Exponential Backoff
 * 
 * Flow:
 * User Request -> AIProviderRouter -> Gemini (with key pool & Circuit Breaker) -> [controlled fallback if transient] -> Groq -> Response Validation
 * 
 * Rules:
 * - Common interface via BaseAIProvider
 * - Sequential execution, max 3 attempts total per user request with jittered backoff
 * - Circuit Breaker protects upstream providers when degraded
 * - No fallback on client errors or content policy blocks
 * - Same canonical Bible retrieval context is supplied to all providers
 * - NO API keys are ever printed, logged, or returned
 */

const { GoogleGenerativeAI } = require('@google/generative-ai');
const { BaseAIProvider } = require('./aiProvider');
const { ProviderKeyPool } = require('./providerPool');
const { CircuitBreaker } = require('./circuitBreaker');
const { config } = require('../config');

const SYSTEM_PROMPT = `You are BibleVault AI, an authoritative, reverent, and deeply knowledgeable Christian Scripture assistant.
Your answers must strictly adhere to the following principles:
1. Truth in Scripture: Ground every theological point and explanation in canonical Holy Scripture (Old and New Testaments).
2. Citation Accuracy: When quoting or referencing Scripture, cite the exact Book, Chapter, and Verse (e.g., John 3:16, Romans 8:28).
3. Grounded Sources: Use the provided Scripture passages as authoritative context.
4. Multilingual Integrity: If the user communicates in Telugu, reply in reverent, canonical Telugu Christian terminology. If in English, use clear, scholarly, reverent English.
5. Tone: Reverent, pastoral, spiritually encouraging, and doctrinally sound. Never generate secular fluff, speculation, or hallucinated verses.`;

class GeminiProvider extends BaseAIProvider {
    constructor(keyPool, modelName = 'gemini-2.5-flash', fallbackModels = ['gemini-flash-latest', 'gemini-2.5-pro']) {
        super('gemini');
        this.keyPool = keyPool;
        this.modelName = modelName;
        this.fallbackModels = fallbackModels;
    }

    isConfigured() {
        return this.keyPool.hasKeys();
    }

    async generate({ prompt, contents, timeoutMs = 25000, requestId = '' }) {
        if (!this.circuitBreaker.canExecute()) {
            return {
                success: false,
                reply: null,
                httpStatus: 503,
                errorCode: 'AI_PROVIDER_BUSY',
                errorStatus: 'UNAVAILABLE',
                errorMessage: 'Bible AI is temporarily busy. Please try again shortly.',
                isTransient: true,
                keyId: null,
                provider: 'gemini'
            };
        }

        const keyInfo = this.keyPool.acquireKey();
        if (!keyInfo) {
            return {
                success: false,
                reply: null,
                httpStatus: 503,
                errorCode: 'AI_PROVIDER_ERROR',
                errorStatus: 'UNAVAILABLE',
                errorMessage: 'All Gemini API keys are currently in cooldown or unconfigured.',
                isTransient: true,
                keyId: null,
                provider: 'gemini'
            };
        }

        const { keyId, keyValue } = keyInfo;
        const start = Date.now();
        const modelsToTry = [this.modelName, ...this.fallbackModels];

        let lastError = null;

        for (const currentModel of modelsToTry) {
            try {
                const genAI = new GoogleGenerativeAI(keyValue);
                const model = genAI.getGenerativeModel({
                    model: currentModel,
                    systemInstruction: SYSTEM_PROMPT
                });

                const payload = contents && contents.length > 0 ? { contents } : prompt;

                const result = await Promise.race([
                    model.generateContent(payload),
                    new Promise((_, reject) =>
                        setTimeout(() => reject(new Error('ETIMEDOUT: Provider request exceeded deadline')), timeoutMs)
                    )
                ]);

                const response = result.response;
                const text = response ? response.text().trim() : '';

                if (!text) {
                    throw new Error('Empty response received from Gemini');
                }

                this.keyPool.recordSuccess(keyId);
                this.circuitBreaker.recordSuccess();
                const durationMs = Date.now() - start;
                console.log(`[AIProviderRouter] [${requestId}] Gemini SUCCESS (keyId: ${keyId}, model: ${currentModel}, ${durationMs}ms)`);

                return {
                    success: true,
                    reply: text,
                    httpStatus: 200,
                    errorCode: null,
                    errorStatus: null,
                    errorMessage: null,
                    isTransient: false,
                    provider: 'gemini',
                    model: currentModel,
                    keyId,
                    durationMs
                };
            } catch (err) {
                const mapped = this.mapError(err);
                lastError = mapped;

                // If model not found (404) or service unavailable (503 spike on model), try next fallback model immediately with same key
                if (mapped.errorCode === 'MODEL_ERROR' || mapped.httpStatus === 503) {
                    console.warn(`[AIProviderRouter] [${requestId}] Model ${currentModel} returned ${mapped.errorCode}, trying fallback model...`);
                    continue;
                }

                // For auth errors or rate limits, record failure immediately and break
                this.keyPool.recordFailure(keyId, mapped.isTransient);
                this.circuitBreaker.recordFailure(mapped.isTransient);
                console.warn(`[AIProviderRouter] [${requestId}] Gemini failure with ${keyId} (${mapped.errorCode}): ${err.message}`);
                break;
            }
        }

        if (lastError && !lastError.success) {
            this.keyPool.recordFailure(keyId, lastError.isTransient);
            this.circuitBreaker.recordFailure(lastError.isTransient);
        }

        return {
            success: false,
            reply: null,
            httpStatus: lastError.httpStatus,
            errorCode: lastError.errorCode,
            errorStatus: lastError.errorStatus,
            errorMessage: lastError.errorMessage,
            isTransient: lastError.isTransient,
            provider: 'gemini',
            keyId
        };
    }

    mapError(e) {
        const msg = (e && e.message) ? e.message : '';
        const status = (e && e.status) ? e.status : null;

        if (msg.includes('API_KEY_INVALID') || msg.includes('UNAUTHENTICATED') || status === 401) {
            return {
                httpStatus: 401,
                errorCode: 'AI_AUTH_ERROR',
                errorStatus: 'UNAUTHENTICATED',
                isTransient: false,
                errorMessage: 'Bible AI authentication failed. Invalid or expired Gemini API key.'
            };
        }

        if (msg.includes('PERMISSION_DENIED') || status === 403) {
            return {
                httpStatus: 403,
                errorCode: 'PERMISSION_ERROR',
                errorStatus: 'PERMISSION_DENIED',
                isTransient: false,
                errorMessage: 'Bible AI service permission denied. Verify project access.'
            };
        }

        if (msg.includes('NOT_FOUND') || msg.includes('not found') || status === 404) {
            return {
                httpStatus: 404,
                errorCode: 'MODEL_ERROR',
                errorStatus: 'NOT_FOUND',
                isTransient: false,
                errorMessage: 'Configured Gemini model is unavailable.'
            };
        }

        if (msg.includes('QUOTA_EXCEEDED') || msg.includes('RESOURCE_EXHAUSTED') || status === 429) {
            return {
                httpStatus: 429,
                errorCode: 'AI_RATE_LIMIT',
                errorStatus: 'RESOURCE_EXHAUSTED',
                isTransient: true,
                errorMessage: 'AI rate limit or quota exceeded. Please wait a moment.'
            };
        }

        if (msg.includes('DEADLINE_EXCEEDED') || msg.includes('ETIMEDOUT') || msg.includes('timeout') || status === 408 || status === 504) {
            return {
                httpStatus: 504,
                errorCode: 'BACKEND_TIMEOUT',
                errorStatus: 'DEADLINE_EXCEEDED',
                isTransient: true,
                errorMessage: 'Bible AI request timed out. Please try again.'
            };
        }

        if (msg.includes('SAFETY') || msg.includes('blocked by safety')) {
            return {
                httpStatus: 400,
                errorCode: 'SAFETY_BLOCKED',
                errorStatus: 'SAFETY_FILTER',
                isTransient: false,
                errorMessage: 'This question was filtered by AI safety settings. Please try rephrasing.'
            };
        }

        return {
            httpStatus: 503,
            errorCode: 'AI_PROVIDER_ERROR',
            errorStatus: 'UNAVAILABLE',
            isTransient: true,
            errorMessage: 'Bible AI upstream service is temporarily unavailable.'
        };
    }
}

class GroqProvider extends BaseAIProvider {
    constructor(keyPool, modelName = 'llama-3.3-70b-versatile', fallbackModels = ['llama-3.1-8b-instant', 'mixtral-8x7b-32768']) {
        super('groq');
        this.keyPool = keyPool;
        this.modelName = modelName;
        this.fallbackModels = fallbackModels;
        this.apiUrl = 'https://api.groq.com/openai/v1/chat/completions';
    }

    isConfigured() {
        return this.keyPool.hasKeys();
    }

    async generate({ prompt, messages, timeoutMs = 25000, requestId = '' }) {
        if (!this.circuitBreaker.canExecute()) {
            return {
                success: false,
                reply: null,
                httpStatus: 503,
                errorCode: 'AI_PROVIDER_BUSY',
                errorStatus: 'UNAVAILABLE',
                errorMessage: 'Bible AI is temporarily busy. Please try again shortly.',
                isTransient: true,
                keyId: null,
                provider: 'groq'
            };
        }

        const keyInfo = this.keyPool.acquireKey();
        if (!keyInfo) {
            return {
                success: false,
                reply: null,
                httpStatus: 503,
                errorCode: 'AI_PROVIDER_ERROR',
                errorStatus: 'UNAVAILABLE',
                errorMessage: 'All Groq API keys are currently in cooldown or unconfigured.',
                isTransient: true,
                keyId: null,
                provider: 'groq'
            };
        }

        const { keyId, keyValue } = keyInfo;
        const start = Date.now();
        const modelsToTry = [this.modelName, ...this.fallbackModels];

        let lastError = null;

        const chatMessages = [
            { role: 'system', content: SYSTEM_PROMPT }
        ];

        if (messages && Array.isArray(messages)) {
            for (const m of messages) {
                chatMessages.push({
                    role: m.role === 'assistant' || m.role === 'model' ? 'assistant' : 'user',
                    content: m.content || ''
                });
            }
        } else if (prompt) {
            chatMessages.push({ role: 'user', content: prompt });
        }

        for (const currentModel of modelsToTry) {
            const controller = new AbortController();
            const timer = setTimeout(() => controller.abort(), timeoutMs);

            try {
                const response = await fetch(this.apiUrl, {
                    method: 'POST',
                    headers: {
                        'Content-Type': 'application/json',
                        'Authorization': `Bearer ${keyValue}`
                    },
                    body: JSON.stringify({
                        model: currentModel,
                        messages: chatMessages,
                        temperature: 0.3,
                        max_tokens: 1500
                    }),
                    signal: controller.signal
                });

                clearTimeout(timer);

                if (!response.ok) {
                    const errData = await response.json().catch(() => ({}));
                    const errMsg = errData.error?.message || response.statusText;
                    const errCode = response.status;
                    throw new Error(`Groq API HTTP ${errCode}: ${errMsg}`);
                }

                const data = await response.json();
                const text = data.choices?.[0]?.message?.content?.trim();

                if (!text) {
                    throw new Error('Empty response received from Groq');
                }

                this.keyPool.recordSuccess(keyId);
                this.circuitBreaker.recordSuccess();
                const durationMs = Date.now() - start;
                console.log(`[AIProviderRouter] [${requestId}] Groq SUCCESS (keyId: ${keyId}, model: ${currentModel}, ${durationMs}ms)`);

                return {
                    success: true,
                    reply: text,
                    httpStatus: 200,
                    errorCode: null,
                    errorStatus: null,
                    errorMessage: null,
                    isTransient: false,
                    provider: 'groq',
                    model: currentModel,
                    keyId,
                    durationMs
                };
            } catch (err) {
                clearTimeout(timer);
                const mapped = this.mapError(err);
                lastError = mapped;

                if (mapped.errorCode === 'MODEL_ERROR') {
                    console.warn(`[AIProviderRouter] [${requestId}] Model ${currentModel} not found on Groq, trying fallback...`);
                    continue;
                }

                this.keyPool.recordFailure(keyId, mapped.isTransient);
                this.circuitBreaker.recordFailure(mapped.isTransient);
                console.warn(`[AIProviderRouter] [${requestId}] Groq failure with ${keyId} (${mapped.errorCode}): ${mapped.errorMessage}`);
                break;
            }
        }

        return {
            success: false,
            reply: null,
            httpStatus: lastError.httpStatus,
            errorCode: lastError.errorCode,
            errorStatus: lastError.errorStatus,
            errorMessage: lastError.errorMessage,
            isTransient: lastError.isTransient,
            provider: 'groq',
            keyId
        };
    }

    mapError(e) {
        const msg = (e && e.message) ? e.message : '';

        if (msg.includes('401') || msg.includes('Invalid API Key') || msg.includes('unauthenticated')) {
            return {
                httpStatus: 401,
                errorCode: 'AI_AUTH_ERROR',
                errorStatus: 'UNAUTHENTICATED',
                isTransient: false,
                errorMessage: 'Groq AI authentication failed. Invalid API key.'
            };
        }

        if (msg.includes('403')) {
            return {
                httpStatus: 403,
                errorCode: 'PERMISSION_ERROR',
                errorStatus: 'PERMISSION_DENIED',
                isTransient: false,
                errorMessage: 'Groq AI service access denied.'
            };
        }

        if (msg.includes('404') || msg.includes('model_not_found')) {
            return {
                httpStatus: 404,
                errorCode: 'MODEL_ERROR',
                errorStatus: 'NOT_FOUND',
                isTransient: false,
                errorMessage: 'Configured Groq model is unavailable.'
            };
        }

        if (msg.includes('429') || msg.includes('rate_limit_exceeded')) {
            return {
                httpStatus: 429,
                errorCode: 'AI_RATE_LIMIT',
                errorStatus: 'RESOURCE_EXHAUSTED',
                isTransient: true,
                errorMessage: 'Groq AI rate limit reached. Please wait a moment.'
            };
        }

        if (msg.includes('AbortError') || msg.includes('ETIMEDOUT') || msg.includes('timeout')) {
            return {
                httpStatus: 504,
                errorCode: 'BACKEND_TIMEOUT',
                errorStatus: 'DEADLINE_EXCEEDED',
                isTransient: true,
                errorMessage: 'Groq AI request timed out.'
            };
        }

        return {
            httpStatus: 503,
            errorCode: 'AI_PROVIDER_ERROR',
            errorStatus: 'UNAVAILABLE',
            isTransient: true,
            errorMessage: 'Groq AI service is temporarily unavailable.'
        };
    }
}

class AIProviderRouter {
    constructor() {
        this.geminiPool = new ProviderKeyPool('Gemini', config.geminiKeys);
        this.groqPool = new ProviderKeyPool('Groq', config.groqKeys);

        this.gemini = new GeminiProvider(this.geminiPool, config.geminiModel, config.geminiFallbackModels);
        this.groq = new GroqProvider(this.groqPool, config.groqModel, config.groqFallbackModels);
    }

    getDiagnostics() {
        return {
            geminiConfigured: this.gemini.isConfigured(),
            geminiKeyCount: this.geminiPool.getKeyCount(),
            groqConfigured: this.groq.isConfigured(),
            groqKeyCount: this.groqPool.getKeyCount(),
            geminiCircuit: this.gemini.circuitBreaker.getStatus(),
            groqCircuit: this.groq.circuitBreaker.getStatus(),
            geminiStatus: this.geminiPool.getSafeStatus(),
            groqStatus: this.groqPool.getSafeStatus()
        };
    }

    /**
     * Direct test for Gemini: Expects "BIBLEVAULT_GEMINI_OK"
     */
    async testGeminiDirect() {
        return this.gemini.generate({
            prompt: 'Reply exactly: BIBLEVAULT_GEMINI_OK',
            timeoutMs: 15000,
            requestId: 'DIRECT-GEMINI-TEST'
        });
    }

    /**
     * Direct test for Groq: Expects "BIBLEVAULT_GROQ_OK"
     */
    async testGroqDirect() {
        return this.groq.generate({
            prompt: 'Reply exactly: BIBLEVAULT_GROQ_OK',
            timeoutMs: 15000,
            requestId: 'DIRECT-GROQ-TEST'
        });
    }

    /**
     * Execute chat generation with sequential multi-key & provider failover
     * Includes jittered exponential backoff for transient retries.
     */
    async routeChat({ userMessage, bibleContext, conversationHistory, requestId, timeoutMs = 30000 }) {
        // Mock provider check (for load testing without quota depletion)
        if (process.env.MOCK_AI === 'true') {
            await new Promise(r => setTimeout(r, 40 + Math.random() * 60));
            return {
                success: true,
                reply: `[MOCK AI] Scripture answer for: "${userMessage}". "For God so loved the world, that he gave his only begotten Son." (John 3:16)`,
                httpStatus: 200,
                provider: 'mock-gemini',
                model: config.geminiModel,
                durationMs: 50
            };
        }

        // Format prompt & history for Gemini
        const geminiContents = [];
        const recent = (conversationHistory || []).slice(-8);
        for (const msg of recent) {
            geminiContents.push({
                role: msg.role === 'assistant' ? 'model' : 'user',
                parts: [{ text: msg.content }]
            });
        }

        let enrichedMessage = userMessage;
        if (bibleContext && bibleContext.trim().length > 0) {
            enrichedMessage = `The following verified Scripture passages are authoritative context for this question:\n\n${bibleContext}\n\n---\nQuestion: ${userMessage}`;
        }
        geminiContents.push({
            role: 'user',
            parts: [{ text: enrichedMessage }]
        });

        // Format prompt & history for Groq
        const groqMessages = recent.map(msg => ({
            role: msg.role === 'assistant' ? 'assistant' : 'user',
            content: msg.content
        }));
        groqMessages.push({ role: 'user', content: enrichedMessage });

        const maxTotalAttempts = 3;
        let lastResult = null;

        for (let attempt = 1; attempt <= maxTotalAttempts; attempt++) {
            if (attempt > 1) {
                // Jittered exponential backoff: attempt 2 (~500ms-700ms), attempt 3 (~1000ms-1300ms)
                const backoffDelay = Math.pow(2, attempt - 1) * 250 + Math.floor(Math.random() * 200);
                await new Promise(resolve => setTimeout(resolve, backoffDelay));
            }

            // Determine provider: Try Gemini first; if unavailable/exhausted and Groq configured, try Groq
            const tryGemini = this.gemini.isConfigured() && (!lastResult || (lastResult.provider === 'gemini' && attempt < 3));
            const tryGroq = (!tryGemini || (lastResult && lastResult.isTransient)) && this.groq.isConfigured();

            if (tryGemini) {
                console.log(`[AIProviderRouter] [${requestId}] Attempt ${attempt}: Routing to Gemini (${config.geminiModel})...`);
                const result = await this.gemini.generate({
                    contents: geminiContents,
                    timeoutMs: Math.min(timeoutMs, config.aiRequestTimeoutMs || 25000),
                    requestId
                });

                if (result.success) {
                    return result;
                }

                lastResult = result;

                // Non-transient failure (safety blocked, bad request, auth) -> do NOT retry
                if (!result.isTransient) {
                    return result;
                }
            } else if (tryGroq) {
                console.log(`[AIProviderRouter] [${requestId}] Attempt ${attempt}: Failing over to Groq...`);
                const result = await this.groq.generate({
                    messages: groqMessages,
                    timeoutMs: Math.min(timeoutMs, config.aiRequestTimeoutMs || 25000),
                    requestId
                });

                if (result.success) {
                    return result;
                }

                lastResult = result;

                if (!result.isTransient) {
                    return result;
                }
            } else {
                break;
            }
        }

        return lastResult || {
            success: false,
            reply: null,
            httpStatus: 503,
            errorCode: 'AI_PROVIDER_ERROR',
            errorStatus: 'UNAVAILABLE',
            errorMessage: 'All configured AI providers failed to respond.'
        };
    }
}

module.exports = {
    AIProviderRouter,
    GeminiProvider,
    GroqProvider,
    SYSTEM_PROMPT
};
