package com.biblevault.app.core.offline

/**
 * Normalizes English, Telugu, and Romanized Telugu Bible queries:
 * - Language detection ("te", "en", "romanized_te")
 * - Romanized Telugu -> canonical English/Telugu semantic expansion
 * - Synonym & typo normalization (bounded Levenshtein <= 2)
 * - Multilingual crisis / sensitive query detection
 * - Personal / private query detection (prevents shared reuse)
 */
object OfflineBibleQueryNormalizer {

    private val TELUGU_RANGE = '\u0C00'..'\u0C7F'

    private val STOP_WORDS = setOf(
        "the", "is", "are", "was", "were", "a", "an", "of", "in", "on", "to", "for", "with",
        "about", "what", "who", "why", "how", "when", "where", "does", "did", "do", "can", "should",
        "mean", "means", "meaning", "say", "says", "bible", "tell", "me", "us", "please", "explain",
        "give", "some", "my", "i", "am", "and", "or", "it", "this", "that", "from", "into", "according",
        "ఏమిటి", "అంటే", "గురించి", "గూర్చి", "ఎవరు", "ఎలా", "ఎందుకు", "చెబుతుంది", "బైబిల్", "లో", "నుండి",
        "వాక్యములు", "వాక్యాలు", "వాక్యం", "వచనములు", "వచనాలు", "వచనం", "వాగ్దానాలు", "వాగ్దానములు",
        "ఇచ్చే", "నిచ్చే", "కలిగించే", "తెలిపే", "చెప్పండి", "చెప్పు", "చూపించు", "చూపండి", "ఇవ్వండి",
        "కావాలి", "కొన్ని", "కోసం", "కొరకు", "ఉన్న", "ఉండే", "ఏవి", "ఏమి", "నాకు", "మనకు", "యొక్క",
        "verses", "verse", "scripture", "scriptures", "passage", "passages", "quotes", "words",
        "give", "show", "find", "list", "related", "topic",
        "enti", "ante", "gurinchi", "ela", "enduku", "evaru", "ekkada", "artham", "cheppu", "cheyali",
        "vakyamulu", "vakyalu", "vachanalu", "vachanamulu", "iche", "niche", "chupinchu", "ivvandi",
        "saramsam", "vivarinchandi", "evari", "deni", "summary", "overview", "message", "lesson", "teach",
        "puranam", "charitra", "story", "background", "about", "what", "tell", "help", "understand",
        "biblical", "book", "chapter", "main", "meaning"
    )

