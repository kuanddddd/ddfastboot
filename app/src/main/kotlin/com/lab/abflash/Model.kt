package com.lab.abflash

import android.net.Uri

data class PartitionInfo(
    val name: String,
    val size: Long,
)

data class TargetInfo(
    val mode: String,
    val product: String? = null,
    val model: String? = null,
    val systemVersion: String? = null,
    val slot: String? = null,
    val unlocked: Boolean? = null,
    val bootloaderVersion: String? = null,
    val partitions: List<PartitionInfo> = emptyList(),
    val note: String? = null,
)

data class ImagePick(
    val uri: Uri,
    val name: String,
    val size: Long,
    val cachePath: String? = null,
)

fun formatBytes(bytes: Long): String {
    if (bytes < 0) return "大小未知"
    val units = arrayOf("B", "KB", "MB", "GB", "TB")
    var value = bytes.toDouble()
    var unit = 0
    while (value >= 1024.0 && unit < units.lastIndex) {
        value /= 1024.0
        unit++
    }
    return if (unit == 0) {
        "$bytes B"
    } else {
        String.format(java.util.Locale.US, "%.1f %s", value, units[unit])
    }
}
