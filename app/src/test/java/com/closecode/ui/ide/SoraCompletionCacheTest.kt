package com.closecode.ui.ide

import com.closecode.lang.AndroidApiIndex
import com.closecode.lang.KotlinAnalyzer
import com.closecode.ui.model.FileKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SoraCompletionCacheTest {
    private val source = "val value = 1\nval v"

    @Test
    fun aMatchingCachedAnalysisProducesTheSameModelsAsAFreshOne() {
        val analysis = KotlinAnalyzer.analyze(source, AndroidApiIndex.EMPTY)
        val cached = models(analysis, analyzeIfMissing = false)
        val fresh = models(null, analyzeIfMissing = true)

        assertEquals(fresh, cached)
    }

    @Test
    fun aStaleCachedAnalysisIsNotUsed() {
        val stale = KotlinAnalyzer.analyze("val other = 1\n", AndroidApiIndex.EMPTY)
        val models = models(stale, analyzeIfMissing = false)

        assertTrue(models.isEmpty())
    }

    private fun models(
        analysis: com.closecode.lang.KotlinFileAnalysis?,
        analyzeIfMissing: Boolean,
    ) = soraCompletionModels(
        source = source,
        offset = source.length,
        language = "Kotlin",
        activeKind = FileKind.Kotlin,
        enabled = true,
        api = AndroidApiIndex.EMPTY,
        projectSymbols = emptySet(),
        analysis = analysis,
        analyzeIfMissing = analyzeIfMissing,
    )
}
