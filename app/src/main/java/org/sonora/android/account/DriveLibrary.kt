package org.sonora.android.account

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.sonora.android.R
import org.sonora.android.api.PlainError
import org.sonora.android.data.LibraryLists
import org.sonora.android.data.MusicRepository

/**
 * LFly's one file on the listener's Google Drive, and a sync of the library with it. [load] and
 * [save] keep what was agreed; [api] is where Drive is (a server of their own in the tests).
 */
internal class DriveLibrary(
    private val load: () -> LibraryMerge.Agreed,
    private val save: (LibraryMerge.Agreed) -> Unit,
    private val api: HttpUrl = "https://www.googleapis.com/".toHttpUrl(),
    http: () -> OkHttpClient,
) {
    private companion object {
        const val FILE_NAME = "lfly-library.json"
    }

    private class Found(val id: String, val modifiedTime: String?)

    /** What a sync changed. */
    class Done(val here: Boolean, val there: Boolean)

    private val http by lazy(http)

    /** How the last sync left the file there and the library here. */
    @Volatile
    private var settled: Pair<String?, LibraryLists>? = null

    /**
     * Downloads, merges, writes here what changed and uploads what the file lacks. Two devices that
     * upload at the same moment write over each other: the file says which merges are in it, so the
     * one written over notices and brings its songs again.
     */
    suspend fun sync(repository: MusicRepository, token: String): Done = withContext(Dispatchers.IO) {
        val found = find(token)
        // Nothing new there or here since the last sync: no need to fetch the whole library.
        val last = settled
        if (found?.modifiedTime != null && last != null && last.first == found.modifiedTime && last.second.isStill(repository.library())) {
            return@withContext Done(here = false, there = false)
        }
        // No file: nothing agreed with anyone, this library starts it.
        val file = found?.let { download(token, it.id) }
        val theirs = file?.let(LibraryMerge::snapshot) ?: LibraryMerge.Snapshot()
        val known = if (file == null) emptyMap() else LibraryMerge.revs(file)
        val agreed = load()
        val joined = LibraryMerge.join(repository, theirs, known, agreed)
        val left: Found
        val writes = found == null || LibraryMerge.lacks(theirs, joined.merged)
        if (found != null && !writes) {
            left = found
            save(agreed.both(joined.library, theirs, known))
        } else {
            val next = agreed.sending(joined.library, known, theirs, joined.merged)
            left = upload(token, found?.id, joined.merged.toJson(next.last.revs))
            save(next)
        }
        settled = left.modifiedTime to joined.lists
        Done(joined.changed, writes)
    }

    /** Deletes the file, or throws. */
    suspend fun delete(token: String) = withContext(Dispatchers.IO) {
        // One file, unless two devices made theirs at the same moment.
        var left = 20
        while (true) {
            val found = find(token) ?: break
            if (left-- == 0) error("Drive: files still there")
            call(token, Request.Builder().url(url("drive/v3/files/${found.id}")).delete())
        }
        settled = null
    }

    private fun url(path: String, vararg query: Pair<String, String>): HttpUrl = api.newBuilder().addPathSegments(path).apply {
        for ((name, value) in query) addQueryParameter(name, value)
    }.build()

    private fun call(token: String, request: Request.Builder): String =
        http.newCall(request.header("Authorization", "Bearer $token").build()).execute().use { r ->
            val body = r.body?.string().orEmpty()
            if (r.code == 403 && "storageQuotaExceeded" in body) throw PlainError(R.string.drive_full, "Drive is full")
            if (!r.isSuccessful) error("Drive ${r.code}: ${body.take(200)}")
            body
        }

    private fun found(file: JsonObject): Found = Found(file.get("id").asString, file.get("modifiedTime")?.asString)

    private fun find(token: String): Found? {
        val body = call(
            token,
            Request.Builder().url(
                url(
                    "drive/v3/files",
                    "spaces" to "appDataFolder",
                    "q" to "name = '$FILE_NAME' and trashed = false",
                    "fields" to "files(id,modifiedTime)",
                    "orderBy" to "modifiedTime desc",
                )
            ),
        )
        return JsonParser.parseString(body).asJsonObject.getAsJsonArray("files")?.firstOrNull()?.let { found(it.asJsonObject) }
    }

    private fun download(token: String, id: String): JsonObject =
        JsonParser.parseString(call(token, Request.Builder().url(url("drive/v3/files/$id", "alt" to "media")))).asJsonObject

    private fun upload(token: String, id: String?, library: JsonObject): Found {
        library.addProperty("format", 1)
        library.addProperty("updatedAt", System.currentTimeMillis())
        library.addProperty("device", "phone")
        val bytes = library.toString().toByteArray()
        val left = "fields" to "id,modifiedTime"
        val request = if (id != null) {
            Request.Builder().url(url("upload/drive/v3/files/$id", "uploadType" to "media", left))
                .patch(bytes.toRequestBody("application/json".toMediaType()))
        } else {
            val boundary = "lfly${System.nanoTime()}"
            val meta = JsonObject().apply {
                addProperty("name", FILE_NAME)
                add("parents", JsonArray().apply { add("appDataFolder") })
                addProperty("mimeType", "application/json")
            }
            val head = "--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$meta\r\n--$boundary\r\nContent-Type: application/json\r\n\r\n"
            val tail = "\r\n--$boundary--\r\n"
            Request.Builder().url(url("upload/drive/v3/files", "uploadType" to "multipart", left))
                .post((head.toByteArray() + bytes + tail.toByteArray()).toRequestBody("multipart/related; boundary=$boundary".toMediaType()))
        }
        return found(JsonParser.parseString(call(token, request)).asJsonObject)
    }
}
