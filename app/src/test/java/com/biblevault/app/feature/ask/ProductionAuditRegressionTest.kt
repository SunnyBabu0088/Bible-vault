package com.biblevault.app.feature.ask

import com.biblevault.app.core.offline.OfflineBibleQueryNormalizer
import com.biblevault.app.core.offline.OfflineBibleThemes
import com.biblevault.app.feature.ask.voice.AiTextSanitizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

class ProductionAuditRegressionTest {

    @Test
    fun teluguComfortQuery_matchesComfortThemeAndExpandsSynonyms() {
        val queries = listOf(
            "ఓదార్పు నిచ్చే వాక్యములు",
            "ఓదార్పునిచ్చే వచనాలు",
            "ఆదరణ వాక్యములు",
            "odarpu vakyamulu",
            "verses for comfort",
            "comforting scripture passages"
        )
        for (q in queries) {
            val themes = OfflineBibleThemes.matchThemes(q)
            assertTrue("Expected COMFORT theme for '$q', got ${themes.map { it.id }}", themes.firstOrNull()?.id == "COMFORT")
        }

        val tokens = OfflineBibleQueryNormalizer.expandTokens("ఓదార్పు నిచ్చే వాక్యములు")
        assertTrue("Expected expanded Telugu synonym ఆదరణ", tokens.contains("ఆదరణ"))
        assertTrue("Expected expanded Telugu synonym నెమ్మది", tokens.contains("నెమ్మది"))
        assertFalse("Request filler 'వాక్యములు' should be filtered out", tokens.contains("వాక్యములు"))
        assertFalse("Request filler 'నిచ్చే' should be filtered out", tokens.contains("నిచ్చే"))
    }

    @Test
    fun thematicMatching_handlesFearAnxietyAndDoesNotHijackDirectRefsOrBios() {
        assertEquals("FEAR_COURAGE", OfflineBibleThemes.matchThemes("భయం తొలగించే వాక్యాలు").firstOrNull()?.id)
        assertEquals("ANXIETY_WORRY", OfflineBibleThemes.matchThemes("verses for anxiety and stress").firstOrNull()?.id)
        assertEquals("PEACE", OfflineBibleThemes.matchThemes("శాంతి నెమ్మది వచనాలు").firstOrNull()?.id)
        assertTrue("Direct ref must not be hijacked by themes", OfflineBibleThemes.matchThemes("John 3:16").isEmpty())
        assertTrue("Biography query must not be hijacked by themes", OfflineBibleThemes.matchThemes("Who is David?").isEmpty())
    }

    @Test
    fun markdownParser_parsesHeadingsBoldBulletsBlockquotesAndScriptureRefs() {
        val sample = """
            ### ఓదార్పు మరియు ఆదరణ వాక్యములు

            **2CO 1:3–4**
            > దేవుడు సమస్తమైన ఆదరణకు కర్తయై యున్నాడు.

            - **Fear not** — see Isaiah 41:10 and యోహాను 3:16.
            1. Trust in the Lord.

            ---
        """.trimIndent()

        val blocks = BibleMarkdownParser.parseBlocks(sample)
        assertTrue(blocks.any { it is BibleMarkdownParser.Block.Heading && it.level == 3 })
        assertTrue(blocks.any { it is BibleMarkdownParser.Block.BlockQuote })
        assertTrue(blocks.any { it is BibleMarkdownParser.Block.BulletItem })
        assertTrue(blocks.any { it is BibleMarkdownParser.Block.NumberedItem })
        assertTrue(blocks.any { it is BibleMarkdownParser.Block.Divider })

        val inline = BibleMarkdownParser.parseInline("**Bold** and Isaiah 41:10 plus యోహాను 3:16")
        assertTrue(inline.any { it is BibleMarkdownParser.InlineSegment.Bold && it.text == "Bold" })
        assertTrue(inline.any { it is BibleMarkdownParser.InlineSegment.ScriptureRef && it.reference.bookId == "ISA" && it.reference.chapter == 41 && it.reference.verseStart == 10 })
        assertTrue(inline.any { it is BibleMarkdownParser.InlineSegment.ScriptureRef && it.reference.bookId == "JHN" && it.reference.chapter == 3 && it.reference.verseStart == 16 })
    }

    @Test
    fun ttsSanitizer_removesAllMarkdownSymbolsArrowsAndEmojis() {
        val raw = """
            ### **ఓదార్పు వాక్యములు** ✨
            > → **2CO 1:3–4** సమస్తమైన *ఆదరణకు* కర్త.
            - `Note`: 📖 యోహాను 3:16–18 చదవండి!
            **unclosed
        """.trimIndent()

        val cleaned = AiTextSanitizer.cleanMarkdownForSpeech(raw)
        assertFalse("Hash must be stripped: $cleaned", cleaned.contains("#"))
        assertFalse("Asterisk must be stripped: $cleaned", cleaned.contains("*"))
        assertFalse("Backtick must be stripped: $cleaned", cleaned.contains("`"))
        assertFalse("Arrow must be stripped: $cleaned", cleaned.contains("→"))
        assertFalse("Angle quote must be stripped: $cleaned", cleaned.contains(">"))
        assertFalse("Sparkle emoji must be stripped: $cleaned", cleaned.contains("✨"))
        assertFalse("Book emoji must be stripped: $cleaned", cleaned.contains("📖"))
        assertTrue("Telugu verse text must remain intact: $cleaned", cleaned.contains("సమస్తమైన ఆదరణకు కర్త"))
        assertTrue("Telugu range dash should read smoothly: $cleaned", cleaned.contains("3:16 నుండి 18"))
    }

    @Test
    fun dailyQuotaDefaults_matchFree3AndPro30AtUtcMidnight() {
        assertEquals(3, DailyQuotaStatus.FREE_DAILY_LIMIT)
        assertEquals(30, DailyQuotaStatus.PRO_DAILY_LIMIT)
        val freeDefault = DailyQuotaStatus.defaultForTier(isPro = false)
        assertEquals(3, freeDefault.limit)
        assertEquals(3, freeDefault.remaining)
        assertTrue(freeDefault.requiresRewardedAd)

        val proDefault = DailyQuotaStatus.defaultForTier(isPro = true)
        assertEquals(30, proDefault.limit)
        assertEquals(30, proDefault.remaining)
        assertFalse(proDefault.requiresRewardedAd)

        val nextUtc = Instant.parse("2027-01-03T00:00:00Z").toEpochMilli()
        val ist = DailyQuotaStatus(resetAtMillis = nextUtc).formattedLocalResetTime(ZoneId.of("Asia/Kolkata"), Locale.US)
        assertEquals("5:30 AM", ist)
    }
}
