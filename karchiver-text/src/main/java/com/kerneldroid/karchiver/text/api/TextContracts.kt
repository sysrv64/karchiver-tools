package com.kerneldroid.karchiver.text.api

import android.content.Context
import android.content.Intent
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class TextThemeMode { SYSTEM, LIGHT, DARK, OLED }

data class TextAppearanceState(
    val themeMode: TextThemeMode = TextThemeMode.SYSTEM,
    val dynamicColor: Boolean = true,
    val seedColor: Long? = null,
    val microAnimations: Boolean = true,
    val equalShapes: Boolean = false,
    val barLifted: Boolean = true
)

enum class TextAccessMode {
    LOCAL_WRITABLE,
    SHIZUKU_WRITABLE,
    ROOT_READ_ONLY,
    ARCHIVE_EDITABLE,
    ARCHIVE_READ_ONLY,
    SAF_READ_ONLY;

    val isReadOnly: Boolean
        get() = this == ROOT_READ_ONLY || this == ARCHIVE_READ_ONLY || this == SAF_READ_ONLY
}

enum class TextFormat(val label: String, val supportsPreview: Boolean) {
    MARKDOWN("MD", true),
    LATEX("TEX", true),
    JSON("JSON", true),
    XML_HTML("XML", false),
    YAML_INI("CFG", false),
    CODE("CODE", false),
    PLAIN("TXT", false)
}

enum class LineEnding(val label: String, val sequence: String) {
    LF("LF", "\n"),
    CRLF("CRLF", "\r\n")
}

sealed interface TextDocumentSource {
    val sessionKey: String
    val displayName: String

    data class LocalFile(
        val path: String,
        val accessMode: TextAccessMode
    ) : TextDocumentSource {
        override val sessionKey: String get() = "local:$path"
        override val displayName: String get() = path.substringAfterLast('/')
    }

    data class ArchiveEntry(
        val archivePath: String,
        val entryPath: String,
        val editable: Boolean,
        val isEncrypted: Boolean
    ) : TextDocumentSource {
        override val sessionKey: String get() = "archive:$archivePath::$entryPath"
        override val displayName: String get() = entryPath.substringAfterLast('/')
    }

    data class UriDocument(
        val uriString: String,
        override val displayName: String,
        val canWrite: Boolean
    ) : TextDocumentSource {
        override val sessionKey: String get() = "uri:$uriString"
    }

    data class Scratch(
        val id: String = UUID.randomUUID().toString(),
        override val displayName: String = "untitled.txt"
    ) : TextDocumentSource {
        override val sessionKey: String get() = "scratch:$id"
    }
}

data class LoadedTextDocument(
    val source: TextDocumentSource,
    val bytes: ByteArray,
    val accessMode: TextAccessMode,
    val charsetName: String = "UTF-8",
    val lineEnding: LineEnding = LineEnding.LF,
    val bomLength: Int = 0,
    val lastModifiedMillis: Long = 0L
)

data class DirectoryEntry(
    val name: String,
    val path: String,
    val isDirectory: Boolean,
    val size: Long,
    val isShizukuPath: Boolean = false,
    val isRootReadOnly: Boolean = false
)

interface TextDocumentBackend {
    suspend fun loadDocument(
        source: TextDocumentSource,
        passwordChars: CharArray? = null
    ): Result<LoadedTextDocument>

    suspend fun saveDocument(
        source: TextDocumentSource,
        bytes: ByteArray,
        passwordChars: CharArray? = null
    ): Result<TextAccessMode>

    fun consumeLastSaveNotice(): String? = null

    suspend fun saveAsLocal(
        suggestedName: String,
        bytes: ByteArray,
        targetDir: String,
        overwrite: Boolean = false
    ): Result<TextDocumentSource.LocalFile>

    suspend fun listDirectory(dirPath: String?): Result<Pair<String, List<DirectoryEntry>>>

    suspend fun checkLocalFileExists(dirPath: String, fileName: String): Boolean = false

    suspend fun getSourceModifiedMillis(source: TextDocumentSource): Long = 0L
}

