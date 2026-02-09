package com.example.iamap.offline

import android.content.Context
import java.io.File

class PackManager(private val context: Context) {
    private var activeStore: MbtilesStore? = null
    private val storeCache = object : LinkedHashMap<String, MbtilesStore>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, MbtilesStore>?): Boolean {
            if (size <= 4) return false
            eldest?.value?.close()
            return true
        }
    }

    init {
        setDefaultActiveIfExists()
    }

    fun setActivePack(file: File) {
        activeStore?.close()
        activeStore = MbtilesStore(file)
    }

    fun setActivePackId(packId: String) {
        setActivePack(PackFiles.packFile(context, packId))
    }

    fun setDefaultActiveIfExists() {
        val file = defaultPackFile()
        if (file.exists()) {
            setActivePack(file)
        }
    }

    fun clearActivePack() {
        activeStore?.close()
        activeStore = null
    }

    fun getActiveTile(z: Int, x: Int, y: Int): ByteArray? {
        return activeStore?.getTile(z, x, y)
    }

    fun getBestTile(z: Int, x: Int, y: Int): ByteArray? {
        val packs = PackRegistry.list(context)
            .sortedByDescending { it.maxWmZoom }
        for (pack in packs) {
            if (z < pack.minWmZoom || z > pack.maxWmZoom) continue
            val store = getStore(pack.id) ?: continue
            val tile = store.getTile(z, x, y)
            if (tile != null) return tile
        }
        return null
    }

    fun defaultPackFile(): File {
        return File(context.filesDir, "os_default.mbtiles")
    }

    fun deletePack(file: File) {
        if (file == defaultPackFile()) {
            clearActivePack()
        }
        if (file.exists()) {
            file.delete()
        }
    }

    private fun getStore(packId: String): MbtilesStore? {
        val existing = storeCache[packId]
        if (existing != null) return existing
        val file = PackFiles.packFile(context, packId)
        if (!file.exists()) return null
        val store = MbtilesStore(file)
        storeCache[packId] = store
        return store
    }
}
