package com.biblevault.app.core.offline

/**
 * Pure Kotlin parser for direct Bible references in English, standard abbreviations,
 * Telugu script, and Romanized Telugu.
 *
 * Examples:
 * - "John 3:16", "jn 3:16-18", "1 Cor 13:4-7", "Psalm 23", "Explain Ps 91:1"
 * - "యోహాను 3:16", "కీర్తనలు 23:1", "మత్తయి 5:9"
 * - "yohanu 3:16", "keertanalu 23", "romiyulaku 8:28", "adikandamu 1:1"
 */
object OfflineBibleReferenceParser {

    // Canonical alias -> 66-book standardBookIds used in BibleDataImporter
    private val BOOK_ALIASES: Map<String, String> = buildMap {
        fun add(id: String, vararg names: String) {
            names.forEach { put(normalizeAlias(it), id) }
        }
        add("GEN", "genesis", "gen", "gn", "ge", "ఆదికాండము", "ఆది", "adikandamu", "adikandam")
        add("EXO", "exodus", "exo", "exod", "ex", "నిర్గమకాండము", "నిర్గమ", "nirgamakandamu", "nirgamam")
        add("LEV", "leviticus", "lev", "lv", "లేవీయకాండము", "లేవీయ", "leviyakandamu")
        add("NUM", "numbers", "num", "nm", "సంఖ్యాకాండము", "sankhyakandamu")
        add("DEU", "deuteronomy", "deu", "deut", "dt", "ద్వితీయోపదేశకాండము", "ద్వితీయోపదేశకాండమ", "dwitiyopadesakandamu")
        add("JOS", "joshua", "jos", "josh", "యెహోషువ", "యెహొషువ", "yehoshuva", "yehoshua")
        add("JDG", "judges", "jdg", "judg", "న్యాయాధిపతులు", "nyayadhipathulu")
        add("RUT", "ruth", "rut", "రూతు", "ruthu")
        add("1SA", "1 samuel", "1samuel", "1sa", "1sam", "1 సమూయేలు", "1 samuyelu", "1samuyelu")
        add("2SA", "2 samuel", "2samuel", "2sa", "2sam", "2 సమూయేలు", "2 samuyelu", "2samuyelu")
        add("1KI", "1 kings", "1kings", "1ki", "1kgs", "1 రాజులు", "1 rajulu")
        add("2KI", "2 kings", "2kings", "2ki", "2kgs", "2 రాజులు", "2 rajulu")
        add("1CH", "1 chronicles", "1chronicles", "1ch", "1chr", "1 దినవృత్తాంతములు", "1 dinavruthanthamulu")
        add("2CH", "2 chronicles", "2chronicles", "2ch", "2chr", "2 దినవృత్తాంతములు", "2 dinavruthanthamulu")
        add("EZR", "ezra", "ezr", "ఎజ్రా", "ejra")
        add("NEH", "nehemiah", "neh", "నెహెమ్యా", "nehemya")
        add("EST", "esther", "est", "ఎస్తేరు", "estheru")
        add("JOB", "job", "యోబు", "yobu")
        add("PSA", "psalms", "psalm", "psa", "ps", "కీర్తనలు", "కీర్తన", "keertanalu", "kirthanalu", "keertana")
        add("PRO", "proverbs", "proverb", "pro", "prov", "prv", "సామెతలు", "samethalu", "sametalu")
        add("ECC", "ecclesiastes", "ecc", "eccl", "ప్రసంగి", "prasangi")
        add("SNG", "song of songs", "song of solomon", "sng", "sos", "పరమగీతము", "paramageethamu")
        add("ISA", "isaiah", "isa", "యెషయా", "yeshaya", "yesaya")
        add("JER", "jeremiah", "jer", "యిర్మీయా", "yirmiya")
        add("LAM", "lamentations", "lam", "విలాపవాక్యములు", "vilapavakyamulu")
        add("EZK", "ezekiel", "ezk", "ezek", "యెహెజ్కేలు", "yehejkelu")
        add("DAN", "daniel", "dan", "దానియేలు", "daniyelu")
        add("HOS", "hosea", "hos", "హోషేయ", "hosheya")
        add("JOE", "joel", "joe", "jol", "యోవేలు", "yovelu")
        add("AMO", "amos", "amo", "ఆమోసు", "amosu")
        add("OBA", "obadiah", "oba", "ఓబద్యా", "obadya")
        add("JON", "jonah", "jon", "యోనా", "yona")
        add("MIC", "micah", "mic", "మీకా", "meeka")
        add("NAH", "nahum", "nah", "nam", "నహూము", "nahumu")
        add("HAB", "habakkuk", "hab", "హబక్కూకు", "habakkuku")
        add("ZEP", "zephaniah", "zep", "జెఫన్యా", "zephanya")
        add("HAG", "haggai", "hag", "హగ్గయి", "haggayi")
        add("ZEC", "zechariah", "zec", "zech", "జెకర్యా", "zekarya")
        add("MAL", "malachi", "mal", "మలాకీ", "malaki")
        add("MAT", "matthew", "matt", "mat", "mt", "మత్తయి", "mattayi", "mathayi")
        add("MRK", "mark", "mrk", "mk", "మార్కు", "marku")
        add("LUK", "luke", "luk", "lk", "లూకా", "luka")
        add("JHN", "john", "jhn", "jn", "యోహాను", "yohanu", "johanu")
        add("ACT", "acts", "act", "అపొస్తలుల కార్యములు", "అపొస్తలుల", "apostalula")
        add("ROM", "romans", "rom", "రోమీయులకు", "రోమా", "romiyulaku", "roma")
        add("1CO", "1 corinthians", "1corinthians", "1co", "1cor", "1 కొరింథీయులకు", "1 korinthi", "1korinthi")
        add("2CO", "2 corinthians", "2corinthians", "2co", "2cor", "2 కొరింథీయులకు", "2 korinthi", "2korinthi")
        add("GAL", "galatians", "gal", "గలతీయులకు", "galatiyulaku", "galathi")
        add("EPH", "ephesians", "eph", "ఎఫెసీయులకు", "ఎఫెసీ", "ephesiyulaku", "efesi")
        add("PHP", "philippians", "phil", "php", "ఫిలిప్పీయులకు", "filippiyulaku", "philippiyulaku")
        add("COL", "colossians", "col", "కొలొస్సయులకు", "kolossayulaku")
        add("1TH", "1 thessalonians", "1thessalonians", "1th", "1thess", "1 థెస్సలొనీకయులకు", "1 thessalonika")
        add("2TH", "2 thessalonians", "2thessalonians", "2th", "2thess", "2 థెస్సలొనీకయులకు", "2 thessalonika")
        add("1TI", "1 timothy", "1timothy", "1ti", "1tim", "1 తిమోతికి", "1 తిమోతి", "1 timothi")
        add("2TI", "2 timothy", "2timothy", "2ti", "2tim", "2 తిమోతికి", "2 తిమోతి", "2 timothi")
        add("TIT", "titus", "tit", "తీతుకు", "theethuku")
        add("PHM", "philemon", "phm", "ఫిలేమోనుకు", "philemonuku")
        add("HEB", "hebrews", "heb", "హెబ్రీయులకు", "హెబ్రీ", "hebriyulaku")
        add("JAS", "james", "jas", "jm", "యాకోబు", "yakobu")
        add("1PE", "1 peter", "1peter", "1pe", "1pet", "1 పేతురు", "1 pethuru", "1peturu")
        add("2PE", "2 peter", "2peter", "2pe", "2pet", "2 పేతురు", "2 pethuru", "2peturu")
        add("1JN", "1 john", "1john", "1jn", "1jhn", "1 యోహాను", "1 yohanu", "1yohanu")
        add("2JN", "2 john", "2john", "2jn", "2jhn", "2 యోహాను", "2 yohanu", "2yohanu")
        add("3JN", "3 john", "3john", "3jn", "3jhn", "3 యోహాను", "3 yohanu", "3yohanu")
        add("JUD", "jude", "jud", "యూదా", "yuda")
        add("REV", "revelation", "revelations", "rev", "ప్రకటన గ్రంథము", "ప్రకటన", "prakatana")
    }

