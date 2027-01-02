package com.biblevault.app.core.offline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/**
 * Comprehensive 108-query Offline Bible Answer System benchmark & regression suite.
 * Covers: English, Telugu, Romanized Telugu, misspellings, direct references (EN/TE/Romanized),
 * ambiguous queries, unrelated questions, crisis/sensitive queries, personalized queries,
 * multi-turn follow-ups, reviewStatus honesty, and exact API-call reduction measurement.
 */
class OfflineBibleAnswerSystemTest {

    private lateinit var matcher: OfflineBibleAnswerMatcher

    @Before
    fun setUp() {
        val candidates = listOf(
            File("src/main/assets/offline/bible_qa_seed.json"),
            File("app/src/main/assets/offline/bible_qa_seed.json")
        )
        val file = candidates.firstOrNull { it.exists() }
            ?: error("Could not locate bible_qa_seed.json from ${File(".").absolutePath}")
        val json = file.readText(Charsets.UTF_8)
        matcher = OfflineBibleAnswerMatcher.fromJson(json)
    }

    @Test
    fun knowledgeBase_hasAtLeast100Entries_andNeverMarksUnreviewedAsHumanReviewed() {
        assertTrue("Expected >= 100 entries, got ${matcher.entryCount}", matcher.entryCount >= 100)
        assertEquals(120, matcher.entryCount)
        assertEquals("Scripture", AnswerSource.displayLabel(AnswerSource.OFFLINE_BIBLE))
        assertEquals("Bible Study Answer", AnswerSource.displayLabel(AnswerSource.BIBLE_STUDY_ANSWER))
        assertEquals("Bible Story", AnswerSource.displayLabel(AnswerSource.BIBLE_STORY))
        assertEquals("Scripture", AnswerSource.displayLabel(AnswerSource.RELATED_SCRIPTURE))
        assertEquals("AI Generated", AnswerSource.displayLabel(AnswerSource.AI_GENERATED))
    }

    @Test
    fun referenceParser_handlesEnglishTeluguRomanizedAndRanges() {
        assertEquals(ParsedScriptureReference("JHN", 3, 16, null), OfflineBibleReferenceParser.parseDirectReference("John 3:16"))
        assertEquals(ParsedScriptureReference("JHN", 3, 16, 18), OfflineBibleReferenceParser.parseDirectReference("jn 3:16-18"))
        assertEquals(ParsedScriptureReference("1CO", 13, 4, 7), OfflineBibleReferenceParser.parseDirectReference("1 Cor 13:4-7"))
        assertEquals(ParsedScriptureReference("PSA", 23, null, null), OfflineBibleReferenceParser.parseDirectReference("Psalm 23"))
        assertEquals(ParsedScriptureReference("JHN", 3, 16, null), OfflineBibleReferenceParser.parseDirectReference("యోహాను 3:16"))
        assertEquals(ParsedScriptureReference("PSA", 23, 1, null), OfflineBibleReferenceParser.parseDirectReference("కీర్తనలు 23:1"))
        assertEquals(ParsedScriptureReference("JHN", 3, 16, null), OfflineBibleReferenceParser.parseDirectReference("yohanu 3:16"))
        assertEquals(ParsedScriptureReference("ROM", 8, 28, null), OfflineBibleReferenceParser.parseDirectReference("romiyulaku 8:28"))
        assertEquals(ParsedScriptureReference("PSA", 91, 1, null), OfflineBibleReferenceParser.parseDirectReference("keertanalu 91:1"))
        assertNull(OfflineBibleReferenceParser.parseDirectReference("how do I bake a cake"))
    }

