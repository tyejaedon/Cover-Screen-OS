package com.tyejaedon.coverscreenos.keyboard.nlp

import org.junit.Assert.assertFalse
import org.junit.Test

class CoverKeyboardNlpIncognitoTest {

    @Test
    fun learnWord_isNoOpWhenIncognitoModeEnabled() {
        CoverKeyboardNlpManager.setIncognitoMode(true)
        try {
            val token = "xyzzysupersecretincognito"
            CoverKeyboardNlpManager.learnWord(token)
            assertFalse(CoverKeyboardNlpManager.trieDictionary.contains(token))
        } finally {
            CoverKeyboardNlpManager.setIncognitoMode(false)
        }
    }
}