    // Sorted longest-first so "1 john" matches before "john"
    private val SORTED_ALIASES = BOOK_ALIASES.keys.sortedByDescending { it.length }

    private val REF_REGEX = Regex(
        """^\s*(?:(?:read|open|show|verse|explain|tell me about|చదువు|వచనం)\s+)?((?:[1-3]\s+)?[\p{L}\p{M}]+(?:\s+of\s+[\p{L}]+|\s+కార్యములు|\s+గ్రంథము)?)\s+(\d{1,3})(?:\s*[:.\-]\s*(\d{1,3})(?:\s*[-–]\s*(\d{1,3}))?)?\s*[?.!]*\s*$""",
        RegexOption.IGNORE_CASE
    )

    private val INLINE_REF_REGEX = Regex(
        """((?:[1-3]\s+)?[\p{L}\p{M}]+)\s+(\d{1,3})\s*:\s*(\d{1,3})(?:\s*[-–]\s*(\d{1,3}))?""",
        RegexOption.IGNORE_CASE
    )

    private val INLINE_CHAPTER_REF_REGEX = Regex(
        """(?<![\p{L}\p{N}])((?:[1-3]\s+)?[\p{L}\p{M}]+(?:\s+కార్యములు|\s+గ్రంథము)?)\s+(\d{1,3})(?![\p{L}\p{N}:])""",
        RegexOption.IGNORE_CASE
    )

