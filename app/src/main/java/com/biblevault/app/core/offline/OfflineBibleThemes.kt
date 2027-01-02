package com.biblevault.app.core.offline

/**
 * Pure JVM thematic Scripture index bridging Telugu, English, and Romanized Telugu
 * natural-language topical queries (e.g., "ఓదార్పు నిచ్చే వాక్యములు", "verses for comfort")
 * to canonical Bible references loaded directly from the local `biblevault_db`.
 *
 * Zero fabricated Scripture: only verified book/chapter/verse coordinates are stored here;
 * all verse text is always fetched live from the bundled KJV / Telugu Bible database.
 */
object OfflineBibleThemes {

    data class ThemeVerseRef(
        val bookId: String,
        val chapter: Int,
        val verseStart: Int,
        val verseEnd: Int? = null
    )

    data class BibleTheme(
        val id: String,
        val titleEn: String,
        val titleTe: String,
        val terms: Set<String>,
        val teluguSubstrings: Set<String>,
        val verses: List<ThemeVerseRef>
    )

    private val THEMES: List<BibleTheme> = listOf(
        BibleTheme(
            id = "COMFORT",
            titleEn = "Comfort & Consolation",
            titleTe = "ఓదార్పు మరియు ఆదరణ వాక్యములు",
            terms = setOf(
                "comfort", "comforting", "console", "consolation", "encouragement", "encourage",
                "odarpu", "odarchu", "adarana", "adarinchu", "nemmadi", "oorata"
            ),
            teluguSubstrings = setOf("ఓదార్పు", "ఓదార్చు", "ఓదార్చే", "ఆదరణ", "ఆదరించు", "ఆదరించే", "ఊరట"),
            verses = listOf(
                ThemeVerseRef("2CO", 1, 3, 4),
                ThemeVerseRef("PSA", 23, 4),
                ThemeVerseRef("MAT", 11, 28, 30),
                ThemeVerseRef("ISA", 41, 10),
                ThemeVerseRef("PSA", 34, 18),
                ThemeVerseRef("JHN", 14, 27),
                ThemeVerseRef("PSA", 147, 3),
                ThemeVerseRef("REV", 21, 4)
            )
        ),
        BibleTheme(
            id = "PEACE",
            titleEn = "Peace & Rest",
            titleTe = "శాంతి మరియు నెమ్మది వాక్యములు",
            terms = setOf("peace", "calm", "rest", "tranquil", "shanti", "santhi", "nemmadi", "vishranti"),
            teluguSubstrings = setOf("శాంతి", "నెమ్మది", "విశ్రాంతి", "ప్రశాంతత"),
            verses = listOf(
                ThemeVerseRef("JHN", 14, 27),
                ThemeVerseRef("PHP", 4, 6, 7),
                ThemeVerseRef("ISA", 26, 3),
                ThemeVerseRef("MAT", 11, 28, 29),
                ThemeVerseRef("PSA", 4, 8),
                ThemeVerseRef("COL", 3, 15),
                ThemeVerseRef("ROM", 15, 13)
            )
        ),
        BibleTheme(
            id = "FEAR_COURAGE",
            titleEn = "Fear & Courage",
            titleTe = "భయం తొలగించి ధైర్యం ఇచ్చే వాక్యములు",
            terms = setOf("fear", "afraid", "scared", "terrified", "courage", "brave", "bold", "bhayam", "bayam", "dhairyam"),
            teluguSubstrings = setOf("భయపడ", "భయం", "భయము", "ధైర్యం", "ధైర్యము"),
            verses = listOf(
                ThemeVerseRef("ISA", 41, 10),
                ThemeVerseRef("2TI", 1, 7),
                ThemeVerseRef("JOS", 1, 9),
                ThemeVerseRef("PSA", 27, 1),
                ThemeVerseRef("PSA", 56, 3),
                ThemeVerseRef("PSA", 23, 4),
                ThemeVerseRef("1JN", 4, 18)
            )
        ),
        BibleTheme(
            id = "ANXIETY_WORRY",
            titleEn = "Anxiety, Worry & Stress",
            titleTe = "చింత మరియు ఆందోళనలో వాక్యములు",
            terms = setOf("anxiety", "anxious", "worry", "worried", "stress", "tension", "overwhelmed", "chinta", "andolana", "ottidi"),
            teluguSubstrings = setOf("చింత", "ఆందోళన", "ఒత్తిడి", "కలవరపడ"),
            verses = listOf(
                ThemeVerseRef("PHP", 4, 6, 7),
                ThemeVerseRef("1PE", 5, 7),
                ThemeVerseRef("MAT", 6, 31, 34),
                ThemeVerseRef("PRO", 12, 25),
                ThemeVerseRef("ISA", 41, 10),
                ThemeVerseRef("JHN", 14, 1)
            )
        ),
        BibleTheme(
            id = "STRENGTH_HEALING",
            titleEn = "Strength & Healing",
            titleTe = "బలం మరియు స్వస్థత వాక్యములు",
            terms = setOf("strength", "strong", "power", "weak", "tired", "weary", "healing", "heal", "health", "sick", "balam", "shakti", "swasthata", "arogyam"),
            teluguSubstrings = setOf("బలము", "బలం", "శక్తి", "స్వస్థత", "బాగుచే", "ఆరోగ్య"),
            verses = listOf(
                ThemeVerseRef("ISA", 40, 31),
                ThemeVerseRef("PHP", 4, 13),
                ThemeVerseRef("JER", 17, 14),
                ThemeVerseRef("PSA", 103, 2, 3),
                ThemeVerseRef("2CO", 12, 9),
                ThemeVerseRef("ISA", 53, 5),
                ThemeVerseRef("EXO", 15, 26)
            )
        ),
        BibleTheme(
            id = "GRIEF_SADNESS",
            titleEn = "Grief, Sorrow & Discouragement",
            titleTe = "దుఃఖం, బాధ మరియు నిరాశలో వాక్యములు",
            terms = setOf("grief", "sorrow", "sad", "depressed", "discouraged", "brokenhearted", "pain", "tears", "mourning", "dukham", "badha", "nirasa", "vedana"),
            teluguSubstrings = setOf("దుఃఖ", "బాధ", "నిరాశ", "వేదన", "కన్నీ", "విరిగి"),
            verses = listOf(
                ThemeVerseRef("PSA", 34, 18),
                ThemeVerseRef("MAT", 5, 4),
                ThemeVerseRef("PSA", 30, 5),
                ThemeVerseRef("REV", 21, 4),
                ThemeVerseRef("PSA", 147, 3),
                ThemeVerseRef("JHN", 16, 22),
                ThemeVerseRef("ROM", 8, 18)
            )
        ),
        BibleTheme(
            id = "HOPE",
            titleEn = "Hope & Future",
            titleTe = "నిరీక్షణ మరియు ఆశ వాక్యములు",
            terms = setOf("hope", "future", "purpose", "promise", "nireekshana", "aasha"),
            teluguSubstrings = setOf("నిరీక్షణ", "నిరీక్షిం", "వాగ్దాన"),
            verses = listOf(
                ThemeVerseRef("JER", 29, 11),
                ThemeVerseRef("ROM", 15, 13),
                ThemeVerseRef("ROM", 8, 28),
                ThemeVerseRef("LAM", 3, 22, 23),
                ThemeVerseRef("PSA", 42, 11),
                ThemeVerseRef("HEB", 11, 1)
            )
        ),
        BibleTheme(
            id = "FAITH",
            titleEn = "Faith & Trust",
            titleTe = "విశ్వాసం మరియు నమ్మకం వాక్యములు",
            terms = setOf("faith", "trust", "believe", "belief", "vishwasam", "viswasam", "nammakam"),
            teluguSubstrings = setOf("విశ్వాస", "నమ్మక"),
            verses = listOf(
                ThemeVerseRef("HEB", 11, 1),
                ThemeVerseRef("PRO", 3, 5, 6),
                ThemeVerseRef("ROM", 10, 17),
                ThemeVerseRef("MRK", 11, 24),
                ThemeVerseRef("2CO", 5, 7),
                ThemeVerseRef("HEB", 11, 6)
            )
        ),
        BibleTheme(
            id = "LOVE",
            titleEn = "God's Love & Loving Others",
            titleTe = "ప్రేమ గురించిన వాక్యములు",
            terms = setOf("love", "loved", "loving", "charity", "prema"),
            teluguSubstrings = setOf("ప్రేమ", "ప్రేమిం"),
            verses = listOf(
                ThemeVerseRef("JHN", 3, 16),
                ThemeVerseRef("1CO", 13, 4, 7),
                ThemeVerseRef("ROM", 8, 38, 39),
                ThemeVerseRef("1JN", 4, 8),
                ThemeVerseRef("1CO", 16, 14),
                ThemeVerseRef("1JN", 4, 19)
            )
        ),
        BibleTheme(
            id = "FORGIVENESS",
            titleEn = "Forgiveness & Grace",
            titleTe = "క్షమ మరియు కృప వాక్యములు",
            terms = setOf("forgiveness", "forgive", "forgiven", "grace", "mercy", "pardon", "kshama", "kshamapana", "krupa"),
            teluguSubstrings = setOf("క్షమ", "క్షమిం", "కృప", "దయ", "కరుణ"),
            verses = listOf(
                ThemeVerseRef("1JN", 1, 9),
                ThemeVerseRef("EPH", 4, 32),
                ThemeVerseRef("COL", 3, 13),
                ThemeVerseRef("PSA", 103, 12),
                ThemeVerseRef("MAT", 6, 14, 15),
                ThemeVerseRef("EPH", 2, 8, 9)
            )
        ),
        BibleTheme(
            id = "PRAYER",
            titleEn = "Prayer & Seeking God",
            titleTe = "ప్రార్థన గురించిన వాక్యములు",
            terms = setOf("prayer", "pray", "praying", "prardhana", "prarthana", "prardhinchu"),
            teluguSubstrings = setOf("ప్రార్థన", "ప్రార్థిం"),
            verses = listOf(
                ThemeVerseRef("MAT", 7, 7),
                ThemeVerseRef("PHP", 4, 6),
                ThemeVerseRef("JER", 33, 3),
                ThemeVerseRef("1TH", 5, 17),
                ThemeVerseRef("JAS", 5, 16),
                ThemeVerseRef("MRK", 11, 24)
            )
        ),
        BibleTheme(
            id = "GUIDANCE_WISDOM",
            titleEn = "Guidance & Wisdom",
            titleTe = "నడిపింపు మరియు జ్ఞానం వాక్యములు",
            terms = setOf("guidance", "guide", "wisdom", "wise", "direction", "decision", "jnanam", "nadipimpu", "margam"),
            teluguSubstrings = setOf("జ్ఞాన", "నడిపిం", "మార్గదర్శ", "వివేక"),
            verses = listOf(
                ThemeVerseRef("PRO", 3, 5, 6),
                ThemeVerseRef("JAS", 1, 5),
                ThemeVerseRef("PSA", 119, 105),
                ThemeVerseRef("PSA", 32, 8),
                ThemeVerseRef("ISA", 30, 21),
                ThemeVerseRef("PRO", 16, 9)
            )
        ),
        BibleTheme(
            id = "PROTECTION",
            titleEn = "Protection & Refuge",
            titleTe = "దేవుని కాపుదల మరియు ఆశ్రయం వాక్యములు",
            terms = setOf("protection", "protect", "safe", "safety", "refuge", "shelter", "shield", "kapudala", "ashrayam"),
            teluguSubstrings = setOf("కాపుదల", "కాపాడ", "ఆశ్రయ", "రక్షణ", "కేడెము"),
            verses = listOf(
                ThemeVerseRef("PSA", 91, 1, 2),
                ThemeVerseRef("PSA", 121, 7, 8),
                ThemeVerseRef("PSA", 46, 1),
                ThemeVerseRef("PRO", 18, 10),
                ThemeVerseRef("ISA", 54, 17),
                ThemeVerseRef("2TH", 3, 3)
            )
        ),
        BibleTheme(
            id = "JOY_GRATITUDE",
            titleEn = "Joy, Praise & Gratitude",
            titleTe = "సంతోషం మరియు కృతజ్ఞత వాక్యములు",
            terms = setOf("joy", "joyful", "happy", "glad", "thankful", "gratitude", "thanksgiving", "praise", "santosham", "anandam", "krutajnata", "stuti"),
            teluguSubstrings = setOf("సంతోష", "ఆనంద", "కృతజ్ఞత", "స్తుతి"),
            verses = listOf(
                ThemeVerseRef("PHP", 4, 4),
                ThemeVerseRef("NEH", 8, 10),
                ThemeVerseRef("1TH", 5, 16, 18),
                ThemeVerseRef("PSA", 118, 24),
                ThemeVerseRef("PSA", 107, 1),
                ThemeVerseRef("PSA", 16, 11)
            )
        ),
        BibleTheme(
            id = "PATIENCE",
            titleEn = "Patience & Perseverance",
            titleTe = "ఓర్పు మరియు సహనం వాక్యములు",
            terms = setOf("patience", "patient", "perseverance", "endurance", "wait", "waiting", "orpu", "sahanam"),
            teluguSubstrings = setOf("ఓర్పు", "సహన", "దీర్ఘశాంత"),
            verses = listOf(
                ThemeVerseRef("GAL", 6, 9),
                ThemeVerseRef("ROM", 12, 12),
                ThemeVerseRef("JAS", 1, 3, 4),
                ThemeVerseRef("ISA", 40, 31),
                ThemeVerseRef("PSA", 27, 14),
                ThemeVerseRef("COL", 3, 12)
            )
        ),
        BibleTheme(
            id = "LONELINESS",
            titleEn = "Loneliness & God's Presence",
            titleTe = "ఒంటరితనంలో దేవుని తోడు వాక్యములు",
            terms = setOf("lonely", "loneliness", "alone", "abandoned", "presence", "ontari", "ontaritanam"),
            teluguSubstrings = setOf("ఒంటరి", "విడువను", "ఎడబాయను"),
            verses = listOf(
                ThemeVerseRef("DEU", 31, 6),
                ThemeVerseRef("HEB", 13, 5),
                ThemeVerseRef("MAT", 28, 20),
                ThemeVerseRef("ISA", 41, 10),
                ThemeVerseRef("PSA", 23, 4),
                ThemeVerseRef("PSA", 68, 6)
            )
        ),
        BibleTheme(
            id = "FAMILY",
            titleEn = "Family, Marriage & Children",
            titleTe = "కుటుంబం మరియు వివాహం వాక్యములు",
            terms = setOf("family", "marriage", "husband", "wife", "children", "parents", "home", "kutumbam", "vivaham", "pillalu"),
            teluguSubstrings = setOf("కుటుంబ", "వివాహ", "పిల్లలు", "తల్లిదండ్రు", "భార్య", "భర్త"),
            verses = listOf(
                ThemeVerseRef("JOS", 24, 15),
                ThemeVerseRef("PRO", 22, 6),
                ThemeVerseRef("EPH", 5, 25),
                ThemeVerseRef("EPH", 6, 1, 2),
                ThemeVerseRef("COL", 3, 13, 14),
                ThemeVerseRef("1CO", 13, 4, 7)
            )
        ),
        BibleTheme(
            id = "TEMPTATION",
            titleEn = "Temptation & Overcoming Sin",
            titleTe = "శోధనను జయించే వాక్యములు",
            terms = setOf("temptation", "tempted", "sin", "victory", "overcome", "shodhana", "papam"),
            teluguSubstrings = setOf("శోధన", "పాపం", "పాపము", "జయిం"),
            verses = listOf(
                ThemeVerseRef("1CO", 10, 13),
                ThemeVerseRef("JAS", 4, 7),
                ThemeVerseRef("PSA", 119, 11),
                ThemeVerseRef("MAT", 26, 41),
                ThemeVerseRef("ROM", 8, 37),
                ThemeVerseRef("1JN", 1, 9)
            )
        ),
        BibleTheme(
            id = "SALVATION",
            titleEn = "Salvation & Eternal Life",
            titleTe = "రక్షణ మరియు నిత్యజీవం వాక్యములు",
            terms = setOf("salvation", "saved", "eternal", "gospel", "repent", "rakshana", "nityajeevam"),
            teluguSubstrings = setOf("రక్షణ", "రక్షిం", "నిత్యజీవ", "మారుమనస్సు"),
            verses = listOf(
                ThemeVerseRef("JHN", 3, 16),
                ThemeVerseRef("ROM", 10, 9),
                ThemeVerseRef("EPH", 2, 8, 9),
                ThemeVerseRef("ACT", 4, 12),
                ThemeVerseRef("ROM", 6, 23),
                ThemeVerseRef("JHN", 14, 6)
            )
        ),
        BibleTheme(
            id = "ANGER",
            titleEn = "Anger & Self-Control",
            titleTe = "కోపం మరియు నిగ్రహం వాక్యములు",
            terms = setOf("anger", "angry", "rage", "temper", "kopam"),
            teluguSubstrings = setOf("కోపం", "కోపము", "నిగ్రహ"),
            verses = listOf(
                ThemeVerseRef("JAS", 1, 19, 20),
                ThemeVerseRef("PRO", 15, 1),
                ThemeVerseRef("EPH", 4, 26, 27),
                ThemeVerseRef("PRO", 16, 32),
                ThemeVerseRef("COL", 3, 8)
            )
        )
    )

