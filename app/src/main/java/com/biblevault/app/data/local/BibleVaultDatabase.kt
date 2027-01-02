package com.biblevault.app.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import com.biblevault.app.data.local.dao.BibleDao
import com.biblevault.app.data.local.dao.AiDao
import com.biblevault.app.data.local.dao.BookmarkDao
import com.biblevault.app.data.local.dao.HighlightDao
import com.biblevault.app.data.local.dao.NoteDao
import com.biblevault.app.data.local.dao.StoryChatDao
import com.biblevault.app.data.local.entity.*

@Database(
    entities = [
        BibleTranslationEntity::class,
        BookEntity::class,
        ChapterEntity::class,
        VerseEntity::class,
        VerseFtsEntity::class,
        CrossReferenceEntity::class,
        BibleThemeEntity::class,
        BiblePersonEntity::class,
        BiblePlaceEntity::class,
        BibleEventEntity::class,
        VerseRelationshipEntity::class,
        AiConversationEntity::class,
        AiMessageEntity::class,
        StoryConversationEntity::class,
        StoryChatMessageEntity::class,
        BookmarkEntity::class,
        HighlightEntity::class,
        NoteEntity::class
    ],
    version = 9,
    exportSchema = false
)
abstract class BibleVaultDatabase : RoomDatabase() {
    abstract fun bibleDao(): BibleDao
    abstract fun aiDao(): AiDao
    abstract fun storyChatDao(): StoryChatDao
    abstract fun bookmarkDao(): BookmarkDao
    abstract fun highlightDao(): HighlightDao
    abstract fun noteDao(): NoteDao
}
