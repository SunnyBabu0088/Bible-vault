package com.biblevault.app.feature.ask.voice

/**
 * Utility to sanitize rich Markdown AI responses into smooth, natural spoken prose
 * and chunk text intelligently for Android Text-to-Speech synthesis.
 */
object AiTextSanitizer {

    /**
     * Cleans Markdown formatting, headers, links, and decorative symbols
     * so that Android TTS reads Bible verses, theological explanations, and study
     * answers naturally without speaking raw syntax aloud.
     */
    fun cleanMarkdownForSpeech(rawMarkdown: String): String {
        if (rawMarkdown.isBlank()) return ""

        var text = rawMarkdown

        // 1. Remove fenced code blocks ```lang ... ``` and inline code `code`
        text = text.replace(Regex("```[a-zA-Z0-9_-]*\\n([\\s\\S]*?)```"), "$1")
        text = text.replace(Regex("```([\\s\\S]*?)```"), "$1")
        text = text.replace(Regex("`([^`]+)`"), "$1")

        // 2. Remove markdown images ![alt](url)
        text = text.replace(Regex("!\\[[^\\]]*\\]\\([^\\)]+\\)"), "")

        // 3. Convert markdown links [Text](url) -> Text
        text = text.replace(Regex("\\[([^\\]]+)\\]\\([^\\)]+\\)"), "$1")

        // 4. Remove custom bible/scheme urls like (bible://...) or http/https links
        text = text.replace(Regex("https?://\\S+"), "")

        // 5. Remove Markdown headers (# Header, ## Subheader, etc.)
        text = text.replace(Regex("(?m)^\\s*#{1,6}\\s*"), "")

        // 6. Remove bold, italic, and bold-italic markers: ***text***, **text**, *text*, ___text___, __text__, _text_
        text = text.replace(Regex("\\*\\*\\*(.*?)\\*\\*\\*"), "$1")
        text = text.replace(Regex("\\*\\*(.*?)\\*\\*"), "$1")
        text = text.replace(Regex("\\*(.*?)\\*"), "$1")
        text = text.replace(Regex("___(.*?)___"), "$1")
        text = text.replace(Regex("__(.*?)__"), "$1")
        text = text.replace(Regex("(?<=\\s|^)_(.*?)_(?=\\s|$|[.,!?:;])"), "$1")

        // 7. Remove strikethrough ~~text~~
        text = text.replace(Regex("~~(.*?)~~"), "$1")

        // 8. Remove blockquotes (> quote)
        text = text.replace(Regex("(?m)^\\s*>\\s?"), "")

        // 9. Remove list bullet markers (* item, - item, + item)
        text = text.replace(Regex("(?m)^\\s*[-*+]\\s+"), "")

        // 10. Remove numbered list prefixes (1. item -> item)
        text = text.replace(Regex("(?m)^\\s*\\d+\\.\\s+"), "")

        // 11. Remove markdown horizontal rules (---, ***, ___)
        text = text.replace(Regex("(?m)^\\s*[-*_]{3,}\\s*$"), "")

        // 12. Remove markdown table delimiter lines (|---|---|) and replace pipe separators with pauses
        text = text.replace(Regex("(?m)^\\s*\\|?[\\s-:]+\\|[\\s-:|]*$"), "")
        text = text.replace("|", ", ")

        // 13. Remove decorative unicode glyphs that TTS might speak as symbols
        // (e.g. ✦, ★, ☆, •, ●, ■, ◆, ▶, ◀, etc.)
        text = text.replace(Regex("[✦★☆•●■◆▶◀▪▫]"), "")

        // 14. Remove brackets [ ] { }
        text = text.replace(Regex("[\\[\\]{}]"), "")

        // 15. Clean HTML tags if present (<b>, </i>, <br/>, etc.)
        text = text.replace(Regex("<[^>]+>"), " ")

        // 16. Normalize paragraph and line breaks:
        // Ensure each distinct line ends with appropriate punctuation so sentences don't collide.
        val lines = text.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        val sb = StringBuilder()
        for (line in lines) {
            sb.append(line)
            val lastChar = line.last()
            // Check standard punctuation and Indic danda (।)
            if (lastChar !in listOf('.', '!', '?', ':', ';', ',', '।', '…')) {
                sb.append(". ")
            } else {
                sb.append(" ")
            }
        }

        // 17. Collapse multiple spaces and trim
        return sb.toString().replace(Regex("\\s+"), " ").trim()
    }

    /**
     * Determines whether text contains Telugu Unicode characters (U+0C00 - U+0C7F).
     */
    fun isTelugu(text: String): Boolean {
        return text.any { it in '\u0C00'..'\u0C7F' }
    }

    /**
     * Splits cleaned text into natural sentences or short paragraph chunks
     * so that Android TextToSpeech never exceeds input limits and provides
     * seamless, responsive pause and resume capabilities.
     *
     * @param cleanedText The pre-sanitized text
     * @param maxChunkLength Target character limit per chunk (default 380 chars)
     */
    fun splitIntoSpeechChunks(cleanedText: String, maxChunkLength: Int = 380): List<String> {
        if (cleanedText.isBlank()) return emptyList()

        // Match sentence boundary delimiters (. ! ? । …) followed by whitespace, or newline
        val sentenceRegex = Regex("(?<=[.!?।…])\\s+|\\n+")
        val sentences = cleanedText.split(sentenceRegex)
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        if (sentences.isEmpty()) {
            return listOf(cleanedText.trim())
        }

        val chunks = mutableListOf<String>()
        val currentChunk = StringBuilder()

        for (sentence in sentences) {
            if (currentChunk.isNotEmpty() && currentChunk.length + sentence.length + 1 > maxChunkLength) {
                chunks.add(currentChunk.toString().trim())
                currentChunk.clear()
            }

            if (sentence.length > maxChunkLength) {
                // If a single sentence is abnormally long, break it by comma or clause
                val subParts = sentence.split(Regex("(?<=[,;:])\\s+"))
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }

                for (part in subParts) {
                    if (currentChunk.isNotEmpty() && currentChunk.length + part.length + 1 > maxChunkLength) {
                        chunks.add(currentChunk.toString().trim())
                        currentChunk.clear()
                    }
                    if (currentChunk.isNotEmpty()) currentChunk.append(" ")
                    currentChunk.append(part)
                }
            } else {
                if (currentChunk.isNotEmpty()) {
                    currentChunk.append(" ")
                }
                currentChunk.append(sentence)
            }
        }

        if (currentChunk.isNotEmpty()) {
            chunks.add(currentChunk.toString().trim())
        }

        return chunks
    }
}

