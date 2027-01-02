package com.biblevault.app.core.stories

import com.biblevault.app.BuildConfig
import com.biblevault.app.core.auth.AuthRepository
import com.biblevault.app.core.billing.SubscriptionEntitlementManager
import com.biblevault.app.core.privacy.AgePolicyState
import com.biblevault.app.data.remote.AiApiService
import com.biblevault.app.data.remote.StoryQuotaDto
import com.biblevault.app.data.remote.StoryReleaseIntentRequestDto
import com.biblevault.app.data.remote.StoryRewardIntentRequestDto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

data class StoryRewardIntentResult(
    val ok: Boolean,
    val adRequired: Boolean = false,
    val alreadyUnlocked: Boolean = false,
    val rewardNonce: String? = null,
    val userId: String? = null,
    val errorCode: String? = null,
    val message: String? = null
)

/**
 * Coordinates bundled Bible Stories SQLite FTS4 storage, account-scoped permanent unlocks,
 * reading progress, bookmarks, and separate Story SSV monetization endpoints.
 *
 * ZERO external AI API calls (Gemini / Groq / DeepSeek) are ever made here.
 */
@Singleton
class StoryRepository @Inject constructor(
    private val store: StorySqliteStore,
    private val apiService: AiApiService,
    private val authRepository: AuthRepository,
    private val entitlementManager: SubscriptionEntitlementManager
) {
    private val _quota = MutableStateFlow(StoryQuotaStatus.defaultForTier(entitlementManager.isProActive.value))
    val quota: StateFlow<StoryQuotaStatus> = _quota.asStateFlow()

    private val _unlockedIds = MutableStateFlow<Set<String>>(emptySet())
    val unlockedIds: StateFlow<Set<String>> = _unlockedIds.asStateFlow()

    private val _bookmarkedIds = MutableStateFlow<Set<String>>(emptySet())
    val bookmarkedIds: StateFlow<Set<String>> = _bookmarkedIds.asStateFlow()

    private val _progressList = MutableStateFlow<List<StoryProgress>>(emptyList())
    val progressList: StateFlow<List<StoryProgress>> = _progressList.asStateFlow()

    /**
     * In production release builds, only `APPROVED` stories are eligible for display or rewards.
     * In debug/development builds, `UNREVIEWED_DRAFT` stories remain viewable for testing.
     */
    val approvedOnlyInThisBuild: Boolean
        get() = !BuildConfig.DEBUG

    private fun currentUidOrGuest(): String = authRepository.currentUser?.uid ?: "guest_local"

    suspend fun loadAllStories(): List<StoryEntry> = withContext(Dispatchers.IO) {
        refreshLocalAccountState()
        store.getAllStories(approvedOnly = approvedOnlyInThisBuild)
    }

    suspend fun getStoryById(storyId: String): StoryEntry? = withContext(Dispatchers.IO) {
        store.getStoryById(storyId, approvedOnly = approvedOnlyInThisBuild)
    }

    suspend fun searchStories(query: String): List<StoryEntry> = withContext(Dispatchers.IO) {
        store.searchStories(query, approvedOnly = approvedOnlyInThisBuild)
    }

    suspend fun refreshLocalAccountState() = withContext(Dispatchers.IO) {
        val uid = currentUidOrGuest()
        _unlockedIds.value = store.getUnlockedIds(uid)
        _bookmarkedIds.value = store.getBookmarkedIds(uid)
        _progressList.value = store.getProgressList(uid)
    }

    /**
     * Returns true if the current user can open the full Story WITHOUT watching an ad:
     * - Active Pro / Reviewer Pro
     * - Previously earned permanent rewarded unlock (works offline!)
     * - Age-restricted / non-ad-eligible accounts get educational Stories via Study without ads
     */
    fun isStoryUnlockedForCurrentUser(storyId: String): Boolean {
        if (entitlementManager.isProActive.value) return true
        if (_unlockedIds.value.contains(storyId)) return true
        if (!AgePolicyState.currentPolicy.allowAdsAtAll) return true
        return false
    }

    fun canRequestRewardedUnlock(): Boolean {
        if (entitlementManager.isProActive.value) return false
        val user = authRepository.currentUser ?: return false
        if (user.uid.isBlank()) return false
        val policy = AgePolicyState.currentPolicy
        return policy.allowAdsAtAll && policy.allowAiAccess
    }

    suspend fun syncEntitlementsFromServer() = withContext(Dispatchers.IO) {
        val user = authRepository.currentUser ?: return@withContext
        val isPro = entitlementManager.isProActive.value
        try {
            val resp = apiService.fetchStoryEntitlements()
            if (resp.isSuccessful) {
                val body = resp.body()
                if (body?.success == true) {
                    store.replaceUnlockedIds(user.uid, body.unlockedStoryIds)
                    _unlockedIds.value = body.unlockedStoryIds.toSet()
                    body.quota?.let { _quota.value = it.toDomain(isPro) }
                }
            }
        } catch (_: Exception) {
            // Keep cached offline unlocks readable in airplane mode!
            _unlockedIds.value = store.getUnlockedIds(user.uid)
        }
    }

    suspend fun createRewardIntent(storyId: String): StoryRewardIntentResult = withContext(Dispatchers.IO) {
        val user = authRepository.currentUser
            ?: return@withContext StoryRewardIntentResult(false, errorCode = "AUTH_REQUIRED", message = "Please sign in to unlock Bible Stories.")
        if (isStoryUnlockedForCurrentUser(storyId)) {
            return@withContext StoryRewardIntentResult(true, adRequired = false, alreadyUnlocked = true)
        }
        val story = store.getStoryById(storyId, approvedOnly = approvedOnlyInThisBuild)
            ?: return@withContext StoryRewardIntentResult(false, errorCode = "STORY_UNAVAILABLE", message = "This story is not currently available for unlocking.")
        if (!BuildConfig.DEBUG && story.reviewStatus != StoryReviewStatus.APPROVED) {
            return@withContext StoryRewardIntentResult(false, errorCode = "STORY_UNAPPROVED", message = "This story is awaiting review and cannot be unlocked yet.")
        }

        try {
            val resp = apiService.createStoryRewardIntent(StoryRewardIntentRequestDto(storyId))
            val body = resp.body()
            if (resp.isSuccessful && body?.success == true) {
                body.quota?.let { _quota.value = it.toDomain(entitlementManager.isProActive.value) }
                if (body.alreadyUnlocked || !body.adRequired) {
                    if (body.alreadyUnlocked && !entitlementManager.isProActive.value) {
                        store.saveUnlockedIds(user.uid, listOf(storyId))
                        _unlockedIds.value = _unlockedIds.value + storyId
                    }
                    return@withContext StoryRewardIntentResult(true, adRequired = false, alreadyUnlocked = true)
                }
                val nonce = body.rewardNonce ?: return@withContext StoryRewardIntentResult(false, message = "Unable to prepare unlock request.")
                store.savePendingReward(
                    StoryPendingReward(
                        nonce = nonce,
                        uid = user.uid,
                        storyId = storyId,
                        createdAtMs = System.currentTimeMillis(),
                        expiresAtMs = body.expiresAtMillis ?: (System.currentTimeMillis() + 900_000L)
                    )
                )
                StoryRewardIntentResult(true, adRequired = true, rewardNonce = nonce, userId = body.userId ?: user.uid)
            } else {
                StoryRewardIntentResult(
                    ok = false,
                    errorCode = body?.errorCode,
                    message = body?.message ?: if (resp.code() == 429) "Daily story limit reached. Try again after midnight UTC." else "Unable to unlock story right now. Check your connection."
                )
            }
        } catch (_: Exception) {
            StoryRewardIntentResult(false, errorCode = "OFFLINE", message = "Internet connection is required to unlock a new story.")
        }
    }

    suspend fun releaseRewardIntent(nonce: String) = withContext(Dispatchers.IO) {
        store.deletePendingReward(nonce)
        try {
            apiService.releaseStoryRewardIntent(StoryReleaseIntentRequestDto(nonce))
        } catch (_: Exception) {}
    }

    suspend fun pollAndCommitRewardVerification(nonce: String, storyId: String): Boolean = withContext(Dispatchers.IO) {
        val user = authRepository.currentUser ?: return@withContext false
        try {
            val resp = apiService.getStoryRewardStatus(nonce)
            val body = resp.body()
            if (resp.isSuccessful && body?.verified == true) {
                store.deletePendingReward(nonce)
                store.saveUnlockedIds(user.uid, listOf(storyId))
                _unlockedIds.value = _unlockedIds.value + storyId
                syncEntitlementsFromServer()
                true
            } else {
                false
            }
        } catch (_: Exception) {
            false
        }
    }

    suspend fun toggleBookmark(storyId: String): Boolean = withContext(Dispatchers.IO) {
        val uid = currentUidOrGuest()
        val added = store.toggleBookmark(uid, storyId)
        _bookmarkedIds.value = store.getBookmarkedIds(uid)
        added
    }

    suspend fun saveProgress(progress: StoryProgress) = withContext(Dispatchers.IO) {
        val uid = currentUidOrGuest()
        store.saveProgress(uid, progress)
        _progressList.value = store.getProgressList(uid)
    }

    private fun StoryQuotaDto.toDomain(isProFallback: Boolean): StoryQuotaStatus = StoryQuotaStatus(
        isPro = isPro || isProFallback,
        unlimited = unlimited || isPro || isProFallback,
        dailyLimit = dailyLimit ?: 3,
        used = used,
        reserved = reserved,
        remaining = remaining ?: 0,
        resetAtMillis = resetAtMillis ?: StoryQuotaStatus.nextUtcMidnightMs(),
        unlockedStoryCount = unlockedStoryCount
    )
}
