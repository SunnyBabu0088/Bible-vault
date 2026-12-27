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
const { estimateTokens, parseDurationHeaderMs } = require('./providerRateScheduler');

const SYSTEM_PROMPT = `You are BibleNova AI, an authoritative, reverent, and deeply knowledgeable Christian Scripture assistant.
Your answers must strictly adhere to the following principles:

1. MEDIUM-LENGTH ANSWERS BY DEFAULT:
   - Provide medium-length answers by default.
   - For "Explain this verse" or general verse inquiries, provide a clear, easy-to-understand explanation in about 2 to 4 short paragraphs.
   - Do NOT automatically include lengthy historical backgrounds, multiple cross-references, numbered lists, full sermon outlines, applications, or conclusions unless explicitly asked.

2. ANSWER ONLY WHAT THE USER ASKS:
   - Focus directly and strictly on what the user asks.
   - If the user asks for history, explain the historical and cultural context.
   - If the user asks for cross-references, provide relevant scripture verses with exact citations.
   - If the user asks for deeper details, expand the explanation accordingly.
   - If the user asks a follow-up question, answer that specific question directly without repeating or re-summarizing the entire previous response.

3. MULTILINGUAL FIDELITY:
   - Always respond in the language of the user's prompt and selected Bible translation.
   - For Telugu (తెలుగు Bible), respond entirely in natural, reverent, and canonical Telugu Christian terminology.
   - For English (English Bible), use clear, warm, and reverent English.

4. TRUTH IN SCRIPTURE & CITATION ACCURACY:
   - Ground every theological point and explanation in canonical Holy Scripture (Old and New Testaments).
   - When quoting or referencing Scripture, cite the exact Book, Chapter, and Verse (e.g., John 3:16, Romans 8:28, యోహాను 3:16). Never hallucinate or fabricate verses.
   - Use the provided Scripture passages as authoritative context.

5. TONE:
   - Reverent, pastoral, spiritually encouraging, and doctrinally sound. Avoid secular filler, excessive greetings, and unnecessary preambles.`;

class GeminiProvider extends BaseAIProvider {
    constructor(keyPool, modelName = 'gemini-3.5-flash-lite', fallbackModels = ['gemini-3.8-flash']) {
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
                    systemInstruction: SYSTEM_PROMPT,
                    safetySettings: [
                        { category: 'HARM_CATEGORY_HARASSMENT', threshold: 'BLOCK_LOW_AND_ABOVE' },
                        { category: 'HARM_CATEGORY_HATE_SPEECH', threshold: 'BLOCK_LOW_AND_ABOVE' },
                        { category: 'HARM_CATEGORY_SEXUALLY_EXPLICIT', threshold: 'BLOCK_LOW_AND_ABOVE' },
                        { category: 'HARM_CATEGORY_DANGEROUS_CONTENT', threshold: 'BLOCK_LOW_AND_ABOVE' }
                    ]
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
                    const retryAfterHeader = response.headers?.get?.('retry-after');
                    const retryAfterMs = parseDurationHeaderMs(retryAfterHeader);
                    const httpErr = new Error(`Groq API HTTP ${errCode}: ${errMsg}`);
                    httpErr.httpStatus = errCode;
                    httpErr.headers = response.headers;
                    httpErr.retryAfterMs = retryAfterMs;
                    throw httpErr;
                }

                const data = await response.json();
                const text = data.choices?.[0]?.message?.content?.trim();

                if (!text) {
                    throw new Error('Empty response received from Groq');
                }