    private val VERSE_REQUEST_CUE = Regex(
        """\b(verses?|scriptures?|passages?|quotes?|promises?|words?)\b|(వాక్యములు|వాక్యాలు|వాక్యం|వచనములు|వచనాలు|వచనం|వాగ్దానాలు|vakyamulu|vakyalu|vachanalu|vachanamulu)""",
        RegexOption.IGNORE_CASE
    )

    fun isExplicitVerseRequest(query: String): Boolean = VERSE_REQUEST_CUE.containsMatchIn(query)

    /**
     * Finds the best matching theme(s) for a Telugu, English, or Romanized Telugu query.
     * Supports joined Telugu compound words like "ఓదార్పునిచ్చే" and English spelling variations.
     */
    fun matchThemes(query: String, expandedTokens: Set<String> = OfflineBibleQueryNormalizer.expandTokens(query)): List<BibleTheme> {
        val compact = query.lowercase().replace(Regex("""\s+"""), " ").trim()
        if (compact.isBlank()) return emptyList()

        // Never hijack direct verse/chapter lookups (e.g. "John 3:16") or biography questions ("Who is David?")
        if (OfflineBibleReferenceParser.parseDirectReference(compact) != null) return emptyList()
        if (Regex("""^(who\s+(is|was)|ఎవరు)""", RegexOption.IGNORE_CASE).containsMatchIn(compact) ||
            compact.endsWith("ఎవరు") || compact.endsWith("evaru")
        ) {
            return emptyList()
        }

        val scored = mutableListOf<Pair<BibleTheme, Int>>()
        for (theme in THEMES) {
            var score = 0
            for (sub in theme.teluguSubstrings) {
                if (compact.contains(sub)) score += 3
            }
            for (tok in expandedTokens) {
                if (tok in theme.terms) score += 2
            }
            if (score > 0) scored.add(theme to score)
        }
        return scored.sortedByDescending { it.second }.map { it.first }
    }
}
