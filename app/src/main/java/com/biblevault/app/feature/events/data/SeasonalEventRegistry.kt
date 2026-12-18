package com.biblevault.app.feature.events.data

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Star
import androidx.compose.ui.graphics.Color
import com.biblevault.app.feature.events.model.EventReading
import com.biblevault.app.feature.events.model.SeasonalEvent
import com.biblevault.app.feature.events.model.SeasonalEventType

/**
 * Registry of seasonal Christian events for BibleNova AI.
 * Developers can replace Christmas with New Year, Easter, or other events cleanly.
 */
object SeasonalEventRegistry {

    // ─────────────────────────────────────────────────────────
    // 1. CHRISTMAS EVENT (CURRENT ACTIVE EVENT)
    // ─────────────────────────────────────────────────────────
    val CHRISTMAS_EVENT = SeasonalEvent(
        id = "christmas_celebration",
        type = SeasonalEventType.CHRISTMAS,
        title = "Christmas Celebration",
        teluguTitle = "Christmas Celebration",
        badgeLabel = "Christmas",
        teluguBadgeLabel = "Christmas",
        badgeIcon = Icons.Rounded.Star,
        primaryGold = Color(0xFFFFD700),
        secondaryAmber = Color(0xFFF59E0B),
        accentRuby = Color(0xFFB91C1C),
        deepNightNavy = Color(0xFF070B1A),
        greetingHeadline = "Merry Christmas",
        teluguGreetingHeadline = "Merry Christmas",
        greetingSubtitle = "Celebrating the Nativity of Christ Jesus",
        teluguGreetingSubtitle = "Celebrating the Nativity of Christ Jesus",
        centralVerseReference = "John 1:14",
        centralVerseEnglish = "And the Word was made flesh, and dwelt among us, (and we beheld his glory, the glory as of the only begotten of the Father,) full of grace and truth.",
        centralVerseTelugu = "వాక్యము శరీరధారియై మన మధ్య నివసించెను; తండ్రివలన కలిగిన అద్వితీయకుమారుని మహిమవలె మనము ఆయన మహిమను కనుగొంటిమి; ఆయన కృపాసత్యసంపూర్ణుడుగా ఉండెను.",
        devotionalTitle = "The Miracle of the Manger: Love Descended",
        teluguDevotionalTitle = "The Miracle of the Manger: Love Descended",
        devotionalBody = "In the humble quiet of ancient Bethlehem, eternity stepped into time. God did not reveal His boundless majesty with terrifying thunder, but through a tender baby wrapped in swaddling cloths, resting peacefully in a manger.\n\nIn Jesus Christ, grace has a face, hope has a living heartbeat, and redemption is offered unconditionally to all mankind. As you meditate upon Scripture this season, may the celestial light of Bethlehem illuminate your path, fill your home with heavenly peace, and renew your spirit with everlasting joy.",
        teluguDevotionalBody = "In the humble quiet of ancient Bethlehem, eternity stepped into time. God did not reveal His boundless majesty with terrifying thunder, but through a tender baby wrapped in swaddling cloths, resting peacefully in a manger.\n\nIn Jesus Christ, grace has a face, hope has a living heartbeat, and redemption is offered unconditionally to all mankind. As you meditate upon Scripture this season, may the celestial light of Bethlehem illuminate your path, fill your home with heavenly peace, and renew your spirit with everlasting joy.",
        readings = listOf(
            EventReading(
                title = "The Prophecy of the Prince of Peace",
                teluguTitle = "The Prophecy of the Prince of Peace",
                bookId = "ISA",
                chapterNumber = 9,
                verseNumber = 6,
                referenceText = "Isaiah 9:6-7",
                keyVerseSnippet = "For unto us a child is born, unto us a son is given: and the government shall be upon his shoulder: and his name shall be called Wonderful, Counseller, The mighty God, The everlasting Father, The Prince of Peace.",
                teluguKeyVerseSnippet = "For unto us a child is born, unto us a son is given: and the government shall be upon his shoulder: and his name shall be called Wonderful, Counseller, The mighty God, The everlasting Father, The Prince of Peace.",
                description = "The ancient prophet foretells the miraculous birth and everlasting reign of the Messiah.",
                teluguDescription = "The ancient prophet foretells the miraculous birth and everlasting reign of the Messiah."
            ),
            EventReading(
                title = "The Promise to Joseph — Immanuel",
                teluguTitle = "The Promise to Joseph — Immanuel",
                bookId = "MAT",
                chapterNumber = 1,
                verseNumber = 21,
                referenceText = "Matthew 1:18-25",
                keyVerseSnippet = "And she shall bring forth a son, and thou shalt call his name JESUS: for he shall save his people from their sins... they shall call his name Emmanuel, which being interpreted is, God with us.",
                teluguKeyVerseSnippet = "And she shall bring forth a son, and thou shalt call his name JESUS: for he shall save his people from their sins... they shall call his name Emmanuel, which being interpreted is, God with us.",
                description = "An angel of the Lord reveals the holy conception and divine purpose of Jesus to save His people.",
                teluguDescription = "An angel of the Lord reveals the holy conception and divine purpose of Jesus to save His people."
            ),
            EventReading(
                title = "The Nativity & The Heavenly Host",
                teluguTitle = "The Nativity & The Heavenly Host",
                bookId = "LUK",
                chapterNumber = 2,
                verseNumber = 10,
                referenceText = "Luke 2:1-20",
                keyVerseSnippet = "And the angel said unto them, Fear not: for, behold, I bring you good tidings of great joy, which shall be to all people. For unto you is born this day in the city of David a Saviour, which is Christ the Lord.",
                teluguKeyVerseSnippet = "And the angel said unto them, Fear not: for, behold, I bring you good tidings of great joy, which shall be to all people. For unto you is born this day in the city of David a Saviour, which is Christ the Lord.",
                description = "The birth of Jesus in Bethlehem and the angelic announcement of peace on earth to the shepherds.",
                teluguDescription = "The birth of Jesus in Bethlehem and the angelic announcement of peace on earth to the shepherds."
            ),
            EventReading(
                title = "The Incarnation — The Word Made Flesh",
                teluguTitle = "The Incarnation — The Word Made Flesh",
                bookId = "JHN",
                chapterNumber = 1,
                verseNumber = 14,
                referenceText = "John 1:1-14",
                keyVerseSnippet = "And the Word was made flesh, and dwelt among us, (and we beheld his glory, the glory as of the only begotten of the Father,) full of grace and truth.",
                teluguKeyVerseSnippet = "And the Word was made flesh, and dwelt among us, (and we beheld his glory, the glory as of the only begotten of the Father,) full of grace and truth.",
                description = "The eternal cosmic Word descends into human history, bringing divine light and life to the world.",
                teluguDescription = "The eternal cosmic Word descends into human history, bringing divine light and life to the world."
            )
        ),
        cinematicDurationSec = 60f
    )

