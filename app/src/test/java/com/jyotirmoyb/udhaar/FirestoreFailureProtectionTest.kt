package com.jyotirmoyb.udhaar

import com.jyotirmoyb.udhaar.sync.FirestoreSyncTransport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FirestoreFailureProtectionTest {

    @Test
    fun clampUtf8Bytes_preservesShortAsciiAndUnicodeStrings() {
        val ascii = "Udhaar payment note #42"
        assertEquals(ascii, FirestoreSyncTransport.clampUtf8Bytes(ascii, 100))

        val hindi = "दुकान का हिसाब"
        assertEquals(hindi, FirestoreSyncTransport.clampUtf8Bytes(hindi, 100))
    }

    @Test
    fun clampUtf8Bytes_neverExceedsByteBudgetForRegionalScripts() {
        // Devanagari chars are 3 UTF-8 bytes each; 400 chars = 1200 bytes > 1000 byte rule cap
        val longHindi = "उ".repeat(400)
        val clamped = FirestoreSyncTransport.clampUtf8Bytes(longHindi, 1000)
        val utf8Size = clamped.toByteArray(Charsets.UTF_8).size
        assertTrue("Expected <= 1000 UTF-8 bytes, got $utf8Size", utf8Size <= 1000)
        assertEquals(333, clamped.length)
        assertEquals(999, utf8Size)
    }

    @Test
    fun clampUtf8Bytes_neverSplitsSurrogatePairs() {
        // 4-byte emoji surrogate pairs
        val emojis = "💰".repeat(10)
        val clamped = FirestoreSyncTransport.clampUtf8Bytes(emojis, 10)
        val utf8Size = clamped.toByteArray(Charsets.UTF_8).size
        assertEquals(8, utf8Size)
        assertEquals("💰💰", clamped)
    }

    @Test
    fun clampUtf8Bytes_handlesZeroOrEmpty() {
        assertEquals("", FirestoreSyncTransport.clampUtf8Bytes("", 10))
        assertEquals("", FirestoreSyncTransport.clampUtf8Bytes("abc", 0))
    }
}
