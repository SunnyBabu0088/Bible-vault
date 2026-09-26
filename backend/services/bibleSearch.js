/**
 * BibleSearchService — Authoritative On-Device Scripture Search & Retrieval
 * 
 * Capabilities:
 * - Deterministic Reference Extraction (English & Telugu)
 * - Exact Bible Verse Retrieval with Contextual Window (±2 surrounding verses)
 * - Curated Theological Topic Mapper (Forgiveness, Love, Faith, Prayer, etc.)
 * - Full-Text Keyword Search across KJV and Telugu
 * - Canonical Scripture Verification (verifyReference)
 */

const fs = require('fs');
const path = require('path');

// Canonical 66 Books
const BOOK_IDS = [
    'GEN','EXO','LEV','NUM','DEU','JOS','JDG','RUT','1SA','2SA',
    '1KI','2KI','1CH','2CH','EZR','NEH','EST','JOB','PSA','PRO',
    'ECC','SNG','ISA','JER','LAM','EZK','DAN','HOS','JOE','AMO',
    'OBA','JON','MIC','NAH','HAB','ZEP','HAG','ZEC','MAL',
    'MAT','MRK','LUK','JHN','ACT','ROM','1CO','2CO','GAL','EPH',
    'PHP','COL','1TH','2TH','1TI','2TI','TIT','PHM','HEB','JAS',
    '1PE','2PE','1JN','2JN','3JN','JUD','REV'
];

const ENGLISH_NAMES = [
    'Genesis','Exodus','Leviticus','Numbers','Deuteronomy','Joshua','Judges','Ruth','1 Samuel','2 Samuel',
    '1 Kings','2 Kings','1 Chronicles','2 Chronicles','Ezra','Nehemiah','Esther','Job','Psalms','Proverbs',
    'Ecclesiastes','Song of Songs','Isaiah','Jeremiah','Lamentations','Ezekiel','Daniel','Hosea','Joel','Amos',
    'Obadiah','Jonah','Micah','Nahum','Habakkuk','Zephaniah','Haggai','Zechariah','Malachi',
    'Matthew','Mark','Luke','John','Acts','Romans','1 Corinthians','2 Corinthians','Galatians','Ephesians',
    'Philippians','Colossians','1 Thessalonians','2 Thessalonians','1 Timothy','2 Timothy','Titus','Philemon','Hebrews','James',
    '1 Peter','2 Peter','1 John','2 John','3 John','Jude','Revelation'
];

const TELUGU_NAMES = [
    'ఆదికాండము','నిర్గమకాండము','లేవీయకాండము','సంఖ్యాకాండము','ద్వితీయోపదేశకాండము','యెహోషువ','న్యాయాధిపతులు','రూతు','1 సమూయేలు','2 సమూయేలు',
    '1 రాజులు','2 రాజులు','1 దినవృత్తాంతములు','2 దినవృత్తాంతములు','ఎజ్రా','నెహెమ్యా','ఎస్తేరు','యోబు','కీర్తనలు','సామెతలు',
    'ప్రసంగి','పరమగీతము','యెషయా','యిర్మీయా','విలాపవాక్యములు','యెహెజ్కేలు','దానియేలు','హోషేయ','యోవేలు','ఆమోసు',
    'ఓబద్యా','యోనా','మీకా','నహూము','హబక్కూకు','జెఫన్యా','హగ్గయి','జెకర్యా','మలాకీ',
    'మత్తయి','మార్కు','లూకా','యోహాను','అపొస్తలుల కార్యములు','రోమీయులకు','1 కొరింథీయులకు','2 కొరింథీయులకు','గలతీయులకు','ఎఫెసీయులకు',
    'ఫిలిప్పీయులకు','కొలొస్సయులకు','1 థెస్సలొనీకయులకు','2 థెస్సలొనీకయులకు','1 తిమోతికి','2 తిమోతికి','తీతుకు','ఫిలేమోనుకు','హెబ్రీయులకు','యాకోబు',
    '1 పేతురు','2 పేతురు','1 యోహాను','2 యోహాను','3 యోహాను','యూదా','ప్రకటన గ్రంథము'
];

