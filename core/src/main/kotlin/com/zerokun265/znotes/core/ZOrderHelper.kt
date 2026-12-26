package com.zerokun265.znotes.core

/** Z-order manipulation actions for page objects and selected strokes. */
enum class ZOrderAction {
    BRING_FORWARD,
    SEND_BACKWARD,
    BRING_TO_FRONT,
    SEND_TO_BACK
}

/**
 * Pure-Kotlin Z-order manipulation within a page's active layer.
 *
 * Within each layer, rendering order is:
 * 1. Objects with `aboveInk == false` (in list order)
 * 2. Layer strokes (in list order)
 * 3. Objects with `aboveInk == true` (in list order)
 *
 * Moving an object Forward across the top of below-ink objects promotes it
 * above ink (`aboveInk = true`) when the layer has strokes; moving Backward
 * from the bottom of above-ink objects demotes it below ink (`aboveInk = false`).
 */
object ZOrderHelper {

    /**
     * Returns objects on [layerId] ordered from topmost visual element down to bottommost,
     * for accurate hit-testing when objects overlap.
     */
    fun orderedForHitTest(objects: List<PageObject>, layerId: String): List<PageObject> {
        val above = mutableListOf<PageObject>()
        val below = mutableListOf<PageObject>()
        for (o in objects) {
            if (o.layerId != layerId) continue
            if (o.aboveInk) above.add(o) else below.add(o)
        }
        val out = ArrayList<PageObject>(above.size + below.size)
        for (i in above.lastIndex downTo 0) out.add(above[i])
        for (i in below.lastIndex downTo 0) out.add(below[i])
        return out
    }

    /**
     * Reorders the object with [targetId] according to [action].
     * Returns the updated object list, or `null` if the action produces no change.
     */
    fun reorderObject(
        objects: List<PageObject>,
        targetId: String,
        hasLayerStrokes: Boolean,
        action: ZOrderAction
    ): List<PageObject>? {
        val target = objects.firstOrNull { it.id == targetId } ?: return null
        val layerId = target.layerId
        val others = objects.filterNot { it.layerId == layerId }
        val below = objects.filter { it.layerId == layerId && !it.aboveInk }.toMutableList()
        val above = objects.filter { it.layerId == layerId && it.aboveInk }.toMutableList()

        val changed = when (action) {
            ZOrderAction.BRING_TO_FRONT -> {
                val wantAbove = hasLayerStrokes || above.isNotEmpty() || target.aboveInk
                if (wantAbove) {
                    if (target.aboveInk && above.lastOrNull()?.id == targetId) false
                    else {
                        below.removeAll { it.id == targetId }
                        above.removeAll { it.id == targetId }
                        above.add(target.copy(aboveInk = true))
                        true
                    }
                } else {
                    if (below.lastOrNull()?.id == targetId) false
                    else {
                        below.removeAll { it.id == targetId }
                        below.add(target.copy(aboveInk = false))
                        true
                    }
                }
            }

            ZOrderAction.SEND_TO_BACK -> {
                if (!target.aboveInk && below.firstOrNull()?.id == targetId) false
                else {
                    below.removeAll { it.id == targetId }
                    above.removeAll { it.id == targetId }
                    below.add(0, target.copy(aboveInk = false))
                    true
                }
            }

            ZOrderAction.BRING_FORWARD -> {
                if (!target.aboveInk) {
                    val idx = below.indexOfFirst { it.id == targetId }
                    if (idx < 0) false
                    else if (idx < below.lastIndex) {
                        below.removeAt(idx)
                        below.add(idx + 1, target)
                        true
                    } else if (hasLayerStrokes || above.isNotEmpty()) {
                        below.removeAt(idx)
                        above.add(0, target.copy(aboveInk = true))
                        true
                    } else false
                } else {
                    val idx = above.indexOfFirst { it.id == targetId }
                    if (idx < 0 || idx >= above.lastIndex) false
                    else {
                        above.removeAt(idx)
                        above.add(idx + 1, target)
                        true
                    }
                }
            }

            ZOrderAction.SEND_BACKWARD -> {
                if (target.aboveInk) {
                    val idx = above.indexOfFirst { it.id == targetId }
                    if (idx < 0) false
                    else if (idx > 0) {
                        above.removeAt(idx)
                        above.add(idx - 1, target)
                        true
                    } else {
                        above.removeAt(idx)
                        below.add(target.copy(aboveInk = false))
                        true
                    }
                } else {
                    val idx = below.indexOfFirst { it.id == targetId }
                    if (idx <= 0) false
                    else {
                        below.removeAt(idx)
                        below.add(idx - 1, target)
                        true
                    }
                }
            }
        }

        if (!changed) return null
        return others + below + above
    }

    /**
     * Reorders a set of selected strokes (matched by reference identity via [isSelected])
     * within [layerId] according to [action]. Returns `null` if unchanged.
     */
    fun reorderStrokes(
        strokes: List<Stroke>,
        layerId: String,
        action: ZOrderAction,
        isSelected: (Stroke) -> Boolean
    ): List<Stroke>? {
        val layerIndices = strokes.indices.filter { strokes[it].layerId == layerId }
        if (layerIndices.size <= 1) return null
        val layerList = layerIndices.map { strokes[it] }.toMutableList()
        val selMask = layerList.map { isSelected(it) }
        if (selMask.none { it } || selMask.all { it }) return null

        val nextLayer: List<Stroke> = when (action) {
            ZOrderAction.BRING_TO_FRONT -> {
                val unselected = layerList.filterNot(isSelected)
                val selected = layerList.filter(isSelected)
                unselected + selected
            }
            ZOrderAction.SEND_TO_BACK -> {
                val selected = layerList.filter(isSelected)
                val unselected = layerList.filterNot(isSelected)
                selected + unselected
            }
            ZOrderAction.BRING_FORWARD -> {
                val copy = layerList.toMutableList()
                for (i in copy.lastIndex - 1 downTo 0) {
                    if (isSelected(copy[i]) && !isSelected(copy[i + 1])) {
                        val tmp = copy[i]
                        copy[i] = copy[i + 1]
                        copy[i + 1] = tmp
                    }
                }
                copy
            }
            ZOrderAction.SEND_BACKWARD -> {
                val copy = layerList.toMutableList()
                for (i in 1 until copy.size) {
                    if (isSelected(copy[i]) && !isSelected(copy[i - 1])) {
                        val tmp = copy[i]
                        copy[i] = copy[i - 1]
                        copy[i - 1] = tmp
                    }
                }
                copy
            }
        }

        var changed = false
        for (i in layerList.indices) {
            if (layerList[i] !== nextLayer[i]) {
                changed = true
                break
            }
        }
        if (!changed) return null

        val result = strokes.toMutableList()
        for (k in layerIndices.indices) {
            result[layerIndices[k]] = nextLayer[k]
        }
        return result
    }
}
