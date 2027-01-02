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

        // 1. Normalize line endings & Unicode NFC for accurate Telugu combining marks
        var text = java.text.Normalizer.normalize(rawMarkdown, java.text.Normalizer.Form.NFC)
            .replace("\r\n", "\n")
            .replace("\r", "\n")
        val hasTelugu = isTelugu(text)

        // 2. Remove multi-line fenced code blocks ```lang ... ``` and inline bold/italic spans across lines
        val dotAll = setOf(RegexOption.DOT_MATCHES_ALL)
        text = text.replace(Regex("```[a-zA-Z0-9_-]*\\n([\\s\\S]*?)```"), "$1")
        text = text.replace(Regex("```([\\s\\S]*?)```"), "$1")
        text = text.replace(Regex("\\*\\*\\*(.*?)\\*\\*\\*", dotAll), "$1")
        text = text.replace(Regex("\\*\\*(.*?)\\*\\*", dotAll), "$1")
        text = text.replace(Regex("___(.*?)___", dotAll), "$1")
        text = text.replace(Regex("__(.*?)__", dotAll), "$1")
        text = text.replace(Regex("~~(.*?)~~", dotAll), "$1")

        // 3. Clean each line while preserving paragraph boundaries for natural TTS pauses
        val lines = text.lines()
            .map { line -> cleanSingleLineForSpeech(line, hasTelugu) }
            .filter { it.isNotEmpty() }

        val sb = StringBuilder()
        for (line in lines) {
            sb.append(line)
            val lastChar = line.last()
            if (lastChar !in listOf('.', '!', '?', ':', ';', ',', '।', '…')) {
                sb.append(". ")
            } else {
                sb.append(" ")
            }
        }

        // 4. Collapse multiple spaces and stray punctuation
        return sb.toString()
            .replace(Regex("\\s+([.,!?;:])"), "$1")
            .replace(Regex("\\.{2,}"), ".")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun cleanSingleLineForSpeech(rawLine: String, hasTelugu: Boolean): String {
        var line = rawLine.trim()
        if (line.isEmpty()) return ""
        if (Regex("^[-*_]{3,}$").matches(line)) return ""
        if (Regex("^\\|?[\\s-:]+\\|[\\s-:|]*$").matches(line)) return ""
        line = line.replace(Regex("!\\[[^\\]]*\\]\\([^\\)]+\\)"), "")
        line = line.replace(Regex("\\[([^\\]]+)\\]\\([^\\)]+\\)"), "$1")
        line = line.replace(Regex("https?://\\S+"), "")
        line = line.replace(Regex("^#{1,6}\\s*"), "").replace(Regex("\\s+#+$"), "")
        line = line.replace(Regex("^>+\\s?"), "")
        line = line.replace(Regex("^[-*+•▪▫▸►]+\\s+"), "")
        line = line.replace(Regex("^\\d+[.)]\\s+"), "")
        line = line.replace(Regex("```[a-zA-Z0-9_-]*"), "")
        line = line.replace(Regex("`([^`]*)`"), "$1")
        line = line.replace(Regex("\\*\\*\\*(.*?)\\*\\*\\*"), "$1")
        line = line.replace(Regex("\\*\\*(.*?)\\*\\*"), "$1")
        line = line.replace(Regex("\\*(.*?)\\*"), "$1")
        line = line.replace(Regex("___(.*?)___"), "$1")
        line = line.replace(Regex("__(.*?)__"), "$1")
        line = line.replace(Regex("(?<![\\p{L}\\p{N}])_([^_]+)_(?![\\p{L}\\p{N}])"), "$1")
        line = line.replace(Regex("~~(.*?)~~"), "$1")
        line = line.replace("|", ", ")
        line = line.replace(Regex("(\\d+:\\d+)\\s*[–—-]\\s*(\\d+)")) { m ->
            if (hasTelugu) "${m.groupValues[1]} నుండి ${m.groupValues[2]}" else "${m.groupValues[1]} to ${m.groupValues[2]}"
        }
        line = line.replace(Regex("[✦★☆•●■◆▶◀▪▫▸►→←↔⇒⇐✨📖🙏✝💡❤⭐🔥🕊️🔗📌]"), "")
        line = line.replace(Regex("[*#`~^\\[\\]{}]"), "")
        line = line.replace(Regex("(?<!\\w)_+|_+(?!\\w)"), "")
        line = line.replace(Regex("<[^>]+>"), " ")
        return line.replace(Regex("\\s+"), " ").trim()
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