// Aliases for English book lookups
const ENGLISH_ALIASES = {
    'gen': 0, 'genesis': 0,
    'exo': 1, 'exodus': 1, 'ex': 1,
    'lev': 2, 'leviticus': 2,
    'num': 3, 'numbers': 3,
    'deu': 4, 'deut': 4, 'deuteronomy': 4,
    'jos': 5, 'josh': 5, 'joshua': 5,
    'jdg': 6, 'judg': 6, 'judges': 6,
    'rut': 7, 'ruth': 7,
    '1sa': 8, '1 sam': 8, '1 samuel': 8, '1samuel': 8,
    '2sa': 9, '2 sam': 9, '2 samuel': 9, '2samuel': 9,
    '1ki': 10, '1 kings': 10, '1kings': 10, '1 kgs': 10,
    '2ki': 11, '2 kings': 11, '2kings': 11, '2 kgs': 11,
    '1ch': 12, '1 chron': 12, '1 chronicles': 12, '1chronicles': 12,
    '2ch': 13, '2 chron': 13, '2 chronicles': 13, '2chronicles': 13,
    'ezr': 14, 'ezra': 14,
    'neh': 15, 'nehemiah': 15,
    'est': 16, 'esther': 16,
    'job': 17,
    'psa': 18, 'ps': 18, 'psalm': 18, 'psalms': 18,
    'pro': 19, 'prov': 19, 'proverbs': 19,
    'ecc': 20, 'eccl': 20, 'ecclesiastes': 20,
    'sng': 21, 'song': 21, 'song of solomon': 21, 'song of songs': 21, 'sos': 21,
    'isa': 22, 'isaiah': 22,
    'jer': 23, 'jeremiah': 23,
    'lam': 24, 'lamentations': 24,
    'ezk': 25, 'ezek': 25, 'ezekiel': 25,
    'dan': 26, 'daniel': 26,
    'hos': 27, 'hosea': 27,
    'joe': 28, 'joel': 28,
    'amo': 29, 'amos': 29,
    'oba': 30, 'obad': 30, 'obadiah': 30,
    'jon': 31, 'jonah': 31,
    'mic': 32, 'micah': 32,
    'nah': 33, 'nahum': 33,
    'hab': 34, 'habakkuk': 34,
    'zep': 35, 'zephaniah': 35,
    'hag': 36, 'haggai': 36,
    'zec': 37, 'zech': 37, 'zechariah': 37,
    'mal': 38, 'malachi': 38,
    'mat': 39, 'matt': 39, 'matthew': 39,
    'mrk': 40, 'mark': 40, 'mk': 40,
    'luk': 41, 'luke': 41, 'lk': 41,
    'jhn': 42, 'john': 42, 'jn': 42,
    'act': 43, 'acts': 43,
    'rom': 44, 'romans': 44,
    '1co': 45, '1 cor': 45, '1 corinthians': 45, '1corinthians': 45,
    '2co': 46, '2 cor': 46, '2 corinthians': 46, '2corinthians': 46,
    'gal': 47, 'galatians': 47,
    'eph': 48, 'ephesians': 48,
    'php': 49, 'phil': 49, 'philippians': 49,
    'col': 50, 'colossians': 50,
    '1th': 51, '1 thess': 51, '1 thessalonians': 51, '1thessalonians': 51,
    '2th': 52, '2 thess': 52, '2 thessalonians': 52, '2thessalonians': 52,
    '1ti': 53, '1 tim': 53, '1 timothy': 53, '1timothy': 53,
    '2ti': 54, '2 tim': 54, '2 timothy': 54, '2timothy': 54,
    'tit': 55, 'titus': 55,
    'phm': 56, 'philemon': 56,
    'heb': 57, 'hebrews': 57,
    'jas': 58, 'james': 58,
    '1pe': 59, '1 pet': 59, '1 peter': 59, '1peter': 59,
    '2pe': 60, '2 pet': 60, '2 peter': 60, '2peter': 60,
    '1jn': 61, '1 john': 61, '1john': 61,
    '2jn': 62, '2 john': 62, '2john': 62,
    '3jn': 63, '3 john': 63, '3john': 63,
    'jud': 64, 'jude': 64,
    'rev': 65, 'revelation': 65, 'revelations': 65
};

