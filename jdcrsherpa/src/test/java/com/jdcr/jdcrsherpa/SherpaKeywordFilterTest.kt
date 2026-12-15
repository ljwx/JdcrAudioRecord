package com.jdcr.jdcrsherpa

import com.jdcr.jdcrsherpa.engine.filterSherpaKeywords
import com.jdcr.jdcrsherpa.engine.parseSherpaTokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class SherpaKeywordFilterTest {

    private val tokens = parseSherpaTokens(
        """
        <blk> 0
        k 1
        āi 2
        x 3
        īn 4
        """.trimIndent(),
    )

    @Test
    fun removesUnknownTokensAndInvalidMetadata() {
        val result = filterSherpaKeywords(
            """
            k āi x īn :1.7 #0.25 @开心
            k invalid :1.7 #0.25 @无效
            k āi #1.5 @阈值无效
            @没有实际Token
            """.trimIndent(),
            tokens,
        )

        assertEquals("k āi x īn :1.7 #0.25 @开心", result.text)
        assertEquals(1, result.keptCount)
        assertEquals(3, result.removedCount)
    }

    @Test
    fun supportsSherpaSlashSeparatedKeywords() {
        val result = filterSherpaKeywords(
            "k āi @开/x īn @心",
            tokens,
        )

        assertEquals("k āi @开\nx īn @心", result.text)
        assertEquals(2, result.keptCount)
        assertEquals(0, result.removedCount)
    }

    @Test
    fun rejectsMalformedTokensTable() {
        assertThrows(IllegalArgumentException::class.java) {
            parseSherpaTokens("k")
        }
    }
}