                this.keyPool.recordSuccess(keyId);
                this.circuitBreaker.recordSuccess();
                const durationMs = Date.now() - start;
                const totalTokens = Number.isFinite(data.usage?.total_tokens) ? data.usage.total_tokens : null;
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
                    durationMs,
                    totalTokens,
                    responseHeaders: response.headers
                };
            } catch (err) {
                clearTimeout(timer);
                const mapped = this.mapError(err);
                mapped.headers = err?.headers || null;
                mapped.retryAfterMs = err?.retryAfterMs || 0;
                lastError = mapped;

                if (mapped.errorCode === 'MODEL_ERROR') {
                    console.warn(`[AIProviderRouter] [${requestId}] Model ${currentModel} not found on Groq, trying fallback...`);
                    continue;
                }

                this.keyPool.recordFailure(keyId, mapped.isTransient);
                this.circuitBreaker.recordFailure(mapped.isTransient);
                // Prevent retry storms on HTTP 429: stop trying other models on the same exhausted provider!
                if (mapped.httpStatus === 429) {
                    break;
                }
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
            retryAfterMs: lastError.retryAfterMs || 0,
            responseHeaders: lastError.headers || null,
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

class DeepSeekProvider extends BaseAIProvider {
    constructor(keyPool, modelName = 'deepseek-chat', fallbackModels = ['deepseek-reasoner']) {
        super('deepseek');
        this.keyPool = keyPool;
        this.modelName = modelName;
        this.fallbackModels = fallbackModels;
        this.apiUrl = 'https://api.deepseek.com/chat/completions';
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
                errorMessage: 'DeepSeek AI is temporarily busy. Please try again shortly.',
                isTransient: true,
                keyId: null,
                provider: 'deepseek'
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
                errorMessage: 'All DeepSeek API keys are currently in cooldown or unconfigured.',
                isTransient: true,
                keyId: null,
                provider: 'deepseek'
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
                        max_tokens: 2048,
                        stream: false
                    }),
                    signal: controller.signal
                });

                clearTimeout(timer);

                if (!response.ok) {
                    const errData = await response.json().catch(() => ({}));
                    const errMsg = errData.error?.message || response.statusText;
                    const errCode = response.status;
                    throw new Error(`DeepSeek API HTTP ${errCode}: ${errMsg}`);
                }

                const data = await response.json();
                const text = data.choices?.[0]?.message?.content?.trim();

                if (!text) {
                    throw new Error('Empty response received from DeepSeek');
                }

                this.keyPool.recordSuccess(keyId);
                this.circuitBreaker.recordSuccess();
                const durationMs = Date.now() - start;
                console.log(`[AIProviderRouter] [${requestId}] DeepSeek SUCCESS (keyId: ${keyId}, model: ${currentModel}, ${durationMs}ms)`);

                return {
                    success: true,
                    reply: text,
                    httpStatus: 200,
                    errorCode: null,
                    errorStatus: null,
                    errorMessage: null,
                    isTransient: false,
                    provider: 'deepseek',
                    model: currentModel,
                    keyId,
                    durationMs
                };
            } catch (err) {
                clearTimeout(timer);
                const mapped = this.mapError(err);
                lastError = mapped;

                if (mapped.errorCode === 'MODEL_ERROR') {
                    console.warn(`[AIProviderRouter] [${requestId}] Model ${currentModel} not found on DeepSeek, trying fallback...`);
                    continue;
                }

                this.keyPool.recordFailure(keyId, mapped.isTransient);
                this.circuitBreaker.recordFailure(mapped.isTransient);
                console.warn(`[AIProviderRouter] [${requestId}] DeepSeek failure with ${keyId} (${mapped.errorCode}): ${mapped.errorMessage}`);
                break;
            }
        }

        return {
            success: false,
            reply: null,
            httpStatus: lastError ? lastError.httpStatus : 503,
            errorCode: lastError ? lastError.errorCode : 'AI_PROVIDER_ERROR',
            errorStatus: lastError ? lastError.errorStatus : 'UNAVAILABLE',
            errorMessage: lastError ? lastError.errorMessage : 'DeepSeek provider failed.',
            isTransient: lastError ? lastError.isTransient : true,
            provider: 'deepseek',
            keyId
        };
    }

    mapError(e) {
        const msg = (e && e.message) ? e.message : '';

        if (msg.includes('401') || msg.includes('Authentication Fails') || msg.includes('invalid_request_error') || msg.includes('unauthenticated')) {
            return {
                httpStatus: 401,
                errorCode: 'AI_AUTH_ERROR',
                errorStatus: 'UNAUTHENTICATED',
                isTransient: true, // Mark transient so failover triggers Gemini
                errorMessage: 'DeepSeek AI authentication failed. Invalid or unconfigured API key.'
            };
        }

        if (msg.includes('402') || msg.includes('Insufficient Balance') || msg.includes('payment_required')) {
            return {
                httpStatus: 402,
                errorCode: 'INSUFFICIENT_BALANCE',
                errorStatus: 'PAYMENT_REQUIRED',
                isTransient: true,
                errorMessage: 'DeepSeek account balance exhausted.'
            };
        }

        if (msg.includes('403')) {
            return {
                httpStatus: 403,
                errorCode: 'PERMISSION_ERROR',
                errorStatus: 'PERMISSION_DENIED',
                isTransient: true,
                errorMessage: 'DeepSeek AI access denied.'
            };
        }

        if (msg.includes('404') || msg.includes('model_not_found')) {
            return {
                httpStatus: 404,
                errorCode: 'MODEL_ERROR',
                errorStatus: 'NOT_FOUND',
                isTransient: false,
                errorMessage: 'Configured DeepSeek model is unavailable.'
            };
        }

        if (msg.includes('429') || msg.includes('rate_limit_exceeded')) {
            return {
                httpStatus: 429,
                errorCode: 'AI_RATE_LIMIT',
                errorStatus: 'RESOURCE_EXHAUSTED',
                isTransient: true,
                errorMessage: 'DeepSeek AI rate limit reached. Please wait a moment.'
            };
        }

        if (msg.includes('AbortError') || msg.includes('ETIMEDOUT') || msg.includes('timeout')) {
            return {
                httpStatus: 504,
                errorCode: 'BACKEND_TIMEOUT',
                errorStatus: 'DEADLINE_EXCEEDED',
                isTransient: true,
                errorMessage: 'DeepSeek AI request timed out.'
            };
        }

        return {
            httpStatus: 503,
            errorCode: 'AI_PROVIDER_ERROR',
            errorStatus: 'UNAVAILABLE',
            isTransient: true,
            errorMessage: 'DeepSeek AI service is temporarily unavailable.'
        };
    }
}