    // ─────────────────────────────────────────────────────────
    // 2. NEW YEAR EVENT (FUTURE SEASONAL SLOT)
    // ─────────────────────────────────────────────────────────
    val NEW_YEAR_EVENT = SeasonalEvent(
        id = "new_year_2027",
        type = SeasonalEventType.NEW_YEAR,
        title = "New Year Blessings",
        teluguTitle = "New Year Blessings",
        badgeLabel = "New Year",
        teluguBadgeLabel = "New Year",
        badgeIcon = Icons.Rounded.CalendarToday,
        primaryGold = Color(0xFF60A5FA),
        secondaryAmber = Color(0xFF38BDF8),
        accentRuby = Color(0xFF2563EB),
        deepNightNavy = Color(0xFF030712),
        greetingHeadline = "Happy New Year",
        teluguGreetingHeadline = "Happy New Year",
        greetingSubtitle = "A Season of New Beginnings & God's Faithfulness",
        teluguGreetingSubtitle = "A Season of New Beginnings & God's Faithfulness",
        centralVerseReference = "Jeremiah 29:11",
        centralVerseEnglish = "For I know the thoughts that I think toward you, saith the Lord, thoughts of peace, and not of evil, to give you an expected end.",
        centralVerseTelugu = "For I know the thoughts that I think toward you, saith the Lord, thoughts of peace, and not of evil, to give you an expected end.",
        devotionalTitle = "Walking Into the New Year with Faith",
        teluguDevotionalTitle = "Walking Into the New Year with Faith",
        devotionalBody = "As a new chapter begins, rest your heart in the sovereign hands of God. His mercies are new every morning, and His promises stand unshaken through all generations.",
        teluguDevotionalBody = "As a new chapter begins, rest your heart in the sovereign hands of God. His mercies are new every morning, and His promises stand unshaken through all generations.",
        readings = listOf(
            EventReading(
                title = "God's Plans for Your Future",
                teluguTitle = "God's Plans for Your Future",
                bookId = "JER",
                chapterNumber = 29,
                verseNumber = 11,
                referenceText = "Jeremiah 29:11-13",
                keyVerseSnippet = "For I know the thoughts that I think toward you, saith the Lord...",
                teluguKeyVerseSnippet = "For I know the thoughts that I think toward you, saith the Lord...",
                description = "God promises hope and an expected future to those who seek Him.",
                teluguDescription = "God promises hope and an expected future to those who seek Him."
            )
        ),
        cinematicDurationSec = 60f
    )

