package com.biblevault.app.feature.events.model

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * Seasonal event types supported by the modular event architecture.
 * Enables substituting Christmas with New Year, Easter, Thanksgiving, etc.
 */
enum class SeasonalEventType {
    CHRISTMAS,
    NEW_YEAR,
    EASTER,
    THANKSGIVING,
    GENERAL
}

/**
 * Reusable data model for seasonal Christian events in BibleNova AI.
 */
data class SeasonalEvent(
    val id: String,
    val type: SeasonalEventType,
    val title: String,
    val teluguTitle: String,
    val badgeLabel: String,
    val teluguBadgeLabel: String,
    val badgeIcon: ImageVector,
    val primaryGold: Color = Color(0xFFFFD700),
    val secondaryAmber: Color = Color(0xFFF59E0B),
    val accentRuby: Color = Color(0xFFB91C1C),
    val deepNightNavy: Color = Color(0xFF090D1C),
    val greetingHeadline: String,
    val teluguGreetingHeadline: String,
    val greetingSubtitle: String,
    val teluguGreetingSubtitle: String,
    val centralVerseReference: String,
    val centralVerseEnglish: String,
    val centralVerseTelugu: String,
    val devotionalTitle: String,
    val teluguDevotionalTitle: String,
    val devotionalBody: String,
    val teluguDevotionalBody: String,
    val readings: List<EventReading>,
    val cinematicDurationSec: Float = 18f
)
