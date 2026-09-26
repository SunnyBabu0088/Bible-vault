package com.biblevault.app.di

import android.content.Context
import androidx.room.Room
import com.biblevault.app.data.local.BibleVaultDatabase
import com.biblevault.app.data.local.dao.AiDao
import com.biblevault.app.data.local.dao.BibleDao
import com.biblevault.app.data.local.dao.BookmarkDao
import com.biblevault.app.data.local.dao.HighlightDao
import com.biblevault.app.data.local.dao.NoteDao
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

        return Room.databaseBuilder(
            context,
            BibleVaultDatabase::class.java,
            "biblevault_db"
        )
        .addMigrations(MIGRATION_4_5, MIGRATION_5_6)
        .fallbackToDestructiveMigration()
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