    private val BOOK_OF_REGEX = Regex(
        """\bbook\s+of\s+((?:[1-3]\s+)?[a-z]+(?:\s+of\s+[a-z]+)?)""",
        RegexOption.IGNORE_CASE
    )

    private fun normalizeAlias(raw: String): String {
        return raw.trim().lowercase().replace(Regex("""\s+"""), " ")
    }

    fun resolveBookId(name: String): String? {
        val norm = normalizeAlias(name)
        BOOK_ALIASES[norm]?.let { return it }
        // Handle typo on common English books via compact edit distance <= 1 (length >= 4)
        // NEVER allow fuzzy matching to switch numbered book prefixes ("2 timothy" != "1 timothy" != "timothy")
        if (norm.length >= 4 && norm.all { it in 'a'..'z' || it in '0'..'9' || it == ' ' }) {
            val normLead = if (norm[0] in '1'..'3') norm[0] else null
            for (alias in SORTED_ALIASES) {
                if (alias.length >= 4 && alias.all { it in 'a'..'z' || it in '0'..'9' || it == ' ' }) {
                    val aliasLead = if (alias[0] in '1'..'3') alias[0] else null
                    if (normLead != aliasLead) continue
                    if (OfflineBibleQueryNormalizer.levenshtein(norm, alias) <= 1) {
                        return BOOK_ALIASES[alias]
                    }
                }
            }
        }
        return null
    }

    /**
     * Parses a standalone direct Scripture lookup (e.g. "John 3:16", "యోహాను 3:16", "Psalm 23").
     */
    fun parseDirectReference(query: String): ParsedScriptureReference? {
        val cleaned = query.trim()
        if (cleaned.length < 3 || cleaned.length > 80) return null

        val match = REF_REGEX.matchEntire(cleaned) ?: return null
        val bookRaw = match.groupValues[1]
        val bookId = resolveBookId(bookRaw) ?: return null
        val chapter = match.groupValues[2].toIntOrNull() ?: return null
        if (chapter < 1 || chapter > 150) return null

        val verseStart = match.groupValues[3].takeIf { it.isNotBlank() }?.toIntOrNull()
        val verseEnd = match.groupValues[4].takeIf { it.isNotBlank() }?.toIntOrNull()
        if (verseStart != null && (verseStart < 1 || verseStart > 176)) return null
        if (verseEnd != null && (verseStart == null || verseEnd < verseStart || verseEnd > 176)) return null

        return ParsedScriptureReference(bookId, chapter, verseStart, verseEnd)
    }

    /**
     * Extracts an inline Scripture reference (verse or chapter-level) embedded inside a sentence:
     * - "What does John 3:16 mean?" -> (JHN, 3, 16)
     * - "please give me a summary of 3 John 1" -> (3JN, 1, null)
     * - "రోమీయులకు 8 వివరించండి" -> (ROM, 8, null)
     */
    fun extractInlineReference(query: String): ParsedScriptureReference? {
        // Fast-path: no digit means no chapter/verse reference can exist
        if (query.none { it.isDigit() }) return null
        for (match in INLINE_REF_REGEX.findAll(query)) {
            val bookId = resolveBookId(match.groupValues[1]) ?: continue
            val chapter = match.groupValues[2].toIntOrNull() ?: continue
            val verseStart = match.groupValues[3].toIntOrNull() ?: continue
            val verseEnd = match.groupValues[4].takeIf { it.isNotBlank() }?.toIntOrNull()
            if (chapter in 1..150 && verseStart in 1..176) {
                return ParsedScriptureReference(bookId, chapter, verseStart, verseEnd)
            }
        }
        // Overlapping scan so "summary of 3 John 1" does NOT consume the "3" inside "of 3"
        // and leave bare "John 1" behind!
        var searchPos = 0
        while (searchPos < query.length) {
            val match = INLINE_CHAPTER_REF_REGEX.find(query, searchPos) ?: break
            val rawBook = match.groupValues[1]
            val bookId = if (rawBook.length >= 3) resolveBookId(rawBook) else null
            val chapter = match.groupValues[2].toIntOrNull()
            if (bookId != null && chapter != null && chapter in 1..150) {
                return ParsedScriptureReference(bookId, chapter, null, null)
            }
            searchPos = match.range.first + 1
        }
        return null
    }

    /**
     * Extracts explicit book intent like "Book of Psalms" or "Book of 2 Thessalonians".
     */
    fun extractBookOfIntent(query: String): String? {
        val m = BOOK_OF_REGEX.find(query) ?: return null
        return resolveBookId(m.groupValues[1])
    }
}
