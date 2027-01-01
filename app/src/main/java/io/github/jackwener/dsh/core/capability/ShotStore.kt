package io.github.jackwener.dsh.core.capability

import android.content.Context
import android.util.Base64
import io.github.jackwener.dsh.core.platform.NoFollowFiles
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

/**
 * Images returned by device tools (screenshots, browser captures), kept per session and call so
 * the conversation and trajectory views can show them inline. dsh itself only keeps an
 * attachment reference in the event log. Also the files of result cards (Media, Screen thumbnails,
 * docs/RESULT-CARDS.md §1): a card names its file, the folder goes with the conversation.
 *
 * Storage bound: each save prunes whole session folders (never half a conversation's cards) down to
 * [KEEP_SESSIONS] most recent sessions and [MAX_TOTAL_BYTES] total, never touching [protectedIds]
 * (running sessions). Before this, shots only went away when a user manually deleted a conversation.
 */
object ShotStore {
    const val KEEP_SESSIONS = 30
    const val MAX_TOTAL_BYTES = 300L * 1024L * 1024L

    private fun dir(context: Context, sessionId: String) = File(context.filesDir, "shots/${sessionId.replace('/', '_')}")

    /** Saves [images]; returns the names of the files written (for a card, [file]). */
    fun save(context: Context, sessionId: String, callId: String, images: List<Content.Image>): List<String> {
        if (sessionId.isEmpty() || callId.isEmpty() || images.isEmpty()) return emptyList()
        val d = dir(context, sessionId).apply { mkdirs() }
        val saved = images.mapIndexedNotNull { i, img ->
            val ext = img.mimeType.substringAfter('/').ifBlank { "png" }
            val name = "${safe(callId)}_$i.$ext"
            runCatching { File(d, name).writeBytes(Base64.decode(img.base64, Base64.DEFAULT)); name }.getOrNull()
        }
        runCatching { prune(context, protectedIds = setOf(sessionId)) }
        return saved
    }

    /** A card's file ([Card.Media.file], [Card.Screen.file]) in [sessionId]'s folder; null for a name that leaves it. */
    fun file(context: Context, sessionId: String, name: String): File? =
        name.takeIf { it.isNotEmpty() && '/' !in it && it != "." && it != ".." }?.let { File(dir(context, sessionId), it) }

    fun files(context: Context, sessionId: String, callId: String): List<File> {
        val prefix = safe(callId) + "_"
        return dir(context, sessionId).listFiles { f -> f.name.startsWith(prefix) }?.sortedBy { it.name } ?: emptyList()
    }

    fun deleteSession(context: Context, sessionId: String) { NoFollowFiles.deleteTree(dir(context, sessionId)) }

    /** A forked conversation (#2) shows its inherited tool calls' screenshots too. */
    fun copySession(context: Context, from: String, to: String) {
        dir(context, from).takeIf { it.isDirectory }?.let { runCatching { it.copyRecursively(dir(context, to), overwrite = true) } }
    }

    /**
     * Evicts whole session folders beyond [keepSessions] (newest first) and beyond [maxBytes], skipping
     * [protectedIds]. Returns bytes freed. Pure selection lives in [selectEvictions] for tests.
     */
    fun prune(
        root: File,
        keepSessions: Int = KEEP_SESSIONS,
        maxBytes: Long = MAX_TOTAL_BYTES,
        protectedIds: Set<String> = emptySet(),
    ): Long {
        val entries = root.listFiles { f ->
            !f.name.startsWith(".") && Files.isDirectory(f.toPath(), LinkOption.NOFOLLOW_LINKS)
        }.orEmpty().map { d ->
            val newest = maxOf(d.lastModified(), d.listFiles()?.maxOf { it.lastModified() } ?: 0L)
            EvictionEntry(d.name, NoFollowFiles.sizeBytes(d), newest, d.name in protectedIds)
        }
        val names = selectEvictions(entries, keepSessions, maxBytes)
        var freed = 0L
        names.forEach { name -> freed += NoFollowFiles.deleteTree(File(root, name)) }
        return freed
    }

    fun prune(context: Context, keepSessions: Int = KEEP_SESSIONS, maxBytes: Long = MAX_TOTAL_BYTES, protectedIds: Set<String> = emptySet()): Long =
        prune(File(context.filesDir, "shots"), keepSessions, maxBytes, protectedIds.map { it.replace('/', '_') }.toSet())

    data class EvictionEntry(val name: String, val bytes: Long, val lastModified: Long, val protected: Boolean)

    /**
     * Deterministic LRU eviction. Protected folders stay no matter what (their sessions are live);
     * the newest unprotected folders fill the remaining [keepSessions] slots, then oldest survivors
     * are dropped until the total is within [maxBytes] (or nothing unprotected remains).
     */
    fun selectEvictions(entries: List<EvictionEntry>, keepSessions: Int, maxBytes: Long): Set<String> {
        val evict = linkedSetOf<String>()
        val unprotected = entries.filterNot { it.protected }.sortedWith(compareByDescending<EvictionEntry> { it.lastModified }.thenBy { it.name })
        val slots = (keepSessions - entries.count { it.protected }).coerceAtLeast(0)
        unprotected.drop(slots).forEach { evict += it.name }
        val survivors = unprotected.take(slots).toMutableList()
        var remaining = entries.filter { it.name !in evict }.sumOf { it.bytes }
        while (remaining > maxBytes && survivors.isNotEmpty()) {
            val oldest = survivors.removeLast()
            evict += oldest.name
            remaining -= oldest.bytes
        }
        return evict
    }

    private fun safe(s: String) = s.replace(Regex("[^A-Za-z0-9_.-]"), "_")
}
