package com.qualityhoarder.analysis

import org.junit.Assert.assertEquals
import org.junit.Test

class AnalysisJobTest {
    @Test fun anAnalyzeJobSurvivesTheRoundTrip() {
        val job = AnalysisJob.Analyze("save-1", "my idea, with \"quotes\"\nand a line", 500L)
        assertEquals(job, AnalysisJobCodec.decode(AnalysisJobCodec.encode(job)))
        val noIdea = AnalysisJob.Analyze("save-1", null, 501L)
        assertEquals(noIdea, AnalysisJobCodec.decode(AnalysisJobCodec.encode(noIdea)))
    }

    @Test fun aRefineJobSurvivesTheRoundTripEvenWhenLong() {
        val long = "🔍 " + "उदाहरण ".repeat(700)          // well past WorkManager's 10 KB Data limit
        val job = AnalysisJob.Refine(null, long, "shorter", 600L)
        assertEquals(job, AnalysisJobCodec.decode(AnalysisJobCodec.encode(job)))
    }

    @Test fun theKindIsNamedInTheJson() {
        assertEquals(true, AnalysisJobCodec.encode(AnalysisJob.Analyze("s", null, 1L)).contains("\"analyze\""))
        assertEquals(true, AnalysisJobCodec.encode(AnalysisJob.Refine("s", "t", "i", 1L)).contains("\"refine\""))
    }
}
