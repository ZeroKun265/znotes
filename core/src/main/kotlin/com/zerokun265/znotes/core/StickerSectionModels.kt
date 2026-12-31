package com.zerokun265.znotes.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class StickerSection(
    val id: String,
    val name: String
)

/**
 * Pure-Kotlin manifest for custom sticker tabs/sections (`filesDir/stickers/sections.json`).
 * Maps each custom sticker ID (imported image/SVG or saved vector snippet) to its user tab.
 */
@Serializable
data class StickerLibraryManifest(
    val version: Int = 1,
    val sections: List<StickerSection> = emptyList(),
    val itemSections: Map<String, String> = emptyMap()
)

object StickerManifestCodec {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
    }

    fun encode(manifest: StickerLibraryManifest): String =
        json.encodeToString(StickerLibraryManifest.serializer(), manifest)

    fun decode(raw: String): StickerLibraryManifest =
        runCatching { json.decodeFromString(StickerLibraryManifest.serializer(), raw) }
            .getOrDefault(StickerLibraryManifest())
}
