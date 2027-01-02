package com.biblevault.app.data.importer

import com.biblevault.app.data.importer.KjvVerseReferenceMigrator.VerseRef
import org.junit.Assert.assertEquals
import org.junit.Test

class KjvVerseReferenceMigratorTest {

    @Test
    fun omittedVerseChapters_shiftSubsequentVersesUpByOne() {
        assertEquals(VerseRef("MAT", 2, 15), KjvVerseReferenceMigrator.migrateLegacyKjvReference("MAT", 2, 15))
        assertEquals(VerseRef("MAT", 2, 17), KjvVerseReferenceMigrator.migrateLegacyKjvReference("MAT", 2, 16))
        assertEquals(VerseRef("MAT", 2, 23), KjvVerseReferenceMigrator.migrateLegacyKjvReference("MAT", 2, 22))

        assertEquals(VerseRef("MAT", 22, 2), KjvVerseReferenceMigrator.migrateLegacyKjvReference("MAT", 22, 1))
        assertEquals(VerseRef("MAT", 22, 46), KjvVerseReferenceMigrator.migrateLegacyKjvReference("MAT", 22, 45))

        assertEquals(VerseRef("MAT", 26, 37), KjvVerseReferenceMigrator.migrateLegacyKjvReference("MAT", 26, 37))
        assertEquals(VerseRef("MAT", 26, 39), KjvVerseReferenceMigrator.migrateLegacyKjvReference("MAT", 26, 38))
        assertEquals(VerseRef("MAT", 26, 75), KjvVerseReferenceMigrator.migrateLegacyKjvReference("MAT", 26, 74))

        assertEquals(VerseRef("MRK", 4, 39), KjvVerseReferenceMigrator.migrateLegacyKjvReference("MRK", 4, 39))
        assertEquals(VerseRef("MRK", 4, 41), KjvVerseReferenceMigrator.migrateLegacyKjvReference("MRK", 4, 40))

        assertEquals(VerseRef("MRK", 7, 10), KjvVerseReferenceMigrator.migrateLegacyKjvReference("MRK", 7, 10))
        assertEquals(VerseRef("MRK", 7, 12), KjvVerseReferenceMigrator.migrateLegacyKjvReference("MRK", 7, 11))
        assertEquals(VerseRef("MRK", 7, 37), KjvVerseReferenceMigrator.migrateLegacyKjvReference("MRK", 7, 36))

        assertEquals(VerseRef("MRK", 8, 7), KjvVerseReferenceMigrator.migrateLegacyKjvReference("MRK", 8, 7))
        assertEquals(VerseRef("MRK", 8, 9), KjvVerseReferenceMigrator.migrateLegacyKjvReference("MRK", 8, 8))
        assertEquals(VerseRef("MRK", 8, 38), KjvVerseReferenceMigrator.migrateLegacyKjvReference("MRK", 8, 37))
    }

    @Test
    fun splitVerseChapters_mergeExtraVersesBackToStandardReferences() {
        assertEquals(VerseRef("1SA", 20, 42), KjvVerseReferenceMigrator.migrateLegacyKjvReference("1SA", 20, 42))
        assertEquals(VerseRef("1SA", 20, 42), KjvVerseReferenceMigrator.migrateLegacyKjvReference("1SA", 20, 43))

        assertEquals(VerseRef("1KI", 22, 53), KjvVerseReferenceMigrator.migrateLegacyKjvReference("1KI", 22, 53))
        assertEquals(VerseRef("1KI", 22, 53), KjvVerseReferenceMigrator.migrateLegacyKjvReference("1KI", 22, 54))

        assertEquals(VerseRef("3JN", 1, 14), KjvVerseReferenceMigrator.migrateLegacyKjvReference("3JN", 1, 14))
        assertEquals(VerseRef("3JN", 1, 14), KjvVerseReferenceMigrator.migrateLegacyKjvReference("3JN", 1, 15))

        assertEquals(VerseRef("REV", 12, 17), KjvVerseReferenceMigrator.migrateLegacyKjvReference("REV", 12, 17))
        assertEquals(VerseRef("REV", 13, 1), KjvVerseReferenceMigrator.migrateLegacyKjvReference("REV", 12, 18))
    }

    @Test
    fun unaffectedBooksAndChapters_remainUnchanged() {
        assertEquals(VerseRef("GEN", 1, 1), KjvVerseReferenceMigrator.migrateLegacyKjvReference("GEN", 1, 1))
        assertEquals(VerseRef("JHN", 3, 16), KjvVerseReferenceMigrator.migrateLegacyKjvReference("JHN", 3, 16))
        assertEquals(VerseRef("PSA", 23, 1), KjvVerseReferenceMigrator.migrateLegacyKjvReference("PSA", 23, 1))
        assertEquals(VerseRef("ROM", 8, 28), KjvVerseReferenceMigrator.migrateLegacyKjvReference("ROM", 8, 28))
    }
}
