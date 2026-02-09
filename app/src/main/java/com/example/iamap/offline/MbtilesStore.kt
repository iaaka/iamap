package com.example.iamap.offline

import android.database.sqlite.SQLiteDatabase
import java.io.File

class MbtilesStore(private val file: File) {
    private val db: SQLiteDatabase = SQLiteDatabase.openOrCreateDatabase(file, null)

    init {
        db.execSQL("CREATE TABLE IF NOT EXISTS metadata (name TEXT, value TEXT)")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS tiles (" +
                "zoom_level INTEGER, " +
                "tile_column INTEGER, " +
                "tile_row INTEGER, " +
                "tile_data BLOB" +
                ")"
        )
        db.execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS tile_index ON tiles (zoom_level, tile_column, tile_row)"
        )
    }

    fun getTile(z: Int, x: Int, y: Int): ByteArray? {
        val tmsY = xyzToTmsY(z, y)
        val cursor = db.rawQuery(
            "SELECT tile_data FROM tiles WHERE zoom_level = ? AND tile_column = ? AND tile_row = ?",
            arrayOf(z.toString(), x.toString(), tmsY.toString())
        )
        cursor.use {
            return if (it.moveToFirst()) it.getBlob(0) else null
        }
    }

    fun putTile(z: Int, x: Int, y: Int, data: ByteArray) {
        val tmsY = xyzToTmsY(z, y)
        db.execSQL(
            "INSERT OR REPLACE INTO tiles (zoom_level, tile_column, tile_row, tile_data) VALUES (?, ?, ?, ?)",
            arrayOf(z, x, tmsY, data)
        )
    }

    fun beginTransaction() {
        db.beginTransaction()
    }

    fun setTransactionSuccessful() {
        db.setTransactionSuccessful()
    }

    fun endTransaction() {
        db.endTransaction()
    }

    fun setMetadata(name: String, value: String) {
        db.execSQL(
            "INSERT OR REPLACE INTO metadata (name, value) VALUES (?, ?)",
            arrayOf(name, value)
        )
    }

    fun close() {
        db.close()
    }

    private fun xyzToTmsY(z: Int, y: Int): Int {
        val max = (1 shl z) - 1
        return max - y
    }
}
