package com.lab.abflash

import android.content.Context
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object FlashOps {
    suspend fun flashFastboot(
        context: Context,
        manager: UsbManager,
        device: UsbDevice,
        partition: String,
        pick: ImagePick,
        partitionSize: Long?,
    ): String = withContext(Dispatchers.IO) {
        if (!ImageUtils.isValidPartitionName(partition)) {
            throw UsbFlashingException("分区名非法")
        }
        if (pick.size <= 0) throw UsbFlashingException("镜像大小未知：${pick.name}")
        if (partitionSize != null && partitionSize > 0 && pick.size > partitionSize) {
            throw UsbFlashingException(
                "镜像（${formatBytes(pick.size)}）大于分区（${formatBytes(partitionSize)}）"
            )
        }
        if (ImageUtils.isSparse(context, pick)) {
            throw UsbFlashingException("检测到 sparse 镜像，当前版本不支持")
        }
        val fb = FastbootUsb.open(device, manager)
        try {
            if (fb.isUserspace()) {
                throw UsbFlashingException("当前是 fastbootd，请进入 bootloader 后再刷")
            }
            val max = fb.getVar("max-download-size")?.let { FastbootUsb.parseNumber(it) }
            if (max != null && max > 0 && pick.size > max) {
                throw UsbFlashingException(
                    "镜像 ${formatBytes(pick.size)} 超过设备 max-download-size ${formatBytes(max)}"
                )
            }
            ImageUtils.open(context, pick).use { input ->
                fb.flash(partition, input, pick.size)
            }
        } finally {
            fb.close()
        }
        "刷入成功"
    }

    suspend fun flashLocal(
        context: Context,
        partition: String,
        pick: ImagePick,
        partitionSize: Long?,
    ): String = withContext(Dispatchers.IO) {
        if (!ImageUtils.isValidPartitionName(partition)) {
            throw UsbFlashingException("分区名非法")
        }
        if (pick.size <= 0) throw UsbFlashingException("镜像大小未知：${pick.name}")
        if (partitionSize != null && partitionSize > 0 && pick.size > partitionSize) {
            throw UsbFlashingException(
                "镜像（${formatBytes(pick.size)}）大于分区（${formatBytes(partitionSize)}）"
            )
        }
        if (ImageUtils.isSparse(context, pick)) {
            throw UsbFlashingException("检测到 sparse 镜像，当前版本不支持")
        }
        val cmd = "dd of='/dev/block/by-name/$partition' bs=1048576 conv=fsync 2>&1"
        ImageUtils.open(context, pick).use { input ->
            val result = RootShell.runWithInput(cmd, input, 1_800_000)
            if (result.timedOut) throw UsbFlashingException("刷写超时")
            if (result.exitCode != 0) {
                throw UsbFlashingException(
                    result.output.trim().takeLast(300).ifEmpty { "dd 退出码 ${result.exitCode}" }
                )
            }
        }
        "刷入成功"
    }
}
