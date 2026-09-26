package com.biblevault.app.di

import com.biblevault.app.data.repository.OfflineBibleRepository
import com.biblevault.app.data.repository.RealAiRepositoryImpl
import com.biblevault.app.data.repository.BookmarkRepositoryImpl
import com.biblevault.app.data.repository.HighlightRepositoryImpl
import com.biblevault.app.data.repository.NoteRepositoryImpl
import com.biblevault.app.domain.repository.BibleRepository
import com.biblevault.app.domain.repository.AiRepository
import com.biblevault.app.domain.repository.BookmarkRepository
import com.biblevault.app.domain.repository.HighlightRepository
import com.biblevault.app.domain.repository.NoteRepository
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class RepositoryModule {

    @Binds
    @Singleton
    abstract fun bindBibleRepository(
        offlineBibleRepository: OfflineBibleRepository
    ): BibleRepository

    @Binds
    @Singleton
    abstract fun bindAiRepository(
        realAiRepositoryImpl: RealAiRepositoryImpl
    ): AiRepository

    @Binds
    @Singleton
    abstract fun bindBookmarkRepository(
        bookmarkRepositoryImpl: BookmarkRepositoryImpl
    ): BookmarkRepository

    @Binds
    @Singleton
    abstract fun bindNoteRepository(
        noteRepositoryImpl: NoteRepositoryImpl
    ): NoteRepository

    @Binds
    @Singleton
    abstract fun bindHighlightRepository(
        highlightRepositoryImpl: HighlightRepositoryImpl
    ): HighlightRepository
}
