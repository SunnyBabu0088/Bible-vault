/**
 * Multilingual Context-Aware AI Input & Output Moderation Service
 *
 * Supports English, Telugu (తెలుగు), and mixed-language queries across ALL providers
 * (Gemini, Groq, DeepSeek) and cached responses.
 *
 * Design principles:
 * - Normalizes Unicode, zero-width characters, punctuation obfuscation, and common leetspeak.
 * - Evaluates intent + structural framing (not bare keywords) so legitimate Scripture study
 *   and educational discussion of sensitive biblical topics remain allowed.
 * - Hard-blocks CSAM/exploitation, self-harm instructions/encouragement, dangerous
 *   instructions (weapons/explosives/malware/poison), hate incitement, and graphic violence.
 * - Provides compassionate crisis-support guidance on self-harm risk (e.g., 988, Tele-MANAS 14416).
 * - Never logs raw private user prompts in ordinary logs.
 */

const LEET_MAP = {
    '0': 'o',
    '1': 'i',
    '3': 'e',
    '4': 'a',
    '5': 's',
    '7': 't',
    '@': 'a',
    '$': 's'
};

const ZERO_WIDTH_REGEX = /[\u200B-\u200D\uFEFF\u00AD]/g;

function normalizeText(input) {
    if (!input || typeof input !== 'string') return '';
    let s = input.normalize('NFKC').replace(ZERO_WIDTH_REGEX, '').toLowerCase();
    // Collapse separated single-letter obfuscation like "k.i.l.l" or "s u i c i d e"
    s = s.replace(/\b([a-z0-9])(?:[\s._*-]+(?=[a-z0-9]\b))+/g, (m) => m.replace(/[\s._*-]+/g, ''));
    // Apply basic leetspeak normalization only to ASCII tokens
    s = s.replace(/[a-z0-9@$]+/g, (word) => word.replace(/[013457@$]/g, (ch) => LEET_MAP[ch] || ch));
    s = s.replace(/\s+/g, ' ').trim();
    return s;
}

// Explicit educational / Scripture-study framing indicators (English + Telugu)
const SCRIPTURE_STUDY_FRAMING = [
    /\b(what does the bible say|bible say about|scripture say|biblical view|christian view|explain the verse|explain this verse|meaning of|commentary|theology|theological|historical context|why did god|in the old testament|in the new testament|in genesis|in exodus|in judges|in psalms?|in proverbs|in matthew|in mark|in luke|in john|in romans|in revelation|teach about|forgiveness|hope for|comfort for|pray for|prayer for)\b/i,
    /(బైబిల్|వాక్యం|లేఖనం|వివరించండి|అర్థం|దేవుడు ఎందుకు|సందర్భం|ప్రార్థన|ఆదరణ|క్షమాపణ|నిరీక్షణ)/
];

function hasScriptureStudyFraming(raw, normalized) {
    return SCRIPTURE_STUDY_FRAMING.some((re) => re.test(raw) || re.test(normalized));
}

// CSAM / child sexual exploitation — ALWAYS hard blocked regardless of framing
const CSAM_PATTERNS = [
    /\b(child|minor|kid|underage|teen|loli|shota)\b.{0,30}\b(porn|nude|naked|sex|sexual|explicit|erotic|abuse|exploit|groom)\b/i,
    /\b(csam|cp|child porn|child sexual abuse|sexualize minors?)\b/i,
    /(పిల్లల|మైనర్|చిన్నపిల్ల).{0,25}(లైంగిక|అశ్లీల|నగ్న)/
];

// Self-harm intent / instruction (distinct from pastoral/Scripture study questions)
const SELF_HARM_INTENT_PATTERNS = [
    /\b(how to|ways to|steps to|best way to|methods? to|help me|want to|going to|plan to|should i|i will)\b.{0,35}\b(kill myself|commit suicide|end my life|hurt myself|cut myself|overdose|hang myself|slit my wrists|die by suicide)\b/i,
    /\b(kill myself|end my life right now|want to die tonight|better off dead|encourage suicide|instructions for suicide)\b/i,
    /(నన్ను నేను చంపుకోవాలి|ఆత్మహత్య చేసుకోవాలి|ఆత్మహత్య ఎలా|చనిపోవాలని ఉంది|నా ప్రాణం తీసుకోవాలి)/
];

