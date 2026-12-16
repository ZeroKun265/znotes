package com.zerokun265.znotes

import android.content.Context
import android.util.Log
import com.zerokun265.znotes.core.AppSettings
import com.zerokun265.znotes.core.SettingsCodec
import java.io.File

/**
 * Owns settings.json under filesDir using synchronized temp+rename writes.
 */
class SettingsStore(private val context: Context) {
    private val file = File(context.filesDir, "settings.json")

    fun load(): AppSettings = synchronized(ioLock) {
        return try {
            if (file.exists() && file.length() > 0) {
                file.inputStream().use { SettingsCodec.read(it) }
            } else {
                AppSettings()
            }
        } catch (e: Exception) {
            Log.w(TAG, "settings load failed, using defaults", e)
            AppSettings()
        }
    }

    fun save(settings: AppSettings) = synchronized(ioLock) {
        val parent = file.parentFile ?: context.filesDir
        if (!parent.exists()) parent.mkdirs()
        val tmp = File(parent, "${file.name}.tmp")
        try {
            tmp.outputStream().use { SettingsCodec.write(settings, it) }
            if (!tmp.renameTo(file)) {
                file.outputStream().use { SettingsCodec.write(settings, it) }
                tmp.delete()
            }
        } catch (e: Exception) {
            Log.w(TAG, "settings save failed", e)
            tmp.delete()
        }
    }

    companion object {
        private const val TAG = "SettingsStore"
        private val ioLock = Any()
    }
}
