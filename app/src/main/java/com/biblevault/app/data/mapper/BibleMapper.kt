package com.biblevault.app.data.mapper

import com.biblevault.app.data.local.entity.*
import com.biblevault.app.domain.model.*

fun BookEntity.toDomain() = Book(
    id = id,
    englishName = englishName,
    teluguName = teluguName,
    testament = testament,
    order = bookOrder,
    chapterCount = chapterCount
)

fun ChapterEntity.toDomain() = Chapter(
    id = id,
    bookId = bookId,
    number = number
)

fun VerseEntity.toDomain() = Verse(
    id = id,
    bookId = bookId,
    chapterId = chapterId,
    chapterNumber = chapterNumber,
    verseNumber = verseNumber,
    text = text,
    translationId = translationId
)

fun BibleTranslationEntity.toDomain() = BibleTranslation(id, name, language, abbreviation, license)
fun CrossReferenceEntity.toDomain() = CrossReference(id, sourceVerseId, targetVerseId, type)
fun BibleThemeEntity.toDomain() = BibleTheme(id, name, description)
fun BiblePersonEntity.toDomain() = BiblePerson(id, name, description)
fun BiblePlaceEntity.toDomain() = BiblePlace(id, name, description)
fun BibleEventEntity.toDomain() = BibleEvent(id, name, description, approximateDate)
fun VerseRelationshipEntity.toDomain() = VerseRelationship(id, verseId, relatedEntityId, entityType, confidence)
