package com.lab.abflash

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.zip.ZipInputStream

/**
 * B机卡刷包（recovery OTA ZIP）解析结果。
 * 当前只负责取出 payload.bin、payload_properties.txt 和设备元数据；
 * 真正写入由 update_engine 完成。
 */
data class SystemPackageInfo(
    val name: String,
    val zipSize: Long,
    val payloadSize: Long,
    val payloadCachePath: String,
    val headers: Map<String, String>,
    val metadata: Map<String, String> = emptyMap(),
) {
    val headerArgument: String
        get() = headers.entries.joinToString(" ") { "${it.key}=${it.value}" }

    val deviceHint: String?
        get() = metadata["pre-device"] ?: metadata["post-device"]

    val buildHint: String?
        get() = metadata["post-build"] ?: metadata["pre-build"]

    fun cleanup() {
        runCatching { File(payloadCachePath).delete() }
    }
}

object SystemPackageParser {
    private const val CACHE_DIR = "system_update"
    private const val MAX_TEXT_BYTES = 4 * 1024 * 1024
    private val requiredHeaders = listOf("FILE_HASH", "FILE_SIZE", "METADATA_HASH", "METADATA_SIZE")

    fun parse(context: Context, uri: Uri): SystemPackageInfo {
        val (name, size) = resolveFileInfo(context, uri)
        val directory = File(context.cacheDir, CACHE_DIR).apply { mkdirs() }
        val input = context.contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("无法打开所选卡刷包")
        return input.use { parseStream(it, name, size, directory) }
    }

    internal fun parseStream(
        input: InputStream,
        name: String,
        zipSize: Long,
        directory: File,
    ): SystemPackageInfo {
        directory.mkdirs()
        val payloadFile = File(directory, "payload.bin")
        if (payloadFile.exists() && !payloadFile.delete()) {
            throw IllegalStateException("无法清理旧的 payload 缓存")
        }

        var payloadSize = 0L
        var foundPayload = false
        var propertiesText: String? = null
        var metadataText: String? = null

        try {
            ZipInputStream(input.buffered(1024 * 1024)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val entryName = entry.name
                    when {
                        entryName == "payload.bin" || entryName.endsWith("/payload.bin") -> {
                            if (foundPayload) {
                                throw IllegalStateException("卡刷包包含多个 payload.bin")
                            }
                            foundPayload = true
                            FileOutputStream(payloadFile).use { output ->
                                val buffer = ByteArray(1024 * 1024)
                                while (true) {
                                    val read = zip.read(buffer)
                                    if (read <= 0) break
                                    output.write(buffer, 0, read)
                                    payloadSize += read
                                }
                            }
                        }
                        entryName == "payload_properties.txt" ||
                            entryName.endsWith("/payload_properties.txt") -> {
                            propertiesText = readText(zip)
                        }
                        entryName == "META-INF/com/android/metadata" -> {
                            metadataText = readText(zip)
                        }
                    }
                    zip.closeEntry()
                }
            }
        } catch (e: Throwable) {
            runCatching { payloadFile.delete() }
            throw IllegalStateException(
                e.message ?: "解析卡刷包失败",
                e,
            )
        }

        if (!foundPayload || payloadSize <= 0) {
            payloadFile.delete()
            throw IllegalStateException("卡刷包里没有找到 payload.bin")
        }
        if (propertiesText.isNullOrBlank()) {
            payloadFile.delete()
            throw IllegalStateException("卡刷包里没有找到 payload_properties.txt")
        }

        val headers = parseProperties(propertiesText)
        val missing = requiredHeaders.filter { headers[it].isNullOrBlank() }
        if (missing.isNotEmpty()) {
            payloadFile.delete()
            throw IllegalStateException("payload_properties.txt 缺少：${missing.joinToString(", ")}")
        }
        val declaredSize = headers["FILE_SIZE"]?.toLongOrNull()
        if (declaredSize == null || declaredSize != payloadSize) {
            payloadFile.delete()
            throw IllegalStateException(
                "payload 大小不一致：properties=${declaredSize ?: "无"}，实际=$payloadSize",
            )
        }

        return SystemPackageInfo(
            name = name,
            zipSize = zipSize,
            payloadSize = payloadSize,
            payloadCachePath = payloadFile.absolutePath,
            headers = headers,
            metadata = parseProperties(metadataText),
        )
    }

    internal fun parseProperties(text: String?): Map<String, String> {
        if (text.isNullOrBlank()) return emptyMap()
        val result = linkedMapOf<String, String>()
        for (line in text.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
            val index = trimmed.indexOf('=')
            if (index <= 0) continue
            val key = trimmed.substring(0, index).trim()
            val value = trimmed.substring(index + 1).trim()
            if (key.isNotEmpty()) result[key] = value
        }
        return result
    }

    private fun readText(zip: ZipInputStream): String {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val read = zip.read(buffer)
            if (read <= 0) break
            if (output.size() + read > MAX_TEXT_BYTES) {
                throw IllegalStateException("包内文本文件过大")
            }
            output.write(buffer, 0, read)
        }
        return output.toByteArray().toString(Charsets.UTF_8)
    }

    private fun resolveFileInfo(context: Context, uri: Uri): Pair<String, Long> {
        var name = uri.lastPathSegment ?: "system-package.zip"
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
        return name to size
    }
}
