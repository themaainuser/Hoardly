package com.qualityhoarder.analysis

import org.junit.Assert.assertEquals
import org.junit.Test

class StyleGuardTest {
    @Test fun spacedEmDashBecomesAComma() =
        assertEquals("The hook lands, then it cuts.", StyleGuard.clean("The hook lands — then it cuts."))

    @Test fun unspacedEmDashBecomesAComma() =
        assertEquals("fast, then slow", StyleGuard.clean("fast—then slow"))

    @Test fun aCommaBeforeTheDashIsNotDoubled() =
        assertEquals("fast, then slow", StyleGuard.clean("fast, — then slow"))

    @Test fun anEmDashAtTheEndOfALineLeavesNoTrailingSpace() =
        assertEquals("Wait for it,\nthen the drop", StyleGuard.clean("Wait for it —\nthen the drop"))

    @Test fun anEmDashBulletBecomesAHyphenBullet() =
        assertEquals("<b>Why it works</b>\n- the hook\n- the beat", StyleGuard.clean("<b>Why it works</b>\n— the hook\n  — the beat"))

    @Test fun aSpacedEnDashUsedAsADashBecomesAComma() =
        assertEquals("one shot, no cuts", StyleGuard.clean("one shot – no cuts"))

    @Test fun anEnDashInARangeStays() =
        assertEquals("quote 2–3 comments", StyleGuard.clean("quote 2–3 comments"))

    @Test fun emojisAreLeftAlone() =
        assertEquals("@a_user: the cut 😮🔥", StyleGuard.clean("@a_user: the cut 😮🔥"))

    @Test fun cleanTextIsUnchanged() {
        val s = "<b>What happens</b>\nA cat jumps, lands, and stares.\n- one\n- two"
        assertEquals(s, StyleGuard.clean(s))
    }
}