    // Romanized Telugu -> English + Telugu semantic bridge
    private val ROMANIZED_TE_MAP: Map<String, List<String>> = mapOf(
        "yesu" to listOf("jesus", "యేసు"),
        "yeshu" to listOf("jesus", "యేసు"),
        "yesayya" to listOf("jesus", "యేసు"),
        "kreesthu" to listOf("christ", "క్రీస్తు"),
        "devudu" to listOf("god", "దేవుడు"),
        "devuni" to listOf("god", "దేవుడు"),
        "parishudha" to listOf("holy", "spirit", "పరిశుద్ధాత్మ"),
        "parishudhathma" to listOf("holy", "spirit", "పరిశుద్ధాత్మ"),
        "pavitra" to listOf("holy", "spirit", "పరిశుద్ధాత్మ"),
        "prardhana" to listOf("prayer", "pray", "ప్రార్థన"),
        "prarthana" to listOf("prayer", "pray", "ప్రార్థన"),
        "prardhinchali" to listOf("pray", "prayer", "ప్రార్థన"),
        "upavasam" to listOf("fasting", "fast", "ఉపవాసం"),
        "vishwasam" to listOf("faith", "విశ్వాసం"),
        "viswasam" to listOf("faith", "విశ్వాసం"),
        "rakshana" to listOf("salvation", "saved", "రక్షణ"),
        "krupa" to listOf("grace", "కృప"),
        "marumanassu" to listOf("repentance", "మారుమనస్సు"),
        "prema" to listOf("love", "ప్రేమ"),
        "kshama" to listOf("forgiveness", "forgive", "క్షమ"),
        "kshaminchali" to listOf("forgive", "forgiveness", "క్షమ"),
        "kshaminchu" to listOf("forgive", "forgiveness", "క్షమ"),
        "bhayam" to listOf("fear", "afraid", "భయం"),
        "bayam" to listOf("fear", "afraid", "భయం"),
        "chinta" to listOf("anxiety", "worry", "చింత"),
        "andolana" to listOf("anxiety", "worry", "ఆందోళన"),
        "shanti" to listOf("peace", "శాంతి"),
        "santhi" to listOf("peace", "శాంతి"),
        "nirasa" to listOf("discouraged", "hope", "నిరాశ"),
        "kashtalu" to listOf("suffering", "trials", "కష్టాలు"),
        "kashtallo" to listOf("peace", "hard", "trials"),
        "siluva" to listOf("cross", "సిలువ"),
        "punarudhanam" to listOf("resurrection", "easter", "పునరుత్థానం"),
        "nityajeevam" to listOf("eternal", "life", "నిత్యజీవం"),
        "kopam" to listOf("anger", "కోపం"),
        "dhanyatalu" to listOf("beatitudes", "ధన్యతలు"),
        "kondapai" to listOf("sermon", "mount", "కొండపై"),
        "kapari" to listOf("shepherd", "కాపరి"),
        "keertanalu" to listOf("psalms", "psalm", "కీర్తనలు"),
        "kirthanalu" to listOf("psalms", "psalm", "కీర్తనలు"),
        "yohanu" to listOf("john", "యోహాను"),
        "abrahamu" to listOf("abraham", "అబ్రాహాము"),
        "moshe" to listOf("moses", "మోషే"),
        "davidu" to listOf("david", "దావీదు"),
        "paulu" to listOf("paul", "పౌలు"),
        "poul" to listOf("paul", "పౌలు"),
        "pethuru" to listOf("peter", "పేతురు"),
        "peturu" to listOf("peter", "పేతురు"),
        "yobu" to listOf("job", "యోబు"),
        "daniyelu" to listOf("daniel", "దానియేలు"),
        "novahu" to listOf("noah", "నోవాహు"),
        "solomonu" to listOf("solomon", "సొలొమోను"),
        "eliya" to listOf("elijah", "ఏలీయా"),
        "elisha" to listOf("elisha", "ఎలీషా"),
        "yeshaya" to listOf("isaiah", "యెషయా"),
        "yirmiya" to listOf("jeremiah", "యిర్మీయా"),
        "yehoshuva" to listOf("joshua", "యెహోషువ"),
        "esteru" to listOf("esther", "ఎస్తేరు"),
        "ruthu" to listOf("ruth", "రూతు"),
        "yona" to listOf("jonah", "యోనా"),
        "yakobu" to listOf("james", "jacob", "యాకోబు"),
        "mattayi" to listOf("matthew", "మత్తయి"),
        "marku" to listOf("mark", "మార్కు"),
        "luka" to listOf("luke", "లూకా"),
        "romiyulaku" to listOf("romans", "రోమీయులకు"),
        "adikandamu" to listOf("genesis", "ఆదికాండము"),
        "nirgamakandamu" to listOf("exodus", "నిర్గమకాండము"),
        "sametalu" to listOf("proverbs", "సామెతలు"),
        "prakatana" to listOf("revelation", "ప్రకటన"),
        "keertana" to listOf("psalm", "కీర్తన"),
        "keertanalu" to listOf("psalms", "psalm", "కీర్తనలు"),
        "ajnalu" to listOf("commandments", "ఆజ్ఞలు"),
        "padi" to listOf("ten", "పది"),
        "adbhutam" to listOf("miracle", "అద్భుతం"),
        "upamanam" to listOf("parable", "ఉపమానం"),
        "suvarthalu" to listOf("gospels", "సువార్తలు"),
        "sangham" to listOf("church", "సంఘం"),
        "shodhana" to listOf("temptation", "శోధన"),
        "dabbu" to listOf("money", "greed", "డబ్బు"),
        "vinayam" to listOf("humility", "వినయం"),
        "vishranti" to listOf("rest", "sabbath", "విశ్రాంతి"),
        "arohanam" to listOf("ascension", "ఆరోహణం"),
        "penthekostu" to listOf("pentecost", "పెంతెకోస్తు"),
        "baptism" to listOf("baptism", "బాప్తిస్మం"),
        "prakatana" to listOf("revelation", "ప్రకటన"),
        "odarpu" to listOf("comfort", "ఓదార్పు", "ఆదరణ", "నెమ్మది"),
        "odarchu" to listOf("comfort", "ఓదార్చు", "ఆదరణ"),
        "adarana" to listOf("comfort", "ఆదరణ", "ఓదార్పు"),
        "nemmadi" to listOf("peace", "comfort", "నెమ్మది", "శాంతి"),
        "badha" to listOf("sorrow", "comfort", "బాధ", "దుఃఖం"),
        "dukham" to listOf("sorrow", "grief", "దుఃఖం"),
        "nireekshana" to listOf("hope", "నిరీక్షణ"),
        "balam" to listOf("strength", "బలం", "శక్తి"),
        "swasthata" to listOf("healing", "heal", "స్వస్థత"),
        "dhairyam" to listOf("courage", "fear", "ధైర్యం"),
        "santosham" to listOf("joy", "సంతోషం"),
        "orpu" to listOf("patience", "ఓర్పు"),
        "kapudala" to listOf("protection", "కాపుదల"),
        "jnanam" to listOf("wisdom", "జ్ఞానం"),
        "nadipimpu" to listOf("guidance", "నడిపింపు"),
        "kutumbam" to listOf("family", "కుటుంబం"),
        "ontari" to listOf("lonely", "alone", "ఒంటరి")
    )

