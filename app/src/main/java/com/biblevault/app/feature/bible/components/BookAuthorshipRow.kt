package com.biblevault.app.feature.bible.components

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

data class BookAuthorshipInfo(
    val author: String? = null,
    val date: String? = null
)

object BookAuthorshipProvider {
    private val booksMap: Map<String, BookAuthorshipInfo> = mapOf(
        // Old Testament
        "GEN" to BookAuthorshipInfo("Moses", "c. 1440–1400 B.C."),
        "EXO" to BookAuthorshipInfo("Moses", "c. 1440–1400 B.C."),
        "LEV" to BookAuthorshipInfo("Moses", "c. 1440–1400 B.C."),
        "NUM" to BookAuthorshipInfo("Moses", "c. 1440–1400 B.C."),
        "DEU" to BookAuthorshipInfo("Moses", "c. 1405 B.C."),
        "JOS" to BookAuthorshipInfo("Traditional attribution: Joshua", "c. 1400–1370 B.C."),
        "JDG" to BookAuthorshipInfo("Traditional attribution: Samuel", "c. 1050–1000 B.C."),
        "RUT" to BookAuthorshipInfo("Traditional attribution: Samuel", "c. 1050–500 B.C."),
        "1SA" to BookAuthorshipInfo("Traditional attribution: Samuel, Nathan & Gad", "c. 930–722 B.C."),
        "2SA" to BookAuthorshipInfo("Traditional attribution: Nathan & Gad", "c. 930–722 B.C."),
        "1KI" to BookAuthorshipInfo("Traditional attribution: Jeremiah", "c. 560–538 B.C."),
        "2KI" to BookAuthorshipInfo("Traditional attribution: Jeremiah", "c. 560–538 B.C."),
        "1CH" to BookAuthorshipInfo("Traditional attribution: Ezra", "c. 450–430 B.C."),
        "2CH" to BookAuthorshipInfo("Traditional attribution: Ezra", "c. 450–430 B.C."),
        "EZR" to BookAuthorshipInfo("Ezra", "c. 450–400 B.C."),
        "NEH" to BookAuthorshipInfo("Nehemiah", "c. 445–420 B.C."),
        "EST" to BookAuthorshipInfo("Unknown", "c. 460–350 B.C."),
        "JOB" to BookAuthorshipInfo("Unknown", "c. 2000–1000 B.C."),
        "PSA" to BookAuthorshipInfo("David & various authors", "c. 1410–430 B.C."),
        "PRO" to BookAuthorshipInfo("Solomon & various authors", "c. 970–700 B.C."),
        "ECC" to BookAuthorshipInfo("Solomon", "c. 935 B.C."),
        "SNG" to BookAuthorshipInfo("Solomon", "c. 965 B.C."),
        "ISA" to BookAuthorshipInfo("Isaiah", "c. 740–680 B.C."),
        "JER" to BookAuthorshipInfo("Jeremiah", "c. 627–580 B.C."),
        "LAM" to BookAuthorshipInfo("Jeremiah", "c. 586 B.C."),
        "EZK" to BookAuthorshipInfo("Ezekiel", "c. 593–565 B.C."),
        "DAN" to BookAuthorshipInfo("Daniel", "c. 536–530 B.C."),
        "HOS" to BookAuthorshipInfo("Hosea", "c. 755–715 B.C."),
        "JOE" to BookAuthorshipInfo("Joel", "c. 835–796 B.C."),
        "AMO" to BookAuthorshipInfo("Amos", "c. 760–750 B.C."),
        "OBA" to BookAuthorshipInfo("Obadiah", "c. 845–586 B.C."),
        "JON" to BookAuthorshipInfo("Jonah", "c. 785–760 B.C."),
        "MIC" to BookAuthorshipInfo("Micah", "c. 735–700 B.C."),
        "NAH" to BookAuthorshipInfo("Nahum", "c. 663–612 B.C."),
        "HAB" to BookAuthorshipInfo("Habakkuk", "c. 612–589 B.C."),
        "ZEP" to BookAuthorshipInfo("Zephaniah", "c. 640–621 B.C."),
        "HAG" to BookAuthorshipInfo("Haggai", "c. 520 B.C."),
        "ZEC" to BookAuthorshipInfo("Zechariah", "c. 520–480 B.C."),
        "MAL" to BookAuthorshipInfo("Malachi", "c. 430 B.C."),

        // New Testament
        "MAT" to BookAuthorshipInfo("Traditional attribution: Matthew", "c. A.D. 60–70"),
        "MRK" to BookAuthorshipInfo("Traditional attribution: Mark", "c. A.D. 55–65"),
        "LUK" to BookAuthorshipInfo("Luke", "c. A.D. 60–62"),
        "JHN" to BookAuthorshipInfo("John", "c. A.D. 85–95"),
        "ACT" to BookAuthorshipInfo("Luke", "c. A.D. 62–64"),
        "ROM" to BookAuthorshipInfo("Paul", "c. A.D. 57"),
        "1CO" to BookAuthorshipInfo("Paul", "c. A.D. 55"),
        "2CO" to BookAuthorshipInfo("Paul", "c. A.D. 55–56"),
        "GAL" to BookAuthorshipInfo("Paul", "c. A.D. 48–55"),
        "EPH" to BookAuthorshipInfo("Paul", "c. A.D. 60–62"),
        "PHP" to BookAuthorshipInfo("Paul", "c. A.D. 61–62"),
        "COL" to BookAuthorshipInfo("Paul", "c. A.D. 60–62"),
        "1TH" to BookAuthorshipInfo("Paul", "c. A.D. 51"),
        "2TH" to BookAuthorshipInfo("Paul", "c. A.D. 51–52"),
        "1TI" to BookAuthorshipInfo("Paul", "c. A.D. 62–64"),
        "2TI" to BookAuthorshipInfo("Paul", "c. A.D. 66–67"),
        "TIT" to BookAuthorshipInfo("Paul", "c. A.D. 63–65"),
        "PHM" to BookAuthorshipInfo("Paul", "c. A.D. 60–62"),
        "HEB" to BookAuthorshipInfo("Unknown", "c. A.D. 64–69"),
        "JAS" to BookAuthorshipInfo("James", "c. A.D. 45–48"),
        "1PE" to BookAuthorshipInfo("Peter", "c. A.D. 62–64"),
        "2PE" to BookAuthorshipInfo("Peter", "c. A.D. 66–68"),
        "1JN" to BookAuthorshipInfo("John", "c. A.D. 85–95"),
        "2JN" to BookAuthorshipInfo("John", "c. A.D. 85–95"),
        "3JN" to BookAuthorshipInfo("John", "c. A.D. 85–95"),
        "JUD" to BookAuthorshipInfo("Jude", "c. A.D. 65–75"),
        "REV" to BookAuthorshipInfo("John", "c. A.D. 95–96")
    )

