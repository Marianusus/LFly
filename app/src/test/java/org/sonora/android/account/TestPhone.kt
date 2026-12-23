package org.sonora.android.account

import android.content.ContextWrapper
import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import kotlinx.coroutines.runBlocking
import org.sonora.android.api.Track
import org.sonora.android.data.MusicRepository
import java.io.File
import java.nio.file.Files

internal fun words(ids: String) = ids.split(' ').filter { it.isNotEmpty() }

internal fun song(id: String) = Track(id = id, title = id, artist = "x", album = null, durationMs = 0L, coverUrl = null, provider = "YouTube")

/** The songs of a list of a library as it travels. */
internal fun JsonObject.ids(list: String = "favorites") = getAsJsonArray(list).joinToString(" ") { it.asJsonObject["id"].asString }

/** A library as it travels from another device; null [revs]: from an older version. */
internal fun library(favorites: String, revs: Revs? = null, playlists: List<JsonElement> = emptyList(), history: String = ""): JsonObject {
    fun list(ids: String) = words(ids).map { Gson().toJsonTree(song(it)) }
    return LibraryMerge.Snapshot(list(favorites), playlists, list(history)).toJson(revs.orEmpty()).apply { if (revs == null) remove("revs") }
}

/** A phone with a library folder of its own, that can start again. */
internal class TestPhone(favorites: String = "") {
    val dir: File = Files.createTempDirectory("lfly-phone").toFile()
    lateinit var repository: MusicRepository
        private set

    init {
        start()
        if (favorites.isNotEmpty()) repository.addFavorites(words(favorites).map(::song))
    }

    fun start() {
        repository = MusicRepository(ContextWrapper(null), storageDir = dir)
        runBlocking { repository.awaitLibraryLoaded() }
    }

    fun file(name: String) = File(dir, name)

    val hearts get() = repository.favorites.value.joinToString(" ") { it.id }
    val library get() = repository.libraryId
}

internal fun eventually(what: String, condition: () -> Boolean) {
    val end = System.currentTimeMillis() + 5_000
    while (!condition()) {
        if (System.currentTimeMillis() > end) throw AssertionError("Never happened: $what")
        Thread.sleep(10)
    }
}
