/**
 * BibleAgent — Controlled Bible AI Orchestration Agent
 * 
 * Pipeline:
 * USER MESSAGE
 *    ↓
 * INPUT VALIDATION
 *    ↓
 * CACHE CHECK (Deterministic questions with TTL)
 *    ↓
 * LANGUAGE DETECTION
 *    ↓
 * INTENT CLASSIFICATION
 *    ↓
 * BIBLE REFERENCE EXTRACTION & RETRIEVAL (±2 context window + topical)
 *    ↓
 * CONTEXT VALIDATION
 *    ↓
 * AI ROUTER (Sequential failover: Gemini multi-key -> Groq fallback)
 *    ↓
 * OUTPUT & CITATION VALIDATION
 *    ↓
 * CACHE STORAGE (If cacheable)
 *    ↓
 * FINAL STRUCTURED RESPONSE CONTRACT
 */

const { v4: uuidv4 } = require('uuid');
const { AICache } = require('./aiCache');
const { aiMetrics } = require('./aiMetrics');
const { moderateInput, moderateOutput } = require('./aiModerationService');

/**
 * Strips common sensitive PII patterns before forwarding user text to external AI services
 * (especially important for unpaid Gemini Developer API tiers where prompts may be reviewed).
 */
function redactSensitivePii(text) {
    if (!text || typeof text !== 'string') return { sanitized: '', redacted: false };
    let out = text;
    // Email addresses
    out = out.replace(/[A-Z0-9._%+-]+@[A-Z0-9.-]+\.[A-Z]{2,}/gi, '[redacted-email]');
    // Payment card-like 13-19 digit groups
    out = out.replace(/\b(?:\d[ -]*?){13,19}\b/g, '[redacted-card]');
    // Aadhaar / SSN / long numeric IDs / phone numbers (10+ digits with optional separators)
    out = out.replace(/(?:\+?\d[\d\s\-()]{8,}\d)/g, '[redacted-number]');
    return { sanitized: out, redacted: out !== text };
}
const { config } = require('../config');

class BibleAgent {
    constructor(aiRouter, bibleSearchService, options = {}) {
        this.aiRouter = aiRouter;
        this.bible = bibleSearchService;
        this.cache = options.cache || new AICache({
            maxSize: 1000,
            ttlMs: config.aiCacheTtlMs || 3600000
        });
    }

    /**
     * Classify question intent deterministically
     */
    classifyIntent(message, extractedRefs) {
        const lower = message.toLowerCase();

        if (extractedRefs.length > 0) {
            if (lower.includes('explain') || lower.includes('meaning') || lower.includes('వివరించండి') || lower.includes('అర్థం')) {
                return 'BIBLE_EXPLANATION';
            }
            if (lower.includes('context') || lower.includes('background') || lower.includes('సందర్భం')) {
                return 'PASSAGE_CONTEXT';
            }
            return 'VERSE_LOOKUP';
        }

        if (lower.includes('who was') || lower.includes('who is') || lower.includes('ఎవరు')) {
            return 'CHARACTER_STUDY';
        }

        if (lower.includes('what does the bible say') || lower.includes('teach about') || lower.includes('గురించి')) {
            return 'TOPICAL_STUDY';
        }

        if (lower.includes('pray') || lower.includes('prayer') || lower.includes('ప్రార్థన')) {
            return 'PRAYER_REQUEST';
        }

        return 'GENERAL_CONVERSATION';
    }

    /**
     * Extract and verify all scripture citations from AI reply
     */
    validateAndExtractCitations(replyText, retrievedReferences) {
        const verifiedRefs = [];
        const seen = new Set();

        // 1. Include retrieved references that were verified from the search
        for (const ref of retrievedReferences) {
            const key = `${ref.bookId}:${ref.chapter}:${ref.verseStart}`;
            if (!seen.has(key)) {
                seen.add(key);
                verifiedRefs.push({
                    bookId: ref.bookId,
                    chapter: ref.chapter,
                    verseStart: ref.verseStart,
                    verseEnd: ref.verseEnd || ref.verseStart
                });
            }
        }

        // 2. Scan reply text for any additional citations and verify them against Bible corpus
        const citationPattern = /(?:(\d)\s+)?([A-Za-z\u0C00-\u0C7F]+(?:\s+[A-Za-z\u0C00-\u0C7F]+)?)\s+(\d+):(\d+)(?:\s*[-–]\s*(\d+))?/g;
        let match;
        while ((match = citationPattern.exec(replyText)) !== null) {
            const bookName = match[1] ? `${match[1]} ${match[2]}` : match[2];
            const chapter = parseInt(match[3], 10);
            const verseStart = parseInt(match[4], 10);
            const verseEnd = match[5] ? parseInt(match[5], 10) : verseStart;

            const bookIdx = this.bible.resolveBookIndex(bookName);
            if (bookIdx >= 0) {
                const bookId = require('./bibleSearch').BOOK_IDS[bookIdx];
                const exists = this.bible.verifyReference(bookId, chapter, verseStart);
                if (exists) {
                    const key = `${bookId}:${chapter}:${verseStart}`;
                    if (!seen.has(key)) {
                        seen.add(key);
                        verifiedRefs.push({
                            bookId,
                            chapter,
                            verseStart,
                            verseEnd
                        });
                    }
                }
            }
        }

        return verifiedRefs;
    }

