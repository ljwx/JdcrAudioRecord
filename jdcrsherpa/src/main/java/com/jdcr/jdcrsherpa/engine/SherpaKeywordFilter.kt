package com.jdcr.jdcrsherpa.engine

internal data class FilteredSherpaKeywords(
    val text: String,
    val keptCount: Int,
    val removedCount: Int,
)

internal fun parseSherpaTokens(text: String): Set<String> {
    val tokens = LinkedHashSet<String>()
    text.lineSequence().forEachIndexed { index, rawLine ->
        val line = rawLine.trim()
        if (line.isEmpty()) return@forEachIndexed

        val separator = line.indexOfLast(Char::isWhitespace)
        require(separator > 0 && line.substring(separator + 1).trim().toIntOrNull() != null) {
            "tokens.txt 第 ${index + 1} 行格式无效: $rawLine"
        }
        val token = line.substring(0, separator).trimEnd()
        require(token.isNotEmpty()) { "tokens.txt 第 ${index + 1} 行缺少 token" }
        tokens += token
    }
    require(tokens.isNotEmpty()) { "tokens.txt 中没有可用 token" }
    return tokens
}

internal fun filterSherpaKeywords(
    text: String,
    validTokens: Set<String>,
): FilteredSherpaKeywords {
    val kept = ArrayList<String>()
    var removedCount = 0

    text.replace('/', '\n').lineSequence().forEach { rawLine ->
        val line = rawLine.trim()
        if (line.isEmpty()) return@forEach

        if (isValidKeywordLine(line, validTokens)) {
            kept += line
        } else {
            removedCount++
        }
    }

    return FilteredSherpaKeywords(
        text = kept.joinToString("\n"),
        keptCount = kept.size,
        removedCount = removedCount,
    )
}

private fun isValidKeywordLine(line: String, validTokens: Set<String>): Boolean {
    var hasToken = false
    for (field in line.split(WHITESPACE)) {
        if (field in validTokens) {
            hasToken = true
            continue
        }

        val validMetadata = when (field.firstOrNull()) {
            ':' -> field.drop(1).toFloatOrNull()?.isFinite() == true
            '#' -> field.drop(1).toFloatOrNull()?.let { it.isFinite() && it in 0f..1f } == true
            '@' -> field.length > 1
            else -> false
        }
        if (!validMetadata) return false
    }
    return hasToken
}

private val WHITESPACE = Regex("\\s+")
