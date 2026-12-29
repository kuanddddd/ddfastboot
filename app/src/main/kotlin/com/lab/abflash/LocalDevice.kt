package com.lab.abflash

import android.os.Build

object LocalDevice {
    val propNames = listOf(
        "ro.product.model",
        "ro.product.marketname",
        "ro.product.device",
        "ro.build.display.id",
        "ro.mi.os.version.name",
        "ro.mi.os.build.version",
        "ro.miui.ui.version.name",
        "ro.boot.slot_suffix",
        "ro.boot.flash.locked",
        "ro.boot.verifiedbootstate",
        "ro.bootloader",
    )

    data class LocalProps(
        val values: Map<String, String>,
    ) {
        fun get(name: String): String = values[name].orEmpty()

        val isSlotSuffix: String?
            get() = get("ro.boot.slot_suffix").takeIf { it.isNotBlank() }

        val unlocked: Boolean?
            get() {
                val locked = get("ro.boot.flash.locked")
                val state = get("ro.boot.verifiedbootstate")
                if (locked == "0" || state.equals("orange", true)) return true
                if (locked == "1" || state.equals("green", true)) return false
                return null
            }
    }

    fun readProps(): LocalProps {
        val cmd = propNames.joinToString("; ") { "echo \"$it=\$(getprop $it)\"" }
        val result = RootShell.run(cmd, 20000)
        val values = linkedMapOf<String, String>()
        for (line in result.output.lineSequence()) {
            val idx = line.indexOf('=')
            if (idx > 0) {
                values[line.substring(0, idx).trim()] = line.substring(idx + 1).trim()
            }
        }
        return LocalProps(values)
    }

    fun listPartitions(): List<PartitionInfo> {
        val cmd = "for f in /dev/block/by-name/*; do n=\${f##*/}; s=\$(blockdev --getsize64 \"\$f\" 2>/dev/null); [ -n \"\$s\" ] && echo \"\$n \$s\"; done"
        val result = RootShell.run(cmd, 30000)
        val list = mutableListOf<PartitionInfo>()
        for (line in result.output.lineSequence()) {
            val parts = line.trim().split(Regex("\\s+"))
            if (parts.size >= 2) {
                val size = parts[1].toLongOrNull() ?: continue
                if (size > 0) list.add(PartitionInfo(parts[0], size))
            }
        }
        return list.sortedBy { it.name }
    }

    fun readTargetInfo(): TargetInfo {
        val props = readProps()
        val model = props.get("ro.product.marketname").ifBlank { props.get("ro.product.model") }
        val systemVersion = props.get("ro.mi.os.version.name").ifBlank {
            props.get("ro.build.display.id").ifBlank { props.get("ro.miui.ui.version.name") }
        }
        val slot = props.isSlotSuffix?.removePrefix("_")
        return TargetInfo(
            mode = "B机（本机）",
            product = props.get("ro.product.device").ifBlank { null },
            model = model.ifBlank { null },
            systemVersion = systemVersion.ifBlank { null },
            slot = slot,
            unlocked = props.unlocked,
            bootloaderVersion = props.get("ro.bootloader").ifBlank { null },
            partitions = listPartitions(),
        )
    }

    fun backupPartition(partition: String, directory: String): ShellResult {
        if (!ImageUtils.isValidPartitionName(partition)) {
            return ShellResult(-1, "分区名非法")
        }
        val safeName = partition
        val cmd = "mkdir -p '$directory' && dd if='/dev/block/by-name/$safeName' of='$directory/$safeName.img' bs=1048576 conv=fsync 2>&1"
        return RootShell.run(cmd, 1800000)
    }

    /** 无 root 时仍可预览的机型/系统信息；分区列表来自上次成功读取的缓存。 */
    fun readNoRootInfo(cached: TargetInfo?): TargetInfo {
        val model = Build.MODEL.orEmpty()
        val device = Build.DEVICE.orEmpty()
        val display = Build.DISPLAY.orEmpty()
        return TargetInfo(
            mode = "B机（本机，预览）",
            product = device.takeIf { it.isNotBlank() } ?: cached?.product,
            model = model.takeIf { it.isNotBlank() } ?: cached?.model,
            systemVersion = display.takeIf { it.isNotBlank() } ?: cached?.systemVersion,
            slot = cached?.slot,
            unlocked = cached?.unlocked,
            bootloaderVersion = cached?.bootloaderVersion,
            partitions = cached?.partitions ?: emptyList(),
            note = if (cached?.partitions?.isNotEmpty() == true) {
                "未获取 root，分区列表来自上次读取"
            } else {
                "未获取 root，无法读取分区列表"
            },
        )
    }
}
