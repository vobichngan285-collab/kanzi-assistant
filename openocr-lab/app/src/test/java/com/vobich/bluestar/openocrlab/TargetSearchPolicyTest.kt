package com.vobich.bluestar.openocrlab

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TargetSearchPolicyTest {
    @Test fun matchesChineseAcrossSpacesAndPunctuation() {
        assertTrue(TargetSearchPolicy.matches("附近：蜜雪 冰城 招牌", "蜜雪冰城"))
    }

    @Test fun matchesEnglishWithoutCaseSensitivity() {
        assertTrue(TargetSearchPolicy.matches("LUCKIN COFFEE", "Luckin Coffee"))
    }

    @Test fun rejectsDifferentCharacters() {
        assertFalse(TargetSearchPolicy.matches("冰雪冰城", "蜜雪冰城"))
    }

    @Test fun blankTargetNeverMatches() {
        assertFalse(TargetSearchPolicy.matches("蜜雪冰城", "   "))
    }
}
