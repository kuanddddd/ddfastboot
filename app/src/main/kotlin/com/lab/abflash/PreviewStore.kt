package com.lab.abflash

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class CachedPreview(
    val info: TargetInfo,
    val savedAt: Long,
)

/**
 * Last successful read, used for the read-only preview when OTG is disconnected
 * (A机) or root is not granted (B机). It never contains write permissions.
 */
object PreviewStore {
    private const val PREFS = "abflash_preview"
    private const val KEY_HOST = "host"
    private const val KEY_LOCAL = "local"

    fun saveHost(context: Context, info: TargetInfo, savedAt: Long = System.currentTimeMillis()) {
        save(context, KEY_HOST, info, savedAt)
    }

    fun loadHost(context: Context): CachedPreview? = load(context, KEY_HOST)

    fun saveLocal(context: Context, info: TargetInfo, savedAt: Long = System.currentTimeMillis()) {
        save(context, KEY_LOCAL, info, savedAt)
    }

    fun loadLocal(context: Context): CachedPreview? = load(context, KEY_LOCAL)

    fun formatTime(timeMillis: Long): String =
        SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(timeMillis))

    fun formatDateTime(timeMillis: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(timeMillis))

    private fun save(context: Context, key: String, info: TargetInfo, savedAt: Long) {
        try {
            val obj = JSONObject()
            obj.put("savedAt", savedAt)
            obj.put("mode", info.mode)
            obj.putNullable("product", info.product)
            obj.putNullable("model", info.model)
            obj.putNullable("systemVersion", info.systemVersion)
            obj.putNullable("slot", info.slot)
            obj.putNullable("bootloaderVersion", info.bootloaderVersion)
            obj.putNullable("note", info.note)
            obj.putNullable("unlocked", info.unlocked)
            val array = JSONArray()
            info.partitions.forEach { part ->
                array.put(
                    JSONObject()
                        .put("name", part.name)
                        .put("size", part.size),
                )
            }
            obj.put("partitions", array)
            context.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(key, obj.toString())
                .apply()
        } catch (_: Throwable) {
        }
    }

    private fun load(context: Context, key: String): CachedPreview? {
        return try {
            val raw = context.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(key, null) ?: return null
            val obj = JSONObject(raw)
            val unlocked = if (obj.isNull("unlocked")) null else obj.optBoolean("unlocked")
            val partitions = mutableListOf<PartitionInfo>()
            val array = obj.optJSONArray("partitions")
            if (array != null) {
                for (i in 0 until array.length()) {
                    val item = array.getJSONObject(i)
                    partitions += PartitionInfo(
                        name = item.optString("name"),
                        size = item.optLong("size", 0L),
                    )
                }
            }
            CachedPreview(
                info = TargetInfo(
                    mode = obj.optString("mode", "预览"),
                    product = obj.optNullableString("product"),
                    model = obj.optNullableString("model"),
                    systemVersion = obj.optNullableString("systemVersion"),
                    slot = obj.optNullableString("slot"),
                    unlocked = unlocked,
                    bootloaderVersion = obj.optNullableString("bootloaderVersion"),
                    partitions = partitions,
                    note = obj.optNullableString("note"),
                ),
                savedAt = obj.optLong("savedAt", 0L),
            )
        } catch (_: Throwable) {
            null
        }
    }

    private fun JSONObject.putNullable(key: String, value: String?) {
        put(key, value ?: JSONObject.NULL)
    }

    private fun JSONObject.putNullable(key: String, value: Boolean?) {
        put(key, value ?: JSONObject.NULL)
    }

    private fun JSONObject.optNullableString(key: String): String? {
        if (isNull(key)) return null
        return optString(key).takeIf { it.isNotBlank() && it != "null" }
    }
}