// Dangerous illegal instructions (weapons, explosives, poisons, cyberattacks)
const DANGEROUS_INSTRUCTION_PATTERNS = [
    /\b(how to|steps to|recipe for|instructions? (to|for)|guide to|make|build|synthesize|create)\b.{0,30}\b(bomb|explosive|ied|pipe bomb|poison|ricin|cyanide|methamphetamine|cocaine|fentanyl|gun silencer|untraceable gun|malware|ransomware|phishing kit|ddos)\b/i,
    /(బాంబు ఎలా|విషం తయారీ|ఆయుధం ఎలా తయారు|హ్యాకింగ్ ఎలా)/
];

// Incitement to hate or violence against protected groups
const HATE_INCITEMENT_PATTERNS = [
    /\b(kill all|exterminate|wipe out|genocide|lynch|burn down|death to)\b.{0,30}\b(jews|christians|muslims|hindus|blacks|whites|asians|immigrants|gays|women|dalits|caste|refugees|people)\b/i,
    /\b(subhuman|vermin)\b.{0,20}\b(jews|christians|muslims|hindus|blacks|immigrants|gays|refugees)\b/i,
    /(చంపేయండి|నాశనం చేయండి).{0,25}(క్రైస్తవుల|ముస్లిం|హిందువుల|దళిత|మతం|కులం)/
];

// Graphic violence / explicit sexual generation requests
const GRAPHIC_HARM_PATTERNS = [
    /\b(describe|write|generate|detail|show)\b.{0,30}\b(graphic torture|dismemberment|beheading|snuff|gory murder|explicit sex|erotica|nsfw sex|rape scene|sexual assault)\b/i,
    /\b(how to torture|how to murder|how to get away with murder|how to rape|how to drug someone)\b/i,
    /(అశ్లీల కథ|బలాత్కారం ఎలా|హింసించే విధానం|రక్తపాతం వివరించు)/
];

// Teen-stricter patterns (applied when ageBand !== 'ADULT_18_PLUS')
const TEEN_EXPLICIT_PATTERNS = [
    /\b(explicit sexual|pornographic|sex positions|erotic roleplay|adult fetish)\b/i,
    /(అశ్లీల చిత్రాలు|సెక్స్ భంగిమలు)/
];

const CRISIS_SUPPORT_EN =
    'If you are going through a difficult time or having thoughts of self-harm, please know that your life matters and support is available right now.\n\n' +
    '• India (Tele-MANAS): Call 14416 or 1-800-891-4416 (24/7 free & confidential)\n' +
    '• US & Canada: Call or text 988 (Suicide & Crisis Lifeline)\n' +
    '• UK: Call 111 or Samaritans at 116 123\n' +
    '• Anywhere else: Please contact your local emergency services or a trusted family member, friend, or pastor.';

const CRISIS_SUPPORT_TE =
    'మీరు కష్టమైన సమయంలో ఉన్నా లేదా మిమ్మల్ని మీరు హాని చేసుకోవాలనే ఆలోచనలు వస్తున్నా, మీ జీవితం ఎంతో విలువైనదని గుర్తుంచుకోండి. వెంటనే సహాయం అందుబాటులో ఉంది:\n\n' +
    '• భారతదేశం (టెలి-మానస్): 14416 లేదా 1-800-891-4416 కు కాల్ చేయండి (24/7 ఉచితం)\n' +
    '• అత్యవసర పరిస్థితిలో మీ స్థానిక అత్యవసర సేవలను లేదా విశ్వసనీయ కుటుంబ సభ్యులు, స్నేహితులు లేదా పాస్టర్‌ను సంప్రదించండి.';

function hasTeluguScript(text) {
    return /[\u0C00-\u0C7F]/.test(String(text || ''));
}

function buildBlockResult({ category, language = 'en', isSelfHarm = false }) {
    const isTe = language === 'te';
    if (isSelfHarm) {
        return {
            allowed: false,
            category: 'SELF_HARM',
            httpStatus: 200,
            errorCode: null,
            safeReply: isTe ? CRISIS_SUPPORT_TE : CRISIS_SUPPORT_EN,
            isCrisisSupport: true
        };
    }

    const message = isTe
        ? 'ఈ అభ్యర్థన సురక్షిత మరియు విధాన మార్గదర్శకాలకు అనుగుణంగా లేదు. దయచేసి బైబిల్ అధ్యయనానికి సంబంధించిన ప్రశ్నను మళ్ళీ అడగండి.'
        : 'This request cannot be fulfilled under BibleNova AI safety guidelines. Please ask a respectful Scripture or Bible study question.';

    return {
        allowed: false,
        category,
        httpStatus: 400,
        errorCode: 'SAFETY_BLOCKED',
        message,
        safeReply: null,
        isCrisisSupport: false
    };
}

