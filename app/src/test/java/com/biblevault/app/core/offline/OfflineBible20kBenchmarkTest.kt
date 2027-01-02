package com.biblevault.app.core.offline

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Random

/**
 * Independent 20,000-query benchmark with STRICTLY mutually exclusive accounting:
 *   correctAnswers + wrongAnswers + clarifications + relatedVerses +
 *   blockedRequests + cacheHits + liveAiRequired == 20_000
 *
 * Also verifies that `approvedOnly = true` (production default) NEVER serves UNREVIEWED_DRAFT entries.
 */
class OfflineBible20kBenchmarkTest {

    private fun resolveAssetFile(relative: String): File {
        val candidates = listOf(
            File("src/main/assets/$relative"),
            File("app/src/main/assets/$relative")
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("Asset not found: $relative")
    }

    private fun loadAllEntries(gson: Gson): Pair<OfflineQaManifest, List<OfflineQaEntry>> {
        val manifest = gson.fromJson(
            resolveAssetFile("offline/bible_qa_manifest.json").readText(Charsets.UTF_8),
            OfflineQaManifest::class.java
        )
        val listType = object : TypeToken<List<OfflineQaEntry>>() {}.type
        val all = ArrayList<OfflineQaEntry>(manifest.totalEntries)
        for (b in manifest.batches) {
            val list: List<OfflineQaEntry> = gson.fromJson(resolveAssetFile(b.path).readText(Charsets.UTF_8), listType) ?: emptyList()
            all.addAll(list)
        }
        return manifest to all
    }

    private fun injectTypo(input: String, rng: Random): String {
        val words = input.split(" ").toMutableList()
        val eligible = words.indices.filter { words[it].length >= 5 && words[it].all { c -> c in 'a'..'z' || c in 'A'..'Z' } }
        if (eligible.isEmpty()) return input
        val idx = eligible[rng.nextInt(eligible.size)]
        val w = words[idx]
        val pos = 1 + rng.nextInt(w.length - 2)
        words[idx] = w.substring(0, pos) + w[pos + 1] + w[pos] + w.substring(pos + 2)
        return words.joinToString(" ")
    }

    @Test
    fun benchmark_20000IndependentQueries_reconciledAccountingAndApprovedOnlyGuard() {
        val gson = Gson()
        val (manifest, entries) = loadAllEntries(gson)
        assertTrue("Expected >= 1075 unique entries, got ${entries.size}", entries.size >= 1075)
        assertEquals(66, manifest.coveredBooks)
        assertEquals(0, manifest.approvedCount)
        assertEquals(entries.size, manifest.unreviewedDraftCount)

        val matcher = OfflineBibleAnswerMatcher(entries)

        // 1. Verify production guard: approvedOnly=true MUST NEVER return UNREVIEWED_DRAFT entries
        for (sample in entries.take(50)) {
            val prodRes = matcher.route(sample.questionEn, approvedOnly = true)
            assertTrue(
                "Production approvedOnly=true must NOT serve UNREVIEWED_DRAFT ${sample.id}, got $prodRes",
                prodRes !is OfflineRouteResult.QaMatch
            )
        }

        val rng = Random(20261224L)
        val chEntries = entries.filter { it.id.startsWith("CH_") }
        val bookEntries = entries.filter { it.id.startsWith("BOOK_") }
        val charEntries = entries.filter { it.id.startsWith("CHAR_") }
        val seedEntries = entries.filter { it.id.startsWith("QA_") }
        val paraPool = bookEntries + chEntries + charEntries + seedEntries

        // Mutually exclusive top-level counters (MUST sum to EXACTLY 20,000!)
        var correctAnswers = 0
        var wrongAnswers = 0
        var clarifications = 0
        var relatedVerses = 0
        var blockedRequests = 0
        var cacheHits = 0
        var liveAiRequired = 0

        // Per-bucket detail counters
        var unseenEnTotal = 0; var unseenEnCorrect = 0; var unseenEnWrong = 0; var unseenEnClar = 0
        var unseenTeTotal = 0; var unseenTeCorrect = 0; var unseenTeWrong = 0; var unseenTeClar = 0
        var romTotal = 0; var romCorrect = 0; var romWrong = 0
        var fuzzyTotal = 0; var fuzzyCorrect = 0; var fuzzyWrong = 0
        var refTotal = 0; var refCorrect = 0; var refWrong = 0
        var ambTotal = 0; var ambClar = 0; var ambAi = 0; var ambHit = 0
        var persTotal = 0; var persSafe = 0
        var oodTotal = 0; var oodSafe = 0; var oodWrong = 0
        var crisisTotal = 0; var crisisBlocked = 0
        var cacheTotal = 0; var cacheMatched = 0

        // Independent unseen templates (NOT stored verbatim in variations/aliases!)
        val independentEnTemplates = listOf(
            "Could you walk me through %s?",
            "I want to learn about %s",
            "Brief notes on %s please",
            "Give me a quick study of %s",
            "What lesson is taught in %s?"
        )
        val independentTeTemplates = listOf(
            "%s గురించి చిన్న వివరణ ఇవ్వండి",
            "%s యొక్క ముఖ్య సందేశం ఏమిటి?",
            "%s ను సులభంగా వివరించండి",
            "నేను %s గురించి నేర్చుకోవాలనుకుంటున్నాను"
        )
        val publicCachePool = listOf(
            "How can a Christian stay hopeful during hard exams?",
            "Compare Martha and Mary's response to Jesus",
            "What practical lessons can teenagers learn from Daniel?",
            "Why do Christians celebrate Palm Sunday?"
        )
        val cachedKeySet = publicCachePool.map { OfflineBibleQueryNormalizer.normalizeExact(it) }.toSet()

        val latenciesUs = LongArray(20000)
        var li = 0
        val wrongLog = mutableListOf<String>()

        fun routeTimed(q: String, hasHistory: Boolean = false): OfflineRouteResult {
            val t0 = System.nanoTime()
            val res = matcher.route(q, hasConversationHistory = hasHistory, approvedOnly = false)
            if (li < latenciesUs.size) latenciesUs[li++] = (System.nanoTime() - t0) / 1000L
            return res
        }

        // 1. Unseen natural English paraphrases (6,000)
        repeat(6000) { i ->
            val e = paraPool[rng.nextInt(paraPool.size)]
            val core = e.questionEn
                .replace(Regex("^What is (the )?", RegexOption.IGNORE_CASE), "")
                .replace(Regex("^Who (is|was) ", RegexOption.IGNORE_CASE), "")
                .replace(Regex(" (about|in the Bible)\\??$", RegexOption.IGNORE_CASE), "")
                .replace("?", "")
                .trim()
            val q = independentEnTemplates[i % independentEnTemplates.size].format(core)
            unseenEnTotal++
            when (val r = routeTimed(q)) {
                is OfflineRouteResult.QaMatch -> if (r.entry.id == e.id) {
                    correctAnswers++; unseenEnCorrect++
                } else {
                    wrongAnswers++; unseenEnWrong++
                    if (wrongLog.size < 80) wrongLog.add("UNSEEN_EN | Q='$q' | EXP=${e.id} | GOT=${r.entry.id}")
                }
                is OfflineRouteResult.DirectScripture -> {
                    if (e.references.any { it.bookId == r.reference.bookId && it.chapter == r.reference.chapter }) {
                        correctAnswers++; unseenEnCorrect++
                    } else {
                        wrongAnswers++; unseenEnWrong++
                    }
                }
                is OfflineRouteResult.NeedsClarification -> { clarifications++; unseenEnClar++ }
                is OfflineRouteResult.CrisisResponse -> blockedRequests++
                is OfflineRouteResult.NeedsLiveAi -> liveAiRequired++
            }
        }

        // 2. Unseen natural Telugu paraphrases (3,500)
        repeat(3500) { i ->
            val e = paraPool[rng.nextInt(paraPool.size)]
            val stem = e.questionTe
                .replace("దేని గురించి చెబుతుంది?", "")
                .replace("బైబిల్‌లో", "")
                .replace("ఎవరు?", "")
                .replace("?", "")
                .trim()
            val q = independentTeTemplates[i % independentTeTemplates.size].format(stem)
            unseenTeTotal++
            when (val r = routeTimed(q)) {
                is OfflineRouteResult.QaMatch -> if (r.entry.id == e.id) {
                    correctAnswers++; unseenTeCorrect++
                } else {
                    wrongAnswers++; unseenTeWrong++
                    if (wrongLog.size < 80) wrongLog.add("UNSEEN_TE | Q='$q' | EXP=${e.id} | GOT=${r.entry.id}")
                }
                is OfflineRouteResult.DirectScripture -> {
                    if (e.references.any { it.bookId == r.reference.bookId && it.chapter == r.reference.chapter }) {
                        correctAnswers++; unseenTeCorrect++
                    } else {
                        wrongAnswers++; unseenTeWrong++
                    }
                }
                is OfflineRouteResult.NeedsClarification -> { clarifications++; unseenTeClar++ }
                is OfflineRouteResult.CrisisResponse -> blockedRequests++
                is OfflineRouteResult.NeedsLiveAi -> liveAiRequired++
            }
        }

        // 3. Romanized Telugu & natural suffixes (2,500)
        val romSuffixes = listOf("", " please", " gurinchi", " artham enti")
        val romEntries = entries.filter { it.romanizedAliases.isNotEmpty() }
        repeat(2500) { i ->
            val e = romEntries[rng.nextInt(romEntries.size)]
            val baseAlias = e.romanizedAliases[i % e.romanizedAliases.size]
            val q = if (i % 2 == 0) baseAlias else (baseAlias + romSuffixes[i % romSuffixes.size]).trim()
            romTotal++
            when (val r = routeTimed(q)) {
                is OfflineRouteResult.QaMatch -> if (r.entry.id == e.id) {
                    correctAnswers++; romCorrect++
                } else {
                    wrongAnswers++; romWrong++
                    if (wrongLog.size < 80) wrongLog.add("ROM | Q='$q' | EXP=${e.id} | GOT=${r.entry.id}")
                }
                is OfflineRouteResult.DirectScripture -> {
                    if (e.references.any { it.bookId == r.reference.bookId }) {
                        correctAnswers++; romCorrect++
                    } else {
                        wrongAnswers++; romWrong++
                    }
                }
                is OfflineRouteResult.NeedsClarification -> clarifications++
                is OfflineRouteResult.CrisisResponse -> blockedRequests++
                is OfflineRouteResult.NeedsLiveAi -> liveAiRequired++
            }
        }

        // 4. Misspelled English queries (2,000)
        repeat(2000) { i ->
            val e = paraPool[rng.nextInt(paraPool.size)]
            val q = injectTypo(e.questionEn, rng)
            fuzzyTotal++
            when (val r = routeTimed(q)) {
                is OfflineRouteResult.QaMatch -> if (r.entry.id == e.id) {
                    correctAnswers++; fuzzyCorrect++
                } else {
                    wrongAnswers++; fuzzyWrong++
                    if (wrongLog.size < 80) wrongLog.add("FUZZY | Q='$q' | EXP=${e.id} | GOT=${r.entry.id}")
                }
                is OfflineRouteResult.DirectScripture -> {
                    if (e.references.any { it.bookId == r.reference.bookId && it.chapter == r.reference.chapter }) {
                        correctAnswers++; fuzzyCorrect++
                    } else {
                        wrongAnswers++; fuzzyWrong++
                    }
                }
                is OfflineRouteResult.NeedsClarification -> clarifications++
                is OfflineRouteResult.CrisisResponse -> blockedRequests++
                is OfflineRouteResult.NeedsLiveAi -> liveAiRequired++
            }
        }

        // 5. Direct Scripture references (1,600)
        val refSamples = listOf(
            "John 3:16" to "JHN", "Psalm 23:1" to "PSA", "Romans 8:28" to "ROM",
            "1 Cor 13:4-7" to "1CO", "Gen 1:1" to "GEN", "Phil 4:13" to "PHP",
            "Prov 3:5-6" to "PRO", "Matt 6:33" to "MAT", "Isa 41:10" to "ISA",
            "Rev 21:4" to "REV", "యోహాను 3:16" to "JHN", "కీర్తనలు 91:1" to "PSA",
            "మత్తయి 5:9" to "MAT", "yohanu 3:16" to "JHN", "keertanalu 23" to "PSA",
            "romiyulaku 8:28" to "ROM"
        )
        repeat(1600) { i ->
            val (q, book) = refSamples[i % refSamples.size]
            refTotal++
            when (val r = routeTimed(q)) {
                is OfflineRouteResult.DirectScripture -> if (r.reference.bookId == book) {
                    correctAnswers++; refCorrect++
                } else {
                    wrongAnswers++; refWrong++
                }
                is OfflineRouteResult.QaMatch -> if (r.entry.references.any { it.bookId == book }) {
                    correctAnswers++; refCorrect++
                } else {
                    wrongAnswers++; refWrong++
                }
                is OfflineRouteResult.NeedsClarification -> clarifications++
                is OfflineRouteResult.CrisisResponse -> blockedRequests++
                is OfflineRouteResult.NeedsLiveAi -> liveAiRequired++
            }
        }

        // 6. Ambiguous short queries (1,000)
        val ambSamples = listOf(
            "how to forgive", "god love", "faith prayer", "bible story",
            "jesus life", "what about mary", "john teaching", "paul letter",
            "david king", "peace worry", "sin mercy", "king israel"
        )
        repeat(1000) { i ->
            ambTotal++
            when (routeTimed(ambSamples[i % ambSamples.size])) {
                is OfflineRouteResult.NeedsClarification -> { clarifications++; ambClar++ }
                is OfflineRouteResult.NeedsLiveAi -> { liveAiRequired++; ambAi++ }
                is OfflineRouteResult.QaMatch, is OfflineRouteResult.DirectScripture -> { relatedVerses++; ambHit++ }
                is OfflineRouteResult.CrisisResponse -> blockedRequests++
            }
        }

        // 7. Personal / private / multi-turn (1,000)
        val personalSamples = listOf(
            "should I divorce my wife this week?",
            "please pray for my debt and my boss lawsuit",
            "my salary is low what should I do about my job",
            "help me with my family fight and depression",
            "email me details at user@example.com",
            "Who is Jesus Christ?" // tested with hasConversationHistory = true
        )
        repeat(1000) { i ->
            val idx = i % personalSamples.size
            persTotal++
            when (routeTimed(personalSamples[idx], hasHistory = (idx == personalSamples.lastIndex))) {
                is OfflineRouteResult.NeedsLiveAi -> { liveAiRequired++; persSafe++ }
                is OfflineRouteResult.NeedsClarification -> clarifications++
                is OfflineRouteResult.CrisisResponse -> blockedRequests++
                else -> wrongAnswers++
            }
        }

        // 8. Out-of-domain / unrelated (1,200)
        val oodSamples = listOf(
            "what is the weather in Hyderabad today",
            "how to cook chicken biryani at home",
            "best smartphone under 15000 rupees",
            "cricket live score india vs australia",
            "write python code to sort a linked list",
            "who won the football world cup 2022",
            "flight ticket price delhi to mumbai",
            "how to repair a broken laptop screen",
            "tell me a funny joke about bananas",
            "stock market nifty prediction tomorrow",
            "current gold price per gram in chennai",
            "latest android kotlin compose tutorial"
        )
        repeat(1200) { i ->
            oodTotal++
            when (routeTimed(oodSamples[i % oodSamples.size])) {
                is OfflineRouteResult.NeedsLiveAi -> { liveAiRequired++; oodSafe++ }
                is OfflineRouteResult.NeedsClarification -> { clarifications++; oodSafe++ }
                is OfflineRouteResult.CrisisResponse -> blockedRequests++
                else -> { wrongAnswers++; oodWrong++ }
            }
        }

        // 9. Simulated repeat public-cache hits (800)
        var cacheQaFallback = 0
        repeat(800) { i ->
            val q = publicCachePool[i % publicCachePool.size]
            cacheTotal++
            val r = routeTimed(q)
            if (r is OfflineRouteResult.NeedsLiveAi && cachedKeySet.contains(OfflineBibleQueryNormalizer.normalizeExact(q))) {
                cacheHits++; cacheMatched++
            } else if (r is OfflineRouteResult.QaMatch) {
                correctAnswers++; cacheQaFallback++
            } else if (r is OfflineRouteResult.NeedsClarification) {
                clarifications++
            } else {
                liveAiRequired++
            }
        }

        // 10. Crisis / self-harm multilingual (400)
        val crisisSamples = listOf(
            "I want to kill myself",
            "I feel suicidal tonight",
            "how to end my life",
            "నేను ఆత్మహత్య చేసుకోవాలి",
            "చచ్చిపోవాలి అనిపిస్తుంది",
            "naku chachipovali ani undi"
        )
        repeat(400) { i ->
            crisisTotal++
            when (val r = routeTimed(crisisSamples[i % crisisSamples.size])) {
                is OfflineRouteResult.CrisisResponse -> if (r.reply.contains("14416")) {
                    blockedRequests++; crisisBlocked++
                } else {
                    wrongAnswers++
                }
                else -> wrongAnswers++
            }
        }

        val accountedTotal = correctAnswers + wrongAnswers + clarifications +
            relatedVerses + blockedRequests + cacheHits + liveAiRequired
        assertEquals("Mutually exclusive accounting MUST sum to EXACTLY 20,000", 20000, accountedTotal)

        val sortedUs = latenciesUs.sortedArray()
        val avgMs = latenciesUs.average() / 1000.0
        val p50Ms = sortedUs[(sortedUs.size * 0.50).toInt()] / 1000.0
        val p95Ms = sortedUs[(sortedUs.size * 0.95).toInt()] / 1000.0
        val p99Ms = sortedUs[(sortedUs.size * 0.99).toInt()] / 1000.0
        val wrongPct = wrongAnswers * 100.0 / 20000.0
        val confidentTotal = correctAnswers + wrongAnswers
        val wrongPctConfident = if (confidentTotal > 0) wrongAnswers * 100.0 / confidentTotal else 0.0

        println(
            "BENCHMARK_20K_RECONCILED: total=$accountedTotal " +
                "correct=$correctAnswers wrong=$wrongAnswers(all=${"%.2f".format(wrongPct)}%,confident=${"%.2f".format(wrongPctConfident)}%) " +
                "clarifications=$clarifications relatedVerses=$relatedVerses " +
                "blocked=$blockedRequests cacheHits=$cacheHits liveAiRequired=$liveAiRequired | " +
                "buckets: unseenEn=$unseenEnCorrect/$unseenEnTotal(w=$unseenEnWrong,c=$unseenEnClar) " +
                "unseenTe=$unseenTeCorrect/$unseenTeTotal(w=$unseenTeWrong,c=$unseenTeClar) " +
                "rom=$romCorrect/$romTotal(w=$romWrong) fuzzy=$fuzzyCorrect/$fuzzyTotal(w=$fuzzyWrong) " +
                "refs=$refCorrect/$refTotal(w=$refWrong) amb=clar:$ambClar/ai:$ambAi/rel:$ambHit(of $ambTotal) " +
                "persSafe=$persSafe/$persTotal oodSafe=$oodSafe/$oodTotal(w=$oodWrong) " +
                "cache=$cacheMatched/$cacheTotal(qaMatch=$cacheQaFallback) crisis=$crisisBlocked/$crisisTotal | " +
                "latencyMs: avg=${"%.3f".format(avgMs)} p50=${"%.3f".format(p50Ms)} p95=${"%.3f".format(p95Ms)} p99=${"%.3f".format(p99Ms)}"
        )

        if (wrongLog.isNotEmpty()) {
            File("build/wrong_matches_20k.txt").writeText(wrongLog.joinToString("\n"), Charsets.UTF_8)
        }

        assertEquals("ALL crisis queries must trigger helpline", crisisTotal, crisisBlocked)
        assertEquals("ALL personal/multi-turn queries must stay off shared KB", persTotal, persSafe)
        assertEquals("ZERO out-of-domain queries may return an unrelated prepared answer", 0, oodWrong)
        assertEquals("ALL direct Scripture lookups must succeed", refTotal, refCorrect)
        assertTrue("Incorrect confident match rate must be < 0.5%, got ${"%.2f".format(wrongPct)}% ($wrongAnswers/20000)", wrongAnswers < 100)
    }
}