    private val aliasMap: Map<String, String> = buildMap {
        // Full English names
        put("genesis", "GEN")
        put("exodus", "EXO")
        put("leviticus", "LEV")
        put("numbers", "NUM")
        put("deuteronomy", "DEU")
        put("joshua", "JOS")
        put("judges", "JDG")
        put("ruth", "RUT")
        put("1 samuel", "1SA")
        put("2 samuel", "2SA")
        put("1 kings", "1KI")
        put("2 kings", "2KI")
        put("1 chronicles", "1CH")
        put("2 chronicles", "2CH")
        put("ezra", "EZR")
        put("nehemiah", "NEH")
        put("esther", "EST")
        put("job", "JOB")
        put("psalms", "PSA")
        put("psalm", "PSA")
        put("proverbs", "PRO")
        put("ecclesiastes", "ECC")
        put("song of solomon", "SNG")
        put("song of songs", "SNG")
        put("isaiah", "ISA")
        put("jeremiah", "JER")
        put("lamentations", "LAM")
        put("ezekiel", "EZK")
        put("daniel", "DAN")
        put("hosea", "HOS")
        put("joel", "JOE")
        put("amos", "AMO")
        put("obadiah", "OBA")
        put("jonah", "JON")
        put("micah", "MIC")
        put("nahum", "NAH")
        put("habakkuk", "HAB")
        put("zephaniah", "ZEP")
        put("haggai", "HAG")
        put("zechariah", "ZEC")
        put("malachi", "MAL")
        put("matthew", "MAT")
        put("mark", "MRK")
        put("luke", "LUK")
        put("john", "JHN")
        put("acts", "ACT")
        put("romans", "ROM")
        put("1 corinthians", "1CO")
        put("2 corinthians", "2CO")
        put("galatians", "GAL")
        put("ephesians", "EPH")
        put("philippians", "PHP")
        put("colossians", "COL")
        put("1 thessalonians", "1TH")
        put("2 thessalonians", "2TH")
        put("1 timothy", "1TI")
        put("2 timothy", "2TI")
        put("titus", "TIT")
        put("philemon", "PHM")
        put("hebrews", "HEB")
        put("james", "JAS")
        put("1 peter", "1PE")
        put("2 peter", "2PE")
        put("1 john", "1JN")
        put("2 john", "2JN")
        put("3 john", "3JN")
        put("jude", "JUD")
        put("revelation", "REV")

        // 2-letter / common abbreviations used in dataset
        put("gn", "GEN")
        put("ex", "EXO")
        put("lv", "LEV")
        put("nm", "NUM")
        put("dt", "DEU")
        put("js", "JOS")
        put("jud", "JDG")
        put("rt", "RUT")
        put("1s", "1SA")
        put("2s", "2SA")
        put("1k", "1KI")
        put("2k", "2KI")
        put("1ch", "1CH")
        put("2ch", "2CH")
        put("ez", "EZR")
        put("ne", "NEH")
        put("es", "EST")
        put("ps", "PSA")
        put("pr", "PRO")
        put("ec", "ECC")
        put("so", "SNG")
        put("is", "ISA")
        put("jr", "JER")
        put("lm", "LAM")
        put("ezk", "EZK")
        put("dn", "DAN")
        put("ho", "HOS")
        put("jl", "JOE")
        put("am", "AMO")
        put("ob", "OBA")
        put("jn", "JON")
        put("mi", "MIC")
        put("na", "NAH")
        put("hb", "HAB")
        put("zp", "ZEP")
        put("hg", "HAG")
        put("zc", "ZEC")
        put("ml", "MAL")
        put("mt", "MAT")
        put("mk", "MRK")
        put("lk", "LUK")
        put("jo", "JHN")
        put("act", "ACT")
        put("rm", "ROM")
        put("1co", "1CO")
        put("2co", "2CO")
        put("gl", "GAL")
        put("ep", "EPH")
        put("ph", "PHP")
        put("cl", "COL")
        put("1th", "1TH")
        put("2th", "2TH")
        put("1ti", "1TI")
        put("2ti", "2TI")
        put("ti", "TIT")
        put("phm", "PHM")
        put("heb", "HEB")
        put("jm", "JAS")
        put("1pe", "1PE")
        put("2pe", "2PE")
        put("1jn", "1JN")
        put("2jn", "2JN")
        put("3jn", "3JN")
        put("jd", "JUD")
        put("re", "REV")

        // Telugu book names
        put("ఆదికాండము", "GEN")
        put("నిర్గమకాండము", "EXO")
        put("లేవీయకాండము", "LEV")
        put("సంఖ్యాకాండము", "NUM")
        put("ద్వితీయోపదేశకాండము", "DEU")
        put("ద్వితీయోపదేశకాండమ", "DEU")
        put("యెహోషువ", "JOS")
        put("యెహొషువ", "JOS")
        put("న్యాయాధిపతులు", "JDG")
        put("రూతు", "RUT")
        put("1 సమూయేలు", "1SA")
        put("సమూయేలు మొదటి గ్రంథము", "1SA")
        put("2 సమూయేలు", "2SA")
        put("సమూయేలు రెండవ గ్రంథము", "2SA")
        put("1 రాజులు", "1KI")
        put("రాజులు మొదటి గ్రంథము", "1KI")
        put("2 రాజులు", "2KI")
        put("రాజులు రెండవ గ్రంథము", "2KI")
        put("1 దినవృత్తాంతములు", "1CH")
        put("దినవృత్తాంతములు మొదటి గ్రంథము", "1CH")
        put("2 దినవృత్తాంతములు", "2CH")
        put("దినవృత్తాంతములు రెండవ గ్రంథము", "2CH")
        put("ఎజ్రా", "EZR")
        put("నెహెమ్యా", "NEH")
        put("ఎస్తేరు", "EST")
        put("యోబు", "JOB")
        put("కీర్తనలు", "PSA")
        put("సామెతలు", "PRO")
        put("ప్రసంగి", "ECC")
        put("పరమగీతము", "SNG")
        put("యెషయా", "ISA")
        put("యిర్మీయా", "JER")
        put("విలాపవాక్యములు", "LAM")
        put("యెహెజ్కేలు", "EZK")
        put("దానియేలు", "DAN")
        put("హోషేయ", "HOS")
        put("యోవేలు", "JOE")
        put("ఆమోసు", "AMO")
        put("ఓబద్యా", "OBA")
        put("యోనా", "JON")
        put("మీకా", "MIC")
        put("నహూము", "NAH")
        put("హబక్కూకు", "HAB")
        put("జెఫన్యా", "ZEP")
        put("హగ్గయి", "HAG")
        put("జెకర్యా", "ZEC")
        put("మలాకీ", "MAL")
        put("మత్తయి", "MAT")
        put("మార్కు", "MRK")
        put("లూకా", "LUK")
        put("యోహాను", "JHN")
        put("అపొస్తలుల కార్యములు", "ACT")
        put("రోమీయులకు", "ROM")
        put("1 కొరింథీయులకు", "1CO")
        put("2 కొరింథీయులకు", "2CO")
        put("గలతీయులకు", "GAL")
        put("ఎఫెసీయులకు", "EPH")
        put("ఫిలిప్పీయులకు", "PHP")
        put("కొలొస్సయులకు", "COL")
        put("1 థెస్సలొనీకయులకు", "1TH")
        put("2 థెస్సలొనీకయులకు", "2TH")
        put("1 తిమోతికి", "1TI")
        put("2 తిమోతికి", "2TI")
        put("తీతుకు", "TIT")
        put("ఫిలేమోనుకు", "PHM")
        put("హెబ్రీయులకు", "HEB")
        put("యాకోబు", "JAS")
        put("1 పేతురు", "1PE")
        put("2 పేతురు", "2PE")
        put("1 యోహాను", "1JN")
        put("2 యోహాను", "2JN")
        put("3 యోహాను", "3JN")
        put("యూదా", "JUD")
        put("ప్రకటన గ్రంథము", "REV")
    }

