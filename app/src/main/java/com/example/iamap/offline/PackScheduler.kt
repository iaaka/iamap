package com.example.iamap.offline

import android.content.Context
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager

object PackScheduler {
    const val TAG_DOWNLOAD = "pack_download"
    private const val UNIQUE_QUEUE = "pack_download_queue"
    fun packTag(packId: String) = "pack:$packId"

    fun enqueueDownload(
        context: Context,
        packId: String,
        packName: String,
        bbox: BBox,
        minZ: Int,
        maxZ: Int,
        apiKey: String
    ) {
        val input = Data.Builder()
            .putString(DownloadPackWorker.KEY_PACK_ID, packId)
            .putString(DownloadPackWorker.KEY_NAME, packName)
            .putString(DownloadPackWorker.KEY_BBOX_WGS84, "${bbox.minLon},${bbox.minLat},${bbox.maxLon},${bbox.maxLat}")
            .putInt(DownloadPackWorker.KEY_MIN_Z, minZ)
            .putInt(DownloadPackWorker.KEY_MAX_Z, maxZ)
            .putString(DownloadPackWorker.KEY_API_KEY, apiKey)
            .build()

        val request = OneTimeWorkRequestBuilder<DownloadPackWorker>()
            .setInputData(input)
            .addTag(TAG_DOWNLOAD)
            .addTag(packTag(packId))
            .build()

        // Queue downloads sequentially to avoid multiple simultaneous FGS in background.
        WorkManager.getInstance(context)
            .beginUniqueWork(UNIQUE_QUEUE, ExistingWorkPolicy.APPEND, request)
            .enqueue()
    }
}
