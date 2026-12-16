package com.zerokun265.znotes.core

import kotlinx.serialization.Serializable

/** A named colored tag. Shared across folders and notes. */
@Serializable
data class Tag(val id: String, val name: String, val color: String = "#FF3366CC")

/**
 * A folder that groups notes. [parentId] is null for a root folder.
 * A folder cannot be its own parent nor placed inside one of its descendants.
 */
@Serializable
data class Folder(
    val id: String,
    val name: String,
    val parentId: String? = null,
    val color: String = "#FF3366CC",
    val icon: String = "📁",
    val tagIds: List<String> = emptyList(),
    val created: Long = 0L,
    val modified: Long = 0L,
    val sortOrder: Int = 0,
    val deletedAt: Long? = null
)

/** A notebook or infinite whiteboard. Stored on disk as notes/<id>.onote. */
@Serializable
data class Note(
    val id: String,
    val title: String,
    val folderId: String? = null,
    val tagIds: List<String> = emptyList(),
    val modified: Long = 0L,
    val created: Long = 0L,
    val sortOrder: Int = 0,
    val deletedAt: Long? = null,
    val kind: NoteKind = NoteKind.NOTEBOOK,
    val template: PageTemplate = PageTemplate.PLAIN,
    val patternSpacing: Float = TemplateSpec.DEFAULT_SPACING,
    val patternColor: String = "#FF808080",
    val paperColor: String = "#FFFFFFFF",
    val pageCount: Int = 1,
    val cover: CoverStyle = CoverStyle.NONE,
    val locked: Boolean = false,
    val favorite: Boolean = false
)