    /**
     * Execute full agent pipeline with caching and metrics
     */
    async processRequest(request) {
        const startTime = Date.now();
        const requestId = request.requestId || `BV-${new Date().toISOString().slice(0, 10).replace(/-/g, '')}-${uuidv4().slice(0, 6)}`;
        const conversationId = request.conversationId || uuidv4();
        const userMessage = (request.message || '').trim();
        const userId = request.userId || 'anonymous';
        const endpoint = request.endpoint || '/api/v1/chat';

        // 1. Input Validation
        if (!userMessage) {
            aiMetrics.recordRequest({
                requestId,
                userId,
                endpoint,
                model: 'none',
                status: 400,
                latencyMs: Date.now() - startTime,
                error: 'Message is required'
            });
            return {
                status: 400,
                body: {
                    success: false,
                    errorCode: 'INVALID_REQUEST',
                    error: 'Message is required and cannot be empty.',
                    message: 'Message is required and cannot be empty.'
                }
            };
        }

        if (userMessage.length > 2000) {
            aiMetrics.recordRequest({
                requestId,
                userId,
                endpoint,
                model: 'none',
                status: 400,
                latencyMs: Date.now() - startTime,
                error: 'Message exceeds length limit'
            });
            return {
                status: 400,
                body: {
                    success: false,
                    errorCode: 'INVALID_REQUEST',
                    error: 'Message exceeds 2000 characters limit.',
                    message: 'Message exceeds 2000 characters limit.'
                }
            };
        }

        // 1.5 Age band normalization & Language Detection (before moderation)
        const ageBand = ['UNDER_13', 'AGE_13_15', 'AGE_16_17', 'ADULT_18_PLUS'].includes(request.ageBand)
            ? request.ageBand
            : 'UNKNOWN';

        if (ageBand !== 'ADULT_18_PLUS') {
            return {
                status: 403,
                body: {
                    success: false,
                    errorCode: 'AI_AGE_RESTRICTED',
                    error: 'Ask AI is restricted to age-verified adult accounts (18+). Offline Bible reading remains fully available.',
                    message: 'Ask AI is restricted to age-verified adult accounts (18+). Offline Bible reading remains fully available.'
                }
            };
        }

        const detectedLanguage = request.language ||
            (request.bibleContext && (request.bibleContext.language === 'te' || request.bibleContext.translation === 'TELUGU') ? 'te' :
            (request.bibleContext && (request.bibleContext.language === 'en' || request.bibleContext.translation === 'KJV') ? 'en' :
            this.bible.detectLanguage(userMessage)));

        // 1.6 Multilingual Input Moderation (runs BEFORE cache lookup and BEFORE any provider call!)
        const inputMod = moderateInput(userMessage, { ageBand, language: detectedLanguage });
        if (!inputMod.allowed) {
            if (inputMod.isCrisisSupport && inputMod.safeReply) {
                return {
                    status: 200,
                    body: {
                        id: requestId,
                        conversationId,
                        reply: inputMod.safeReply,
                        references: [],
                        intent: 'CRISIS_SUPPORT',
                        language: detectedLanguage,
                        confidence: 'safety',
                        provider: 'safety-moderation',
                        model: 'policy-guard',
                        cacheHit: false,
                        latencyMs: Date.now() - startTime
                    }
                };
            }
            return {
                status: inputMod.httpStatus || 400,
                body: {
                    success: false,
                    errorCode: inputMod.errorCode || 'SAFETY_BLOCKED',
                    error: inputMod.message,
                    message: inputMod.message
                }
            };
        }

        // 2. Cache Check (Deterministic common questions without conversational history)
        const isCacheable = this.cache.isCacheable({
            message: userMessage,
            history: request.history,
            bibleContext: request.bibleContext
        });

        let cacheKey = null;
        if (isCacheable) {
            cacheKey = this.buildCacheKey({
                message: userMessage,
                bibleContext: request.bibleContext,
                ageBand,
                language: detectedLanguage
            });
            const cachedResult = this.cache.get(cacheKey);

            if (cachedResult) {
                // Re-verify cached output against moderation & provider eligibility
                const cachedMod = moderateOutput(cachedResult.reply, { ageBand, language: detectedLanguage });
                const cachedProviderAllowed = cachedResult.provider === 'safety-moderation' ||
                    (typeof this.aiRouter.isProviderEnabled !== 'function') ||
                    this.aiRouter.isProviderEnabled(cachedResult.provider, ageBand);

                if (!cachedMod.allowed) {
                    if (cachedMod.isCrisisSupport && cachedMod.safeReply) {
                        return {
                            status: 200,
                            body: {
                                id: requestId,
                                conversationId,
                                reply: cachedMod.safeReply,
                                references: [],
                                intent: 'CRISIS_SUPPORT',
                                language: detectedLanguage,
                                confidence: 'safety',
                                provider: 'safety-moderation',
                                model: 'policy-guard',
                                cacheHit: false,
                                latencyMs: Date.now() - startTime
                            }
                        };
                    }
                    // Evict unsafe cached entry and return block
                    this.cache.cache?.delete(cacheKey);
                    return {
                        status: 400,
                        body: {
                            success: false,
                            errorCode: 'SAFETY_BLOCKED',
                            error: cachedMod.message,
                            message: cachedMod.message
                        }
                    };
                }

                if (cachedProviderAllowed) {
                    const latencyMs = Date.now() - startTime;
                    aiMetrics.recordRequest({
                        requestId,
                        userId,
                        endpoint,
                        model: cachedResult.model || config.geminiModel,
                        status: 200,
                        latencyMs,
                        cacheHit: true
                    });

                    return {
                        status: 200,
                        body: {
                            id: requestId,
                            conversationId,
                            reply: cachedResult.reply,
                            references: cachedResult.references,
                            intent: cachedResult.intent,
                            language: cachedResult.language,
                            confidence: 'supported',
                            provider: cachedResult.provider,
                            model: cachedResult.model,
                            cacheHit: true,
                            latencyMs
                        }
                    };
                }
            }
        }

        // 4. Retrieval Pipeline with bounded timeout
        const searchResult = this.bible.search(userMessage);
        let contextText = searchResult.contextText || '';

        // Add currently reading verse context if supplied by Android
        if (request.bibleContext && (request.bibleContext.verseText || request.bibleContext.bookId)) {
            const ctx = request.bibleContext;
            contextText += `\n=== CURRENTLY READING VERSE ===\n`;
            if (ctx.bookDisplayName || ctx.bookId) {
                contextText += `Reference: ${ctx.bookDisplayName || ctx.bookId} ${ctx.chapterNumber || ''}:${ctx.verseNumber || ''}\n`;
            }
            if (ctx.translation) {
                contextText += `Translation: ${ctx.translation}\n`;
            }
            if (ctx.verseText) {
                contextText += `Scripture Text: ${ctx.verseText}\n`;
            }
        }

        // Add explicit response length and scope instructions
        contextText += `\nCRITICAL RESPONSE LENGTH & SCOPE RULES:
- Provide a clear, easy-to-understand explanation in about 2 to 4 short paragraphs by default.
- Do NOT automatically include lengthy historical backgrounds, multiple cross-references, numbered lists, sermons, applications, or conclusions unless explicitly asked.
- Answer ONLY what the user asks.
- If the user asks a follow-up, answer that specific question directly without repeating or re-summarizing previous responses.`;

        // Add explicit multilingual instruction based on detected/selected language
        if (detectedLanguage === 'te') {
            contextText += `\nCRITICAL LANGUAGE INSTRUCTION: The user is studying the Telugu Bible. You MUST provide your response in pure, reverent Telugu (తెలుగు) using accurate Christian terminology. Do not respond in English.`;
        } else if (detectedLanguage === 'en') {
            contextText += `\nCRITICAL LANGUAGE INSTRUCTION: The user is studying the English Bible. You MUST provide your entire response in clear, reverent English.`;
        }

        // 5. Intent Classification
        const intent = this.classifyIntent(userMessage, searchResult.references);

        // 6. Strip sensitive PII before forwarding to external provider (unpaid Gemini privacy safeguard)
        const piiCleanMsg = redactSensitivePii(userMessage);
        const sanitizedHistory = (request.history || []).map((item) => ({
            ...item,
            content: redactSensitivePii(item.content || '').sanitized
        }));
        if (piiCleanMsg.redacted) {
            console.log(`[BibleAgent] [${requestId}] Redacted sensitive PII pattern before external AI call.`);
        }

        // 7. Call AI Router (strictly respects enable/disable flags and age eligibility)
        const aiResult = await this.aiRouter.routeChat({
            userMessage: piiCleanMsg.sanitized,
            bibleContext: contextText,
            conversationHistory: sanitizedHistory,
            requestId,
            timeoutMs: config.aiRequestTimeoutMs || 25000,
            ageBand
        });

        const latencyMs = Date.now() - startTime;

        if (!aiResult.success) {
            const status = aiResult.httpStatus || 502;
            aiMetrics.recordRequest({
                requestId,
                userId,
                endpoint,
                model: aiResult.model || config.geminiModel,
                status,
                latencyMs,
                error: aiResult.errorMessage
            });

            return {
                status,
                body: {
                    success: false,
                    errorCode: aiResult.errorCode || 'AI_PROVIDER_ERROR',
                    errorStatus: aiResult.errorStatus,
                    error: aiResult.errorMessage || 'Bible AI failed to generate a response.',
                    message: aiResult.errorMessage || 'Bible AI failed to generate a response.',
                    requestId
                }
            };
        }

        // 6.5 Multilingual Output Moderation across ALL providers
        const outputMod = moderateOutput(aiResult.reply, { ageBand, language: detectedLanguage });
        if (!outputMod.allowed) {
            if (outputMod.isCrisisSupport && outputMod.safeReply) {
                return {
                    status: 200,
                    body: {
                        id: requestId,
                        conversationId,
                        reply: outputMod.safeReply,
                        references: [],
                        intent: 'CRISIS_SUPPORT',
                        language: detectedLanguage,
                        confidence: 'safety',
                        provider: 'safety-moderation',
                        model: 'policy-guard',
                        cacheHit: false,
                        latencyMs
                    }
                };
            }
            return {
                status: 400,
                body: {
                    success: false,
                    errorCode: 'SAFETY_BLOCKED',
                    error: outputMod.message,
                    message: outputMod.message,
                    requestId
                }
            };
        }

        // 7. Output & Citation Validation
        const validatedReferences = this.validateAndExtractCitations(
            aiResult.reply,
            searchResult.references
        );

        // 8. Store in cache if cacheable
        if (isCacheable && cacheKey) {
            this.cache.set(cacheKey, {
                reply: aiResult.reply,
                references: validatedReferences,
                intent,
                language: detectedLanguage,
                provider: aiResult.provider,
                model: aiResult.model
            });
        }

        aiMetrics.recordRequest({
            requestId,
            userId,
            endpoint,
            model: aiResult.model || config.geminiModel,
            status: 200,
            latencyMs,
            cacheHit: false
        });

        // 9. Structured Response Contract
        return {
            status: 200,
            body: {
                id: requestId,
                conversationId,
                reply: aiResult.reply,
                references: validatedReferences,
                intent,
                language: detectedLanguage,
                confidence: validatedReferences.length > 0 ? 'supported' : 'unsupported',
                provider: aiResult.provider,
                model: aiResult.model,
                cacheHit: false,
                latencyMs
            }
        };
    }

