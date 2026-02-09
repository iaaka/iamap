package com.example.iamap.offline

import kotlin.math.floor

object BngGrid {
    const val TILE_SIZE = 256
    const val MIN_EASTING = -238375.0
    const val MAX_EASTING = 900000.0
    const val MIN_NORTHING = 0.0
    const val MAX_NORTHING = 1376256.0

    private val RESOLUTIONS = doubleArrayOf(
        896.0, 448.0, 224.0, 112.0, 56.0, 28.0, 14.0, 7.0, 3.5, 1.75
    )

    fun resolution(z: Int): Double = RESOLUTIONS[z]

    fun tileXY(easting: Double, northing: Double, z: Int): Pair<Int, Int> {
        val res = resolution(z)
        val x = floor((easting - MIN_EASTING) / (TILE_SIZE * res)).toInt()
        val y = floor((MAX_NORTHING - northing) / (TILE_SIZE * res)).toInt()
        return x to y
    }

    fun tileBounds(x: Int, y: Int, z: Int): BngBounds {
        val res = resolution(z)
        val minE = MIN_EASTING + x * TILE_SIZE * res
        val maxE = minE + TILE_SIZE * res
        val maxN = MAX_NORTHING - y * TILE_SIZE * res
        val minN = maxN - TILE_SIZE * res
        return BngBounds(minE, minN, maxE, maxN)
    }

    fun isInside(easting: Double, northing: Double): Boolean {
        return easting >= MIN_EASTING && easting <= MAX_EASTING &&
            northing >= MIN_NORTHING && northing <= MAX_NORTHING
    }
}

data class BngBounds(
    val minE: Double,
    val minN: Double,
    val maxE: Double,
    val maxN: Double
)