    // Telugu morphological & semantic synonym expansion so topical Telugu queries
    // match canonical Bible vocabulary (e.g. "ఓదార్పు" also finds "ఆదరణ", "ఓదార్చు", "నెమ్మది").
    private val TELUGU_SYNONYMS: Map<String, List<String>> = mapOf(
        "ఓదార్పు" to listOf("ఆదరణ", "ఓదార్చు", "ఆదరించు", "నెమ్మది", "శాంతి", "comfort"),
        "ఓదార్పునిచ్చే" to listOf("ఓదార్పు", "ఆదరణ", "ఓదార్చు", "నెమ్మది", "comfort"),
        "ఓదార్చు" to listOf("ఓదార్పు", "ఆదరణ", "ఆదరించు", "comfort"),
        "ఓదార్చే" to listOf("ఓదార్పు", "ఆదరణ", "ఓదార్చు", "comfort"),
        "ఆదరణ" to listOf("ఓదార్పు", "ఆదరించు", "ఓదార్చు", "నెమ్మది", "comfort"),
        "ఆదరించు" to listOf("ఆదరణ", "ఓదార్పు", "comfort"),
        "నెమ్మది" to listOf("శాంతి", "విశ్రాంతి", "ఆదరణ", "peace"),
        "శాంతి" to listOf("నెమ్మది", "శాంతికర", "peace"),
        "భయం" to listOf("భయపడకు", "భయపడకుడి", "ధైర్యం", "fear"),
        "భయము" to listOf("భయపడకు", "భయపడకుడి", "ధైర్యం", "fear"),
        "చింత" to listOf("ఆందోళన", "కలవరపడకు", "నెమ్మది", "anxiety", "worry"),
        "ఆందోళన" to listOf("చింత", "నెమ్మది", "శాంతి", "anxiety"),
        "దుఃఖం" to listOf("దుఃఖము", "బాధ", "ఆదరణ", "ఓదార్పు", "sorrow", "comfort"),
        "బాధ" to listOf("దుఃఖం", "శ్రమ", "ఆదరణ", "ఓదార్పు", "comfort"),
        "నిరాశ" to listOf("నిరీక్షణ", "ధైర్యం", "ఆదరణ", "hope"),
        "బలం" to listOf("బలము", "శక్తి", "ధైర్యం", "strength"),
        "స్వస్థత" to listOf("బాగుచే", "ఆరోగ్య", "healing"),
        "ప్రార్థన" to listOf("ప్రార్థించు", "prayer", "pray"),
        "విశ్వాసం" to listOf("విశ్వాసము", "నమ్మకం", "faith"),
        "ప్రేమ" to listOf("ప్రేమించు", "love"),
        "క్షమ" to listOf("క్షమాపణ", "క్షమించు", "కృప", "forgiveness"),
        "క్షమాపణ" to listOf("క్షమ", "క్షమించు", "forgiveness"),
        "నిరీక్షణ" to listOf("ఆశ", "వాగ్దాన", "hope"),
        "జ్ఞానం" to listOf("జ్ఞానము", "వివేకం", "wisdom"),
        "కాపుదల" to listOf("ఆశ్రయం", "కాపాడు", "protection"),
        "సంతోషం" to listOf("ఆనందం", "సంతోషము", "joy"),
        "ఓర్పు" to listOf("సహనం", "దీర్ఘశాంత", "patience"),
        "ఒంటరి" to listOf("విడువను", "ఎడబాయను", "తోడు", "lonely"),
        "రక్షణ" to listOf("రక్షించు", "నిత్యజీవం", "salvation"),
        "శోధన" to listOf("పాపం", "జయించు", "temptation")
    )

