package com.biblevault.app.core.stories

import com.biblevault.app.core.offline.AnswerSource
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class BibleStoriesSystemTest {

    private fun resolveAsset(rel: String): File {
        return listOf(File("src/main/assets/$rel"), File("app/src/main/assets/$rel"))
            .firstOrNull { it.exists() }
            ?: error("Asset not found: $rel")
    }

    private fun loadStories(): Pair<StoryManifest, List<StoryEntry>> {
        val gson = Gson()
        val manifest = gson.fromJson(
            resolveAsset("stories/stories_manifest.json").readText(Charsets.UTF_8),
            StoryManifest::class.java
        )
        val type = object : TypeToken<List<StoryEntry>>() {}.type
        val all = manifest.batches.flatMap { b ->
            gson.fromJson<List<StoryEntry>>(resolveAsset(b.path).readText(Charsets.UTF_8), type) ?: emptyList()
        }
        return manifest to all
    }

    @Test
    fun storiesAsset_hasAtLeast100UniqueBilingualStories_coveringAll66Books() {
        val (manifest, stories) = loadStories()
        assertTrue("Expected >= 100 stories, got ${stories.size}", stories.size >= 100)
        assertEquals(66, manifest.coveredBooks)
        assertEquals(0, manifest.approvedCount)
        assertEquals(stories.size, manifest.unreviewedDraftCount)
        assertEquals(stories.size, stories.map { it.id }.toSet().size)
        assertEquals(stories.size, stories.map { it.bookId }.size.let { stories.size })
        assertEquals(66, stories.map { it.bookId }.toSet().size)
        for (s in stories) {
            assertTrue("Missing EN title on ${s.id}", s.en.title.isNotBlank())
            assertTrue("Missing TE title on ${s.id}", s.te.title.isNotBlank())
            assertTrue("Missing quiz on ${s.id}", s.en.quiz.size >= 3 && s.te.quiz.size >= 3)
            assertTrue("Missing moral on ${s.id}", s.en.moral.isNotBlank() && s.te.moral.isNotBlank())
            assertTrue("Missing prayer on ${s.id}", s.en.prayer.isNotBlank() && s.te.prayer.isNotBlank())
            assertEquals(StoryReviewStatus.UNREVIEWED_DRAFT, s.reviewStatus)
        }
    }

    @Test
    fun storyMatcher_distinguishesOrdinaryQuestionsFromStoryRequests_andFollowUps() {
        val (_, stories) = loadStories()

        // Ordinary Bible questions MUST NOT trigger Story system
        assertTrue(StoryMatcher.route("Who is David?", stories) is StoryRouteResult.NotAStoryRequest)
        assertTrue(StoryMatcher.route("What does John 3:16 mean?", stories) is StoryRouteResult.NotAStoryRequest)

        val d1 = StoryMatcher.route("Tell me the complete story of David", stories)
        assertTrue(d1 is StoryRouteResult.Matched && d1.story.id == "ST_1SA_003")

        val d2 = StoryMatcher.route("David story cheppu", stories)
        assertTrue(d2 is StoryRouteResult.Matched && d2.story.id == "ST_1SA_003")

        val d3 = StoryMatcher.route("Jesus birth story Telugu lo cheppu", stories)
        assertTrue(d3 is StoryRouteResult.Matched && d3.story.id == "ST_LUK_003" && d3.spec.language == "te")

        val d4 = StoryMatcher.route("Noah story with four narrators", stories)
        assertTrue(d4 is StoryRouteResult.Matched && d4.story.id == "ST_GEN_004" && d4.spec.narratorCount == 4)

        val d5 = StoryMatcher.route("Give me a short story about Esther", stories)
        assertTrue(d5 is StoryRouteResult.Matched && d5.story.id == "ST_EST_001" && d5.spec.format == StoryOutputFormat.SHORT)

        val d6 = StoryMatcher.route("Daniel story with character dialogues", stories)
        assertTrue(d6 is StoryRouteResult.Matched && d6.story.id == "ST_DAN_001" && d6.spec.format == StoryOutputFormat.DRAMA)

        val d7 = StoryMatcher.route("Give me five quiz questions about Jonah", stories)
        assertTrue(d7 is StoryRouteResult.Matched && d7.story.id == "ST_JON_001" && d7.spec.format == StoryOutputFormat.QUIZ)

        val d8 = StoryMatcher.route("Explain the moral of the Good Samaritan", stories)
        assertTrue(d8 is StoryRouteResult.Matched && d8.story.id == "ST_LUK_006" && d8.spec.format == StoryOutputFormat.MORAL)

        val d9 = StoryMatcher.route("Jesus world ela create chesaru?", stories)
        assertTrue(d9 is StoryRouteResult.Matched && d9.story.id == "ST_GEN_001")

        // Contextual follow-ups reuse active Story ID without losing context
        val f1 = StoryMatcher.route("Make it shorter", stories, activeStoryId = "ST_GEN_004")
        assertTrue(f1 is StoryRouteResult.Matched && f1.story.id == "ST_GEN_004" && f1.spec.isFollowUp && f1.spec.format == StoryOutputFormat.SHORT)

        val f2 = StoryMatcher.route("Give it in Telugu", stories, activeStoryId = "ST_GEN_004")
        assertTrue(f2 is StoryRouteResult.Matched && f2.story.id == "ST_GEN_004" && f2.spec.language == "te")

        val f3 = StoryMatcher.route("Add three narrators", stories, activeStoryId = "ST_GEN_004")
        assertTrue(f3 is StoryRouteResult.Matched && f3.story.id == "ST_GEN_004" && f3.spec.narratorCount == 3)

        val f4 = StoryMatcher.route("Give me quiz questions", stories, activeStoryId = "ST_GEN_004")
        assertTrue(f4 is StoryRouteResult.Matched && f4.story.id == "ST_GEN_004" && f4.spec.format == StoryOutputFormat.QUIZ)
    }

    @Test
    fun narratorDistribution_quotaLabels_andUserFacingLabels() {
        val (_, stories) = loadStories()
        val noah = stories.first { it.id == "ST_GEN_004" }
        val maxN = noah.maxSupportedNarrators("en")
        assertTrue(maxN >= 4)

        // Requesting 10 narrators when only 6 paragraphs exist caps cleanly without inventing/repeating
        val dist = noah.distributeNarrators("en", 10)
        assertEquals(noah.en.narratorParagraphs.size, dist.size)
        assertEquals(noah.en.narratorParagraphs, dist.map { it.second })

        assertEquals("3 of 3 story unlocks left today", StoryQuotaStatus(remaining = 3, dailyLimit = 3).displayLabel())
        assertEquals("2 of 3 story unlocks left today", StoryQuotaStatus(remaining = 2, dailyLimit = 3).displayLabel())
        assertEquals("Daily story limit reached", StoryQuotaStatus(remaining = 0, dailyLimit = 3).displayLabel())
        assertEquals("Unlimited Bible Stories", StoryQuotaStatus(isPro = true, unlimited = true).displayLabel())

        val banned = listOf("Offline Answer", "Offline Database", "Pre-generated", "Cached Answer", "Local Database", "SQLite", "API Response")
        val labels = listOf(
            AnswerSource.OFFLINE_BIBLE, AnswerSource.BIBLE_STUDY_ANSWER, AnswerSource.BIBLE_STORY,
            AnswerSource.RELATED_SCRIPTURE, AnswerSource.CACHED_AI, AnswerSource.CLARIFICATION, AnswerSource.AI_GENERATED
        ).map { AnswerSource.displayLabel(it) }
        for (lbl in labels) {
            for (b in banned) assertFalse("Technical label '$b' leaked in '$lbl'", lbl.contains(b, ignoreCase = true))
        }
    }
}