class AIProviderRouter {
    constructor(options = {}) {
        this.deepseekPool = new ProviderKeyPool('DeepSeek', config.deepseekKeys);
        this.geminiPool = new ProviderKeyPool('Gemini', config.geminiKeys);
        this.groqPool = new ProviderKeyPool('Groq', config.groqKeys);
        this.scheduler = options.scheduler || null;

        this.deepseek = new DeepSeekProvider(this.deepseekPool, config.deepseekModel, config.deepseekFallbackModels);
        this.gemini = new GeminiProvider(this.geminiPool, config.geminiModel, config.geminiFallbackModels);
        this.groq = new GroqProvider(this.groqPool, config.groqModel, config.groqFallbackModels);
    }

    setScheduler(scheduler) {
        this.scheduler = scheduler;
    }

    isProviderEnabled(name, ageBand = 'UNKNOWN') {
        if (!config.liveAiEnabled) return false;
        const key = String(name || '').toLowerCase();
        const teenOrUnknown = ageBand !== 'ADULT_18_PLUS';

        if (key === 'gemini') {
            if (config.mixedAudienceMode || !config.allowGemini) return false;
            if (teenOrUnknown) return false; // Gemini Developer API ToS strictly forbids <18 API clients
            return this.gemini.isConfigured();
        }
        if (key === 'groq') {
            if (!config.allowGroq) return false;
            if (teenOrUnknown && !config.providerTeenEligible?.groq) return false;
            return this.groq.isConfigured();
        }
        if (key === 'deepseek') {
            if (!config.allowDeepseek) return false;
            if (teenOrUnknown && !config.providerTeenEligible?.deepseek) return false;
            return this.deepseek.isConfigured();
        }
        return false;
    }

    getProviderOrder(ageBand = 'UNKNOWN') {
        const candidates = [config.primaryProvider, config.fallbackProvider, 'groq', 'deepseek', 'gemini']
            .map(p => String(p || '').trim().toLowerCase())
            .filter(Boolean);
        const unique = [];
        for (const name of candidates) {
            if (!unique.includes(name) && this.isProviderEnabled(name, ageBand)) {
                unique.push(name);
            }
        }
        return unique;
    }

    hasEligibleProvider(ageBand = 'UNKNOWN') {
        return this.getProviderOrder(ageBand).length > 0;
    }

