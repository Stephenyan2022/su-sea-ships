package com.stmac.radarui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File

class TileCache(private val root: File) {
    private val memory = object : LinkedHashMap<String, Bitmap>(24, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?): Boolean = size > 32
    }
    private val failedAt = HashMap<String, Long>()

    fun obtain(tile: TileId): Bitmap? {
        val key = tile.key()
        synchronized(memory) {
            memory[key]?.let { return it }
        }
        val file = file(tile)
        if (file.exists()) {
            if (System.currentTimeMillis() - file.lastModified() > WEEK_MS) {
                file.delete()
            } else {
                val decoded = BitmapFactory.decodeFile(file.absolutePath)
                if (decoded != null) {
                    remember(key, decoded)
                    return decoded
                }
                file.delete()
            }
        }
        val failed = synchronized(failedAt) { failedAt[key] }
        if (failed != null && System.currentTimeMillis() - failed < FAIL_MS) return null
        return try {
            val result = HttpBytes.get(tile.url(), 12_000)
            if (result.code == 200 && result.bytes.size >= 32) {
                val bitmap = BitmapFactory.decodeByteArray(result.bytes, 0, result.bytes.size)
                if (bitmap == null) {
                    markFailed(key)
                    null
                } else {
                    file.parentFile?.mkdirs()
                    file.writeBytes(result.bytes)
                    remember(key, bitmap)
                    bitmap
                }
            } else {
                markFailed(key)
                null
            }
        } catch (_: Exception) {
            markFailed(key)
            null
        }
    }

    private fun file(tile: TileId) = File(root, "${tile.z}/${tile.x}/${tile.y}.png")

    private fun markFailed(key: String) {
        synchronized(failedAt) { failedAt[key] = System.currentTimeMillis() }
    }

    private fun remember(key: String, bmp: Bitmap) {
        synchronized(memory) { memory[key] = bmp }
        synchronized(failedAt) { failedAt.remove(key) }
    }

    companion object {
        private const val FAIL_MS = 600_000L
        private const val WEEK_MS = 604_800_000L
    }
}
