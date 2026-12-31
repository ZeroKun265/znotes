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
        val mergedOutlines = mutableListOf<OutlineEntry>()
        val mergedAudio = mutableListOf<AudioClip>()

        fun remapAsset(docIdx: Int, doc: NotebookDoc, oldPath: String?): String? {
            if (oldPath == null) return null
            // Preserve unmaterialized local sidecar references instead of mapping to a missing assets/ entry
            if (oldPath.startsWith("file:") && oldPath !in doc.assets) return oldPath
            val filePart = oldPath.removePrefix("assets/").replace('/', '_')
            val remapped = "assets/m${docIdx}_$filePart"
            if (remapped !in mergedAssets) {
                doc.assets[oldPath]?.let { mergedAssets[remapped] = it }
            }
            return remapped
        }

        docs.forEachIndexed { docIdx, doc ->
            val pageOffset = mergedPages.size
            val audioIdMap = HashMap<String, String>()
            doc.audioClips.forEach { clip ->
                val newClipId = "m${docIdx}_${clip.id}"
                audioIdMap[clip.id] = newClipId
                val newAudioPath = remapAsset(docIdx, doc, clip.assetPath) ?: clip.assetPath
                mergedAudio.add(clip.copy(id = newClipId, assetPath = newAudioPath))
            }
            doc.outlines.forEach { entry ->
                mergedOutlines.add(entry.copy(pageIndex = entry.pageIndex + pageOffset))
            }
            doc.pages.forEach { page ->
                val newBg = remapAsset(docIdx, doc, page.backgroundAsset)
                val newPdf = remapAsset(docIdx, doc, page.pdfAssetPath)
                val newObjects = page.objects.map { obj ->
                    obj.copy(
                        assetPath = remapAsset(docIdx, doc, obj.assetPath),
                        linkPageIndex = obj.linkPageIndex?.let { it + pageOffset }
                    )
                }
                val newStrokes = if (audioIdMap.isEmpty()) {
                    page.strokes
                } else {
                    page.strokes.map { s ->
                        val mappedId = s.audioClipId?.let { audioIdMap[it] ?: it }
                        if (mappedId == s.audioClipId) s else s.copy(audioClipId = mappedId)
                    }
                }
                mergedPages.add(
                    page.copy(
                        backgroundAsset = newBg,
                        pdfAssetPath = newPdf,
                        objects = newObjects,
                        strokes = newStrokes
                    )
                )
            }
        }

        val first = docs.first()
        return NotebookDoc(
            kind = NoteKind.NOTEBOOK,
            defaultTemplate = first.defaultTemplate,
            pages = mergedPages,
            outlines = mergedOutlines,
            audioClips = mergedAudio,
            assets = mergedAssets
        )
    }
}