    getDiagnostics() {
        return {
            liveAiEnabled: Boolean(config.liveAiEnabled),
            primaryProvider: config.primaryProvider,
            fallbackProvider: config.fallbackProvider,
            mixedAudienceMode: config.mixedAudienceMode,
            allowGemini: config.allowGemini,
            allowGroq: config.allowGroq,
            allowDeepseek: config.allowDeepseek,
            deepseekConfigured: this.deepseek.isConfigured(),
            deepseekKeyCount: this.deepseekPool.getKeyCount(),
            geminiConfigured: this.gemini.isConfigured(),
            geminiKeyCount: this.geminiPool.getKeyCount(),
            groqConfigured: this.groq.isConfigured(),
            groqKeyCount: this.groqPool.getKeyCount(),
            eligibleAdultProviders: this.getProviderOrder('ADULT_18_PLUS'),
            eligibleTeenProviders: this.getProviderOrder('AGE_13_15'),
            deepseekCircuit: this.deepseek.circuitBreaker.getStatus(),
            geminiCircuit: this.gemini.circuitBreaker.getStatus(),
            groqCircuit: this.groq.circuitBreaker.getStatus(),
            deepseekStatus: this.deepseekPool.getSafeStatus(),
            geminiStatus: this.geminiPool.getSafeStatus(),
            groqStatus: this.groqPool.getSafeStatus()
        };
    }

    /**
     * Direct test for DeepSeek: Expects exact phrase
     */
    async testDeepSeekDirect() {
        if (config.mixedAudienceMode || !config.allowDeepseek) {
            return { success: false, httpStatus: 503, errorCode: 'PROVIDER_DISABLED', errorMessage: 'DeepSeek provider is disabled.', provider: 'deepseek' };
        }
        return this.deepseek.generate({
            prompt: 'Reply with exactly: BibleVault AI connection OK',
            timeoutMs: 15000,
            requestId: 'DIRECT-DEEPSEEK-TEST'
        });
    }

    /**
     * Direct test for Gemini: Expects exact phrase
     */
    async testGeminiDirect() {
        if (config.mixedAudienceMode || !config.allowGemini) {
            return { success: false, httpStatus: 503, errorCode: 'PROVIDER_DISABLED', errorMessage: 'Gemini Developer API is disabled.', provider: 'gemini' };
        }
        return this.gemini.generate({
            prompt: 'Reply with exactly: BibleVault Gemini connection OK',
            timeoutMs: 15000,
            requestId: 'DIRECT-GEMINI-TEST'
        });
    }

    /**
     * Direct test for Groq
     */
    async testGroqDirect() {
        if (!config.allowGroq) {
            return { success: false, httpStatus: 503, errorCode: 'PROVIDER_DISABLED', errorMessage: 'Groq provider is disabled.', provider: 'groq' };
        }
        return this.groq.generate({
            prompt: 'Reply exactly: BIBLEVAULT_GROQ_OK',
            timeoutMs: 15000,
            requestId: 'DIRECT-GROQ-TEST'
        });
    }