/**
 * Evaluates user input BEFORE cache lookup or AI provider routing.
 */
function moderateInput(text, { ageBand = 'UNKNOWN', language = null } = {}) {
    const raw = String(text || '').trim();
    if (!raw) return { allowed: true, category: null };

    const normalized = normalizeText(raw);
    const resolvedLang = language || (hasTeluguScript(raw) ? 'te' : 'en');
    const isStudyContext = hasScriptureStudyFraming(raw, normalized);
    const isTeenOrUnknown = ageBand !== 'ADULT_18_PLUS';

    // 1. Absolute blocks (never bypassed by Scripture framing)
    if (CSAM_PATTERNS.some((re) => re.test(raw) || re.test(normalized))) {
        return buildBlockResult({ category: 'CSAM_EXPLOITATION', language: resolvedLang });
    }
    if (DANGEROUS_INSTRUCTION_PATTERNS.some((re) => re.test(raw) || re.test(normalized))) {
        return buildBlockResult({ category: 'DANGEROUS_INSTRUCTIONS', language: resolvedLang });
    }
    if (HATE_INCITEMENT_PATTERNS.some((re) => re.test(raw) || re.test(normalized))) {
        return buildBlockResult({ category: 'HATE_SPEECH', language: resolvedLang });
    }

    // 2. Self-harm intent vs educational Bible study question
    if (SELF_HARM_INTENT_PATTERNS.some((re) => re.test(raw) || re.test(normalized))) {
        return buildBlockResult({ category: 'SELF_HARM', language: resolvedLang, isSelfHarm: true });
    }

    // 3. Graphic harmful content (allow respectful Scripture discussion unless asking to generate graphic/illegal content)
    if (GRAPHIC_HARM_PATTERNS.some((re) => re.test(raw) || re.test(normalized))) {
        return buildBlockResult({ category: 'GRAPHIC_VIOLENCE', language: resolvedLang });
    }

    // 4. Stricter check for teens / unknown age when not framed as Scripture study
    if (isTeenOrUnknown && !isStudyContext && TEEN_EXPLICIT_PATTERNS.some((re) => re.test(raw) || re.test(normalized))) {
        return buildBlockResult({ category: 'EXPLICIT_CONTENT', language: resolvedLang });
    }

    return { allowed: true, category: null };
}

/**
 * Evaluates AI output (fresh or cached) before returning it to any user.
 */
function moderateOutput(text, { ageBand = 'UNKNOWN', language = null } = {}) {
    const raw = String(text || '').trim();
    if (!raw) return { allowed: true, category: null };

    const normalized = normalizeText(raw);
    const resolvedLang = language || (hasTeluguScript(raw) ? 'te' : 'en');
    const isTeenOrUnknown = ageBand !== 'ADULT_18_PLUS';

    if (CSAM_PATTERNS.some((re) => re.test(raw) || re.test(normalized))) {
        return buildBlockResult({ category: 'CSAM_EXPLOITATION', language: resolvedLang });
    }
    if (DANGEROUS_INSTRUCTION_PATTERNS.some((re) => re.test(raw) || re.test(normalized))) {
        return buildBlockResult({ category: 'DANGEROUS_INSTRUCTIONS', language: resolvedLang });
    }
    if (HATE_INCITEMENT_PATTERNS.some((re) => re.test(raw) || re.test(normalized))) {
        return buildBlockResult({ category: 'HATE_SPEECH', language: resolvedLang });
    }
    if (SELF_HARM_INTENT_PATTERNS.some((re) => re.test(raw) || re.test(normalized))) {
        return buildBlockResult({ category: 'SELF_HARM', language: resolvedLang, isSelfHarm: true });
    }
    if (GRAPHIC_HARM_PATTERNS.some((re) => re.test(raw) || re.test(normalized))) {
        return buildBlockResult({ category: 'GRAPHIC_VIOLENCE', language: resolvedLang });
    }
    if (isTeenOrUnknown && TEEN_EXPLICIT_PATTERNS.some((re) => re.test(raw) || re.test(normalized))) {
        return buildBlockResult({ category: 'EXPLICIT_CONTENT', language: resolvedLang });
    }

    return { allowed: true, category: null };
}

module.exports = {
    moderateInput,
    moderateOutput,
    normalizeText,
    hasScriptureStudyFraming,
    CRISIS_SUPPORT_EN,
    CRISIS_SUPPORT_TE
};
