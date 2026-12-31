package com.zerokun265.znotes.core

/**
 * Pure-Kotlin 3-way file sync planner comparing:
 * - [localFiles]: current files on this device
 * - [remoteFiles]: current files on the remote target
 * - [baseFiles]: files as of the last successful sync (empty on first sync)
 *
 * Guarantees zero silent data loss under [SyncConflictPolicy.KEEP_BOTH].
 */
object SyncPlanner {

    fun plan(
        localFiles: Map<String, SyncFileMeta>,
        remoteFiles: Map<String, SyncFileMeta>,
        baseFiles: Map<String, SyncFileMeta>,
        conflictPolicy: SyncConflictPolicy = SyncConflictPolicy.KEEP_BOTH
    ): List<SyncPlanItem> {
        val allPaths = LinkedHashSet<String>()
        allPaths.addAll(localFiles.keys)
        allPaths.addAll(remoteFiles.keys)
        allPaths.addAll(baseFiles.keys)

        val plan = ArrayList<SyncPlanItem>(allPaths.size)
        for (path in allPaths.sorted()) {
            val local = localFiles[path]
            val remote = remoteFiles[path]
            val base = baseFiles[path]

            val action = decide(local, remote, base, conflictPolicy)
            plan.add(SyncPlanItem(path, action, local, remote))
        }
        return plan
    }

    private fun decide(
        local: SyncFileMeta?,
        remote: SyncFileMeta?,
        base: SyncFileMeta?,
        policy: SyncConflictPolicy
    ): SyncActionKind {
        // Both absent (already deleted on both sides)
        if (local == null && remote == null) return SyncActionKind.NOOP

        // Present on both sides
        if (local != null && remote != null) {
            if (local.sha256 == remote.sha256) return SyncActionKind.NOOP
            if (base != null) {
                val localChanged = local.sha256 != base.sha256
                val remoteChanged = remote.sha256 != base.sha256
                if (localChanged && !remoteChanged) return SyncActionKind.UPLOAD
                if (!localChanged && remoteChanged) return SyncActionKind.DOWNLOAD
            }
            // True conflict: both sides created/edited differently
            return when (policy) {
                SyncConflictPolicy.KEEP_BOTH -> SyncActionKind.CONFLICT_DUPLICATE
                SyncConflictPolicy.LOCAL_WINS -> SyncActionKind.UPLOAD
                SyncConflictPolicy.REMOTE_WINS -> SyncActionKind.DOWNLOAD
                SyncConflictPolicy.NEWEST_WINS ->
                    if (local.modifiedMs >= remote.modifiedMs) SyncActionKind.UPLOAD else SyncActionKind.DOWNLOAD
            }
        }

        // Only local exists
        if (local != null && remote == null) {
            return if (base == null) {
                // Brand-new local file
                SyncActionKind.UPLOAD
            } else if (local.sha256 == base.sha256) {
                // Unchanged locally, intentionally deleted on remote -> propagate delete
                SyncActionKind.DELETE_LOCAL
            } else {
                // Edited locally while deleted on remote -> preserve edit by re-uploading
                SyncActionKind.UPLOAD
            }
        }

        // Only remote exists
        if (local == null && remote != null) {
            return if (base == null) {
                // Brand-new remote file
                SyncActionKind.DOWNLOAD
            } else if (remote.sha256 == base.sha256) {
                // Unchanged on remote, intentionally deleted locally -> propagate delete
                SyncActionKind.DELETE_REMOTE
            } else {
                // Edited on remote while deleted locally -> preserve edit by downloading
                SyncActionKind.DOWNLOAD
            }
        }

        return SyncActionKind.NOOP
    }
}