    // ─────────────────────────────────────────────────────────
    // 3. EASTER EVENT (FUTURE SEASONAL SLOT)
    // ─────────────────────────────────────────────────────────
    val EASTER_EVENT = SeasonalEvent(
        id = "easter_resurrection",
        type = SeasonalEventType.EASTER,
        title = "Easter Resurrection",
        teluguTitle = "Easter Resurrection",
        badgeLabel = "Easter",
        teluguBadgeLabel = "Easter",
        badgeIcon = Icons.Rounded.AutoAwesome,
        primaryGold = Color(0xFFFBBF24),
        secondaryAmber = Color(0xFFA855F7),
        accentRuby = Color(0xFFE11D48),
        deepNightNavy = Color(0xFF0F0B1E),
        greetingHeadline = "He is Risen!",
        teluguGreetingHeadline = "He is Risen!",
        greetingSubtitle = "Celebrating the Victory of the Living Christ",
        teluguGreetingSubtitle = "Celebrating the Victory of the Living Christ",
        centralVerseReference = "Luke 24:6",
        centralVerseEnglish = "He is not here, but is risen: remember how he spake unto you when he was yet in Galilee.",
        centralVerseTelugu = "He is not here, but is risen: remember how he spake unto you when he was yet in Galilee.",
        devotionalTitle = "The Power of the Empty Tomb",
        teluguDevotionalTitle = "The Power of the Empty Tomb",
        devotionalBody = "Death could not hold the Prince of Life! Through His glorious resurrection, Jesus has triumphed over sin and fear, offering everlasting life to all who believe.",
        teluguDevotionalBody = "Death could not hold the Prince of Life! Through His glorious resurrection, Jesus has triumphed over sin and fear, offering everlasting life to all who believe.",
        readings = listOf(
            EventReading(
                title = "The Resurrection Triumph",
                teluguTitle = "The Resurrection Triumph",
                bookId = "LUK",
                chapterNumber = 24,
                verseNumber = 6,
                referenceText = "Luke 24:1-12",
                keyVerseSnippet = "He is not here, but is risen...",
                teluguKeyVerseSnippet = "He is not here, but is risen...",
                description = "The stone is rolled away; Jesus is alive forevermore.",
                teluguDescription = "The stone is rolled away; Jesus is alive forevermore."
            )
        ),
        cinematicDurationSec = 60f
    )

    // ─────────────────────────────────────────────────────────
    // 4. THANKSGIVING EVENT (FUTURE SEASONAL SLOT)
    // ─────────────────────────────────────────────────────────
    val THANKSGIVING_EVENT = SeasonalEvent(
        id = "thanksgiving_praise",
        type = SeasonalEventType.THANKSGIVING,
        title = "Season of Gratitude",
        teluguTitle = "Season of Gratitude",
        badgeLabel = "Gratitude",
        teluguBadgeLabel = "Gratitude",
        badgeIcon = Icons.Rounded.Favorite,
        primaryGold = Color(0xFFF59E0B),
        secondaryAmber = Color(0xFFD97706),
        accentRuby = Color(0xFFB45309),
        deepNightNavy = Color(0xFF140D07),
        greetingHeadline = "Give Thanks to the Lord",
        teluguGreetingHeadline = "Give Thanks to the Lord",
        greetingSubtitle = "For His Mercy Endureth Forever",
        teluguGreetingSubtitle = "For His Mercy Endureth Forever",
        centralVerseReference = "Psalm 107:1",
        centralVerseEnglish = "O give thanks unto the Lord, for he is good: for his mercy endureth for ever.",
        centralVerseTelugu = "O give thanks unto the Lord, for he is good: for his mercy endureth for ever.",
        devotionalTitle = "A Heart Overflowing With Praise",
        teluguDevotionalTitle = "A Heart Overflowing With Praise",
        devotionalBody = "Count your blessings and behold the abundant goodness of our Creator across every season.",
        teluguDevotionalBody = "Count your blessings and behold the abundant goodness of our Creator across every season.",
        readings = emptyList(),
        cinematicDurationSec = 60f
    )
}
