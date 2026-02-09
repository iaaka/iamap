package com.example.iamap.offline

import android.content.Context
import org.json.JSONObject
import java.io.File

data class PackManifest(
    val id: String,
    val name: String,
    val minOsZoom: Int,
    val maxOsZoom: Int,
    val minWmZoom: Int,
    val maxWmZoom: Int,
    val bbox: BBox
)

object PackRegistry {
    fun list(context: Context): List<PackManifest> {
        val dir = context.filesDir.resolve("packs")
        if (!dir.exists()) return emptyList()
        return dir.listFiles { file -> file.extension == "json" }?.mapNotNull { file ->
            readManifest(file)
        }?.sortedBy { it.name } ?: emptyList()
    }

    fun writeManifest(context: Context, manifest: PackManifest) {
        val dir = context.filesDir.resolve("packs").apply { mkdirs() }
        val file = dir.resolve("${manifest.id}.json")
        file.writeText(toJson(manifest).toString())
    }

    fun delete(context: Context, id: String) {
        val dir = context.filesDir.resolve("packs")
        dir.resolve("$id.mbtiles").delete()
        dir.resolve("$id.json").delete()
        dir.resolve("$id.tmp.mbtiles").delete()
    }

    private fun readManifest(file: File): PackManifest? {
        return try {
            val json = JSONObject(file.readText())
            PackManifest(
                id = json.getString("id"),
                name = json.getString("name"),
                minOsZoom = json.getInt("minOsZoom"),
                maxOsZoom = json.getInt("maxOsZoom"),
                minWmZoom = json.getInt("minWmZoom"),
                maxWmZoom = json.getInt("maxWmZoom"),
                bbox = BBox(
                    json.getDouble("minLon"),
                    json.getDouble("minLat"),
                    json.getDouble("maxLon"),
                    json.getDouble("maxLat")
                )
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun toJson(manifest: PackManifest): JSONObject {
        return JSONObject()
            .put("id", manifest.id)
            .put("name", manifest.name)
            .put("minOsZoom", manifest.minOsZoom)
            .put("maxOsZoom", manifest.maxOsZoom)
            .put("minWmZoom", manifest.minWmZoom)
            .put("maxWmZoom", manifest.maxWmZoom)
            .put("minLon", manifest.bbox.minLon)
            .put("minLat", manifest.bbox.minLat)
            .put("maxLon", manifest.bbox.maxLon)
            .put("maxLat", manifest.bbox.maxLat)
    }
}
