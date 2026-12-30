package com.example.reticulum.protocol

import android.database.sqlite.SQLiteDatabase
import java.io.Closeable
import java.io.File

/**
 * Spec-compliant MBTiles 1.3 offline map tile reader backed by read-only Android SQLite.
 * Automatically flips standard XYZ slippy-map `y` coordinates to TMS `tile_row`:
 *   `tile_row = (2^z - 1) - y`
 */
class MbtilesReader(file: File) : Closeable {

    data class Metadata(
        val name: String = "",
        val format: String = "png",
        val bounds: String = "",
        val minZoom: Int = 0,
        val maxZoom: Int = 18,
        val description: String = "",
    )

    companion object {
        /** Converts XYZ slippy-map row `y` into MBTiles/TMS `tile_row`. */
        fun xyzToTmsRow(zoom: Int, y: Int): Int {
            val maxIndex = (1 shl zoom.coerceIn(0, 22)) - 1
            return (maxIndex - y).coerceIn(0, maxIndex)
        }
    }

    private val db: SQLiteDatabase = SQLiteDatabase.openDatabase(
        file.absolutePath,
        null,
        SQLiteDatabase.OPEN_READONLY,
    )

    fun readMetadata(): Metadata {
        val values = mutableMapOf<String, String>()
        runCatching {
            db.rawQuery("SELECT name, value FROM metadata", null).use { cursor ->
                while (cursor.moveToNext()) {
                    val k = cursor.getString(0)?.lowercase().orEmpty()
                    val v = cursor.getString(1).orEmpty()
                    if (k.isNotEmpty()) values[k] = v
                }
            }
        }
        val minZoom = values["minzoom"]?.toIntOrNull()?.coerceIn(0, 22) ?: 0
        val maxZoom = (values["maxzoom"]?.toIntOrNull()?.coerceIn(0, 22) ?: 18).coerceAtLeast(minZoom)
        return Metadata(
            name = values["name"].orEmpty(),
            format = values["format"]?.lowercase().orEmpty().ifBlank { "png" },
            bounds = values["bounds"].orEmpty(),
            minZoom = minZoom,
            maxZoom = maxZoom,
            description = values["description"].orEmpty(),
        )
    }

    /** Returns raw tile bytes for XYZ coordinates `(z, x, y)`, or `null` if absent/invalid. */
    fun getTileXyz(z: Int, x: Int, y: Int): ByteArray? {
        if (z !in 0..22) return null
        val dim = 1 shl z
        if (x !in 0 until dim || y !in 0 until dim) return null
        val tmsRow = xyzToTmsRow(z, y)
        return runCatching {
            db.rawQuery(
                "SELECT tile_data FROM tiles WHERE zoom_level = ? AND tile_column = ? AND tile_row = ? LIMIT 1",
                arrayOf(z.toString(), x.toString(), tmsRow.toString()),
            ).use { cursor ->
                if (cursor.moveToFirst()) cursor.getBlob(0) else null
            }
        }.getOrNull()
    }

    fun tileCount(): Long = runCatching {
        db.rawQuery("SELECT COUNT(*) FROM tiles", null).use { cursor ->
            if (cursor.moveToFirst()) cursor.getLong(0) else 0L
        }
    }.getOrDefault(0L)

    override fun close() {
        runCatching { db.close() }
    }
}
