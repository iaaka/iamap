package com.example.iamap.offline

import android.content.Context
import android.content.pm.ServiceInfo
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.ForegroundInfo
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import okhttp3.OkHttpClient
import kotlin.math.max
import kotlin.math.min

class DownloadPackWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val packId = inputData.getString(KEY_PACK_ID) ?: return Result.failure(failure("Missing pack_id"))
        val bboxRaw = inputData.getString(KEY_BBOX_WGS84) ?: return Result.failure(failure("Missing bbox"))
        val minZ = inputData.getInt(KEY_MIN_Z, 0)
        val maxZ = inputData.getInt(KEY_MAX_Z, 9)
        val packName = inputData.getString(KEY_NAME) ?: packId
        val apiKey = inputData.getString(KEY_API_KEY) ?: ApiConfig.osApiKey(applicationContext)
        if (apiKey == "REPLACE_ME") return Result.failure(failure("Missing OS API key"))

        return try {
            setForeground(createForegroundInfo(packId, packName, 0, 0))
            val bbox = BBox.parse(bboxRaw)
            val tempFile = PackFiles.tempPackFile(applicationContext, packId)
            val finalFile = PackFiles.packFile(applicationContext, packId)
            if (tempFile.exists()) tempFile.delete()
            val store = MbtilesStore(tempFile)
            val reprojector = TileReprojector()
            val downloader = OsTileDownloader(apiKey, OkHttpClient())
            val sourceCache = OsTileCache(downloader)

            var totalTiles = 0L
            var wmMin = Int.MAX_VALUE
            var wmMax = Int.MIN_VALUE
            for (osZ in minZ..maxZ) {
                val wmZ = WebMercator.zoomForResolution(BngGrid.resolution(osZ))
                wmMin = minOf(wmMin, wmZ)
                wmMax = maxOf(wmMax, wmZ)
                val (minX, minY, maxX, maxY) = WebMercatorTileRange.fromBbox(bbox, wmZ)
                totalTiles += (maxX - minX + 1L) * (maxY - minY + 1L)
            }
            if (totalTiles <= 0L) {
                return Result.failure(failure("No tiles in bbox/zoom range"))
            }

            var doneTiles = 0L
            var totalDownloadMs = 0L
            var totalReprojectMs = 0L
            val progressStep = 1L
            setProgress(progress("Starting", doneTiles, totalTiles, 0, 0, 0, 0, false))
            setForeground(createForegroundInfo(packId, packName, doneTiles, totalTiles))

            var inTransaction = false
            store.beginTransaction()
            inTransaction = true
            try {
                for (osZ in minZ..maxZ) {
                    val wmZ = WebMercator.zoomForResolution(BngGrid.resolution(osZ))
                    val (minX, minY, maxX, maxY) = WebMercatorTileRange.fromBbox(bbox, wmZ)
                    for (x in minX..maxX) {
                        for (y in minY..maxY) {
                            val startReproject = System.currentTimeMillis()
                            val png = try {
                                reprojector.reprojectTile(wmZ, x, y, osZ) { srcZ, srcX, srcY ->
                                    sourceCache.get(srcZ, srcX, srcY)
                                }
                            } catch (e: Exception) {
                                val err = sourceCache.lastError ?: e.message ?: "Tile fetch failed for osZ=$osZ wmZ=$wmZ $x/$y"
                                throw IllegalStateException(err)
                            }
                            val reprojectMs = System.currentTimeMillis() - startReproject
                            totalReprojectMs += reprojectMs
                            totalDownloadMs += sourceCache.lastFetchMs
                            store.putTile(wmZ, x, y, png)
                            doneTiles++
                            if (doneTiles % progressStep == 0L) {
                                setProgress(
                                    progress(
                                        "Reprojecting",
                                        doneTiles,
                                        totalTiles,
                                        totalDownloadMs,
                                        totalReprojectMs,
                                        sourceCache.lastFetchMs,
                                        reprojectMs,
                                        sourceCache.lastHit
                                    )
                                )
                                setForeground(createForegroundInfo(packId, packName, doneTiles, totalTiles))
                            }
                        }
                    }
                }
                setProgress(progress("Finalizing", doneTiles, totalTiles, totalDownloadMs, totalReprojectMs, 0, 0, false))
                setForeground(createForegroundInfo(packId, packName, doneTiles, totalTiles))
                store.setMetadata("name", packName)
                store.setMetadata("bounds", "${bbox.minLon},${bbox.minLat},${bbox.maxLon},${bbox.maxLat}")
                store.setMetadata("minzoom", wmMin.toString())
                store.setMetadata("maxzoom", wmMax.toString())
                store.setTransactionSuccessful()
            } finally {
                if (inTransaction) {
                    store.endTransaction()
                }
            }

            store.close()
            sourceCache.clear()

            if (finalFile.exists()) finalFile.delete()
            if (!tempFile.renameTo(finalFile)) {
                throw IllegalStateException("Failed to finalize pack file")
            }

            PackRegistry.writeManifest(
                applicationContext,
                PackManifest(
                    id = packId,
                    name = packName,
                    minOsZoom = minZ,
                    maxOsZoom = maxZ,
                    minWmZoom = wmMin,
                    maxWmZoom = wmMax,
                    bbox = bbox
                )
            )

            Result.success(resultData(doneTiles, totalTiles, totalDownloadMs, totalReprojectMs))
        } catch (e: Exception) {
            Result.failure(failure(e.message ?: "Download failed"))
        }
    }

    companion object {
        private const val NOTIF_CHANNEL_ID = "iamap_downloads"
        const val KEY_PACK_ID = "pack_id"
        const val KEY_MIN_Z = "min_z"
        const val KEY_MAX_Z = "max_z"
        const val KEY_BBOX_WGS84 = "bbox_wgs84"
        const val KEY_API_KEY = "api_key"
        const val KEY_NAME = "name"
        const val KEY_ERROR = "error"
        const val KEY_PROGRESS_STATE = "progress_state"
        const val KEY_PROGRESS_DONE = "progress_done"
        const val KEY_PROGRESS_TOTAL = "progress_total"
        const val KEY_PROGRESS_DL_MS = "progress_dl_ms"
        const val KEY_PROGRESS_RP_MS = "progress_rp_ms"
        const val KEY_PROGRESS_LAST_DL_MS = "progress_last_dl_ms"
        const val KEY_PROGRESS_LAST_RP_MS = "progress_last_rp_ms"
        const val KEY_PROGRESS_LAST_HIT = "progress_last_hit"
        const val KEY_RESULT_DONE = "result_done"
        const val KEY_RESULT_TOTAL = "result_total"
        const val KEY_RESULT_DL_MS = "result_dl_ms"
        const val KEY_RESULT_RP_MS = "result_rp_ms"
    }

    private fun failure(message: String) =
        androidx.work.Data.Builder().putString(KEY_ERROR, message).build()

    private fun progress(
        state: String,
        done: Long,
        total: Long,
        totalDlMs: Long,
        totalRpMs: Long,
        lastDlMs: Long,
        lastRpMs: Long,
        lastHit: Boolean
    ) =
        androidx.work.Data.Builder()
            .putString(KEY_PROGRESS_STATE, state)
            .putLong(KEY_PROGRESS_DONE, done)
            .putLong(KEY_PROGRESS_TOTAL, total)
            .putLong(KEY_PROGRESS_DL_MS, totalDlMs)
            .putLong(KEY_PROGRESS_RP_MS, totalRpMs)
            .putLong(KEY_PROGRESS_LAST_DL_MS, lastDlMs)
            .putLong(KEY_PROGRESS_LAST_RP_MS, lastRpMs)
            .putBoolean(KEY_PROGRESS_LAST_HIT, lastHit)
            .build()

    private fun resultData(done: Long, total: Long, dlMs: Long, rpMs: Long) =
        androidx.work.Data.Builder()
            .putLong(KEY_RESULT_DONE, done)
            .putLong(KEY_RESULT_TOTAL, total)
            .putLong(KEY_RESULT_DL_MS, dlMs)
            .putLong(KEY_RESULT_RP_MS, rpMs)
            .build()

    private fun createForegroundInfo(packId: String, name: String, done: Long, total: Long): ForegroundInfo {
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                NOTIF_CHANNEL_ID,
                "Pack downloads",
                NotificationManager.IMPORTANCE_LOW
            )
            manager.createNotificationChannel(channel)
        }

        val progress = if (total > 0L) ((done * 100) / total).toInt() else 0
        val title = "Downloading: $name"
        val text = if (total > 0L) "$done/$total ($progress%)" else "Preparing..."

        val notification = NotificationCompat.Builder(applicationContext, NOTIF_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, progress, total == 0L)
            .build()

        val type = if (Build.VERSION.SDK_INT >= 29) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        return ForegroundInfo(notificationIdForPack(packId), notification, type)
    }

    private fun notificationIdForPack(packId: String): Int {
        return 1000 + (packId.hashCode() and 0x7fffffff) % 1000
    }
}

