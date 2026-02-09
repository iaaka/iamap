package com.example.iamap.offline

import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.ln
import kotlin.math.sinh
import kotlin.math.tan

object WebMercator {
    private const val TILE_SIZE = 256
    private const val INITIAL_RESOLUTION = 156543.03392804097

    fun resolution(z: Int): Double = INITIAL_RESOLUTION / (1 shl z)

    fun zoomForResolution(res: Double): Int {
        val z = kotlin.math.log2(INITIAL_RESOLUTION / res)
        return z.toInt().coerceIn(0, 22)
    }

    fun lonLatToTileXY(lon: Double, lat: Double, z: Int): Pair<Int, Int> {
        val n = 1 shl z
        val x = ((lon + 180.0) / 360.0 * n).toInt().coerceIn(0, n - 1)
        val latRad = Math.toRadians(lat.coerceIn(-85.05112878, 85.05112878))
        val y = ((1.0 - ln(tan(latRad) + 1.0 / kotlin.math.cos(latRad)) / PI) / 2.0 * n)
            .toInt()
            .coerceIn(0, n - 1)
        return x to y
    }

    fun tilePixelToLonLat(z: Int, x: Int, y: Int, px: Int, py: Int): LonLat {
        val n = 1 shl z
        val globalPx = x * TILE_SIZE + px + 0.5
        val globalPy = y * TILE_SIZE + py + 0.5
        val lon = globalPx / (n.toDouble() * TILE_SIZE) * 360.0 - 180.0
        val mercY = PI * (1.0 - 2.0 * globalPy / (n.toDouble() * TILE_SIZE))
        val lat = Math.toDegrees(atan(sinh(mercY)))
        return LonLat(lon, lat)
    }
}

data class LonLat(
    val lon: Double,
    val lat: Double
)