data class TextEditorSession(
    val key: String,
    val source: TextDocumentSource,
    val accessMode: TextAccessMode,
    val format: TextFormat,
    val text: String,
    val originalText: String,
    val charsetName: String,
    val lineEnding: LineEnding,
    val originalCharsetName: String = charsetName,
    val originalLineEnding: LineEnding = lineEnding,
    val hasBom: Boolean = false,
    val cursorStart: Int = 0,
    val cursorEnd: Int = 0,
    val isEncryptedArchive: Boolean = false,
    val sourceModifiedMillis: Long = 0L,
    val updatedAtMillis: Long = System.currentTimeMillis(),
    val baseline: Long = 0L
) {
    val isDirty: Boolean
        get() = text != originalText ||
            charsetName != originalCharsetName ||
            lineEnding != originalLineEnding
}

fun encodeTextWithBom(text: String, charsetName: String, hasBom: Boolean): ByteArray {
    val charset = runCatching { java.nio.charset.Charset.forName(charsetName) }.getOrElse { Charsets.UTF_8 }
    val body = text.toByteArray(charset)
    val bom: ByteArray? = when {
        charsetName.equals("UTF-16LE", ignoreCase = true) -> byteArrayOf(0xFF.toByte(), 0xFE.toByte())
        charsetName.equals("UTF-16BE", ignoreCase = true) -> byteArrayOf(0xFE.toByte(), 0xFF.toByte())
        charsetName.equals("UTF-8", ignoreCase = true) && hasBom -> byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        else -> null
    }
    if (bom == null) return body
    val out = ByteArray(bom.size + body.size)
    System.arraycopy(bom, 0, out, 0, bom.size)
    System.arraycopy(body, 0, out, bom.size, body.size)
    body.fill(0)
    return out
}

object TextSessionStore {
    private data class PasswordEntry(val chars: CharArray, val updatedAtMs: Long)
    private const val PASSWORD_TTL_MS = 15 * 60_000L

    private val sessions = ConcurrentHashMap<String, TextEditorSession>()
    private val baselines = HashMap<String, Long>()
    private val savesInProgress = HashMap<String, Long>()
    private var lastBaseline = 0L
    private val passwords = ConcurrentHashMap<String, PasswordEntry>()
    private val _sessionList = MutableStateFlow<List<TextEditorSession>>(emptyList())
    val sessionList: StateFlow<List<TextEditorSession>> = _sessionList.asStateFlow()

    fun get(key: String): TextEditorSession? = sessions[key]

    fun put(session: TextEditorSession) {
        pruneExpiredPasswords()
        sessions[session.key] = session
        publish()
    }

    fun newBaseline(key: String): Long = synchronized(baselines) {
        lastBaseline += 1
        baselines[key] = lastBaseline
        lastBaseline
    }

    fun loadTicket(key: String): Long = synchronized(baselines) { baselines[key] ?: 0L }

    fun completeLoad(key: String, ticket: Long): Long? = synchronized(baselines) {
        if (key in savesInProgress || (baselines[key] ?: 0L) != ticket) null else newBaseline(key)
    }

    fun tryBeginSave(key: String, baseline: Long): Long? = synchronized(baselines) {
        if (baselines[key] != baseline || key in savesInProgress) return null
        lastBaseline += 1
        savesInProgress[key] = lastBaseline
        lastBaseline
    }

    fun finishSave(key: String, claim: Long): Long? = synchronized(baselines) {
        if (savesInProgress[key] != claim) return null
        savesInProgress.remove(key)
        newBaseline(key)
    }

    fun hasPassword(key: String): Boolean {
        pruneExpiredPasswords()
        return passwords.containsKey(key)
    }

    fun passwordCopy(key: String): CharArray? {
        pruneExpiredPasswords()
        val entry = passwords[key] ?: return null
        passwords[key] = entry.copy(updatedAtMs = System.currentTimeMillis())
        return entry.chars.copyOf()
    }

    fun setPassword(key: String, newChars: CharArray?) {
        pruneExpiredPasswords()
        if (newChars == null) {
            passwords.remove(key)?.chars?.fill('\u0000')
        } else {
            val copy = newChars.copyOf()
            passwords.put(key, PasswordEntry(copy, System.currentTimeMillis()))?.chars?.fill('\u0000')
        }
    }

    fun remove(key: String) {
        sessions.remove(key)
        passwords.remove(key)?.chars?.fill('\u0000')
        publish()
    }

    fun all(): List<TextEditorSession> =
        sessions.values.sortedByDescending { it.updatedAtMillis }