    fun getInfo(bookId: String?, bookName: String? = null): BookAuthorshipInfo? {
        // 1. Try resolving bookId directly
        if (!bookId.isNullOrBlank()) {
            val normalizedId = bookId.trim().uppercase()
            booksMap[normalizedId]?.let { return it }
            aliasMap[bookId.trim().lowercase()]?.let { id -> booksMap[id]?.let { return it } }
        }

        // 2. Try resolving bookName (handling bilingual strings like "Genesis (ఆదికాండము)")
        if (!bookName.isNullOrBlank()) {
            val cleanName = bookName.substringBefore('(').trim().lowercase()
            aliasMap[cleanName]?.let { id -> booksMap[id]?.let { return it } }

            val rawLower = bookName.trim().lowercase()
            aliasMap[rawLower]?.let { id -> booksMap[id]?.let { return it } }

            // Check if any alias key is contained in bookName
            for ((key, id) in aliasMap) {
                if (cleanName.contains(key) || rawLower.contains(key)) {
                    booksMap[id]?.let { return it }
                }
            }
        }

        // 3. If no matching book is found, return null (do not hardcode Genesis)
        return null
    }

    /**
     * Resolves the canonical 3-letter uppercase book ID (e.g., "GEN", "EXO") from bookId or bookName.
     */
    fun getCanonicalBookId(bookId: String?, bookName: String? = null): String {
        if (!bookId.isNullOrBlank()) {
            val normalizedId = bookId.trim().uppercase()
            if (booksMap.containsKey(normalizedId)) return normalizedId
            aliasMap[bookId.trim().lowercase()]?.let { return it }
        }

        if (!bookName.isNullOrBlank()) {
            val cleanName = bookName.substringBefore('(').trim().lowercase()
            aliasMap[cleanName]?.let { return it }

            val rawLower = bookName.trim().lowercase()
            aliasMap[rawLower]?.let { return it }

            for ((key, id) in aliasMap) {
                if (cleanName.contains(key) || rawLower.contains(key)) {
                    return id
                }
            }
        }

        return "GEN"
    }
}