    buildCacheKey({ message, bibleContext, ageBand = 'UNKNOWN', language = 'auto', provider = null, model = null }) {
        const activeProvider = provider || config.primaryProvider || 'default';
        const activeModel = model || (
            activeProvider === 'groq' ? config.groqModel :
                activeProvider === 'deepseek' ? config.deepseekModel :
                    config.geminiModel
        );
        const contextStr = bibleContext
            ? `${bibleContext.bookId || ''}:${bibleContext.chapterNumber || ''}:${bibleContext.verseNumber || ''}`
            : '';
        const translation = bibleContext?.translation || (language === 'te' ? 'TELUGU' : 'KJV');
        return this.cache.generateKey(
            message,
            `${activeProvider}:${activeModel}:${ageBand}`,
            contextStr,
            {
                language,
                translation,
                safetyPolicyVersion: config.aiSafetyPolicyVersion || 'v2-option2'
            }
        );
    }

    /**
     * Builds a safe single-flight coalescing key ONLY for identical, non-personalized
     * Bible-study questions (returns null for multi-turn or personalized queries).
     */
    buildSingleFlightKey(request) {
        const userMessage = request?.message || '';
        if (!this.cache.isCacheable({
            message: userMessage,
            history: request?.history,
            bibleContext: request?.bibleContext
        })) {
            return null;
        }
        const ageBand = ['UNDER_13', 'AGE_13_15', 'AGE_16_17', 'ADULT_18_PLUS'].includes(request?.ageBand)
            ? request.ageBand
            : 'UNKNOWN';
        const detectedLanguage = request?.language ||
            (request?.bibleContext && (request.bibleContext.language === 'te' || request.bibleContext.translation === 'TELUGU') ? 'te' :
                (request?.bibleContext && (request.bibleContext.language === 'en' || request.bibleContext.translation === 'KJV') ? 'en' :
                    this.bible.detectLanguage(userMessage)));
        return this.buildCacheKey({
            message: userMessage,
            bibleContext: request?.bibleContext,
            ageBand,
            language: detectedLanguage
        });
    }
}

module.exports = { BibleAgent };