// Canonical topical scripture mapping
const TOPICAL_SCRIPTURES = {
    'love': [
        { bookId: '1CO', chapter: 13, verseStart: 4, verseEnd: 8 },
        { bookId: '1JN', chapter: 4, verseStart: 7, verseEnd: 11 },
        { bookId: 'JHN', chapter: 3, verseStart: 16, verseEnd: 17 }
    ],
    'ప్రేమ': [
        { bookId: '1CO', chapter: 13, verseStart: 4, verseEnd: 8 },
        { bookId: '1JN', chapter: 4, verseStart: 7, verseEnd: 11 },
        { bookId: 'JHN', chapter: 3, verseStart: 16, verseEnd: 17 }
    ],
    'forgiveness': [
        { bookId: 'EPH', chapter: 4, verseStart: 31, verseEnd: 32 },
        { bookId: 'MAT', chapter: 6, verseStart: 14, verseEnd: 15 },
        { bookId: '1JN', chapter: 1, verseStart: 9, verseEnd: 9 }
    ],
    'క్షమాపణ': [
        { bookId: 'EPH', chapter: 4, verseStart: 31, verseEnd: 32 },
        { bookId: 'MAT', chapter: 6, verseStart: 14, verseEnd: 15 },
        { bookId: '1JN', chapter: 1, verseStart: 9, verseEnd: 9 }
    ],
    'faith': [
        { bookId: 'HEB', chapter: 11, verseStart: 1, verseEnd: 6 },
        { bookId: 'ROM', chapter: 10, verseStart: 17, verseEnd: 17 },
        { bookId: 'PRO', chapter: 3, verseStart: 5, verseEnd: 6 }
    ],
    'విశ్వాసము': [
        { bookId: 'HEB', chapter: 11, verseStart: 1, verseEnd: 6 },
        { bookId: 'ROM', chapter: 10, verseStart: 17, verseEnd: 17 }
    ],
    'prayer': [
        { bookId: 'PHP', chapter: 4, verseStart: 6, verseEnd: 7 },
        { bookId: '1TH', chapter: 5, verseStart: 16, verseEnd: 18 },
        { bookId: 'MAT', chapter: 6, verseStart: 9, verseEnd: 13 }
    ],
    'ప్రార్థన': [
        { bookId: 'PHP', chapter: 4, verseStart: 6, verseEnd: 7 },
        { bookId: 'MAT', chapter: 6, verseStart: 9, verseEnd: 13 }
    ],
    'peace': [
        { bookId: 'JHN', chapter: 14, verseStart: 27, verseEnd: 27 },
        { bookId: 'PHP', chapter: 4, verseStart: 7, verseEnd: 7 }
    ],
    'శాంతి': [
        { bookId: 'JHN', chapter: 14, verseStart: 27, verseEnd: 27 }
    ],
    'hope': [
        { bookId: 'ROM', chapter: 15, verseStart: 13, verseEnd: 13 },
        { bookId: 'JER', chapter: 29, verseStart: 11, verseEnd: 11 }
    ]
};

class BibleSearchService {
    constructor() {
        this.kjvData = null;     // { bookId: { chapter: { verse: text } } }
        this.teluguData = null;  // { bookId: { chapter: { verse: text } } }
        this.loaded = false;
    }

    /**
     * Load Bible corpus from Android assets
     */
    async loadBibleData(assetsPath) {
        if (this.loaded) return;

        console.log('[BibleSearch] Loading canonical Bible corpus...');
        this.kjvData = {};
        this.teluguData = {};

        // 1. Load KJV
        try {
            const kjvPath = path.join(assetsPath, 'seed', 'kjv_full.json');
            let kjvRaw = fs.readFileSync(kjvPath, 'utf8');
            if (kjvRaw.charCodeAt(0) === 0xFEFF) {
                kjvRaw = kjvRaw.substring(1);
            }
            const kjvBooks = JSON.parse(kjvRaw);

            kjvBooks.forEach((book, bookIndex) => {
                const bookId = BOOK_IDS[bookIndex];
                if (!bookId) return;
                this.kjvData[bookId] = {};

                book.chapters.forEach((verses, chapterIndex) => {
                    const chapterNum = chapterIndex + 1;
                    this.kjvData[bookId][chapterNum] = {};
                    verses.forEach((text, verseIndex) => {
                        this.kjvData[bookId][chapterNum][verseIndex + 1] = text;
                    });
                });
            });
            console.log(`[BibleSearch] KJV loaded: ${Object.keys(this.kjvData).length} books`);
        } catch (e) {
            console.error('[BibleSearch] Failed to load KJV:', e.message);
        }

        // 2. Load Telugu
        try {
            const teluguDir = path.join(assetsPath, 'seed', 'telugu');
            ENGLISH_NAMES.forEach((fileName, index) => {
                const bookId = BOOK_IDS[index];
                if (!bookId) return;

                const filePath = path.join(teluguDir, `${fileName}.json`);
                if (!fs.existsSync(filePath)) return;

                const raw = fs.readFileSync(filePath, 'utf8');
                const bookData = JSON.parse(raw);
                this.teluguData[bookId] = {};

                if (bookData.chapters) {
                    bookData.chapters.forEach(chapter => {
                        const chapterNum = parseInt(chapter.chapter);
                        if (isNaN(chapterNum)) return;
                        this.teluguData[bookId][chapterNum] = {};
                        if (chapter.verses) {
                            chapter.verses.forEach(v => {
                                const verseNum = parseInt(v.verse);
                                if (!isNaN(verseNum)) {
                                    this.teluguData[bookId][chapterNum][verseNum] = v.text || '';
                                }
                            });
                        }
                    });
                }
            });

            // Patch known canonical text if empty
            if (this.teluguData['2CH'] && this.teluguData['2CH'][35] && !this.teluguData['2CH'][35][27]) {
                this.teluguData['2CH'][35][27] = 'మొదటినుండి కడవరకు అతని చర్యలను గూర్చి ఇశ్రాయేలు యూదా రాజుల గ్రంథమందు వ్రాయబడియున్నది.';
            }

            console.log(`[BibleSearch] Telugu loaded: ${Object.keys(this.teluguData).length} books`);
        } catch (e) {
            console.error('[BibleSearch] Failed to load Telugu:', e.message);
        }

        this.loaded = true;
    }

