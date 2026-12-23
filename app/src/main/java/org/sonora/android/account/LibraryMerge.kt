package org.sonora.android.account

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import org.sonora.android.api.HttpClientProvider
import org.sonora.android.api.Track
import org.sonora.android.data.LibraryLists
import org.sonora.android.data.MusicRepository
import org.sonora.android.data.Playlist
import org.sonora.android.data.repaired
import java.util.IdentityHashMap

/**
 * Which merges are in a library: by the library they were made in ([MusicRepository.libraryId]),
 * how many of its own. Of two libraries, one comes from the other when it has all its merges.
 */
internal typealias Revs = Map<String, Long>

/**
 * The three-way merge of two libraries, shared by the sync over LFly Connect ([LibrarySync]) and
 * over Google Drive ([DriveSync]), and the same as the computer's `library_merge.rs`.
 *
 * Each device remembers what it and the other side both held after a sync (the [Base]), so it can
 * tell a song deleted on the other side (in the base, gone there: delete it here too) from a song
 * added here (not in the base: keep it). Playlists edited on both sides keep the most recently
 * changed one (`updatedAt`). History is joined.
 *
 * That only works against something both sides really held. An answer can get lost on the way, and
 * two devices can write over each other on Drive: then what this device added last never reached
 * the other side, and was not deleted there. So the merges are counted ([Revs]), and each side
 * remembers two of them ([Agreed]).
 */
internal object LibraryMerge {
    /** Plays kept in all; this phone shows the newest [MusicRepository.MAX_HISTORY_SIZE]. */
    private const val HISTORY_MAX = 500
    /** A list this short did not lose its last songs to a limit (the phone's is 100). */
    private const val HISTORY_CUT = 100
    /** A list with this many songs or more that is suddenly empty was lost, not emptied by hand. */
    private const val LOST = 5
    /** This phone's own downloads, a playlist of files that are only here. */
    private const val DOWNLOADED = MusicRepository.PLAYLIST_DOWNLOADED_ID

    /** The library as the sync file and the computer hold it. */
    data class Snapshot(
        val favorites: List<JsonElement> = emptyList(),
        val playlists: List<JsonElement> = emptyList(),
        val history: List<JsonElement> = emptyList(),
    ) {
        /** As it travels, with the merges it holds. */
        fun toJson(revs: Revs): JsonObject = JsonObject().apply {
            fun list(entries: List<JsonElement>) = JsonArray(entries.size).apply { entries.forEach(::add) }
            add("favorites", list(favorites))
            add("playlists", list(playlists))
            add("history", list(history))
            add("revs", JsonObject().apply { revs.forEach { (library, n) -> addProperty(library, n) } })
        }
    }

    fun snapshot(sent: JsonObject): Snapshot {
        fun list(key: String): List<JsonElement> = when (val entries = sent.get(key)) {
            null -> emptyList()
            is JsonArray -> entries.toList()
            // Read as an empty list, it would delete everything here.
            else -> error("Not a library: $key")
        }
        return Snapshot(list("favorites"), list("playlists"), list("history"))
    }

    /** The merges a library that came from another device holds; null: from a version that did not count them. */
    fun revs(sent: JsonObject): Revs? = (sent.get("revs") as? JsonObject)?.entrySet()?.associate { (library, n) -> library to n.asLong }

    /** A library as it was after a merge: ids only. */
    data class Base(
        val favorites: Set<String> = emptySet(),
        val playlists: Set<String> = emptySet(),
        val history: Set<String> = emptySet(),
        val revs: Revs = emptyMap(),
    )