    private fun pruneExpiredPasswords() {
        val cutoff = System.currentTimeMillis() - PASSWORD_TTL_MS
        val it = passwords.entries.iterator()
        while (it.hasNext()) {
            val e = it.next()
            if (e.value.updatedAtMs < cutoff) {
                e.value.chars.fill('\u0000')
                it.remove()
            }
        }
    }

    private fun publish() {
        _sessionList.value = all()
    }
}

object LaunchTokenStore {
    private data class Entry(val source: TextDocumentSource, val createdAtMs: Long)
    private const val TTL_MS = 2 * 60_000L
    private val map = ConcurrentHashMap<String, Entry>()

    fun issue(source: TextDocumentSource): String {
        pruneExpired()
        val token = UUID.randomUUID().toString()
        map[token] = Entry(source, System.currentTimeMillis())
        return token
    }

    fun take(token: String?): TextDocumentSource? {
        if (token.isNullOrBlank()) return null
        pruneExpired()
        return map.remove(token)?.source
    }

    private fun pruneExpired() {
        val cutoff = System.currentTimeMillis() - TTL_MS
        val it = map.entries.iterator()
        while (it.hasNext()) {
            if (it.next().value.createdAtMs < cutoff) {
                it.remove()
            }
        }
    }
}

object OwnProviderLaunchRegistry {
    private data class Entry(val source: TextDocumentSource, val createdAtMs: Long)
    private const val TTL_MS = 2 * 60_000L
    private val map = ConcurrentHashMap<String, Entry>()

    fun register(
        uriString: String,
        source: TextDocumentSource,
        passwordChars: CharArray? = null
    ) {
        if (uriString.isBlank()) return
        pruneExpired()
        if (source is TextDocumentSource.ArchiveEntry && passwordChars != null) {
            PendingArchiveAuthStore.put(source.sessionKey, passwordChars)
        }
        map[uriString] = Entry(source, System.currentTimeMillis())
    }

    fun take(uriString: String?): TextDocumentSource? {
        if (uriString.isNullOrBlank()) return null
        pruneExpired()
        return map.remove(uriString)?.source
    }

    private fun pruneExpired() {
        val cutoff = System.currentTimeMillis() - TTL_MS
        val it = map.entries.iterator()
        while (it.hasNext()) {
            if (it.next().value.createdAtMs < cutoff) {
                it.remove()
            }
        }
    }
}

object KArchiverTextRuntime {
    @Volatile
    var backend: TextDocumentBackend? = null

    private val _appearance = MutableStateFlow(TextAppearanceState())

    @Volatile
    var appearanceFlow: StateFlow<TextAppearanceState> = _appearance.asStateFlow()

    @Volatile
    var localeContextWrapper: ((Context) -> Context)? = null

    fun createLaunchIntent(
        context: Context,
        source: TextDocumentSource,
        passwordChars: CharArray? = null
    ): Intent {
        if (source is TextDocumentSource.ArchiveEntry && passwordChars != null) {
            PendingArchiveAuthStore.put(source.sessionKey, passwordChars)
        }
        val token = LaunchTokenStore.issue(source)
        return Intent().apply {
            setClassName(
                context.packageName,
                "com.kerneldroid.karchiver.text.ui.KArchiverTextActivity"
            )
            putExtra(EXTRA_LAUNCH_TOKEN, token)
        }
    }

    const val EXTRA_LAUNCH_TOKEN = "kt_launch_token"
}

object PendingArchiveAuthStore {
    private data class Entry(val chars: CharArray, val createdAtMs: Long)
    private const val TTL_MS = 5 * 60_000L
    private val map = ConcurrentHashMap<String, Entry>()

    fun put(sessionKey: String, passwordChars: CharArray) {
        pruneExpired()
        map.put(sessionKey, Entry(passwordChars.copyOf(), System.currentTimeMillis()))?.chars?.fill('\u0000')
    }

    fun take(sessionKey: String): CharArray? {
        pruneExpired()
        return map.remove(sessionKey)?.chars
    }

    private fun pruneExpired() {
        val cutoff = System.currentTimeMillis() - TTL_MS
        val it = map.entries.iterator()
        while (it.hasNext()) {
            val e = it.next()
            if (e.value.createdAtMs < cutoff) {
                e.value.chars.fill('\u0000')
                it.remove()
            }
        }
    }
}