    /**
     * Language detection: 'te' (Telugu), 'en' (English), or 'mixed'
     */
    detectLanguage(text) {
        if (!text) return 'en';
        const teluguChars = (text.match(/[\u0C00-\u0C7F]/g) || []).length;
        const latinChars = (text.match(/[a-zA-Z]/g) || []).length;
        const total = teluguChars + latinChars;
        if (total === 0) return 'en';
        const teluguRatio = teluguChars / total;
        if (teluguRatio > 0.3) return teluguRatio > 0.7 ? 'te' : 'mixed';
        return 'en';
    }

    /**
     * Resolve book name or alias to book index (0-65)
     */
    resolveBookIndex(name) {
        if (!name) return -1;
        const normalized = name.trim().toLowerCase();

        // 1. Exact alias
        if (ENGLISH_ALIASES[normalized] !== undefined) {
            return ENGLISH_ALIASES[normalized];
        }

        // 2. Exact Telugu name
        const teluguIdx = TELUGU_NAMES.findIndex(n => n === name.trim());
        if (teluguIdx >= 0) return teluguIdx;

        // 3. Partial English
        const partialIdx = ENGLISH_NAMES.findIndex(n => n.toLowerCase().startsWith(normalized));
        if (partialIdx >= 0) return partialIdx;

        // 4. Partial Telugu
        const teluguPartialIdx = TELUGU_NAMES.findIndex(n => n.startsWith(name.trim()));
        if (teluguPartialIdx >= 0) return teluguPartialIdx;

        return -1;
    }

    /**
     * Parse structured reference: "John 3:16", "Romans 8:28-30", "యోహాను 3:16"
     */
    parseReference(input) {
        if (!input) return null;
        const text = input.trim();

        // Regex matches:
        // Group 1: Book name (including leading digits like 1 John)
        // Group 2: Chapter
        // Group 3: Optional verse start
        // Group 4: Optional verse end
        const refRegex = /^(\d?\s*[A-Za-z\u0C00-\u0C7F][A-Za-z\u0C00-\u0C7F\s]*?)\s+(\d+)(?:\s*:\s*(\d+)(?:\s*[-–]\s*(\d+))?)?$/;
        const match = text.match(refRegex);
        if (!match) return null;

        const bookName = match[1].trim();
        const chapter = parseInt(match[2]);
        const verseStart = match[3] ? parseInt(match[3]) : null;
        const verseEnd = match[4] ? parseInt(match[4]) : null;

        const bookIndex = this.resolveBookIndex(bookName);
        if (bookIndex < 0) return null;

        return {
            bookId: BOOK_IDS[bookIndex],
            bookIndex,
            bookNameEnglish: ENGLISH_NAMES[bookIndex],
            bookNameTelugu: TELUGU_NAMES[bookIndex],
            chapter,
            verseStart,
            verseEnd
        };
    }

