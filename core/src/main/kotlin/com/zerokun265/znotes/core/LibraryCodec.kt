package com.zerokun265.znotes.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Reads and writes library.json (see docs/FORMAT.md). Readers reject a newer
 * version than [VERSION] so an incompatible library from the future is never
 * silently downgraded.
 */
object LibraryCodec {
    const val VERSION = 1

    @Serializable
    private class LibraryFile(
        val version: Int = 0,
        val folders: List<Folder> = emptyList(),
        val notes: List<Note> = emptyList(),
        val tags: List<Tag> = emptyList()
    )

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    fun write(library: Library, out: java.io.OutputStream) {
        val file = LibraryFile(
            version = VERSION,
            folders = library.folders,
            notes = library.notes,
            tags = library.tags
        )
        out.writer(Charsets.UTF_8).use { it.write(json.encodeToString(file)) }
    }

    fun read(input: java.io.InputStream): Library {
        val file = json.decodeFromString(LibraryFile.serializer(),
            input.reader(Charsets.UTF_8).use { it.readText() })
        if (file.version > VERSION) {
            throw IllegalArgumentException("library version ${file.version} is newer than supported $VERSION")
        }
        return Library(folders = file.folders, notes = file.notes, tags = file.tags)
    }
}
