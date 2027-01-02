package com.biblevault.app.feature.stories

import com.biblevault.app.core.stories.StoryEntry
import com.biblevault.app.core.stories.StoryIllustrations
import com.biblevault.app.core.stories.StoryMatcher
import com.biblevault.app.core.stories.StoryOutputFormat
import com.biblevault.app.core.stories.StoryRouteResult
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ConversationalStoriesAndAskUiTest {

    private fun resolveProjectFile(relativePath: String): File {
        val candidates = listOf(
            File(relativePath),
            File("../$relativePath"),
            File("D:/BibleNova AI/$relativePath")
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("Could not locate $relativePath from ${File(".").absolutePath}")
    }

    private fun loadBundledStories(): List<StoryEntry> {
        val gson = Gson()
        val listType = object : TypeToken<List<StoryEntry>>() {}.type
        val dir = resolveProjectFile("app/src/main/assets/stories/story_batches")
        val all = mutableListOf<StoryEntry>()
        dir.listFiles()?.filter { it.extension == "json" }?.sortedBy { it.name }?.forEach { f ->
            val batch: List<StoryEntry> = gson.fromJson(f.readText(Charsets.UTF_8), listType)
            all.addAll(batch)
        }
        return all
    }

    @Test
    fun askScreenRestoresOriginalChatWithoutFullScreenRestrictionCards() {
        val askScreen = resolveProjectFile("app/src/main/java/com/biblevault/app/feature/ask/AskScreen.kt")
            .readText(Charsets.UTF_8)
        assertFalse(askScreen.contains("Ask AI Unavailable for This Account"))
        assertFalse(askScreen.contains("Free Ad-Supported AI Unavailable"))
        assertTrue(askScreen.contains("AiEmptyState("))
        assertTrue(askScreen.contains("AiInputBar("))
        // Native ad eligibility must respect Pro and age policy
        assertTrue(askScreen.contains("isEligible = !isProUser && currentPolicy.allowAdsAtAll"))
    }

    @Test
    fun mainActivityShowsFirstTimeDobDialogAndPreservesSilentSync() {
        val mainActivity = resolveProjectFile("app/src/main/java/com/biblevault/app/MainActivity.kt")
            .readText(Charsets.UTF_8)
        assertTrue("MainActivity must wait for entryReady before composing navigation", mainActivity.contains("entryReady"))
        assertTrue("MainActivity must require adult band before composing BibleVaultApp", mainActivity.contains("declared == adult || verified == adult -> BibleVaultApp()"))
        assertTrue("MainActivity must validate DOB locally using AgeBandCalculator", mainActivity.contains("AgeBandCalculator.parseAndClassify(dob)"))
        assertTrue("Blocked users must have support contact email", mainActivity.contains("mailto:support@biblenovaai.website"))
        assertTrue("Silent backend age sync ViewModel must stay initialized", mainActivity.contains("AgePolicyViewModel"))

        val vm = resolveProjectFile("app/src/main/java/com/biblevault/app/feature/privacy/AgePolicyViewModel.kt")
            .readText(Charsets.UTF_8)
        assertFalse("Login/logout must never unconditionally prompt based only on local UNKNOWN", vm.contains("_shouldPromptAgeGate.value = (stored == AgeBand.UNKNOWN)"))
        assertFalse("Guest state must never set shouldPromptAgeGate on startup", vm.contains("_shouldPromptAgeGate.value = (storedGuest == AgeBand.UNKNOWN)"))
        assertTrue("Must gate first-time DOB prompt behind persisted completion flag", vm.contains("ageGateCompletedForAccount"))
        assertTrue("Must distinguish backend 404 unsupported from network errors", vm.contains("BACKEND_UNSUPPORTED"))
        assertTrue("Must distinguish IOException connectivity errors", vm.contains("NETWORK_ERROR"))
    }

    @Test
    fun teluguStoriesResolveAccuratelyOffline() {
        val stories = loadBundledStories()
        val teStory = StoryMatcher.route("తెలుగులో నోవాహు ఓడ కథ చెప్పు", stories)
        assertTrue(teStory is StoryRouteResult.Matched)
        teStory as StoryRouteResult.Matched
        assertEquals("ST_GEN_004", teStory.story.id)
        assertEquals("te", teStory.spec.language)
        println("QUERY_TELUGU_STORY=" + teStory.story.id + " | " + teStory.story.te.title)
    }

    @Test
    fun askViewModelPreservesAgeAndAdEligibilitySecurityGuards() {
        val vm = resolveProjectFile("app/src/main/java/com/biblevault/app/feature/ask/AskViewModel.kt")
            .readText(Charsets.UTF_8)
        assertTrue(vm.contains("!AgePolicyState.currentPolicy.allowAiAccess"))
        assertTrue(vm.contains("!AgePolicyState.currentPolicy.allowAdsAtAll"))
        assertTrue(vm.contains("AgePolicyState.restrictionMessage()"))
        // Local routing MUST run before external AI age/ad gates
        val localIdx = vm.indexOf("tryDispatchOfflineAnswer(trimmed)")
        val gateIdx = vm.indexOf("if (!AgePolicyState.currentPolicy.allowAiAccess)")
        assertTrue("Local routing must execute before external AI age check", localIdx in 0 until gateIdx)
        // Debug draft flag must be tied strictly to BuildConfig.DEBUG
        assertTrue(vm.contains("approvedOnly = !com.biblevault.app.BuildConfig.DEBUG"))
    }

    @Test
    fun selfDeclaredAdultMessageIsAccurateAndFailClosed() {
        com.biblevault.app.core.privacy.AgePolicyState.resetToUnknown()
        com.biblevault.app.core.privacy.AgePolicyState.updateLocalDeclaration(com.biblevault.app.core.privacy.AgeBand.ADULT_18_PLUS)
        // Self-declared adult MUST remain fail-closed for external live AI
        assertFalse(com.biblevault.app.core.privacy.AgePolicyState.currentPolicy.allowAiAccess)
        assertFalse(com.biblevault.app.core.privacy.AgePolicyState.currentPolicy.isAgeVerified)
        val msg = com.biblevault.app.core.privacy.AgePolicyState.restrictionMessage()
        assertTrue("Message must acknowledge 18+ selection: $msg", msg.contains("18+"))
        assertTrue("Message must mention server-side age verification: $msg", msg.contains("server-side age verification"))
        assertTrue("Message must note local content stays available: $msg", msg.contains("Local Scripture"))
        com.biblevault.app.core.privacy.AgePolicyState.resetToUnknown()
    }

    @Test
    fun allFourRequiredQueriesReturnRealLocalResponsesInDebugMode() {
        val gson = Gson()
        val qaType = object : TypeToken<List<com.biblevault.app.core.offline.OfflineQaEntry>>() {}.type
        val allQa = mutableListOf<com.biblevault.app.core.offline.OfflineQaEntry>()
        val seedFile = resolveProjectFile("app/src/main/assets/offline/bible_qa_seed.json")
        allQa.addAll(gson.fromJson<List<com.biblevault.app.core.offline.OfflineQaEntry>>(seedFile.readText(Charsets.UTF_8), qaType))
        val qaDir = resolveProjectFile("app/src/main/assets/offline/qa_batches")
        qaDir.listFiles()?.filter { it.extension == "json" }?.sortedBy { it.name }?.forEach { f ->
            allQa.addAll(gson.fromJson<List<com.biblevault.app.core.offline.OfflineQaEntry>>(f.readText(Charsets.UTF_8), qaType))
        }
        val matcher = com.biblevault.app.core.offline.OfflineBibleAnswerMatcher(allQa)

        val q1 = matcher.route("Explain John 3:16", approvedOnly = false)
        assertTrue("Expected local match for 'Explain John 3:16', got $q1", q1 is com.biblevault.app.core.offline.OfflineRouteResult.QaMatch || q1 is com.biblevault.app.core.offline.OfflineRouteResult.DirectScripture)

        val q2 = matcher.route("Who is David?", approvedOnly = false)
        assertTrue("Expected local match for 'Who is David?', got $q2", q2 is com.biblevault.app.core.offline.OfflineRouteResult.QaMatch)

        val q3 = matcher.route("Romans 8:28 meaning", approvedOnly = false)
        assertTrue("Expected local match for 'Romans 8:28 meaning', got $q3", q3 is com.biblevault.app.core.offline.OfflineRouteResult.QaMatch || q3 is com.biblevault.app.core.offline.OfflineRouteResult.DirectScripture)

        val stories = loadBundledStories()
        val q4 = StoryMatcher.route("David story cheppu", stories)
        assertTrue("Expected local story match for 'David story cheppu', got $q4", q4 is StoryRouteResult.Matched)
        assertEquals("ST_1SA_003", (q4 as StoryRouteResult.Matched).story.id)

        // Production safeguard: approvedOnly=true MUST block unreviewed drafts
        val prodQ2 = matcher.route("Who is David?", approvedOnly = true)
        assertFalse("Unreviewed draft must NOT leak in approvedOnly=true production mode", prodQ2 is com.biblevault.app.core.offline.OfflineRouteResult.QaMatch)

        val q1Answer = (q1 as? com.biblevault.app.core.offline.OfflineRouteResult.QaMatch)?.entry?.answerEn?.take(120) ?: "DIRECT_SCRIPTURE_REF"
        val q2Answer = (q2 as? com.biblevault.app.core.offline.OfflineRouteResult.QaMatch)?.entry?.answerEn?.take(120) ?: "NONE"
        val q3Answer = (q3 as? com.biblevault.app.core.offline.OfflineRouteResult.QaMatch)?.entry?.answerEn?.take(120) ?: "DIRECT_SCRIPTURE_REF"
        val q4Answer = q4.story.te.title + " / " + q4.story.en.title
        println("QUERY1_ExplainJohn316=" + q1::class.simpleName + ":" + ((q1 as? com.biblevault.app.core.offline.OfflineRouteResult.QaMatch)?.entry?.id ?: "REF") + " | " + q1Answer)
        println("QUERY2_WhoIsDavid=" + q2::class.simpleName + ":" + ((q2 as? com.biblevault.app.core.offline.OfflineRouteResult.QaMatch)?.entry?.id ?: "NONE") + " | " + q2Answer)
        println("QUERY3_Romans828=" + q3::class.simpleName + ":" + ((q3 as? com.biblevault.app.core.offline.OfflineRouteResult.QaMatch)?.entry?.id ?: "REF") + " | " + q3Answer)
        println("QUERY4_DavidStoryCheppu=" + q4.story.id + " | " + q4Answer)
    }

    @Test
    fun storiesScreenIsEmptyConversationalInterfaceWithoutBrowsingLists() {
        val screen = resolveProjectFile("app/src/main/java/com/biblevault/app/feature/stories/StoriesLibraryScreen.kt")
            .readText(Charsets.UTF_8)
        assertFalse(screen.contains("STORY_TABS"))
        assertFalse(screen.contains("All 66 Books"))
        assertFalse(screen.contains("FilterChip("))
        assertFalse(screen.contains("Search stories, characters, miracles"))
        assertTrue(screen.contains("StoriesEmptyChatState("))
        assertTrue(screen.contains("rememberStoryIllustrationBitmap("))
        assertTrue(screen.contains("Unlock Bible Story"))
        assertTrue(screen.contains("Watch Ad & Unlock"))
    }

    @Test
    fun bundledDatabaseHas117StoriesAndEveryIllustrationMapsToValidStoryId() {
        val stories = loadBundledStories()
        assertEquals(117, stories.size)
        val validIds = stories.map { it.id }.toSet()
        for (id in StoryIllustrations.configuredStoryIds()) {
            assertTrue("Illustration maps to unknown story ID: $id", id in validIds)
        }
    }

    @Test
    fun conversationalRoutingSupportsDirectNamesLanguagesNarratorsDramaQuizAndFollowUps() {
        val stories = loadBundledStories()

        // Direct name without typing "story" (as used in Stories chat)
        val direct = StoryMatcher.route("David and Goliath story", stories)
        assertTrue(direct is StoryRouteResult.Matched)
        assertEquals("ST_1SA_003", (direct as StoryRouteResult.Matched).story.id)

        // Romanized Telugu
        val rom = StoryMatcher.route("David story cheppu", stories)
        assertTrue(rom is StoryRouteResult.Matched)
        assertEquals("ST_1SA_003", (rom as StoryRouteResult.Matched).story.id)

        // Telugu
        val te = StoryMatcher.route("తెలుగులో నోవాహు ఓడ కథ చెప్పు", stories)
        assertTrue(te is StoryRouteResult.Matched)
        assertEquals("ST_GEN_004", (te as StoryRouteResult.Matched).story.id)
        assertEquals("te", te.spec.language)

        // Narrator count follow-up
        val narrators = StoryMatcher.route("Add three narrators", stories, activeStoryId = "ST_LUK_009")
        assertTrue(narrators is StoryRouteResult.Matched)
        narrators as StoryRouteResult.Matched
        assertEquals("ST_LUK_009", narrators.story.id)
        assertEquals(StoryOutputFormat.NARRATOR, narrators.spec.format)
        assertEquals(3, narrators.spec.narratorCount)

        // Drama follow-up
        val drama = StoryMatcher.route("Convert this into a drama script", stories, activeStoryId = "ST_LUK_009")
        assertTrue(drama is StoryRouteResult.Matched)
        assertEquals(StoryOutputFormat.DRAMA, (drama as StoryRouteResult.Matched).spec.format)

        // Quiz follow-up
        val quiz = StoryMatcher.route("Give me quiz questions", stories, activeStoryId = "ST_MRK_004")
        assertTrue(quiz is StoryRouteResult.Matched)
        assertEquals(StoryOutputFormat.QUIZ, (quiz as StoryRouteResult.Matched).spec.format)

        // Language switch follow-up
        val teSwitch = StoryMatcher.route("Give it in Telugu", stories, activeStoryId = "ST_MRK_004")
        assertTrue(teSwitch is StoryRouteResult.Matched)
        assertEquals("te", (teSwitch as StoryRouteResult.Matched).spec.language)

        // Read aloud follow-up
        val listen = StoryMatcher.route("Read this story aloud", stories, activeStoryId = "ST_MRK_004")
        assertTrue(listen is StoryRouteResult.Matched)
        assertEquals(StoryOutputFormat.LISTEN, (listen as StoryRouteResult.Matched).spec.format)
    }

    @Test
    fun storyAssetsDirectoryContainsOptimizedLocalIllustrations() {
        val dir = resolveProjectFile("app/src/main/assets/stories/illustrations")
        val files = dir.listFiles()?.filter { it.extension.lowercase() in setOf("webp", "jpg", "jpeg") }.orEmpty()
        assertEquals("Expected 23 optimized illustration assets (+ 2 drawables = 25 total)", 23, files.size)
        files.forEach { f ->
            assertTrue("Illustration ${f.name} exceeds 120 KB target (${f.length()} bytes)", f.length() <= 122_880L)
        }
        assertEquals(25, StoryIllustrations.configuredStoryIds().size)
    }

    @Test
    fun storiesHistoryAndThreeQuotaCountersAreWiredCorrectly() {
        val storiesScreen = resolveProjectFile("app/src/main/java/com/biblevault/app/feature/stories/StoriesLibraryScreen.kt").readText(Charsets.UTF_8)
        assertTrue(storiesScreen.contains("Icons.Rounded.History"))
        assertTrue(storiesScreen.contains("Rename Story Chat"))
        assertTrue(storiesScreen.contains("Delete Story Chat?"))
        assertTrue(storiesScreen.contains("Stories: \${quota.remaining}/\${quota.dailyLimit}"))

        val askScreen = resolveProjectFile("app/src/main/java/com/biblevault/app/feature/ask/AskScreen.kt").readText(Charsets.UTF_8)
        assertTrue(askScreen.contains("Live AI: \$remaining/\${dailyQuota.limit}"))
        assertTrue(askScreen.contains("Bible Answers: \$localRem/\$localLim"))

        val free = com.biblevault.app.feature.ask.DailyQuotaStatus.defaultForTier(isPro = false)
        assertEquals(3, free.limit)
        assertEquals(5, free.localAnswersLimit)
        assertEquals(3, free.storiesLimit)
        val pro = com.biblevault.app.feature.ask.DailyQuotaStatus.defaultForTier(isPro = true)
        assertEquals(30, pro.limit)
        assertEquals(0, pro.localAnswersLimit)
        assertEquals(0, pro.storiesLimit)
    }

    @Test
    fun localFirstRoutingAndExplicitAskAiButtonAreConfigured() {
        val askScreen = resolveProjectFile("app/src/main/java/com/biblevault/app/feature/ask/AskScreen.kt").readText(Charsets.UTF_8)
        assertTrue(askScreen.contains("onAskAiClick = {"))
        assertTrue(askScreen.contains("message.source != com.biblevault.app.core.offline.AnswerSource.AI_GENERATED"))
        assertTrue(askScreen.contains("message.source != com.biblevault.app.core.offline.AnswerSource.BIBLE_STORY"))
        assertTrue(askScreen.contains("text = \"Ask AI\""))

        val vm = resolveProjectFile("app/src/main/java/com/biblevault/app/feature/ask/AskViewModel.kt").readText(Charsets.UTF_8)
        assertTrue(vm.contains("fun requestLiveAiEnhancement("))
        assertTrue(vm.contains("enhancedLocalMessageIds"))
        assertTrue(vm.contains("LOCAL-FIRST: Never automatically call an external AI provider"))

        val engine = resolveProjectFile("app/src/main/java/com/biblevault/app/core/offline/OfflineBibleAnswerEngine.kt").readText(Charsets.UTF_8)
        assertTrue(engine.contains("!entry.id.startsWith(\"BOOK_\")"))
        assertTrue(engine.contains("!entry.id.startsWith(\"QA_BOOK_\")"))
    }
}
