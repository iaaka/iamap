package com.example.iamap.offline

data class BBox(
    val minLon: Double,
    val minLat: Double,
    val maxLon: Double,
    val maxLat: Double
) {
    fun normalize(): BBox {
        val minX = minOf(minLon, maxLon)
        val maxX = maxOf(minLon, maxLon)
        val minY = minOf(minLat, maxLat)
        val maxY = maxOf(minLat, maxLat)
        return BBox(minX, minY, maxX, maxY)
    }

    companion object {
        fun parse(value: String): BBox {
            val parts = value.split(',')
            require(parts.size == 4) { "bbox must be minLon,minLat,maxLon,maxLat" }
            return BBox(
                parts[0].toDouble(),
                parts[1].toDouble(),
                parts[2].toDouble(),
                parts[3].toDouble()
            ).normalize()
        }
    }
}