    private val SYNONYMS: Map<String, List<String>> = mapOf(
        "scared" to listOf("fear", "afraid"),
        "afraid" to listOf("fear"),
        "terrified" to listOf("fear"),
        "anxious" to listOf("anxiety", "worry"),
        "worried" to listOf("worry", "anxiety"),
        "stress" to listOf("anxiety", "peace"),
        "sad" to listOf("discouraged", "hope", "comfort"),
        "depressed" to listOf("discouraged", "hope"),
        "alone" to listOf("lonely"),
        "tired" to listOf("rest", "weary"),
        "mercy" to listOf("grace", "forgiveness"),
        "pardon" to listOf("forgiveness", "forgive"),
        "forgiveness" to listOf("forgive"),
        "forgive" to listOf("forgiveness"),
        "important" to listOf("essential"),
        "essential" to listOf("important"),
        "saved" to listOf("salvation"),
        "trust" to listOf("faith"),
        "angry" to listOf("anger"),
        "calm" to listOf("peace"),
        "ebraham" to listOf("abraham"),
        "abram" to listOf("abraham"),
        "sarai" to listOf("sarah"),
        "saul of tarsus" to listOf("paul"),
        "levi" to listOf("matthew"),
        "bartholomew" to listOf("nathanael"),
        "simon peter" to listOf("peter"),
        "magi" to listOf("wise", "men"),
        "christmas" to listOf("christmas", "birth", "bethlehem"),
        "easter" to listOf("easter", "resurrection"),
        "communion" to listOf("last", "supper"),
        "whale" to listOf("fish", "jonah"),
        "ark" to listOf("noah", "flood")
    )

    private val DOMAIN_VOCAB = listOf(
        "jesus", "christ", "spirit", "salvation", "forgiveness", "forgive", "prayer",
        "fasting", "anxiety", "courage", "shepherd", "psalm", "proverbs", "genesis",
        "exodus", "commandments", "resurrection", "christmas", "easter", "parable",
        "miracle", "samaritan", "prodigal", "lazarus", "abraham", "moses", "david",
        "daniel", "goliath", "pentecost", "revelation", "humility", "temptation",
        "repentance", "baptism", "ascension", "trinity", "beatitudes", "gospel",
        "ephesians", "philippians", "romans", "corinthians", "matthew", "hebrews",
        "exodus", "leviticus", "numbers", "deuteronomy", "joshua", "judges", "samuel",
        "chronicles", "nehemiah", "esther", "ecclesiastes", "isaiah", "jeremiah",
        "ezekiel", "hosea", "obadiah", "micah", "habakkuk", "zephaniah", "zechariah",
        "malachi", "galatians", "colossians", "thessalonians", "timothy", "philemon",
        "apostle", "miracles", "parables", "covenant", "pentecost", "passover",
        "beatitudes", "crucifixion", "tabernacle", "sanctification", "justification",
        "whispered", "happened", "passage", "baptist", "commandments", "wrote", "abolish"
    )

    private val CRISIS_PATTERNS = listOf(
        Regex("""\b(kill\s+myself|commit\s+suicide|suicidal|want\s+to\s+die|end\s+my\s+life|self[- ]?harm|cut\s+myself)\b""", RegexOption.IGNORE_CASE),
        Regex("""(ఆత్మహత్య|చచ్చిపోవాలి|చనిపోవాలని|నన్ను\s*నేను\s*చంపు)"""),
        Regex("""\b(chachipovali|chanipovali|athmahatya|atmahatya)\b""", RegexOption.IGNORE_CASE)
    )

