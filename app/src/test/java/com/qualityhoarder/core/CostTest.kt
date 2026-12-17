package com.qualityhoarder.core

import org.junit.Assert.assertEquals
import org.junit.Test

class CostTest {
    @Test fun dollarsBecomeMicroDollars() {
        assertEquals(420_000L, Cost.micros(0.42))
        assertEquals(1_000_000L, Cost.micros(1.0))
        assertEquals(12L, Cost.micros(0.000012))
    }

    @Test fun roundsToTheNearestMicroDollar() {
        assertEquals(1_234_568L, Cost.micros(1.2345678))
        assertEquals(0L, Cost.micros(0.0000004))
        assertEquals(1L, Cost.micros(0.0000006))
    }

    @Test fun aMissingOrNonsenseCostCountsAsZero() {
        assertEquals(0L, Cost.micros(null))
        assertEquals(0L, Cost.micros(-0.5))
        assertEquals(0L, Cost.micros(Double.NaN))
        assertEquals(0L, Cost.micros(Double.POSITIVE_INFINITY))
    }
}
