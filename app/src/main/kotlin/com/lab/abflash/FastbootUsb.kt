package com.lab.abflash

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import java.io.Closeable
import java.io.InputStream
import java.util.Locale

class UsbFlashingException(message: String) : Exception(message)

class FastbootUsb private constructor(
    private val connection: UsbDeviceConnection,
    private val iface: UsbInterface,
    private val epIn: UsbEndpoint,
    private val epOut: UsbEndpoint,
) : Closeable {

    private data class FbResponse(
        val status: String,
        val payload: String,
        val infos: String,
    )

    companion object {
        fun findInterface(device: UsbDevice): UsbInterface? {
            for (i in 0 until device.interfaceCount) {
                val iface = device.getInterface(i)
                if (iface.interfaceClass == 0xFF &&
                    iface.interfaceSubclass == 0x42 &&
                    iface.interfaceProtocol == 0x03
                ) return iface
            }
            return null
        }

        fun open(device: UsbDevice, manager: UsbManager): FastbootUsb {
            val iface = findInterface(device)
                ?: throw UsbFlashingException("未发现 fastboot 接口")
            val connection = manager.openDevice(device)
                ?: throw UsbFlashingException("无法打开 USB 设备")
            if (!connection.claimInterface(iface, true)) {
                connection.close()
                throw UsbFlashingException("fastboot 接口被占用，claim 失败")
            }
            var epIn: UsbEndpoint? = null
            var epOut: UsbEndpoint? = null
            for (i in 0 until iface.endpointCount) {
                val ep = iface.getEndpoint(i)
                if (ep.type != UsbConstants.USB_ENDPOINT_XFER_BULK) continue
                if (ep.direction == UsbConstants.USB_DIR_IN) epIn = ep
                if (ep.direction == UsbConstants.USB_DIR_OUT) epOut = ep
            }
            if (epIn == null || epOut == null) {
                connection.releaseInterface(iface)
                connection.close()
                throw UsbFlashingException("fastboot 接口缺少批量端点")
            }
            return FastbootUsb(connection, iface, epIn, epOut)
        }

        fun parsePartitions(text: String): List<PartitionInfo> {
            val sizes = linkedMapOf<String, Long>()
            val regex = Regex("""partition-size:([^:\s]+)\s*[:\s]\s*(0x[0-9a-fA-F]+|[0-9]+)""")
            for (line in text.split('\n', '\r')) {
                val m = regex.find(line) ?: continue
                val name = m.groupValues[1]
                val size = parseNumber(m.groupValues[2]) ?: continue
                if (size > 0) sizes[name] = size
            }
            return sizes.entries.sortedBy { it.key }.map { PartitionInfo(it.key, it.value) }
        }

        fun parseNumber(text: String): Long? {
            val t = text.trim()
            return when {
                t.startsWith("0x", ignoreCase = true) -> t.substring(2).toLongOrNull(16)
                t.isNotEmpty() && t.all { it.isDigit() } -> t.toLongOrNull(10)
                t.isNotEmpty() -> t.toLongOrNull(16)
                else -> null
            }
        }

        private val commonPartitionNames = listOf(
            "preloader_a", "preloader_b", "lk_a", "lk_b",
            "boot_a", "boot_b", "init_boot_a", "init_boot_b",
            "vendor_boot_a", "vendor_boot_b", "dtbo_a", "dtbo_b",
            "vbmeta_a", "vbmeta_b", "vbmeta_system_a", "vbmeta_system_b",
            "vbmeta_vendor_a", "vbmeta_vendor_b", "super", "userdata",
            "metadata", "misc", "persist", "frp", "proinfo", "nvram",
            "nvdata", "nvcfg", "protect1", "protect2", "seccfg",
            "boot_para", "expdb", "md1img_a", "md1img_b",
            "mcupm_a", "mcupm_b", "gpueb_a", "gpueb_b",
            "sspm_a", "sspm_b", "scp_a", "scp_b", "spmfw_a", "spmfw_b",
            "tee_a", "tee_b", "tz_a", "tz_b", "modem_a", "modem_b",
            "modemst1", "modemst2", "fsg", "logo_a", "logo_b", "para", "oem_misc1",
        )
    }

    private fun writeRaw(data: ByteArray, offset: Int, length: Int, timeoutMs: Int = 5000) {
        var off = offset
        val end = offset + length
        while (off < end) {
            val chunk = minOf(end - off, 65536)
            val n = connection.bulkTransfer(epOut, data, off, chunk, timeoutMs)
            if (n < 0) throw UsbFlashingException("USB 写入失败（errno ${-n}）")
            if (n == 0) throw UsbFlashingException("USB 写入返回 0")
            off += n
        }
    }

    private fun readPacket(timeoutMs: Int = 5000): String {
        val buf = ByteArray(4096)
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val wait = minOf(1000, (deadline - System.currentTimeMillis()).toInt().coerceAtLeast(1))
            val n = connection.bulkTransfer(epIn, buf, buf.size, wait)
            if (n > 0) return String(buf, 0, n, Charsets.US_ASCII)
        }
        throw UsbFlashingException("读取 fastboot 响应超时")
    }

    private fun sendCommand(command: String) {
        val body = command.toByteArray(Charsets.US_ASCII)
        val header = "FASTBOOT" + String.format(Locale.US, "%08x", body.size)
        val packet = header.toByteArray(Charsets.US_ASCII) + body
        writeRaw(packet, 0, packet.size)
    }

    private fun readResponse(timeoutMs: Int = 8000): FbResponse {
        val infos = StringBuilder()
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val packet = readPacket(minOf(4000, (deadline - System.currentTimeMillis()).toInt().coerceAtLeast(500)))
            if (packet.length < 4) continue
            val status = packet.substring(0, 4)
            val payload = packet.substring(4)
            when (status) {
                "OKAY" -> return FbResponse("OKAY", payload, infos.toString())
                "FAIL" -> throw UsbFlashingException(payload.trim().ifEmpty { "FASTBOOT 返回 FAIL" })
                "DATA" -> return FbResponse("DATA", payload.trim(), infos.toString())
                "INFO", "TEXT" -> {
                    infos.append(payload)
                    if (!payload.endsWith("\n")) infos.append('\n')
                }
            }
        }
        throw UsbFlashingException("等待 fastboot 响应超时")
    }

    private fun command(command: String, timeoutMs: Int = 8000): FbResponse {
        sendCommand(command)
        return readResponse(timeoutMs)
    }

    fun getVar(name: String): String? {
        return try {
            val r = command("getvar:$name", 5000)
            if (r.status != "OKAY") null else {
                val raw = (r.payload + r.infos).trim()
                if (raw.isEmpty()) return null
                val first = raw.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
                val marker = "$name:"
                if (first.startsWith(marker, ignoreCase = true)) {
                    first.substring(marker.length).trim()
                } else {
                    first
                }
            }
        } catch (_: UsbFlashingException) {
            null
        }
    }

    fun getVarAll(): String {
        val r = command("getvar:all", 15000)
        val sb = StringBuilder()
        if (r.infos.isNotBlank()) sb.append(r.infos).append('\n')
        if (r.payload.isNotBlank()) sb.append(r.payload)
        return sb.toString()
    }

    fun queryCommonPartitions(): List<PartitionInfo> {
        val result = mutableListOf<PartitionInfo>()
        for (name in commonPartitionNames) {
            val value = getVar("partition-size:$name") ?: continue
            val size = parseNumber(value) ?: continue
            if (size > 0) result.add(PartitionInfo(name, size))
        }
        return result.sortedBy { it.name }
    }

    fun isUserspace(): Boolean {
        val v = getVar("is-userspace")
        return v.equals("yes", ignoreCase = true) || v == "1" || v == "true"
    }

    fun flash(partition: String, input: InputStream, size: Long, onProgress: (Long) -> Unit = {}) {
        val sizeHex = String.format(Locale.US, "%08x", size)
        val download = command("download:$sizeHex", 8000)
        if (download.status == "DATA") {
            val accepted = parseNumber(download.payload)
            if (accepted != null && accepted != size) {
                throw UsbFlashingException("设备只接受 $accepted 字节，镜像为 $size 字节")
            }
        } else if (download.status != "OKAY") {
            throw UsbFlashingException("设备拒绝 download")
        }

        val buffer = ByteArray(65536)
        var remaining = size
        var written = 0L
        while (remaining > 0) {
            val want = minOf(buffer.size.toLong(), remaining).toInt()
            val read = input.read(buffer, 0, want)
            if (read < 0) throw UsbFlashingException("镜像读取提前结束")
            if (read == 0) continue
            writeRaw(buffer, 0, read, 10000)
            remaining -= read
            written += read
            onProgress(written)
        }

        val downloadDone = readResponse(20000)
        if (downloadDone.status != "OKAY") {
            throw UsbFlashingException("数据发送失败：${downloadDone.payload.ifBlank { downloadDone.status }}")
        }
        val flashResp = command("flash:$partition", 30000)
        if (flashResp.status != "OKAY") {
            throw UsbFlashingException("刷写 $partition 失败：${flashResp.payload.ifBlank { flashResp.status }}")
        }
    }

    fun reboot(mode: String? = null) {
        val cmd = if (mode.isNullOrBlank()) "reboot" else "reboot-$mode"
        try {
            command(cmd, 5000)
        } catch (_: UsbFlashingException) {
            // rebooting often disconnects before a response arrives
        }
    }

    override fun close() {
        try {
            connection.releaseInterface(iface)
        } catch (_: Throwable) {
        }
        try {
            connection.close()
        } catch (_: Throwable) {
        }
    }
}