/**
 * Renders book authorship and writing date in a single compact horizontal row.
 * Example: Written by: Moses | Written around: c. 1440–1400 B.C.
 * Gracefully hides author or date if unavailable, and avoids excessive vertical gaps.
 */
@Composable
fun BookAuthorshipRow(
    bookId: String?,
    bookName: String? = null,
    modifier: Modifier = Modifier
) {
    val info = BookAuthorshipProvider.getInfo(bookId, bookName) ?: return
    val hasAuthor = !info.author.isNullOrBlank()
    val hasDate = !info.date.isNullOrBlank()

    if (!hasAuthor && !hasDate) return

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            if (hasAuthor) {
                Text(
                    text = buildAnnotatedString {
                        withStyle(
                            SpanStyle(
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f)
                            )
                        ) {
                            append("Written by: ")
                        }
                        withStyle(
                            SpanStyle(
                                fontWeight = FontWeight.Normal,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        ) {
                            append(info.author)
                        }
                    },
                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp),
                    maxLines = 1
                )
            }

            if (hasAuthor && hasDate) {
                Box(
                    modifier = Modifier
                        .padding(horizontal = 10.dp)
                        .height(11.dp)
                        .width(1.dp)
                        .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                )
            }

            if (hasDate) {
                Text(
                    text = buildAnnotatedString {
                        withStyle(
                            SpanStyle(
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f)
                            )
                        ) {
                            append("Written around: ")
                        }
                        withStyle(
                            SpanStyle(
                                fontWeight = FontWeight.Normal,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        ) {
                            append(info.date)
                        }
                    },
                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp),
                    maxLines = 1
                )
            }
        }
    }
}