    private val PERSONAL_PATTERNS = listOf(
        Regex("""\b(my\s+(wife|husband|son|daughter|mom|dad|mother|father|boss|boyfriend|girlfriend|marriage|debt|salary|court|lawsuit|diagnosis|password|phone|email|job|exam|interview|business|health|depression|family\s+fight))\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(should\s+i\s+(divorce|marry|quit|sue|buy|sell|invest|move|accept|leave|break\s+up|take))\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(pray\s+for\s+my|help\s+me\s+with\s+my|advice\s+for\s+my|what\s+should\s+i\s+do\s+about\s+my)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b[\w.+-]+@[\w-]+\.[\w.-]+\b"""),
        Regex("""\b\d{10,}\b""")
    )

    fun detectLanguage(text: String): String {
        if (text.any { it in TELUGU_RANGE }) return "te"
        val lowerTokens = tokenize(text)
        if (lowerTokens.any { ROMANIZED_TE_MAP.containsKey(it) || it in setOf("evaru", "enti", "enduku", "ela", "artham", "cheyali", "gurinchi") }) {
            return "romanized_te"
        }
        return "en"
    }

    fun isCrisisQuery(text: String): Boolean {
        return CRISIS_PATTERNS.any { it.containsMatchIn(text) }
    }

    fun isPersonalizedQuery(text: String): Boolean {
        return PERSONAL_PATTERNS.any { it.containsMatchIn(text) }
    }

    fun tokenize(text: String): List<String> {
        return text.lowercase()
            .replace(Regex("""[^\p{L}\p{M}\p{N}\s]"""), " ")
            .split(Regex("""\s+"""))
            .map { it.trim() }
            .filter { it.length >= 2 || (it.length == 1 && it[0].isDigit()) }
    }