object PackFiles {
    fun packFile(context: Context, packId: String) =
        context.filesDir.resolve("packs").apply { mkdirs() }.resolve("$packId.mbtiles")

    fun tempPackFile(context: Context, packId: String) =
        context.filesDir.resolve("packs").apply { mkdirs() }.resolve("$packId.tmp.mbtiles")
}

class OsTileCache(private val downloader: OsTileDownloader) {
    private val cache = HashMap<Triple<Int, Int, Int>, ByteArray?>()
    var lastError: String? = null
        private set
    var lastFetchMs: Long = 0
        private set
    var lastHit: Boolean = false
        private set

    fun get(z: Int, x: Int, y: Int): ByteArray? {
        val key = Triple(z, x, y)
        if (cache.containsKey(key)) {
            lastFetchMs = 0
            lastHit = true
            return cache[key]
        }
        return try {
            val start = System.currentTimeMillis()
            val data = downloader.downloadTile(z, x, y)
            lastFetchMs = System.currentTimeMillis() - start
            lastHit = false
            cache[key] = data
            data
        } catch (e: Exception) {
            lastError = e.message
            cache[key] = null
            lastFetchMs = 0
            lastHit = false
            null
        }
    }

    fun clear() {
        cache.clear()
        lastError = null
        lastFetchMs = 0
        lastHit = false
    }
}

object WebMercatorTileRange {
    fun fromBbox(bbox: BBox, z: Int): TileRange {
        val (minX, minY) = WebMercator.lonLatToTileXY(bbox.minLon, bbox.maxLat, z)
        val (maxX, maxY) = WebMercator.lonLatToTileXY(bbox.maxLon, bbox.minLat, z)
        return TileRange(
            min(minX, maxX),
            min(minY, maxY),
            max(minX, maxX),
            max(minY, maxY)
        )
    }
}

data class TileRange(
    val minX: Int,
    val minY: Int,
    val maxX: Int,
    val maxY: Int
)