    /** What this phone remembers of its syncs with a computer, or with the file on Drive. */
    data class Agreed(
        /** The last merge, which the other side may never have got. */
        val last: Base = Base(),
        /** One before it: what the other side had when it was made. */
        val sure: Base = Base(),
        /**
         * Some of what only this phone had in the last merge: a version that does not count them and
         * has none of it never got that one.
         */
        val gave: List<String> = emptyList(),
        /** The library here that this is about; empty: the one found without an id ([MusicRepository.FOUND]). */
        val library: String = "",
    ) {
        private fun isAbout(library: String) =
            this.library == library || (this.library.isEmpty() && library.startsWith(MusicRepository.FOUND))

        /**
         * The latest library that both sides come from: what one of them lacks of it was deleted
         * there. [known]: the merges the other side holds; null: it does not count them.
         */
        fun ancestor(library: String, known: Revs?, theirs: Snapshot): Base {
            if (!isAbout(library)) return Base()
            if (known == null) {
                val there = ids(theirs.favorites) + ids(theirs.playlists)
                return if (gave.isEmpty() || gave.any { it in there }) last else sure
            }
            return listOf(last, sure).firstOrNull { base ->
                base.revs.isNotEmpty() && base.revs.all { (madeIn, n) -> known[madeIn].let { it != null && it >= n } }
            } ?: Base()
        }

        /** After a merge of [theirs] (with the merges [known]) that goes to the other side. */
        fun sending(library: String, known: Revs?, theirs: Snapshot, merged: Snapshot): Agreed {
            val before = known.orEmpty()
            val made = listOf(before, last.revs, sure.revs).maxOf { it[library] ?: 0L }
            val there = ids(theirs.favorites) + ids(theirs.playlists)
            return Agreed(
                last = baseOf(merged, before + (library to made + 1)),
                sure = baseOf(theirs, before),
                gave = (merged.favorites + merged.playlists).mapNotNull { it.id() }.filter { it !in there }.take(50),
                library = library,
            )
        }

        /** After a merge that changed nothing on the other side: both have [held]. */
        fun both(library: String, held: Snapshot, revs: Revs?): Agreed {
            val now = baseOf(held, revs.orEmpty())
            val before = if (!isAbout(library)) Base() else if (last.revs == now.revs) sure else last
            return Agreed(last = now, sure = before, library = library)
        }

        fun toJson(): String = HttpClientProvider.gson.toJson(this)

        companion object {
            fun fromJson(json: String): Agreed? = runCatching { HttpClientProvider.gson.fromJson(json, Agreed::class.java) }.getOrNull()
        }
    }

    private fun JsonElement.id(): String? = ((this as? JsonObject)?.get("id") as? JsonPrimitive)?.takeIf { it.isString }?.asString
    private fun JsonElement.updatedAt(): Long =
        ((this as? JsonObject)?.get("updatedAt") as? JsonPrimitive)?.takeIf { it.isNumber }?.asLong ?: 0L

    private fun ids(list: List<JsonElement>): Set<String> = list.mapNotNullTo(LinkedHashSet()) { it.id() }

    fun baseOf(s: Snapshot, revs: Revs) = Base(ids(s.favorites), ids(s.playlists), ids(s.history), revs)

    /**
     * Three-way merge of one list by id: this side's order, and what only the other side has where
     * it has it, after the same song (a list that shares nothing goes to the end).
     */
    private fun mergeList(
        base: Set<String>,
        local: List<JsonElement>,
        remote: List<JsonElement>,
        newer: (JsonElement, JsonElement) -> Boolean = { _, _ -> false },
    ): List<JsonElement> {
        val theirs = HashMap<String, JsonElement>()
        for (e in remote) e.id()?.let { theirs[it] = e }
        val mine = HashSet<String>()
        val kept = LinkedHashMap<String, JsonElement>()
        for (e in local) {
            val id = e.id() ?: continue
            if (!mine.add(id)) continue
            val r = theirs[id]
            when {
                r != null -> kept[id] = if (newer(r, e)) r else e
                // In the base but gone there: the other side deleted it.
                id in base -> Unit
                else -> kept[id] = e
            }
        }
        // What to put after each song kept, and what comes before the first one both have.
        val after = HashMap<String, MutableList<JsonElement>>()
        val first = ArrayList<JsonElement>()
        var start: String? = null
        var place: String? = null
        for (e in remote) {
            val id = e.id() ?: continue
            if (id in kept) {
                if (start == null) start = id
                place = id
                continue
            }
            // In the base but gone here: deleted here.
            if (id !in base && mine.add(id)) (place?.let { after.getOrPut(it) { ArrayList() } } ?: first) += e
        }
        return buildList(kept.size + remote.size) {
            for ((id, e) in kept) {
                if (id == start) addAll(first)
                add(e)
                after[id]?.let(::addAll)
            }
            if (start == null) addAll(first)
        }
    }

    /** What the base says was deleted; a list that is suddenly empty was lost, and deletes nothing. */
    private fun deletions(base: Set<String>, local: List<JsonElement>, remote: List<JsonElement>): Set<String> =
        if (base.size >= LOST && (local.isEmpty() || remote.isEmpty())) emptySet() else base

