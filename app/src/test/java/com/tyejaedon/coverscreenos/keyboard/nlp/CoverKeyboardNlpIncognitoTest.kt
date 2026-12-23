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
            val candidates = CoverKeyboardNlpManager.trieDictionary.suggest(token, limit = 5)
            assertFalse(candidates.any { it.word == token })
        } finally {
            CoverKeyboardNlpManager.setIncognitoMode(false)
        }
    }
}
