package com.biblevault.app.data.seeder

import com.biblevault.app.data.importer.BibleDataImporter
import javax.inject.Inject

class DatabaseSeeder @Inject constructor(
    private val bibleDataImporter: BibleDataImporter
) {
    suspend fun seedDatabaseIfEmpty() {
        bibleDataImporter.importKjvDataset()
        bibleDataImporter.importTeluguDataset()
    }
}