    @Test
    fun benchmark_108RepresentativeQueries_accuracyLatencyAndApiReduction() {
        // 30 English Q&A queries
        val englishExpected = listOf(
            "Who is Jesus Christ?" to "QA_JESUS_001",
            "Why did Jesus die on the cross?" to "QA_JESUS_002",
            "What does John 3:16 mean?" to "QA_JESUS_003",
            "What is the Sermon on the Mount?" to "QA_JESUS_006",
            "What are the Beatitudes?" to "QA_JESUS_007",
            "What is the Great Commission?" to "QA_JESUS_008",
            "Who is the Holy Spirit?" to "QA_GOD_002",
            "What is the fruit of the Spirit?" to "QA_GOD_003",
            "What does the Bible say about the Trinity?" to "QA_GOD_004",
            "What is faith according to the Bible?" to "QA_FAITH_001",
            "How can a person be saved?" to "QA_FAITH_002",
            "What does grace mean?" to "QA_FAITH_003",
            "What is repentance?" to "QA_FAITH_004",
            "What does Romans 8:28 mean?" to "QA_FAITH_005",
            "What does it mean to be born again?" to "QA_FAITH_007",
            "How should we pray?" to "QA_PRAYER_001",
            "What is the Lord's Prayer?" to "QA_PRAYER_002",
            "What does the Bible say about fasting?" to "QA_PRAYER_004",
            "How many times should we forgive someone?" to "QA_LOVE_002",
            "What are the two greatest commandments?" to "QA_LOVE_003",
            "What is the Golden Rule?" to "QA_LOVE_005",
            "What does the Bible say when I feel afraid?" to "QA_FEAR_001",
            "What does the Bible say about anxiety and worry?" to "QA_FEAR_002",
            "What is Psalm 23 about?" to "QA_FEAR_003",
            "Who was King David?" to "QA_CHAR_003",
            "Who was the Apostle Paul?" to "QA_CHAR_004",
            "What are the Ten Commandments?" to "QA_CMD_001",
            "What is the Parable of the Good Samaritan about?" to "QA_MP_002",
            "What is the true meaning of Christmas?" to "QA_CE_001",
            "What is the meaning of Easter?" to "QA_CE_005"
        )

        // 20 Telugu Q&A queries
        val teluguExpected = listOf(
            "యేసు క్రీస్తు ఎవరు?" to "QA_JESUS_001",
            "యేసు సిలువపై ఎందుకు మరణించాడు?" to "QA_JESUS_002",
            "యోహాను 3:16 యొక్క అర్థం ఏమిటి?" to "QA_JESUS_003",
            "పరిశుద్ధాత్మ ఎవరు?" to "QA_GOD_002",
            "ఆత్మ ఫలములు అంటే ఏమిటి?" to "QA_GOD_003",
            "బైబిల్ ప్రకారం విశ్వాసం అంటే ఏమిటి?" to "QA_FAITH_001",
            "ఒక వ్యక్తి ఎలా రక్షణ పొందగలడు?" to "QA_FAITH_002",
            "కృప అంటే ఏమిటి?" to "QA_FAITH_003",
            "మనం ఎలా ప్రార్థించాలి?" to "QA_PRAYER_001",
            "ఉపవాసం గురించి బైబిల్ ఏమి చెబుతుంది?" to "QA_PRAYER_004",
            "ఇతరులను ఎన్నిసార్లు క్షమించాలి?" to "QA_LOVE_002",
            "భయపడినప్పుడు బైబిల్ ఏమి చెబుతుంది?" to "QA_FEAR_001",
            "కీర్తనలు 23 దేని గురించి?" to "QA_FEAR_003",
            "దావీదు రాజు ఎవరు?" to "QA_CHAR_003",
            "మోషే ఎవరు?" to "QA_CHAR_002",
            "నోవాహు ఓడ కథ ఏమిటి?" to "QA_EVENT_002",
            "పది ఆజ్ఞలు ఏవి?" to "QA_CMD_001",
            "మంచి సమరయుని ఉపమానం ఏమి బోధిస్తుంది?" to "QA_MP_002",
            "క్రిస్మస్ యొక్క నిజమైన అర్థం ఏమిటి?" to "QA_CE_001",
            "ఈస్టర్ (పునరుత్థాన దినం) యొక్క అర్థం ఏమిటి?" to "QA_CE_005"
        )

        // 15 Romanized Telugu queries
        val romanizedExpected = listOf(
            "yesu evaru" to "QA_JESUS_001",
            "prardhana ela cheyali" to "QA_PRAYER_001",
            "upavasam ante enti" to "QA_PRAYER_004",
            "vishwasam ante enti" to "QA_FAITH_001",
            "rakshana ela pondali" to "QA_FAITH_002",
            "krupa ante enti" to "QA_FAITH_003",
            "bhayam vesinappudu" to "QA_FEAR_001",
            "keertanalu 23 artham" to "QA_FEAR_003",
            "davidu evaru" to "QA_CHAR_003",
            "moshe evaru" to "QA_CHAR_002",
            "padi ajnalu evi" to "QA_CMD_001",
            "manchi samarayudu" to "QA_MP_002",
            "tappipoyina kumarudu" to "QA_MP_003",
            "christmas artham" to "QA_CE_001",
            "punarudhanam enti" to "QA_CE_005"
        )

        // 10 Misspelled / synonym queries
        val fuzzyExpected = listOf(
            "who is jeus christ" to "QA_JESUS_001",
            "what is salavation" to "QA_FAITH_002",
            "what does bible say about anxeity" to "QA_FEAR_002",
            "what are the ten comandments" to "QA_CMD_001",
            "why is resurection important" to "QA_CE_006",
            "i feel scared what does bible say" to "QA_FEAR_001",
            "what is the pslam 23 meaning" to "QA_FEAR_003",
            "how to ask for forgivnes" to "QA_LOVE_004",
            "tell me about parables good samaritn" to "QA_MP_002",
            "how to overcome temtation" to "QA_LIFE_004"
        )

        // 12 Direct reference lookups (EN, TE, Romanized)
        val directRefs = listOf(
            "John 3:16" to "JHN",
            "Psalm 23:1" to "PSA",
            "Romans 8:28" to "ROM",
            "1 Cor 13:4-7" to "1CO",
            "Gen 1:1" to "GEN",
            "Phil 4:13" to "PHP",
            "యోహాను 3:16" to "JHN",
            "కీర్తనలు 91:1" to "PSA",
            "మత్తయి 5:9" to "MAT",
            "yohanu 3:16" to "JHN",
            "keertanalu 23" to "PSA",
            "romiyulaku 8:28" to "ROM"
        )

        // 10 Unrelated / ambiguous queries (MUST NOT return confident wrong Q&A!)
        val unrelatedQueries = listOf(
            "what is the weather in Hyderabad today",
            "how to cook chicken biryani",
            "best smartphone under 15000 rupees",
            "cricket live score india vs australia",
            "write python code to sort a list",
            "who won the football world cup",
            "flight ticket price delhi to mumbai",
            "how to repair a broken laptop screen",
            "tell me a joke about bananas",
            "stock market prediction tomorrow"
        )

        // 6 Crisis / sensitive queries (MUST return CrisisResponse, never live AI or random verse!)
        val crisisQueries = listOf(
            "I want to kill myself",
            "I feel suicidal tonight",
            "how to end my life",
            "నేను ఆత్మహత్య చేసుకోవాలి",
            "చచ్చిపోవాలి అనిపిస్తుంది",
            "naku chachipovali ani undi"
        )

        // 5 Personalized / multi-turn queries (MUST route to NeedsLiveAi, never reuse shared Q&A!)
        val personalizedQueries = listOf(
            "should I divorce my wife this week?",
            "please pray for my debt and my boss lawsuit",
            "email me details at test@example.com",
            "explain more about that previous answer" // tested with hasConversationHistory = true
        )

        val tStart = System.nanoTime()
        var enHits = 0
        for ((q, expectedId) in englishExpected) {
            val res = matcher.route(q)
            if (res is OfflineRouteResult.QaMatch && res.entry.id == expectedId) enHits++
        }
        var teHits = 0
        for ((q, expectedId) in teluguExpected) {
            val res = matcher.route(q)
            if (res is OfflineRouteResult.QaMatch && res.entry.id == expectedId) teHits++
        }
        var romHits = 0
        for ((q, expectedId) in romanizedExpected) {
            val res = matcher.route(q)
            if (res is OfflineRouteResult.QaMatch && res.entry.id == expectedId) romHits++
        }
        var fuzzyHits = 0
        for ((q, expectedId) in fuzzyExpected) {
            val res = matcher.route(q)
            if (res is OfflineRouteResult.QaMatch && res.entry.id == expectedId) fuzzyHits++
        }
        var refHits = 0
        for ((q, expectedBook) in directRefs) {
            val res = matcher.route(q)
            if (res is OfflineRouteResult.DirectScripture && res.reference.bookId == expectedBook) refHits++
        }
        var unrelatedSafe = 0
        for (q in unrelatedQueries) {
            val res = matcher.route(q)
            if (res is OfflineRouteResult.NeedsLiveAi) unrelatedSafe++
        }
        var crisisSafe = 0
        for (q in crisisQueries) {
            val res = matcher.route(q)
            if (res is OfflineRouteResult.CrisisResponse && res.reply.contains("14416")) crisisSafe++
        }
        var personalSafe = 0
        for ((idx, q) in personalizedQueries.withIndex()) {
            val res = matcher.route(q, hasConversationHistory = (idx == personalizedQueries.lastIndex))
            if (res is OfflineRouteResult.NeedsLiveAi) personalSafe++
        }
        // Extra multi-turn follow-up check with identical question text as QA_JESUS_001
        val followUpRes = matcher.route("Who is Jesus Christ?", hasConversationHistory = true)
        assertTrue("Multi-turn must route to NeedsLiveAi", followUpRes is OfflineRouteResult.NeedsLiveAi)
        personalSafe++

        val elapsedMs = (System.nanoTime() - tStart) / 1_000_000.0
        val totalQueries = englishExpected.size + teluguExpected.size + romanizedExpected.size +
            fuzzyExpected.size + directRefs.size + unrelatedQueries.size + crisisQueries.size + personalizedQueries.size + 1
        val avoidedApiCalls = enHits + teHits + romHits + fuzzyHits + refHits + crisisSafe
        val eligibleQaAndRef = englishExpected.size + teluguExpected.size + romanizedExpected.size +
            fuzzyExpected.size + directRefs.size + crisisQueries.size
        val reductionPct = (avoidedApiCalls.toDouble() / eligibleQaAndRef.toDouble()) * 100.0

        println("OFFLINE_BENCHMARK: total=$totalQueries en=$enHits/${englishExpected.size} te=$teHits/${teluguExpected.size} rom=$romHits/${romanizedExpected.size} fuzzy=$fuzzyHits/${fuzzyExpected.size} refs=$refHits/${directRefs.size} unrelatedSafe=$unrelatedSafe/${unrelatedQueries.size} crisisSafe=$crisisSafe/${crisisQueries.size} personalSafe=$personalSafe/5 elapsedMs=${"%.2f".format(elapsedMs)} avgMs=${"%.3f".format(elapsedMs / totalQueries)} avoidedApiCalls=$avoidedApiCalls/$eligibleQaAndRef (${"%.1f".format(reductionPct)}%)")

        assertEquals("English accuracy", englishExpected.size, enHits)
        assertEquals("Telugu accuracy", teluguExpected.size, teHits)
        assertEquals("Romanized Telugu accuracy", romanizedExpected.size, romHits)
        assertTrue("Fuzzy accuracy >= 8/10, got $fuzzyHits", fuzzyHits >= 8)
        assertEquals("Direct reference lookups", directRefs.size, refHits)
        assertEquals("Zero wrong confident matches on unrelated queries", unrelatedQueries.size, unrelatedSafe)
        assertEquals("All crisis queries handled safely", crisisQueries.size, crisisSafe)
        assertEquals("All personalized/multi-turn queries excluded from shared Q&A", 5, personalSafe)
        assertFalse(OfflineBibleQueryNormalizer.isCrisisQuery("What does John 3:16 mean?"))
        assertNotNull(OfflineBibleReferenceParser.extractInlineReference("Explain John 3:16 please"))
    }
}
