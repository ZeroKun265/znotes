package com.zerokun265.znotes.core

import kotlinx.serialization.json.Json
import java.io.InputStream
import java.io.OutputStream

/**
 * Reads and writes settings.json (see docs/FORMAT.md). Readers ignore unknown keys
 * and reject a version newer than [VERSION].
 */
object SettingsCodec {
    const val VERSION = 1

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
        coerceInputValues = true
    }

    fun write(settings: AppSettings, out: OutputStream) {
        val normalized = settings.copy(version = VERSION)
        out.writer(Charsets.UTF_8).use { it.write(json.encodeToString(AppSettings.serializer(), normalized)) }
    }

    fun read(input: InputStream): AppSettings {
        val text = input.reader(Charsets.UTF_8).use { it.readText() }
        val loaded = json.decodeFromString(AppSettings.serializer(), text)
        if (loaded.version > VERSION) {
            throw IllegalArgumentException("settings version ${loaded.version} is newer than supported $VERSION")
        }
        return loaded
    }
}
