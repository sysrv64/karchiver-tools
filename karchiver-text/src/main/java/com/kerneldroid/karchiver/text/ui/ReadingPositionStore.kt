package com.kerneldroid.karchiver.text.ui

import android.content.SharedPreferences
import androidx.core.content.edit

internal const val PREF_RESTORE_POSITION_MODE = "restore_position_mode"
internal const val PREF_DOCUMENT_POSITIONS = "document_positions_v1"

enum class RestorePositionMode(val prefValue: String) {
    READING("reading"),
    CURSOR("cursor"),
    OFF("off");

    companion object {
        fun fromPref(value: String?): RestorePositionMode =
            entries.firstOrNull { it.prefValue == value } ?: READING
    }
}

internal data class DocumentPosition(
    val editLine: Int = 0,
    val editLineOffsetPx: Int = 0,
    val previewBlockIndex: Int = 0,
    val previewBlockOffsetPx: Int = 0,
    val cursorStart: Int = 0,
    val cursorEnd: Int = 0,
    val updatedAtMillis: Long = 0L
)

internal object ReadingPositionStore {
    const val MAX_ENTRIES = 100
    private const val SCRATCH_PREFIX = "scratch:"

    fun isTrackableKey(key: String): Boolean =
        key.isNotEmpty() && !key.startsWith(SCRATCH_PREFIX)

    fun loadAll(raw: String?): LinkedHashMap<String, DocumentPosition> {
        val out = LinkedHashMap<String, DocumentPosition>()
        if (raw.isNullOrEmpty()) return out
        for (line in raw.split('\n')) {
            if (line.isEmpty()) continue
            val parts = line.split('\t')
            if (parts.size < 8) continue
            val key = decodeKey(parts[0]) ?: continue
            if (!isTrackableKey(key)) continue
            val editLine = parts[1].toIntOrNull()?.coerceAtLeast(0) ?: continue
            val editOffset = parts[2].toIntOrNull()?.coerceAtLeast(0) ?: continue
            val previewIdx = parts[3].toIntOrNull()?.coerceAtLeast(0) ?: continue
            val previewOffset = parts[4].toIntOrNull()?.coerceAtLeast(0) ?: continue
            val cursorStart = parts[5].toIntOrNull()?.coerceAtLeast(0) ?: continue
            val cursorEnd = parts[6].toIntOrNull()?.coerceAtLeast(0) ?: continue
            val updatedAt = parts[7].toLongOrNull()?.coerceAtLeast(0L) ?: continue
            out[key] = DocumentPosition(
                editLine = editLine,
                editLineOffsetPx = editOffset,
                previewBlockIndex = previewIdx,
                previewBlockOffsetPx = previewOffset,
                cursorStart = cursorStart,
                cursorEnd = cursorEnd,
                updatedAtMillis = updatedAt
            )
        }
        return out
    }

    fun serialize(entries: Map<String, DocumentPosition>): String =
        entries.entries.joinToString("\n") { (key, pos) ->
            listOf(
                encodeKey(key),
                pos.editLine.coerceAtLeast(0),
                pos.editLineOffsetPx.coerceAtLeast(0),
                pos.previewBlockIndex.coerceAtLeast(0),
                pos.previewBlockOffsetPx.coerceAtLeast(0),
                pos.cursorStart.coerceAtLeast(0),
                pos.cursorEnd.coerceAtLeast(0),
                pos.updatedAtMillis.coerceAtLeast(0L)
            ).joinToString("\t")
        }

    fun putEntry(
        entries: LinkedHashMap<String, DocumentPosition>,
        key: String,
        position: DocumentPosition,
        maxEntries: Int = MAX_ENTRIES
    ) {
        if (!isTrackableKey(key)) return
        entries.remove(key)
        entries[key] = position
        val limit = maxEntries.coerceAtLeast(1)
        while (entries.size > limit) {
            val oldestKey = entries.entries.firstOrNull()?.key ?: break
            entries.remove(oldestKey)
        }
    }

    fun get(prefs: SharedPreferences, key: String): DocumentPosition? {
        if (!isTrackableKey(key)) return null
        return loadAll(prefs.getString(PREF_DOCUMENT_POSITIONS, null))[key]
    }

    fun put(prefs: SharedPreferences, key: String, position: DocumentPosition) {
        if (!isTrackableKey(key)) return
        val entries = loadAll(prefs.getString(PREF_DOCUMENT_POSITIONS, null))
        putEntry(entries, key, position)
        prefs.edit { putString(PREF_DOCUMENT_POSITIONS, serialize(entries)) }
    }

    private fun encodeKey(key: String): String {
        val sb = StringBuilder(key.length)
        for (byte in key.toByteArray(Charsets.UTF_8)) {
            val b = byte.toInt() and 0xFF
            val isSafe = (b in 'a'.code..'z'.code) ||
                (b in 'A'.code..'Z'.code) ||
                (b in '0'.code..'9'.code) ||
                b == '-'.code || b == '_'.code || b == '.'.code
            if (isSafe) {
                sb.append(b.toChar())
            } else {
                sb.append('%')
                sb.append(HEX[b ushr 4])
                sb.append(HEX[b and 0x0F])
            }
        }
        return sb.toString()
    }

    private fun decodeKey(encoded: String): String? {
        val out = ArrayList<Byte>(encoded.length)
        var i = 0
        while (i < encoded.length) {
            val ch = encoded[i]
            if (ch == '%') {
                if (i + 2 >= encoded.length) return null
                val hi = encoded[i + 1].digitToIntOrNull(16) ?: return null
                val lo = encoded[i + 2].digitToIntOrNull(16) ?: return null
                out.add(((hi shl 4) or lo).toByte())
                i += 3
            } else {
                if (ch.code > 0x7F) return null
                out.add(ch.code.toByte())
                i++
            }
        }
        return out.toByteArray().toString(Charsets.UTF_8)
    }

    private const val HEX = "0123456789ABCDEF"
}
