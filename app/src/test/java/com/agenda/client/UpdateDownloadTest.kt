package com.agenda.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateDownloadTest {

    private val bytes = "hello apk".toByteArray()
    private val hash = ApkVerifier.sha256Hex(bytes)

    @Test
    fun sha256HexIsLowercase64Chars() {
        assertEquals(64, hash.length)
        assertEquals(hash.lowercase(), hash)
        // эталон: SHA-256 пустой строки
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", ApkVerifier.sha256Hex(ByteArray(0)))
    }

    @Test
    fun matchingHashAndSizePass() {
        assertEquals(ApkCheck.Ok, ApkVerifier.check(hash, bytes.size.toLong(), hash, bytes.size.toLong()))
    }

    @Test
    fun hashComparisonIgnoresCasePrefixAndSpaces() {
        assertEquals(ApkCheck.Ok, ApkVerifier.check("  " + hash.uppercase() + "\n", 0, hash, 9))
        assertEquals(ApkCheck.Ok, ApkVerifier.check("sha256:$hash", 0, hash, 9))
    }

    @Test
    fun differentHashFails() {
        val other = ApkVerifier.sha256Hex("tampered".toByteArray())

        assertEquals(ApkCheck.WrongHash, ApkVerifier.check(hash, 9, other, 9))
    }

    @Test
    fun wrongSizeFailsEvenWithAMatchingHash() {
        assertEquals(ApkCheck.WrongSize(100, 99), ApkVerifier.check(hash, 100, hash, 99))
    }

    @Test
    fun sizeIsCheckedOnlyWhenLatestJsonGivesIt() {
        assertEquals(ApkCheck.Ok, ApkVerifier.check(hash, 0, hash, 123456))
    }

    @Test
    fun anEmptyExpectedHashNeverMatches() {
        assertEquals(ApkCheck.WrongHash, ApkVerifier.check("", 0, hash, 9))
    }

    @Test
    fun validHashNeeds64HexChars() {
        assertTrue(ApkVerifier.isValidHash(hash))
        assertTrue(ApkVerifier.isValidHash("SHA256:" + hash.uppercase()))
        assertFalse(ApkVerifier.isValidHash(""))
        assertFalse(ApkVerifier.isValidHash("abc"))
        assertFalse(ApkVerifier.isValidHash(hash.dropLast(1) + "g"))
    }

    @Test
    fun fileNameHasOnlyTheVersionCode() {
        assertEquals("WatchYourGrade-1300.apk", ApkVerifier.fileName(1300))
    }

    @Test
    fun percentIsClampedAndUnknownTotalGivesNull() {
        assertEquals(0, ApkVerifier.percent(0, 200))
        assertEquals(50, ApkVerifier.percent(100, 200))
        assertEquals(100, ApkVerifier.percent(250, 200))
        assertNull(ApkVerifier.percent(100, 0))
    }

    @Test
    fun errorTextsExistOnlyForFailures() {
        assertNull(ApkVerifier.errorText(ApkCheck.Ok))
        assertTrue(ApkVerifier.errorText(ApkCheck.WrongHash)!!.contains("SHA-256"))
        assertTrue(ApkVerifier.errorText(ApkCheck.WrongSize(1, 2))!!.contains("Размер"))
    }
}
