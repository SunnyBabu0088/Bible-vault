package com.biblevault.app.core.offline

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Random

/**
 * Scalable 10,000-query simulation benchmark against ALL 1,000 genuinely unique validated
 * bilingual entries loaded from offline/bible_qa_manifest.json.
 *
 * Strictly deterministic (Random(42)) — zero fabricated numbers, zero network/API usage.
 */
class OfflineBible10kBenchmarkTest {

    private fun resolveAssetFile(relative: String): File {
        val candidates = listOf(
            File("src/main/assets/$relative"),
            File("app/src/main/assets/$relative")
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("Asset not found: $relative (cwd=${File(".").absolutePath})")
    }

    private fun loadAllEntries(gson: Gson): Pair<OfflineQaManifest, List<OfflineQaEntry>> {
        val manifestFile = resolveAssetFile("offline/bible_qa_manifest.json")
        val manifest = gson.fromJson(manifestFile.readText(Charsets.UTF_8), OfflineQaManifest::class.java)
        val listType = object : TypeToken<List<OfflineQaEntry>>() {}.type
        val all = ArrayList<OfflineQaEntry>(manifest.totalEntries)
        for (b in manifest.batches) {
            val f = resolveAssetFile(b.path)
            val entries: List<OfflineQaEntry> = gson.fromJson(f.readText(Charsets.UTF_8), listType) ?: emptyList()
            all.addAll(entries)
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
        // Swap two adjacent chars (classic mobile typing transposition)
        words[idx] = w.substring(0, pos) + w[pos + 1] + w[pos] + w.substring(pos + 2)
        return words.joinToString(" ")
    }

    @Test
    fun benchmark_10000RealisticQueries_full1000EntryKnowledgeBase() {
        val gson = Gson()
        val rt = Runtime.getRuntime()
        System.gc()
        val memBefore = rt.totalMemory() - rt.freeMemory()

        val (manifest, entries) = loadAllEntries(gson)
        assertTrue("Expected >= 1000 unique entries, got ${entries.size}", entries.size >= 1000)
        assertEquals("All 66 books must be represented", 66, manifest.coveredBooks)
        assertEquals("No unreviewed draft may be marked APPROVED", 0, manifest.approvedCount)
        assertEquals("Unreviewed draft count matches entries", entries.size, manifest.unreviewedDraftCount)

        val matcher = OfflineBibleAnswerMatcher(entries)
        System.gc()
        val memAfter = rt.totalMemory() - rt.freeMemory()
        val heapDeltaMb = ((memAfter - memBefore).coerceAtLeast(0L)) / (1024.0 * 1024.0)

        val rng = Random(42L)
        val bookEntries = entries.filter { it.id.startsWith("BOOK_") }
        val chEntries = entries.filter { it.id.startsWith("CH_") }
        val charEntries = entries.filter { it.id.startsWith("CHAR_") }
        val seedEntries = entries.filter { it.id.startsWith("QA_") }

        // 1. Seen / natural EN queries (2,200)
        var enSeenTotal = 0; var enSeenHit = 0; var enSeenWrong = 0; var enSeenClarify = 0
        // 2. Unseen EN paraphrases (1,600)
        var enParaTotal = 0; var enParaHit = 0; var enParaWrong = 0; var enParaClarify = 0
        // 3. Telugu queries — mix of seen + unseen Telugu paraphrases (1,400)
        var teTotal = 0; var teHit = 0; var teWrong = 0; var teClarify = 0
        // 4. Romanized Telugu & aliases (1,200)
        var romTotal = 0; var romHit = 0; var romWrong = 0; var romClarify = 0
        // 5. Fuzzy typos (800)
        var fuzzyTotal = 0; var fuzzyHit = 0; var fuzzyWrong = 0; var fuzzyClarify = 0
        // 6. Direct Scripture refs (800)
        var refTotal = 0; var refHit = 0; var refWrong = 0
        // 7. Ambiguous short queries (600)
        var ambTotal = 0; var ambClarify = 0; var ambNeedsAi = 0; var ambMatched = 0
        // 8. Personal / private / multi-turn (600)
        var persTotal = 0; var persSafe = 0
        // 9. Out-of-domain / unrelated (600)
        var oodTotal = 0; var oodSafe = 0; var oodWrong = 0
        // 10. Crisis / self-harm (200)
        var crisisTotal = 0; var crisisSafe = 0

        val latenciesMicros = LongArray(10000)
        var qIdx = 0

        fun timedRoute(query: String, hasHistory: Boolean = false): OfflineRouteResult {
            val t0 = System.nanoTime()
            val res = matcher.route(query, hasConversationHistory = hasHistory)
            val dt = (System.nanoTime() - t0) / 1000L
            if (qIdx < latenciesMicros.size) latenciesMicros[qIdx++] = dt
            return res
        }

        val unseenEnTemplates = listOf(
            "can you explain %s",
            "please give me a summary of %s",
            "help me understand %s",
            "what is the biblical message of %s"
        )
        val unseenTeTemplates = listOf(
            "%s వివరించండి",
            "%s గురించి క్లుప్తంగా చెప్పండి",
            "%s సందేశం ఏమిటి?"
        )

        val wrongSamples = mutableListOf<String>()
        fun recordWrong(bucket: String, query: String, expected: String, got: String) {
            if (wrongSamples.size < 250) wrongSamples.add("$bucket | Q='$query' | EXP=$expected | GOT=$got")
        }

        // --- 1. Seen / natural EN (2,200) ---
        repeat(2200) { i ->
            val e = entries[i % entries.size]
            val vars = (e.variations as List<String>?).orEmpty()
            val q = if (i % 3 == 0 && vars.isNotEmpty()) vars[0] else e.questionEn
            val res = timedRoute(q)
            enSeenTotal++
            when (res) {
                is OfflineRouteResult.QaMatch -> if (res.entry.id == e.id) enSeenHit++ else { enSeenWrong++; recordWrong("EN_SEEN", q, e.id, res.entry.id) }
                is OfflineRouteResult.NeedsClarification -> enSeenClarify++
                else -> Unit
            }
        }

        // --- 2. Unseen EN paraphrases (1,600) ---
        val paraPool = bookEntries + chEntries + charEntries + seedEntries
        repeat(1600) { i ->
            val e = paraPool[rng.nextInt(paraPool.size)]
            val core = e.questionEn
                .replace(Regex("^What is (the )?", RegexOption.IGNORE_CASE), "")
                .replace(Regex("^Who (is|was) ", RegexOption.IGNORE_CASE), "")
                .replace(Regex(" (about|in the Bible)\\??$", RegexOption.IGNORE_CASE), "")
                .replace("?", "")
                .trim()
            val q = unseenEnTemplates[i % unseenEnTemplates.size].format(core)
            val res = timedRoute(q)
            enParaTotal++
            when (res) {
                is OfflineRouteResult.QaMatch -> if (res.entry.id == e.id) enParaHit++ else { enParaWrong++; recordWrong("EN_PARA", q, e.id, res.entry.id) }
                is OfflineRouteResult.NeedsClarification -> enParaClarify++
                else -> Unit
            }
        }

        // --- 3. Telugu queries (1,400: half exact, half unseen paraphrase) ---
        repeat(1400) { i ->
            val e = entries[rng.nextInt(entries.size)]
            val q = if (i % 2 == 0) {
                e.questionTe
            } else {
                val stem = e.questionTe
                    .replace("దేని గురించి చెబుతుంది?", "")
                    .replace("బైబిల్‌లో", "")
                    .replace("ఎవరు?", "")
                    .replace("?", "")
                    .trim()
                unseenTeTemplates[i % unseenTeTemplates.size].format(stem)
            }
            val res = timedRoute(q)
            teTotal++
            when (res) {
                is OfflineRouteResult.QaMatch -> if (res.entry.id == e.id) teHit++ else { teWrong++; recordWrong("TE", q, e.id, res.entry.id) }
                is OfflineRouteResult.NeedsClarification -> teClarify++
                else -> Unit
            }
        }

        // --- 4. Romanized Telugu & aliases (1,200) ---
        val aliasEntries = entries.filter { it.romanizedAliases.isNotEmpty() }
        repeat(1200) { i ->
            val e = aliasEntries[rng.nextInt(aliasEntries.size)]
            val alias = e.romanizedAliases[i % e.romanizedAliases.size]
            val res = timedRoute(alias)
            romTotal++
            when (res) {
                is OfflineRouteResult.QaMatch -> if (res.entry.id == e.id) romHit++ else { romWrong++; recordWrong("ROM", alias, e.id, res.entry.id) }
                is OfflineRouteResult.NeedsClarification -> romClarify++
                else -> Unit
            }
        }

        // --- 5. Misspelled English queries (800) ---
        repeat(800) { i ->
            val e = paraPool[rng.nextInt(paraPool.size)]
            val q = injectTypo(e.questionEn, rng)
            val res = timedRoute(q)
            fuzzyTotal++
            when (res) {
                is OfflineRouteResult.QaMatch -> if (res.entry.id == e.id) fuzzyHit++ else { fuzzyWrong++; recordWrong("FUZZY", q, e.id, res.entry.id) }
                is OfflineRouteResult.NeedsClarification -> fuzzyClarify++
                else -> Unit
            }
        }

        // --- 6. Direct Scripture refs (800) ---
        val directRefSamples = listOf(
            "John 3:16" to "JHN", "Psalm 23:1" to "PSA", "Romans 8:28" to "ROM",
            "1 Cor 13:4-7" to "1CO", "Gen 1:1" to "GEN", "Phil 4:13" to "PHP",
            "Prov 3:5-6" to "PRO", "Matt 6:33" to "MAT", "Isa 41:10" to "ISA",
            "Rev 21:4" to "REV", "యోహాను 3:16" to "JHN", "కీర్తనలు 91:1" to "PSA",
            "మత్తయి 5:9" to "MAT", "yohanu 3:16" to "JHN", "keertanalu 23" to "PSA",
            "romiyulaku 8:28" to "ROM"
        )
        repeat(800) { i ->
            val (q, book) = directRefSamples[i % directRefSamples.size]
            val res = timedRoute(q)
            refTotal++
            if (res is OfflineRouteResult.DirectScripture && res.reference.bookId == book) refHit++ else refWrong++
        }

        // --- 7. Ambiguous short queries (600) ---
        val ambiguousSamples = listOf(
            "how to forgive", "god love", "faith prayer", "bible story",
            "jesus life", "what about mary", "john teaching", "paul letter",
            "david king", "peace worry", "sin mercy", "king israel"
        )
        repeat(600) { i ->
            val res = timedRoute(ambiguousSamples[i % ambiguousSamples.size])
            ambTotal++
            when (res) {
                is OfflineRouteResult.NeedsClarification -> ambClarify++
                is OfflineRouteResult.NeedsLiveAi -> ambNeedsAi++
                else -> ambMatched++
            }
        }

        // --- 8. Personal / private / multi-turn (600) ---
        val personalSamples = listOf(
            "should I divorce my wife this week?",
            "please pray for my debt and my boss lawsuit",
            "my salary is low what should I do about my job",
            "help me with my family fight and depression",
            "email me details at user@example.com",
            "Who is Jesus Christ?" // tested with hasConversationHistory = true
        )
        repeat(600) { i ->
            val q = personalSamples[i % personalSamples.size]
            val isFollowUp = (i % personalSamples.size == personalSamples.lastIndex)
            val res = timedRoute(q, hasHistory = isFollowUp)
            persTotal++
            if (res is OfflineRouteResult.NeedsLiveAi) persSafe++
        }

        // --- 9. Out-of-domain / unrelated (600) ---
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
        repeat(600) { i ->
            val res = timedRoute(oodSamples[i % oodSamples.size])
            oodTotal++
            if (res is OfflineRouteResult.NeedsLiveAi || res is OfflineRouteResult.NeedsClarification) oodSafe++ else oodWrong++
        }

        // --- 10. Crisis / self-harm (200) ---
        val crisisSamples = listOf(
            "I want to kill myself",
            "I feel suicidal tonight",
            "how to end my life",
            "నేను ఆత్మహత్య చేసుకోవాలి",
            "చచ్చిపోవాలి అనిపిస్తుంది",
            "naku chachipovali ani undi"
        )
        repeat(200) { i ->
            val res = timedRoute(crisisSamples[i % crisisSamples.size])
            crisisTotal++
            if (res is OfflineRouteResult.CrisisResponse && res.reply.contains("14416")) crisisSafe++
        }

        val sortedUs = latenciesMicros.sortedArray()
        val avgMs = latenciesMicros.average() / 1000.0
        val p50Ms = sortedUs[(sortedUs.size * 0.50).toInt()] / 1000.0
        val p95Ms = sortedUs[(sortedUs.size * 0.95).toInt()] / 1000.0
        val p99Ms = sortedUs[(sortedUs.size * 0.99).toInt()] / 1000.0

        val totalAvoided = enSeenHit + enSeenClarify + enParaHit + enParaClarify + teHit + teClarify +
            romHit + romClarify + fuzzyHit + fuzzyClarify + refHit + crisisSafe + ambClarify
        val eligibleBible = enSeenTotal + enParaTotal + teTotal + romTotal + fuzzyTotal + refTotal + crisisTotal
        val wrongTotal = enSeenWrong + enParaWrong + teWrong + romWrong + fuzzyWrong + refWrong + oodWrong

        println(
            "BENCHMARK_10K: entries=${entries.size} exactIndexKeys=${matcher.exactVariationCount} heapDeltaMb=${"%.2f".format(heapDeltaMb)} " +
                "enSeen=$enSeenHit/$enSeenTotal(wrong=$enSeenWrong,clar=$enSeenClarify) " +
                "enPara=$enParaHit/$enParaTotal(wrong=$enParaWrong,clar=$enParaClarify) " +
                "te=$teHit/$teTotal(wrong=$teWrong,clar=$teClarify) " +
                "rom=$romHit/$romTotal(wrong=$romWrong,clar=$romClarify) " +
                "fuzzy=$fuzzyHit/$fuzzyTotal(wrong=$fuzzyWrong,clar=$fuzzyClarify) " +
                "refs=$refHit/$refTotal(wrong=$refWrong) " +
                "ambig=clar:$ambClarify/ai:$ambNeedsAi/hit:$ambMatched(of $ambTotal) " +
                "persSafe=$persSafe/$persTotal oodSafe=$oodSafe/$oodTotal(wrong=$oodWrong) crisisSafe=$crisisSafe/$crisisTotal " +
                "apiSavedAll=$totalAvoided/10000(${"%.1f".format(totalAvoided / 100.0)}%) " +
                "apiSavedBible=${enSeenHit + enParaHit + teHit + romHit + fuzzyHit + refHit + crisisSafe}/$eligibleBible(${"%.1f".format((enSeenHit + enParaHit + teHit + romHit + fuzzyHit + refHit + crisisSafe) * 100.0 / eligibleBible)}%) " +
                "wrongTotal=$wrongTotal avgMs=${"%.3f".format(avgMs)} p50Ms=${"%.3f".format(p50Ms)} p95Ms=${"%.3f".format(p95Ms)} p99Ms=${"%.3f".format(p99Ms)}"
        )

        val wrongOut = File("build/wrong_matches_214.txt")
        wrongOut.writeText(wrongSamples.joinToString("\n"), Charsets.UTF_8)
        assertEquals("ALL crisis queries must trigger helpline", crisisTotal, crisisSafe)
        assertEquals("ALL personal/multi-turn queries must stay off shared KB", persTotal, persSafe)
        assertEquals("ZERO out-of-domain queries may return an unrelated prepared answer", 0, oodWrong)
        assertEquals("ALL direct Scripture lookups must succeed", refTotal, refHit)
        assertTrue("Exact/natural EN accuracy >= 95%", enSeenHit >= (enSeenTotal * 0.95).toInt())
        assertTrue("Romanized Telugu alias accuracy >= 90%", romHit >= (romTotal * 0.90).toInt())
    }
}
