package com.eastmanlabs.hamcompanion.aprs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.random.Random

class QuickFillsTest {
    @Test fun answerUsesChallengePositionsThenThreeRandom() {
        val a = aprsLinkAnswer("Login [527]:", "abcdefgh", Random(1))!!
        assertEquals("eb", a.take(2))
        assertEquals("g", a.substring(2, 3))
        assertEquals(6, a.length)
    }

    @Test fun answerFindsBareThreeDigits() {
        assertEquals("cab", aprsLinkAnswer("N0CALL 312 login", "abcdef", Random(1))!!.take(3))
    }

    @Test fun answerNullWithoutChallengeOrShortPassword() {
        assertNull(aprsLinkAnswer("Hello there", "abcdef", Random(1)))
        assertNull(aprsLinkAnswer("Login [129]:", "abcdefgh", Random(1))) // 9 > 8 chars
        assertNull(aprsLinkAnswer("Login [102]:", "abcdefgh", Random(1))) // position 0 doesn't exist
    }
}
