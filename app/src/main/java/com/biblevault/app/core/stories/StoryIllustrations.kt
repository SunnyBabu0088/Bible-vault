package com.biblevault.app.core.stories

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.annotation.DrawableRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import com.biblevault.app.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

sealed interface StoryIllustrationSource {
    data class Drawable(@DrawableRes val resId: Int) : StoryIllustrationSource
    data class Asset(val assetPath: String) : StoryIllustrationSource
}

/**
 * Local-only registry of original cinematic illustrations bundled with the app.
 *
 * - ZERO external network calls or runtime image generation.
 * - Maps only genuine, verified story-specific illustrations (never mismatched fallback art).
 * - Uses a bounded 8 MB in-memory LRU cache and decodes off the main thread.
 */
object StoryIllustrations {

    private const val MAX_CACHE_BYTES = 8 * 1024 * 1024
    private const val ILLUSTRATIONS_DIR = "stories/illustrations"

    private val bitmapCache = object : LruCache<String, Bitmap>(MAX_CACHE_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    /**
     * Drawable resources already packaged in `res/drawable-nodpi/` (zero duplication).
     */
    private val drawableMap: Map<String, Int> = mapOf(
        "ST_MAT_001" to R.drawable.cinematic_act1_star_bethlehem,
        "ST_LUK_003" to R.drawable.cinematic_act2_holy_nativity
    )

    /**
     * Asset-backed cinematic story illustrations packaged under `assets/stories/illustrations/`.
     * Files are added only after local creation and optimization during development.
     */
    private val assetFileMap: Map<String, String> = mapOf(
        "ST_GEN_001" to "st_gen_001_creation.webp",
        "ST_GEN_004" to "st_gen_004_noahs_ark.webp",
        "ST_GEN_011" to "st_gen_011_joseph.webp",
        "ST_EXO_001" to "st_exo_001_baby_moses.webp",
        "ST_EXO_004" to "st_exo_004_red_sea.webp",
        "ST_EXO_006" to "st_exo_006_sinai.webp",
        "ST_JOS_001" to "st_jos_001_jericho.webp",
        "ST_1SA_003" to "st_1sa_003_david_goliath.webp",
        "ST_1KI_004" to "st_1ki_004_elijah_carmel.webp",
        "ST_EST_001" to "st_est_001_esther.webp",
        "ST_PSA_023" to "st_psa_023_shepherd.webp",
        "ST_DAN_001" to "st_dan_001_lions_den.webp",
        "ST_JON_001" to "st_jon_001_great_fish.webp",
        "ST_MRK_002" to "st_mrk_002_calm_storm.webp",
        "ST_JHN_002" to "st_jhn_002_five_thousand.webp",
        "ST_MAT_004" to "st_mat_004_walk_water.webp",
        "ST_LUK_006" to "st_luk_006_good_samaritan.webp",
        "ST_LUK_007" to "st_luk_007_lost_sheep.webp",
        "ST_LUK_009" to "st_luk_009_prodigal_son.webp",
        "ST_JHN_003" to "st_jhn_003_lazarus.webp",
        "ST_MRK_004" to "st_mrk_004_resurrection.webp",
        "ST_ACT_002" to "st_act_002_pentecost.webp",
        "ST_REV_002" to "st_rev_002_new_heaven.webp"
    )

    @Volatile
    private var availableAssetFiles: Set<String>? = null

    private fun getAvailableAssets(context: Context): Set<String> {
        availableAssetFiles?.let { return it }
        val found = try {
            context.assets.list(ILLUSTRATIONS_DIR)?.toSet() ?: emptySet()
        } catch (_: Exception) {
            emptySet()
        }
        availableAssetFiles = found
        return found
    }

    fun resolveSource(context: Context, storyId: String): StoryIllustrationSource? {
        drawableMap[storyId]?.let { return StoryIllustrationSource.Drawable(it) }
        val fileName = assetFileMap[storyId] ?: return null
        if (fileName in getAvailableAssets(context)) {
            return StoryIllustrationSource.Asset("$ILLUSTRATIONS_DIR/$fileName")
        }
        // Check alternate .jpg if present during local asset staging
        val jpgName = fileName.removeSuffix(".webp") + ".jpg"
        if (jpgName in getAvailableAssets(context)) {
            return StoryIllustrationSource.Asset("$ILLUSTRATIONS_DIR/$jpgName")
        }
        return null
    }

    fun loadBitmap(context: Context, source: StoryIllustrationSource): Bitmap? {
        val cacheKey = when (source) {
            is StoryIllustrationSource.Drawable -> "res:${source.resId}"
            is StoryIllustrationSource.Asset -> "asset:${source.assetPath}"
        }
        bitmapCache.get(cacheKey)?.let { return it }

        val decoded = try {
            val opts = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            when (source) {
                is StoryIllustrationSource.Drawable -> {
                    BitmapFactory.decodeResource(context.resources, source.resId, opts)
                }
                is StoryIllustrationSource.Asset -> {
                    context.assets.open(source.assetPath).use { stream ->
                        BitmapFactory.decodeStream(stream, null, opts)
                    }
                }
            }
        } catch (_: Exception) {
            null
        }

        if (decoded != null) {
            bitmapCache.put(cacheKey, decoded)
        }
        return decoded
    }

    fun configuredStoryIds(): Set<String> = drawableMap.keys + assetFileMap.keys

    fun assetKeyFor(storyId: String): String? = when {
        drawableMap.containsKey(storyId) -> "drawable:$storyId"
        assetFileMap.containsKey(storyId) -> "$ILLUSTRATIONS_DIR/${assetFileMap[storyId]}"
        else -> null
    }
}

@Composable
fun rememberStoryIllustrationBitmap(storyId: String?): ImageBitmap? {
    val context = LocalContext.current
    val imageBitmap by produceState<ImageBitmap?>(initialValue = null, key1 = storyId) {
        value = if (storyId.isNullOrBlank()) {
            null
        } else {
            withContext(Dispatchers.IO) {
                val src = StoryIllustrations.resolveSource(context, storyId) ?: return@withContext null
                StoryIllustrations.loadBitmap(context, src)?.asImageBitmap()
            }
        }
    }
    return imageBitmap
}