    /**
     * The history has no deletions worth keeping, except when it is cleared: nothing is left of what
     * both sides held.
     */
    private fun mergeHistory(base: Set<String>, local: List<JsonElement>, remote: List<JsonElement>): List<JsonElement> {
        val mine = ids(local)
        val theirs = ids(remote)
        fun cleared(list: Set<String>) = base.isNotEmpty() && list.size < HISTORY_CUT && base.none { it in list }
        val all = when {
            cleared(mine) || cleared(theirs) -> mergeList(base, local, remote)
            // Nothing says which plays came first: one from each, so the newest of both are on top.
            mine.none { it in theirs } -> mergeList(
                emptySet(),
                (0 until maxOf(local.size, remote.size)).flatMap { listOfNotNull(local.getOrNull(it), remote.getOrNull(it)) },
                emptyList(),
            )
            else -> mergeList(emptySet(), local, remote)
        }
        return all.take(HISTORY_MAX)
    }

    /** The playlists that travel: not a phone's downloads (from versions that sent them). */
    private fun shared(playlists: List<JsonElement>) = playlists.filter { it.id() != DOWNLOADED }

    fun merge(base: Base, local: Snapshot, remote: Snapshot): Snapshot {
        val mine = shared(local.playlists)
        val theirs = shared(remote.playlists)
        return Snapshot(
            favorites = mergeList(deletions(base.favorites, local.favorites, remote.favorites), local.favorites, remote.favorites),
            playlists = mergeList(deletions(base.playlists, mine, theirs), mine, theirs) { r, l -> r.updatedAt() > l.updatedAt() },
            history = mergeHistory(base.history, local.history, remote.history),
        )
    }

    /**
     * Whether [theirs] is missing something of [merged], or holds what is no longer there. The order,
     * and the details of a song, are each device's own: not worth sending the whole library again.
     */
    fun lacks(theirs: Snapshot, merged: Snapshot): Boolean {
        fun edits(playlists: List<JsonElement>) = shared(playlists).mapNotNull { p -> p.id()?.let { it to p.updatedAt() } }.toMap()
        val there = ids(theirs.history)
        val here = ids(merged.history)
        return ids(theirs.favorites) != ids(merged.favorites) ||
            edits(theirs.playlists) != edits(merged.playlists) ||
            !there.containsAll(here) ||
            (here.size < HISTORY_MAX && !here.containsAll(there))
    }

    /** A merge done into this phone's library. */
    class Joined(
        val merged: Snapshot,
        /** The library here changed. */
        val changed: Boolean,
        /** Which library it was, and how it was left. */
        val library: String,
        val lists: LibraryLists,
    )

    /**
     * Merges [theirs] (with the merges [known]) into the library, as it is at this moment: what is
     * edited while a sync waits for the network is in it. Returns when it is saved.
     */
    suspend fun join(repository: MusicRepository, theirs: Snapshot, known: Revs?, agreed: Agreed): Joined {
        repository.awaitLibraryLoaded()
        val library = repository.libraryId
        // Without it nothing says what the songs missing here are: deleted, or not read.
        check(library.isNotEmpty()) { "The library could not be read" }
        val base = agreed.ancestor(library, known, theirs)
        while (true) {
            val before = repository.library()
            val favorites = Side(before.favorites, Track::class.java) { it.repaired() }
            val playlists = Side(before.playlists, Playlist::class.java) { it.repaired() }
            val history = Side(before.history, Track::class.java) { it.repaired() }
            val merged = merge(base, Snapshot(favorites.json, playlists.json, history.json), theirs)
            val lists = playlists.read(merged.playlists).toMutableList()
            val downloads = before.playlists.indexOfFirst { it.id == DOWNLOADED }
            if (downloads >= 0) lists.add(minOf(downloads, lists.size), before.playlists[downloads])
            val after = LibraryLists(favorites.read(merged.favorites), lists, history.read(merged.history).take(MusicRepository.MAX_HISTORY_SIZE))
            // Edited in the meantime: merge that too.
            val placed = repository.replaceLibrary(before, after) ?: continue
            return Joined(merged, !placed.isStill(before), library, placed)
        }
    }

    /** One of this phone's lists as JSON, and back: its own entries as they were, not a copy read again. */
    private class Side<T : Any>(entries: List<T>, private val type: Class<T>, private val repaired: (T?) -> T?) {
        val json: List<JsonElement> = entries.map { HttpClientProvider.gson.toJsonTree(it) }
        private val mine = IdentityHashMap<JsonElement, T>().apply { json.forEachIndexed { i, e -> put(e, entries[i]) } }

        fun read(merged: List<JsonElement>): List<T> =
            merged.mapNotNull { e -> mine[e] ?: repaired(HttpClientProvider.gson.fromJson(e, type)) }
    }
}