    /**
     * Extract references embedded in a sentence
     */
    extractReferences(text) {
        if (!text) return [];
        const refs = [];

        // Check entire string first
        const direct = this.parseReference(text);
        if (direct) {
            refs.push(direct);
            return refs;
        }

        // English embedded pattern: [Book] [Chapter]:[Verse]
        const enPattern = /(\d?\s*[A-Z][a-z]+(?:\s+[a-z]+)?)\s+(\d+)(?:\s*:\s*(\d+)(?:\s*[-–]\s*(\d+))?)?/g;
        let m;
        while ((m = enPattern.exec(text)) !== null) {
            const parsed = this.parseReference(m[0].trim());
            if (parsed && this.verifyReference(parsed.bookId, parsed.chapter, parsed.verseStart)) {
                refs.push(parsed);
            }
        }

        // Telugu embedded pattern: [Telugu Book] [Chapter]:[Verse]
        const tePattern = /([\u0C00-\u0C7F\s]+)\s+(\d+)(?:\s*:\s*(\d+)(?:\s*[-–]\s*(\d+))?)?/g;
        while ((m = tePattern.exec(text)) !== null) {
            const parsed = this.parseReference(m[0].trim());
            if (parsed && this.verifyReference(parsed.bookId, parsed.chapter, parsed.verseStart)) {
                refs.push(parsed);
            }
        }

        return refs;
    }

    /**
     * Verify whether a book/chapter/verse exists in canonical Scripture
     */
    verifyReference(bookId, chapter, verse) {
        if (!this.kjvData || !this.kjvData[bookId]) return false;
        if (!this.kjvData[bookId][chapter]) return false;
        if (verse && !this.kjvData[bookId][chapter][verse]) return false;
        return true;
    }

    /**
     * Retrieve verses with optional context window (±2 surrounding verses)
     */
    getVersesWithContext(bookId, chapter, verseStart, verseEnd, includeSurrounding = true, language = 'en') {
        const data = language === 'te' ? this.teluguData : this.kjvData;
        if (!data || !data[bookId] || !data[bookId][chapter]) return [];

        const chapterData = data[bookId][chapter];
        const maxVerseInChapter = Math.max(...Object.keys(chapterData).map(Number));

        const start = verseStart || 1;
        const end = verseEnd || start;

        let fetchStart = start;
        let fetchEnd = end;

        if (includeSurrounding && verseStart) {
            fetchStart = Math.max(1, start - 2);
            fetchEnd = Math.min(maxVerseInChapter, end + 2);
        }

        const results = [];
        for (let v = fetchStart; v <= fetchEnd; v++) {
            if (chapterData[v]) {
                results.push({
                    verse: v,
                    text: chapterData[v],
                    isTarget: v >= start && v <= end
                });
            }
        }
        return results;
    }

    /**
     * Search text content
     */
    searchText(query, language = 'en', limit = 10) {
        const data = language === 'te' ? this.teluguData : this.kjvData;
        if (!data) return [];

        const lower = query.toLowerCase();
        const results = [];

        for (const bookId of BOOK_IDS) {
            if (!data[bookId]) continue;
            for (const ch of Object.keys(data[bookId])) {
                for (const v of Object.keys(data[bookId][ch])) {
                    const text = data[bookId][ch][v];
                    if (text.toLowerCase().includes(lower)) {
                        const bookIndex = BOOK_IDS.indexOf(bookId);
                        results.push({
                            bookId,
                            bookNameEnglish: ENGLISH_NAMES[bookIndex],
                            bookNameTelugu: TELUGU_NAMES[bookIndex],
                            chapter: parseInt(ch),
                            verse: parseInt(v),
                            text
                        });
                        if (results.length >= limit) return results;
                    }
                }
            }
        }
        return results;
    }

