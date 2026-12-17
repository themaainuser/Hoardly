package com.qualityhoarder.core

import kotlin.math.roundToLong

/** Pure: analysis cost bookkeeping. Settings shows the running total. */
object Cost {
    /** US dollars to whole micro-dollars, rounded. A missing, negative or non-finite cost is 0. */
    fun micros(usd: Double?): Long {
        if (usd == null || !usd.isFinite() || usd <= 0.0) return 0L
        return (usd * 1_000_000).roundToLong()
    }
}

/** Adds to the running analysis cost. */
interface CostLedger {
    suspend fun add(micros: Long)
}