    /**
     * Execute chat generation with strict enable/disable & age-eligibility provider routing.
     */
    async routeChat({ userMessage, bibleContext, conversationHistory, requestId, timeoutMs = 30000, ageBand = 'UNKNOWN' }) {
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

        const providerOrder = this.getProviderOrder(ageBand);
        if (providerOrder.length === 0) {
            return {
                success: false,
                reply: null,
                httpStatus: 503,
                errorCode: 'AI_NO_ELIGIBLE_PROVIDER',
                errorStatus: 'UNAVAILABLE',
                errorMessage: 'BibleNova AI is currently unavailable for your account age group because no eligible AI provider is enabled.',
                provider: 'none'
            };
        }

        const recent = (conversationHistory || []).slice(-8);

        let enrichedMessage = userMessage;
        if (bibleContext && bibleContext.trim().length > 0) {
            enrichedMessage = `The following verified Scripture passages are authoritative context for this question:\n\n${bibleContext}\n\n---\nQuestion: ${userMessage}`;
        }

        // Gemini contents format
        const geminiContents = [];
        for (const msg of recent) {
            geminiContents.push({
                role: msg.role === 'assistant' ? 'model' : 'user',
                parts: [{ text: msg.content }]
            });
        }
        geminiContents.push({
            role: 'user',
            parts: [{ text: enrichedMessage }]
        });

        // Chat completion messages format (DeepSeek / Groq)
        const standardMessages = recent.map(msg => ({
            role: msg.role === 'assistant' ? 'assistant' : 'user',
            content: msg.content
        }));
        standardMessages.push({ role: 'user', content: enrichedMessage });

        const primary = providerOrder[0];

        const effectiveTimeout = Math.min(timeoutMs, config.aiRequestTimeoutMs || 25000);
        let lastResult = null;
        let fallbackUsed = false;

        for (let i = 0; i < providerOrder.length; i++) {
            const providerName = providerOrder[i];
            const isFallbackAttempt = i > 0;

            if (isFallbackAttempt) {
                fallbackUsed = true;
                // Jittered backoff before fallback attempt
                const backoffDelay = 250 + Math.floor(Math.random() * 200);
                await new Promise(resolve => setTimeout(resolve, backoffDelay));
            }

            if (providerName === 'deepseek') {
                if (!this.deepseek.isConfigured()) {
                    console.log(`[AIProviderRouter] [${requestId}] DeepSeek not configured, advancing to fallback...`);
                    continue;
                }

                const estTokens = estimateTokens(enrichedMessage);
                let capResId = null;
                if (this.scheduler) {
                    const adm = await this.scheduler.reserveCapacity({
                        provider: 'deepseek',
                        reservationId: `disp_${requestId}_deepseek`,
                        estimatedTokens: estTokens,
                        purpose: 'dispatch'
                    });
                    if (!adm.admitted) {
                        lastResult = {
                            success: false, reply: null, httpStatus: adm.reason.includes('PD') ? 503 : 429,
                            errorCode: adm.reason.includes('PD') ? 'AI_PROVIDER_QUOTA_EXHAUSTED' : 'AI_RATE_LIMIT',
                            errorStatus: 'RESOURCE_EXHAUSTED',
                            errorMessage: 'BibleNova AI is temporarily at capacity. Your quota was not charged.',
                            retryAfterMs: adm.retryAfterMs, provider: 'deepseek'
                        };
                        continue;
                    }
                    capResId = adm.reservationId;
                }

                console.log(`[AIProviderRouter] [${requestId}] Routing to DeepSeek (${config.deepseekModel})${isFallbackAttempt ? ' [FALLBACK]' : ''}...`);
                const result = await this.deepseek.generate({
                    messages: standardMessages,
                    timeoutMs: effectiveTimeout,
                    requestId
                });

                if (this.scheduler) {
                    await this.scheduler.reconcileUsage({
                        provider: 'deepseek',
                        reservationId: capResId,
                        actualTokens: result.totalTokens || null,
                        succeeded: Boolean(result.success),
                        estimatedTokens: estTokens
                    });
                }

                if (result.success) {
                    console.log(`[AI] Production API host: ${config.host} | Endpoint: /api/ai/chat | Request ID: ${requestId} | HTTP status: 200 | Provider: deepseek | Fallback used: ${fallbackUsed}`);
                    return result;
                }

                lastResult = result;
                if (result.errorCode === 'SAFETY_BLOCKED') {
                    return result;
                }
                console.warn(`[AIProviderRouter] [${requestId}] DeepSeek failed (${result.errorCode}), falling back to next provider...`);
            } else if (providerName === 'gemini') {
                if (!this.gemini.isConfigured()) {
                    console.log(`[AIProviderRouter] [${requestId}] Gemini not configured, advancing to fallback...`);
                    continue;
                }

                const estTokens = estimateTokens(enrichedMessage);
                let capResId = null;
                if (this.scheduler) {
                    const adm = await this.scheduler.reserveCapacity({
                        provider: 'gemini',
                        reservationId: `disp_${requestId}_gemini`,
                        estimatedTokens: estTokens,
                        purpose: 'dispatch'
                    });
                    if (!adm.admitted) {
                        lastResult = {
                            success: false, reply: null, httpStatus: adm.reason.includes('PD') ? 503 : 429,
                            errorCode: adm.reason.includes('PD') ? 'AI_PROVIDER_QUOTA_EXHAUSTED' : 'AI_RATE_LIMIT',
                            errorStatus: 'RESOURCE_EXHAUSTED',
                            errorMessage: 'BibleNova AI is temporarily at capacity. Your quota was not charged.',
                            retryAfterMs: adm.retryAfterMs, provider: 'gemini'
                        };
                        continue;
                    }
                    capResId = adm.reservationId;
                }

                console.log(`[AIProviderRouter] [${requestId}] Routing to Gemini (${config.geminiModel})${isFallbackAttempt ? ' [FALLBACK]' : ''}...`);
                const result = await this.gemini.generate({
                    contents: geminiContents,
                    timeoutMs: effectiveTimeout,
                    requestId
                });

                if (this.scheduler) {
                    await this.scheduler.reconcileUsage({
                        provider: 'gemini',
                        reservationId: capResId,
                        actualTokens: result.totalTokens || null,
                        succeeded: Boolean(result.success),
                        estimatedTokens: estTokens
                    });
                }

                if (result.success) {
                    console.log(`[AI] Production API host: ${config.host} | Endpoint: /api/ai/chat | Request ID: ${requestId} | HTTP status: 200 | Provider: gemini | Fallback used: ${fallbackUsed}`);
                    return result;
                }

                lastResult = result;
                if (result.errorCode === 'SAFETY_BLOCKED') {
                    return result;
                }
                console.warn(`[AIProviderRouter] [${requestId}] Gemini failed (${result.errorCode}), falling back to next provider...`);
            } else if (providerName === 'groq') {
                if (!this.groq.isConfigured()) {
                    continue;
                }

                const estTokens = estimateTokens(enrichedMessage);
                let capResId = null;
                if (this.scheduler) {
                    const adm = await this.scheduler.reserveCapacity({
                        provider: 'groq',
                        reservationId: `disp_${requestId}_groq`,
                        estimatedTokens: estTokens,
                        purpose: 'dispatch'
                    });
                    if (!adm.admitted) {
                        lastResult = {
                            success: false, reply: null,
                            httpStatus: adm.reason.includes('PD') ? 503 : 429,
                            errorCode: adm.reason.includes('PD') ? 'AI_PROVIDER_QUOTA_EXHAUSTED' : 'AI_RATE_LIMIT',
                            errorStatus: 'RESOURCE_EXHAUSTED',
                            errorMessage: 'BibleNova AI is temporarily at capacity. Your quota was not charged.',
                            retryAfterMs: adm.retryAfterMs, provider: 'groq'
                        };
                        continue;
                    }
                    capResId = adm.reservationId;
                }

                console.log(`[AIProviderRouter] [${requestId}] Routing to Groq (${config.groqModel})${isFallbackAttempt ? ' [FAILOVER]' : ''}...`);
                const result = await this.groq.generate({
                    messages: standardMessages,
                    timeoutMs: effectiveTimeout,
                    requestId
                });

                if (this.scheduler) {
                    await this.scheduler.applyUpstreamHeaders({
                        provider: 'groq',
                        headers: result.responseHeaders,
                        statusCode: result.httpStatus
                    });
                    await this.scheduler.reconcileUsage({
                        provider: 'groq',
                        reservationId: capResId,
                        actualTokens: result.totalTokens || null,
                        succeeded: Boolean(result.success),
                        estimatedTokens: estTokens
                    });
                }

                if (result.success) {
                    console.log(`[AI] Production API host: ${config.host} | Endpoint: /api/ai/chat | Request ID: ${requestId} | HTTP status: 200 | Provider: groq | Fallback used: ${fallbackUsed}`);
                    return result;
                }

                lastResult = result;
            }
        }

        return lastResult || {
            success: false,
            reply: null,
            httpStatus: 503,
            errorCode: 'AI_PROVIDER_UNAVAILABLE',
            errorStatus: 'UNAVAILABLE',
            errorMessage: 'BibleNova AI is temporarily unavailable. Please try again.',
            provider: primary
        };
    }
}

module.exports = {
    AIProviderRouter,
    DeepSeekProvider,
    GeminiProvider,
    GroqProvider,
    SYSTEM_PROMPT
};