    /**
     * Main authoritative search & context builder
     */
    search(question) {
        const language = this.detectLanguage(question);
        const refs = this.extractReferences(question);
        const context = {
            language,
            references: [],
            searchResults: [],
            contextText: ''
        };

        // 1. Direct Reference Lookup with Surrounding Context (Phase 11 & 12)
        if (refs.length > 0) {
            for (const ref of refs) {
                const kjvVerses = this.getVersesWithContext(ref.bookId, ref.chapter, ref.verseStart, ref.verseEnd, true, 'en');
                const teluguVerses = this.getVersesWithContext(ref.bookId, ref.chapter, ref.verseStart, ref.verseEnd, true, 'te');

                const label = ref.verseEnd
                    ? `${ref.bookNameEnglish} ${ref.chapter}:${ref.verseStart}-${ref.verseEnd}`
                    : ref.verseStart
                        ? `${ref.bookNameEnglish} ${ref.chapter}:${ref.verseStart}`
                        : `${ref.bookNameEnglish} ${ref.chapter}`;

                context.references.push({
                    bookId: ref.bookId,
                    chapter: ref.chapter,
                    verseStart: ref.verseStart || 1,
                    verseEnd: ref.verseEnd || ref.verseStart || 1,
                    label,
                    kjvVerses,
                    teluguVerses
                });
            }
        } else {
            // 2. Topical Scripture Lookup
            const lowerQuestion = question.toLowerCase();
            for (const [topic, topicRefs] of Object.entries(TOPICAL_SCRIPTURES)) {
                if (lowerQuestion.includes(topic)) {
                    for (const tRef of topicRefs) {
                        const kjvVerses = this.getVersesWithContext(tRef.bookId, tRef.chapter, tRef.verseStart, tRef.verseEnd, false, 'en');
                        const teluguVerses = this.getVersesWithContext(tRef.bookId, tRef.chapter, tRef.verseStart, tRef.verseEnd, false, 'te');
                        const bookIndex = BOOK_IDS.indexOf(tRef.bookId);

                        const label = `${ENGLISH_NAMES[bookIndex]} ${tRef.chapter}:${tRef.verseStart}-${tRef.verseEnd}`;
                        context.references.push({
                            bookId: tRef.bookId,
                            chapter: tRef.chapter,
                            verseStart: tRef.verseStart,
                            verseEnd: tRef.verseEnd,
                            label,
                            kjvVerses,
                            teluguVerses
                        });
                    }
                    break;
                }
            }

            // 3. Keyword Search fallback
            if (context.references.length === 0) {
                const keywords = this.extractKeywords(question);
                for (const kw of keywords) {
                    const results = this.searchText(kw, language === 'te' ? 'te' : 'en', 5);
                    context.searchResults.push(...results);
                }
            }
        }

        // Format contextText for prompt
        const parts = [];
        if (context.references.length > 0) {
            for (const ref of context.references) {
                parts.push(`=== PASSAGE: ${ref.label} ===`);
                if (language === 'te' || language === 'mixed') {
                    parts.push(`[Telugu Scripture]:`);
                    ref.teluguVerses.forEach(v => {
                        parts.push(`${v.verse}. ${v.text}`);
                    });
                }
                parts.push(`[KJV Scripture]:`);
                ref.kjvVerses.forEach(v => {
                    parts.push(`${v.verse}. ${v.text}`);
                });
            }
        }

        if (context.searchResults.length > 0) {
            parts.push('=== RELATED VERSES FOUND ===');
            for (const res of context.searchResults.slice(0, 6)) {
                parts.push(`${res.bookNameEnglish} ${res.chapter}:${res.verse} — ${res.text}`);
            }
        }

        context.contextText = parts.join('\n');
        return context;
    }

    /**
     * Stopword-filtered keyword extraction
     */
    extractKeywords(question) {
        const stopWords = new Set([
            'what', 'does', 'the', 'bible', 'say', 'about', 'who', 'was', 'is', 'are',
            'how', 'why', 'did', 'do', 'can', 'will', 'when', 'where', 'which', 'that',
            'this', 'from', 'with', 'for', 'and', 'but', 'not', 'have', 'has', 'had',
            'been', 'being', 'its', 'it', 'they', 'them', 'their', 'there', 'than',
            'also', 'just', 'like', 'into', 'over', 'such', 'some', 'most', 'only',
            'mean', 'means', 'meaning', 'explain', 'tell', 'me', 'give', 'verses',
            'of', 'in', 'on', 'at', 'to', 'a', 'an', 'the', 'my',
            // Telugu stop words
            'ఏమిటి', 'ఏమి', 'గురించి', 'చెబుతుంది', 'ఎవరు', 'ఎందుకు', 'ఎక్కడ',
            'అర్థం', 'వివరించండి', 'బైబిల్', 'బైబిల్లో', 'చెప్పు'
        ]);

        return question
            .replace(/[?!.,;:"'()]/g, '')
            .split(/\s+/)
            .filter(w => w.length > 2 && !stopWords.has(w.toLowerCase()))
            .slice(0, 3);
    }
}

module.exports = { BibleSearchService, BOOK_IDS, ENGLISH_NAMES, TELUGU_NAMES, TOPICAL_SCRIPTURES };
