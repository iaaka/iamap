package com.example.iamap.offline

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import org.locationtech.proj4j.CRSFactory
import org.locationtech.proj4j.CoordinateTransformFactory
import org.locationtech.proj4j.ProjCoordinate
import kotlin.math.floor

class TileReprojector {
    private val crsFactory = CRSFactory()
    private val ctFactory = CoordinateTransformFactory()

    private val wgs84 = crsFactory.createFromParameters(
        "WGS84",
        "+proj=longlat +datum=WGS84 +no_defs"
    )
    private val osgb = crsFactory.createFromParameters(
        "OSGB36",
        "+proj=tmerc +lat_0=49 +lon_0=-2 +k=0.9996012717 " +
            "+x_0=400000 +y_0=-100000 +ellps=airy " +
            "+towgs84=446.448,-125.157,542.06,0.15,0.247,0.842,-20.489 " +
            "+nadgrids=@null +units=m +no_defs"
    )

    private val wgsToOsgb = ctFactory.createTransform(wgs84, osgb)

    fun reprojectTile(
        wmZ: Int,
        x: Int,
        y: Int,
        srcZ: Int,
        sourceProvider: (srcZ: Int, srcX: Int, srcY: Int) -> ByteArray?
    ): ByteArray {
        val bitmap = Bitmap.createBitmap(BngGrid.TILE_SIZE, BngGrid.TILE_SIZE, Bitmap.Config.ARGB_8888)
        val sourceCache = HashMap<Triple<Int, Int, Int>, Bitmap?>()

        for (py in 0 until BngGrid.TILE_SIZE) {
            for (px in 0 until BngGrid.TILE_SIZE) {
                val lonLat = WebMercator.tilePixelToLonLat(wmZ, x, y, px, py)
                val osgbCoord = wgs84ToOsgb(lonLat.lon, lonLat.lat)
                if (!BngGrid.isInside(osgbCoord.x, osgbCoord.y)) {
                    bitmap.setPixel(px, py, Color.TRANSPARENT)
                    continue
                }

                val (srcX, srcY) = BngGrid.tileXY(osgbCoord.x, osgbCoord.y, srcZ)
                val sourceKey = Triple(srcZ, srcX, srcY)
                val sourceBitmap = sourceCache.getOrPut(sourceKey) {
                    val data = sourceProvider(srcZ, srcX, srcY)
                        ?: throw IllegalStateException("Missing source tile $srcZ/$srcX/$srcY")
                    BitmapFactory.decodeByteArray(data, 0, data.size)
                        ?: throw IllegalStateException("Decode failed for $srcZ/$srcX/$srcY")
                } ?: throw IllegalStateException("Missing source tile $srcZ/$srcX/$srcY")

                val bounds = BngGrid.tileBounds(srcX, srcY, srcZ)
                val res = BngGrid.resolution(srcZ)
                val srcPx = floor((osgbCoord.x - bounds.minE) / res).toInt().coerceIn(0, 255)
                val srcPy = floor((bounds.maxN - osgbCoord.y) / res).toInt().coerceIn(0, 255)
                val color = sourceBitmap.getPixel(srcPx, srcPy)
                bitmap.setPixel(px, py, color)
            }
        }

        val output = ByteArrayOutput()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
        bitmap.recycle()
        return output.toByteArray()
    }

    private fun wgs84ToOsgb(lon: Double, lat: Double): ProjCoordinate {
        val src = ProjCoordinate(lon, lat)
        val dst = ProjCoordinate()
        wgsToOsgb.transform(src, dst)
        return dst
    }
}

private class ByteArrayOutput : java.io.OutputStream() {
    private val buffer = java.io.ByteArrayOutputStream()
    override fun write(b: Int) {
        buffer.write(b)
    }

    fun toByteArray(): ByteArray = buffer.toByteArray()
}
