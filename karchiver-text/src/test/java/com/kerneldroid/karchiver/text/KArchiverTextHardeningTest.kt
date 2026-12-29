package com.kerneldroid.karchiver.text

import com.kerneldroid.karchiver.text.api.LoadedTextDocument
import com.kerneldroid.karchiver.text.api.TextAccessMode
import com.kerneldroid.karchiver.text.api.TextDocumentSource
import com.kerneldroid.karchiver.text.api.TextSessionStore
import com.kerneldroid.karchiver.text.api.decodeText
import com.kerneldroid.karchiver.text.ui.isOwnProviderAuthority
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KArchiverTextHardeningTest {

    @Test
    fun decodeTextPreservesBomBytesWhenCharsetIsOverridden() {
        val win1251Bytes = byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 'A'.code.toByte(), 'B'.code.toByte())
        val doc = LoadedTextDocument(
            source = TextDocumentSource.LocalFile("/tmp/sample.txt", TextAccessMode.LOCAL_WRITABLE),
            bytes = win1251Bytes,
            accessMode = TextAccessMode.LOCAL_WRITABLE,
            charsetName = "UTF-16LE",
            bomLength = 2
        )
        val overridden = doc.decodeText(charsetOverride = "ISO-8859-1")
        assertEquals(4, overridden.text.length)
        assertEquals('\u00FF', overridden.text[0])
        assertEquals('\u00FE', overridden.text[1])
        assertEquals('A', overridden.text[2])
        assertEquals('B', overridden.text[3])
        assertFalse(overridden.hasUtf8Bom)

        val utf8BomBytes = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte(), 'o'.code.toByte(), 'k'.code.toByte())
        val utf8Doc = LoadedTextDocument(
            source = TextDocumentSource.LocalFile("/tmp/utf8.txt", TextAccessMode.LOCAL_WRITABLE),
            bytes = utf8BomBytes,
            accessMode = TextAccessMode.LOCAL_WRITABLE,
            charsetName = "UTF-8",
            bomLength = 3
        )
        val matching = utf8Doc.decodeText()
        assertEquals("ok", matching.text)
        assertTrue(matching.hasUtf8Bom)

        val isoOverride = utf8Doc.decodeText(charsetOverride = "ISO-8859-1")
        assertEquals(5, isoOverride.text.length)
        assertFalse(isoOverride.hasUtf8Bom)
    }

    @Test
    fun isOwnProviderAuthorityCatchesUserInfoAndPortBypass() {
        val own = "com.kerneldroid.karchiver.provider"
        assertTrue(isOwnProviderAuthority(own, own, own))
        assertTrue(isOwnProviderAuthority("0@$own", own, own))
        assertTrue(isOwnProviderAuthority("10@${own.uppercase()}", null, own))
        assertTrue(isOwnProviderAuthority("$own:443", null, own))
        assertTrue(isOwnProviderAuthority("0@$own:443", null, own))
        assertTrue(isOwnProviderAuthority("other.authority", own, own))
        assertFalse(isOwnProviderAuthority("com.example.docs", "com.example.docs", own))
        assertFalse(isOwnProviderAuthority(null, null, own))
    }

    @Test
    fun sessionStorePasswordCopyIsSynchronizedAgainstWipe() {
        val key = "hardening-sync-test"
        val secret = "s3cr3t!".toCharArray()
        val sawWiped = AtomicBoolean(false)
        val stop = AtomicBoolean(false)
        val pool = Executors.newFixedThreadPool(4)
        try {
            val writer = pool.submit {
                repeat(2_000) {
                    TextSessionStore.setPassword(key, secret)
                    if (it % 3 == 0) TextSessionStore.setPassword(key, null)
                }
                stop.set(true)
            }
            val readers = (0 until 3).map {
                pool.submit {
                    while (!stop.get()) {
                        val copy = TextSessionStore.passwordCopy(key) ?: continue
                        try {
                            if (copy.any { ch -> ch == '\u0000' } || !copy.contentEquals(secret)) {
                                sawWiped.set(true)
                            }
                        } finally {
                            copy.fill('\u0000')
                        }
                    }
                }
            }
            writer.get(15, TimeUnit.SECONDS)
            readers.forEach { it.get(15, TimeUnit.SECONDS) }
            assertFalse("passwordCopy must never observe a wiped/partial CharArray", sawWiped.get())
        } finally {
            stop.set(true)
            TextSessionStore.remove(key)
            pool.shutdownNow()
            pool.awaitTermination(5, TimeUnit.SECONDS)
        }
    }
}
