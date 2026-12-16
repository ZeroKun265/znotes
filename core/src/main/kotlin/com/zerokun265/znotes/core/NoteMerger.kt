package com.zerokun265.znotes.core

/**
 * Merges multiple [NotebookDoc] instances into a single multi-page [NotebookDoc]
 * while keeping all originals untouched and avoiding asset path collisions.
 */
object NoteMerger {

    fun merge(docs: List<NotebookDoc>): NotebookDoc {
        require(docs.isNotEmpty()) { "At least one notebook is required to merge" }
        require(docs.none { it.kind == NoteKind.WHITEBOARD }) { "Whiteboards cannot be merged" }
        val mergedPages = mutableListOf<Page>()
        val mergedAssets = LinkedHashMap<String, ByteArray>()

        docs.forEachIndexed { docIdx, doc ->
            doc.pages.forEach { page ->
                val oldAsset = page.backgroundAsset
                val newAsset = if (oldAsset != null) {
                    val bytes = doc.assets[oldAsset]
                    val filePart = oldAsset.removePrefix("assets/").replace('/', '_')
                    val remapped = "assets/m${docIdx}_$filePart"
                    if (bytes != null) mergedAssets[remapped] = bytes
                    remapped
                } else {
                    null
                }
                mergedPages.add(page.copy(backgroundAsset = newAsset))
            }
        }

        val first = docs.first()
        return NotebookDoc(
            kind = NoteKind.NOTEBOOK,
            defaultTemplate = first.defaultTemplate,
            pages = mergedPages,
            assets = mergedAssets
        )
    }
}