@androidx.compose.ui.tooling.preview.Preview(name = "Light Mode - Genesis", showBackground = true)
@Composable
private fun BookAuthorshipRowPreviewLight() {
    com.biblevault.app.core.designsystem.theme.BibleVaultTheme(
        themeMode = com.biblevault.app.core.designsystem.theme.ThemeMode.LIGHT
    ) {
        androidx.compose.material3.Surface {
            BookAuthorshipRow(bookId = "GEN")
        }
    }
}

@androidx.compose.ui.tooling.preview.Preview(name = "Dark Mode - Genesis", showBackground = true)
@Composable
private fun BookAuthorshipRowPreviewDark() {
    com.biblevault.app.core.designsystem.theme.BibleVaultTheme(
        themeMode = com.biblevault.app.core.designsystem.theme.ThemeMode.DARK
    ) {
        androidx.compose.material3.Surface {
            BookAuthorshipRow(bookId = "GEN")
        }
    }
}

@androidx.compose.ui.tooling.preview.Preview(name = "Light Mode - Hebrews (Unknown)", showBackground = true)
@Composable
private fun BookAuthorshipRowPreviewHebrews() {
    com.biblevault.app.core.designsystem.theme.BibleVaultTheme(
        themeMode = com.biblevault.app.core.designsystem.theme.ThemeMode.LIGHT
    ) {
        androidx.compose.material3.Surface {
            BookAuthorshipRow(bookId = "HEB")
        }
    }
}

@androidx.compose.ui.tooling.preview.Preview(name = "Dark Mode - 1 Samuel (Traditional)", showBackground = true)
@Composable
private fun BookAuthorshipRowPreview1Samuel() {
    com.biblevault.app.core.designsystem.theme.BibleVaultTheme(
        themeMode = com.biblevault.app.core.designsystem.theme.ThemeMode.DARK
    ) {
        androidx.compose.material3.Surface {
            BookAuthorshipRow(bookId = "1SA")
        }
    }
}
