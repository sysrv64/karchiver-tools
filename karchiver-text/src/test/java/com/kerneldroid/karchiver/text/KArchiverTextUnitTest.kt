package com.kerneldroid.karchiver.text

import com.kerneldroid.karchiver.text.api.LaunchTokenStore
import com.kerneldroid.karchiver.text.api.LineEnding
import com.kerneldroid.karchiver.text.api.OwnProviderLaunchRegistry
import com.kerneldroid.karchiver.text.api.PendingArchiveAuthStore
import com.kerneldroid.karchiver.text.api.TextAccessMode
import com.kerneldroid.karchiver.text.api.TextDocumentSource
import com.kerneldroid.karchiver.text.api.TextEditorSession
import com.kerneldroid.karchiver.text.api.TextFormat
import com.kerneldroid.karchiver.text.api.TextSessionStore
import com.kerneldroid.karchiver.text.api.encodeTextWithBom
import com.kerneldroid.karchiver.text.format.JsonTools
import com.kerneldroid.karchiver.text.format.detectTextFormat
import com.kerneldroid.karchiver.text.format.extractBraceArg
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KArchiverTextUnitTest {

    @Test
    fun detectTextFormat_recognizesExpectedFormats() {
        assertEquals(TextFormat.MARKDOWN, detectTextFormat("README.md"))
        assertEquals(TextFormat.LATEX, detectTextFormat("paper.tex"))
        assertEquals(TextFormat.JSON, detectTextFormat("config.json"))
        assertEquals(TextFormat.PLAIN, detectTextFormat("events.jsonl"))
        assertEquals(TextFormat.CODE, detectTextFormat("config.json5"))
        assertEquals(TextFormat.CODE, detectTextFormat("build.gradle"))
        assertEquals(TextFormat.XML_HTML, detectTextFormat("AndroidManifest.xml"))
        assertEquals(TextFormat.YAML_INI, detectTextFormat("Cargo.toml"))
        assertEquals(TextFormat.CODE, detectTextFormat("lib.rs"))
        assertEquals(TextFormat.PLAIN, detectTextFormat("notes.txt"))
    }

    @Test
    fun textAccessMode_readOnlyFlagsMatchPolicy() {
        assertTrue(TextAccessMode.ROOT_READ_ONLY.isReadOnly)
        assertTrue(TextAccessMode.ARCHIVE_READ_ONLY.isReadOnly)
        assertTrue(TextAccessMode.SAF_READ_ONLY.isReadOnly)
        assertFalse(TextAccessMode.LOCAL_WRITABLE.isReadOnly)
        assertFalse(TextAccessMode.SHIZUKU_WRITABLE.isReadOnly)
        assertFalse(TextAccessMode.ARCHIVE_EDITABLE.isReadOnly)
    }

    @Test
    fun pendingArchiveAuthStore_takesAndWipesPassword() {
        val secret = charArrayOf('p', 'a', 's', 's', '1', '2', '3')
        val key = "archive:/tmp/test.7z::notes.txt"
        PendingArchiveAuthStore.put(key, secret)
        val taken = PendingArchiveAuthStore.take(key)
        assertArrayEquals("pass123".toCharArray(), taken)
        assertNull(PendingArchiveAuthStore.take(key))
        taken?.fill('\u0000')
    }

    @Test
    fun launchTokenStore_issuesOneTimeToken() {
        val src = TextDocumentSource.LocalFile("/tmp/demo.txt", TextAccessMode.LOCAL_WRITABLE)
        val token = LaunchTokenStore.issue(src)
        assertEquals(src, LaunchTokenStore.take(token))
        assertNull(LaunchTokenStore.take(token))
        assertNull(LaunchTokenStore.take("invalid-token"))
    }

    @Test
    fun ownProviderLaunchRegistry_resolvesRegisteredOnceAndRejectsUnknown() {
        val uri = "content://com.kerneldroid.karchiver.provider/external/Download/notes.txt"
        val src = TextDocumentSource.LocalFile("/sdcard/Download/notes.txt", TextAccessMode.LOCAL_WRITABLE)
        OwnProviderLaunchRegistry.register(uri, src)
        assertEquals(src, OwnProviderLaunchRegistry.take(uri))
        assertNull(OwnProviderLaunchRegistry.take(uri))
        assertNull(OwnProviderLaunchRegistry.take("content://com.kerneldroid.karchiver.provider/root/data/data/secret"))

        val archiveUri = "content://com.kerneldroid.karchiver.provider/cache/open/note.txt"
        val archiveSrc = TextDocumentSource.ArchiveEntry(
            archivePath = "/sdcard/secret.7z",
            entryPath = "note.txt",
            editable = true,
            isEncrypted = true
        )
        val pw = charArrayOf('k', 'e', 'y')
        OwnProviderLaunchRegistry.register(archiveUri, archiveSrc, pw)
        pw.fill('\u0000')
        assertEquals(archiveSrc, OwnProviderLaunchRegistry.take(archiveUri))
        val takenPw = PendingArchiveAuthStore.take(archiveSrc.sessionKey)
        assertArrayEquals("key".toCharArray(), takenPw)
        takenPw?.fill('\u0000')
    }

    @Test
    fun textSessionStore_tracksDirtyAndIsolatesWipesPassword() {
        val source = TextDocumentSource.ArchiveEntry(
            archivePath = "/tmp/test.7z",
            entryPath = "docs/note.md",
            editable = true,
            isEncrypted = true
        )
        val pw = charArrayOf('s', 'e', 'c', 'r', 'e', 't')
        val clean = TextEditorSession(
            key = source.sessionKey,
            source = source,
            accessMode = TextAccessMode.ARCHIVE_EDITABLE,
            format = TextFormat.MARKDOWN,
            text = "hello",
            originalText = "hello",
            charsetName = "UTF-8",
            lineEnding = LineEnding.LF,
            isEncryptedArchive = true
        )
        assertFalse(clean.isDirty)

        val dirty = clean.copy(text = "hello world")
        assertTrue(dirty.isDirty)

        TextSessionStore.put(dirty)
        TextSessionStore.setPassword(source.sessionKey, pw)
        pw.fill('\u0000')
        assertTrue(TextSessionStore.hasPassword(source.sessionKey))
        val copy = TextSessionStore.passwordCopy(source.sessionKey)
        assertArrayEquals("secret".toCharArray(), copy)
        copy?.fill('\u0000')
        assertNotNull(TextSessionStore.get(source.sessionKey))

        TextSessionStore.remove(source.sessionKey)
        assertNull(TextSessionStore.get(source.sessionKey))
        assertFalse(TextSessionStore.hasPassword(source.sessionKey))
        assertNull(TextSessionStore.passwordCopy(source.sessionKey))
    }

    @Test
    fun jsonTools_rejectsTrailingGarbage() {
        assertTrue(JsonTools.format("{\"a\":1}").isSuccess)
        assertTrue(JsonTools.format("{\"a\":1} trailing").isFailure)
        assertTrue(JsonTools.minify("[1, 2, 3] extra").isFailure)
    }

    @Test
    fun encodeTextWithBom_preservesBomForUtf16AndUtf8() {
        val utf16le = encodeTextWithBom("Hi", "UTF-16LE", hasBom = false)
        assertEquals(0xFF.toByte(), utf16le[0])
        assertEquals(0xFE.toByte(), utf16le[1])

        val utf16be = encodeTextWithBom("Hi", "UTF-16BE", hasBom = false)
        assertEquals(0xFE.toByte(), utf16be[0])
        assertEquals(0xFF.toByte(), utf16be[1])

        val utf8Bom = encodeTextWithBom("Hi", "UTF-8", hasBom = true)
        assertEquals(0xEF.toByte(), utf8Bom[0])
        assertEquals(0xBB.toByte(), utf8Bom[1])
        assertEquals(0xBF.toByte(), utf8Bom[2])

        val utf8NoBom = encodeTextWithBom("Hi", "UTF-8", hasBom = false)
        assertArrayEquals("Hi".toByteArray(Charsets.UTF_8), utf8NoBom)
    }

    @Test
    fun extractBraceArg_stopsAtMatchingBrace() {
        assertEquals("Intro", extractBraceArg("\\section{Intro} \\label{sec:intro}"))
        assertEquals("Nested title", extractBraceArg("\\section{Nested \\textbf{title}} \\label{x}"))
    }
}
