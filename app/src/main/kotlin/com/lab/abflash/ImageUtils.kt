package com.lab.abflash

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.InputStream

object ImageUtils {
    fun resolve(context: Context, uri: Uri): ImagePick {
        var name = uri.lastPathSegment ?: "image.img"
        var size = -1L
        try {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIndex >= 0 && !cursor.isNull(nameIndex)) {
                        name = cursor.getString(nameIndex) ?: name
                    }
                    if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) {
                        size = cursor.getLong(sizeIndex)
                    }
                }
            }
        } catch (_: Throwable) {
        }
        if (size <= 0) {
            try {
                context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                    if (afd.length >= 0) size = afd.length
                }
            } catch (_: Throwable) {
            }
        }
        try {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        } catch (_: Throwable) {
        }
        var cachePath: String? = null
        if (size <= 0) {
            try {
                val tmp = File.createTempFile("abflash_", ".img", context.cacheDir)
                openRaw(context, uri).use { input ->
                    tmp.outputStream().use { output -> input.copyTo(output) }
                }
                size = tmp.length()
                cachePath = tmp.absolutePath
            } catch (_: Throwable) {
                size = -1
            }
        }
        return ImagePick(uri, name, size, cachePath)
    }

    private fun openRaw(context: Context, uri: Uri): InputStream =
        context.contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("无法打开所选文件")

    fun open(context: Context, pick: ImagePick): InputStream {
        val path = pick.cachePath
        if (path != null) return File(path).inputStream()
        return openRaw(context, pick.uri)
    }

    fun isSparse(context: Context, pick: ImagePick): Boolean {
        open(context, pick).use { input ->
            val header = ByteArray(4)
            var read = 0
            while (read < 4) {
                val n = input.read(header, read, 4 - read)
                if (n < 0) return false
                read += n
            }
            return header[0] == 0x3A.toByte() &&
                header[1] == 0xFF.toByte() &&
                header[2] == 0x26.toByte() &&
                header[3] == 0xED.toByte()
        }
    }

    fun isValidPartitionName(name: String): Boolean =
        name.matches(Regex("[A-Za-z0-9_.-]+"))
}