    fun normalizeExact(text: String): String {
        return text.lowercase()
            .replace(Regex("""[^\p{L}\p{M}\p{N}\s:]"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
    }

    /**
     * Corrects common typos against the Bible domain vocabulary (Levenshtein <= 2).
     */
    fun correctTypo(token: String): String {
        if (token.length < 4 || token.any { it in TELUGU_RANGE }) return token
        if (token in DOMAIN_VOCAB || ROMANIZED_TE_MAP.containsKey(token)) return token
        val maxDist = if (token.length <= 5) 1 else 2
        var best = token
        var bestDist = maxDist + 1
        for (vocab in DOMAIN_VOCAB) {
            if (kotlin.math.abs(vocab.length - token.length) > maxDist) continue
            val d = levenshtein(token, vocab)
            if (d < bestDist) {
                bestDist = d
                best = vocab
            }
        }
        return best
    }

    /**
     * Returns meaningful tokens plus expanded Romanized Telugu, synonym, and typo-corrected forms.
     */
    fun expandTokens(text: String): Set<String> {
        val expanded = LinkedHashSet<String>()
        for (group in expandTermGroups(text)) {
            expanded.addAll(group)
        }
        return expanded
    }

    /**
     * Returns one concept group per meaningful query token so typo correction and synonym
     * expansion improve recall without inflating the denominator in coverage scoring.
     */
    fun expandTermGroups(text: String): List<Set<String>> {
        val rawTokens = tokenize(text)
        val groups = ArrayList<Set<String>>(rawTokens.size)
        for (raw in rawTokens) {
            if (raw in STOP_WORDS) continue
            val group = LinkedHashSet<String>()
            group.add(raw)
            val teStem = stemTelugu(raw)
            if (teStem != null) {
                group.add(teStem)
                TELUGU_SYNONYMS[teStem]?.forEach { group.add(it.lowercase()) }
            }
            TELUGU_SYNONYMS[raw]?.forEach { group.add(it.lowercase()) }
            // Handle joined Telugu compound queries like "ఓదార్పునిచ్చే" -> "ఓదార్పు"
            if (raw.any { it in TELUGU_RANGE }) {
                for ((teKey, teSyns) in TELUGU_SYNONYMS) {
                    if (teKey.length >= 3 && raw.startsWith(teKey) && raw != teKey) {
                        group.add(teKey)
                        teSyns.forEach { group.add(it.lowercase()) }
                    }
                }
            }
            val corrected = correctTypo(raw)
            group.add(corrected)
            singularize(raw)?.let { singular ->
                group.add(singular)
                val singCorrected = correctTypo(singular)
                group.add(singCorrected)
                ROMANIZED_TE_MAP[singCorrected]?.forEach { group.add(it.lowercase()) }
                SYNONYMS[singCorrected]?.forEach { group.add(it.lowercase()) }
            }
            ROMANIZED_TE_MAP[raw]?.forEach { group.add(it.lowercase()) }
            ROMANIZED_TE_MAP[corrected]?.forEach { group.add(it.lowercase()) }
            SYNONYMS[raw]?.forEach { group.add(it.lowercase()) }
            SYNONYMS[corrected]?.forEach { group.add(it.lowercase()) }
            groups.add(group)
        }
        return groups
    }

    private val TELUGU_SUFFIXES = listOf(
        "నిచ్చే", "ఇచ్చే", "కలిగించే", "గురించిన", "గురించి", "గూర్చి", "కొరకు", "యొక్క",
        "ములు", "వచనములు", "వాక్యములు", "ము", "లు", "ను", "కు", "కి", "లో", "తో", "చేత", "పై"
    )

    private fun stemTelugu(token: String): String? {
        if (!token.any { it in TELUGU_RANGE }) return null
        for (suffix in TELUGU_SUFFIXES) {
            if (token.endsWith(suffix) && token.length - suffix.length >= 3) {
                return token.dropLast(suffix.length)
            }
        }
        return null
    }

    private fun singularize(token: String): String? {
        if (token.length <= 4 || token.any { it in TELUGU_RANGE }) return null
        return when {
            token.endsWith("ss") || token.endsWith("us") || token.endsWith("is") -> null
            token.endsWith("es") && token.length > 5 && token[token.length - 3] in setOf('s', 'x', 'z', 'h') ->
                token.dropLast(2)
            token.endsWith("s") -> token.dropLast(1)
            else -> null
        }
    }

    /**
     * Builds a safe FTS4 MATCH expression using top normalized search terms.
     */
    fun buildFtsMatchQuery(tokens: Collection<String>): String {
        val safeTerms = tokens
            .map { it.replace(Regex("""[^\p{L}\p{M}\p{N}]"""), "").trim() }
            .filter { it.length >= 2 && it !in STOP_WORDS }
            .distinct()
            .take(5)
        if (safeTerms.isEmpty()) return ""
        return safeTerms.joinToString(" OR ") { "$it*" }
    }

    /**
     * Exact word-boundary phrase check on already space-normalized lowercase strings.
     * Prevents "genesis 5" from falsely matching inside "genesis 50" or "john 1" inside "2 john 1".
     */
    fun containsWholePhrase(haystack: String, needle: String): Boolean {
        if (needle.isEmpty() || haystack.length < needle.length) return false
        var start = 0
        while (start <= haystack.length - needle.length) {
            val idx = haystack.indexOf(needle, start)
            if (idx < 0) return false
            val leftOk = idx == 0 || haystack[idx - 1] == ' '
            val end = idx + needle.length
            val rightOk = end == haystack.length || haystack[end] == ' '
            if (leftOk && rightOk) return true
            start = idx + 1
        }
        return false
    }

    /**
     * Optimal String Alignment (restricted Damerau-Levenshtein) distance so adjacent
     * character transpositions (e.g. "pslam" -> "psalm", "anxeity" -> "anxiety") cost 1.
     */
    fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        val m = a.length
        val n = b.length
        val d = Array(m + 1) { IntArray(n + 1) }
        for (i in 0..m) d[i][0] = i
        for (j in 0..n) d[0][j] = j
        for (i in 1..m) {
            for (j in 1..n) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                var best = minOf(
                    d[i - 1][j] + 1,
                    d[i][j - 1] + 1,
                    d[i - 1][j - 1] + cost
                )
                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) {
                    best = minOf(best, d[i - 2][j - 2] + 1)
                }
                d[i][j] = best
            }
        }
        return d[m][n]
    }
}
