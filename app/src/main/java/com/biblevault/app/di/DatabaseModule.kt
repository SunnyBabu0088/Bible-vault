package com.biblevault.app.di

import android.content.Context
import androidx.room.Room
import com.biblevault.app.data.local.BibleVaultDatabase
import com.biblevault.app.data.local.dao.AiDao
import com.biblevault.app.data.local.dao.BibleDao
import com.biblevault.app.data.local.dao.BookmarkDao
import com.biblevault.app.data.local.dao.HighlightDao
import com.biblevault.app.data.local.dao.NoteDao
import com.biblevault.app.data.local.dao.StoryChatDao
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun provideBibleVaultDatabase(
        @ApplicationContext context: Context
    ): BibleVaultDatabase {
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    "CREATE TABLE IF NOT EXISTS `bookmarks` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `bookId` TEXT NOT NULL, `chapterNumber` INTEGER NOT NULL, `verseNumber` INTEGER NOT NULL, `translationId` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)"
                )
                database.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_bookmarks_bookId_chapterNumber_verseNumber_translationId` ON `bookmarks` (`bookId`, `chapterNumber`, `verseNumber`, `translationId`)"
                )
                database.execSQL(
                    "CREATE TABLE IF NOT EXISTS `notes` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `bookId` TEXT NOT NULL, `chapterNumber` INTEGER NOT NULL, `verseNumber` INTEGER NOT NULL, `translationId` TEXT NOT NULL, `content` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL)"
                )
            }
        }
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    "CREATE TABLE IF NOT EXISTS `highlights` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `bookId` TEXT NOT NULL, `chapterNumber` INTEGER NOT NULL, `verseNumber` INTEGER NOT NULL, `timestamp` INTEGER NOT NULL)"
                )
                database.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_highlights_bookId_chapterNumber_verseNumber` ON `highlights` (`bookId`, `chapterNumber`, `verseNumber`)"
                )
            }
        }
        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    "ALTER TABLE `ai_conversations` ADD COLUMN `ownerUid` TEXT NOT NULL DEFAULT ''"
                )
                database.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_ai_conversations_ownerUid` ON `ai_conversations` (`ownerUid`)"
                )
            }
        }
        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    "ALTER TABLE `ai_messages` ADD COLUMN `source` TEXT NOT NULL DEFAULT 'AI_GENERATED'"
                )
                database.execSQL(
                    "CREATE VIRTUAL TABLE IF NOT EXISTS `verses_fts` USING FTS4(`text` TEXT NOT NULL, `bookId` TEXT NOT NULL, `translationId` TEXT NOT NULL, tokenize=unicode61, content=`verses`)"
                )
                database.execSQL(
                    "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_verses_fts_BEFORE_UPDATE BEFORE UPDATE ON `verses` BEGIN DELETE FROM `verses_fts` WHERE `docid`=OLD.`rowid`; END"
                )
                database.execSQL(
                    "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_verses_fts_BEFORE_DELETE BEFORE DELETE ON `verses` BEGIN DELETE FROM `verses_fts` WHERE `docid`=OLD.`rowid`; END"
                )
                database.execSQL(
                    "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_verses_fts_AFTER_UPDATE AFTER UPDATE ON `verses` BEGIN INSERT INTO `verses_fts`(`docid`, `text`, `bookId`, `translationId`) VALUES (NEW.`rowid`, NEW.`text`, NEW.`bookId`, NEW.`translationId`); END"
                )
                database.execSQL(
                    "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_verses_fts_AFTER_INSERT AFTER INSERT ON `verses` BEGIN INSERT INTO `verses_fts`(`docid`, `text`, `bookId`, `translationId`) VALUES (NEW.`rowid`, NEW.`text`, NEW.`bookId`, NEW.`translationId`); END"
                )
                database.execSQL(
                    "INSERT INTO `verses_fts`(`verses_fts`) VALUES('rebuild')"
                )
            }
        }

        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    "CREATE TABLE IF NOT EXISTS `story_conversations` (`id` TEXT NOT NULL, `ownerUid` TEXT NOT NULL DEFAULT '', `title` TEXT NOT NULL, `language` TEXT NOT NULL, `narratorCount` INTEGER NOT NULL, `activeStoryId` TEXT, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))"
                )
                database.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_story_conversations_ownerUid` ON `story_conversations` (`ownerUid`)"
                )
                database.execSQL(
                    "CREATE TABLE IF NOT EXISTS `story_chat_messages` (`id` TEXT NOT NULL, `conversationId` TEXT NOT NULL, `role` TEXT NOT NULL, `text` TEXT NOT NULL, `storyId` TEXT, `illustrationAsset` TEXT, `format` TEXT NOT NULL, `language` TEXT NOT NULL, `narratorCount` INTEGER, `isUnlocked` INTEGER NOT NULL, `sourceLabel` TEXT NOT NULL, `clarificationIdsJson` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))"
                )
                database.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_story_chat_messages_conversationId` ON `story_chat_messages` (`conversationId`)"
                )
            }
        }

        return Room.databaseBuilder(
            context,
            BibleVaultDatabase::class.java,
            "biblevault_db"
        )
        .addMigrations(MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9)
        .fallbackToDestructiveMigrationFrom(1, 2, 3)
        .build()
    }

    @Provides
    @Singleton
    fun provideBibleDao(database: BibleVaultDatabase): BibleDao {
        return database.bibleDao()
    }

    @Provides
    @Singleton
    fun provideAiDao(database: BibleVaultDatabase): AiDao {
        return database.aiDao()
    }

    @Provides
    @Singleton
    fun provideStoryChatDao(database: BibleVaultDatabase): StoryChatDao {
        return database.storyChatDao()
    }

    @Provides
    @Singleton
    fun provideBookmarkDao(database: BibleVaultDatabase): BookmarkDao {
        return database.bookmarkDao()
    }

    @Provides
    @Singleton
    fun provideNoteDao(database: BibleVaultDatabase): NoteDao {
        return database.noteDao()
    }

    @Provides
    @Singleton
    fun provideHighlightDao(database: BibleVaultDatabase): HighlightDao {
        return database.highlightDao()
    }

    @Provides
    @Singleton
    fun provideGson(): com.google.gson.Gson {
        return com.google.gson.Gson()
    }
}
