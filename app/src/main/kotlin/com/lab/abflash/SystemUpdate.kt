package com.lab.abflash

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

data class SystemUpdateRequest(
    val packageInfo: SystemPackageInfo,
    val preserve: Set<String>,
    val autoRoot: Boolean,
    val rootManager: RootManagerInfo?,
    val currentSlot: String,
    val targetSlot: String,
    val partitions: List<PartitionInfo>,
)

data class SystemUpdateOutcome(
    val success: Boolean,
    val title: String,
    val content: String,
)

data class UpdateStatus(
    val operation: String,
    val progress: Double? = null,
)

object SystemUpdatePlanner {
    fun otherSlot(slot: String): String = when (slot) {
        "a" -> "b"
        "b" -> "a"
        else -> slot
    }

    fun slotIndex(slot: String): Int? = when (slot) {
        "a" -> 0
        "b" -> 1
        else -> null
    }

    fun supportsAutoRoot(manager: RootManagerInfo?): Boolean = when (manager?.type) {
        RootManagerType.SukiSU,
        RootManagerType.KernelSU,
        RootManagerType.KernelSUNext -> true
        else -> false
    }

    fun rootPartitionBase(partitions: List<PartitionInfo>): String? {
        val names = partitions.map { it.name }.toSet()
        return when {
            names.any { it == "init_boot_a" || it == "init_boot_b" } -> "init_boot"
            names.any { it == "boot_a" || it == "boot_b" } -> "boot"
            else -> null
        }
    }

    fun targetBootPartition(partitions: List<PartitionInfo>, targetSlot: String): String? {
        val names = partitions.map { it.name }.toSet()
        return listOf("init_boot_$targetSlot", "boot_$targetSlot").firstOrNull { it in names }
    }

    fun preservedBases(selected: Set<String>): List<String> {
        return selected.mapNotNull { name ->
            if (name.endsWith("_a") || name.endsWith("_b")) name.dropLast(2) else null
        }.filter { it.isNotBlank() }.distinct().sorted()
    }

    data class PreserveCopy(
        val base: String,
        val source: String,
        val target: String,
    )

    fun preserveCopies(
        selected: Set<String>,
        currentSlot: String,
        targetSlot: String,
        partitions: List<PartitionInfo>,
        excludedBases: Set<String> = emptySet(),
    ): List<PreserveCopy> {
        if (currentSlot !in listOf("a", "b") || targetSlot !in listOf("a", "b")) return emptyList()
        val names = partitions.map { it.name }.toSet()
        val result = mutableListOf<PreserveCopy>()
        for (base in preservedBases(selected)) {
            if (base in excludedBases) continue
            val source = "${base}_$currentSlot"
            val target = "${base}_$targetSlot"
            if (source in names && target in names) {
                result += PreserveCopy(base, source, target)
            }
        }
        return result
    }

    fun parseUpdateStatus(output: String): UpdateStatus? {
        if (output.isBlank()) return null
        val normalized = output.replace("UPDATE_STATUS_", "")
        val operation = Regex("""(?m)^\s*CURRENT_OP=(\S+)\s*$""")
            .find(normalized)?.groupValues?.get(1)
            ?: when {
                normalized.contains("UPDATED_NEED_REBOOT") -> "UPDATED_NEED_REBOOT"
                normalized.contains("REPORTING_ERROR_EVENT") -> "REPORTING_ERROR_EVENT"
                else -> null
            }
        val progress = Regex("""PROGRESS=([0-9.]+)""")
            .find(normalized)?.groupValues?.get(1)?.toDoubleOrNull()
        return if (operation == null) null else UpdateStatus(operation, progress)
    }

    fun isSuccessOperation(operation: String): Boolean =
        operation == "UPDATED_NEED_REBOOT"

    fun isErrorOperation(operation: String): Boolean =
        operation.contains("ERROR") || operation.contains("FAILED")

    fun statusText(status: UpdateStatus): String {
        val percent = status.progress?.let { " ${(it * 100).toInt()}%" } ?: ""
        return when (status.operation) {
            "UPDATED_NEED_REBOOT" -> "更新已写入，等待重启"
            "REPORTING_ERROR_EVENT" -> "更新失败"
            "DOWNLOADING" -> "正在写入$percent"
            "VERIFYING" -> "正在校验$percent"
            "FINALIZING" -> "正在收尾$percent"
            "IDLE" -> "等待更新"
            "UPDATE_AVAILABLE" -> "准备更新"
            else -> status.operation + percent
        }
    }
}

object SystemUpdater {
    const val WORK_DIR = "/data/local/tmp/abflash_ota"
    const val ROOT_PAYLOAD = "/data/ota_package/abflash_payload.bin"
    private const val MAX_UPDATE_WAIT_MS = 2L * 60 * 60 * 1000
    private const val STATUS_INTERVAL_MS = 3000L

    fun updateEngineClientPath(): String? {
        val result = RootShell.run("command -v update_engine_client 2>/dev/null", 15000)
        return result.output.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }
    }

    private fun quote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    private fun appendLog(log: StringBuilder, title: String, text: String) {
        if (text.isBlank()) return
        log.append(title).append('\n')
        log.append(text.trim().takeLast(3500)).append('\n')
    }

    private suspend fun waitForUpdate(
        log: StringBuilder,
        onStatus: suspend (String) -> Unit,
    ): UpdateStatus? {
        val startedAt = System.currentTimeMillis()
        var lastOperation: String? = null
        var idleCount = 0
        while (System.currentTimeMillis() - startedAt <= MAX_UPDATE_WAIT_MS) {
            val result = withContext(Dispatchers.IO) {
                RootShell.run("update_engine_client --status 2>&1", 20000)
            }
            appendLog(log, "status", result.output)
            val status = SystemUpdatePlanner.parseUpdateStatus(result.output)
            if (status != null) {
                if (SystemUpdatePlanner.isSuccessOperation(status.operation)) return status
                if (SystemUpdatePlanner.isErrorOperation(status.operation)) return status
                onStatus("正在应用系统包：${SystemUpdatePlanner.statusText(status)}")
                if (status.operation == lastOperation) {
                    idleCount++
                } else {
                    idleCount = 0
                    lastOperation = status.operation
                }
                if (status.operation == "IDLE" && idleCount >= 20) {
                    return status
                }
            } else {
                idleCount++
            }
            delay(STATUS_INTERVAL_MS)
        }
        return null
    }

    private suspend fun patchRoot(
        request: SystemUpdateRequest,
        log: StringBuilder,
    ): ShellResult {
        val targetBoot = SystemUpdatePlanner.targetBootPartition(
            request.partitions,
            request.targetSlot,
        ) ?: return ShellResult(-1, "找不到目标槽的 init_boot/boot 分区")
        if (!SystemUpdatePlanner.supportsAutoRoot(request.rootManager)) {
            return ShellResult(-1, "当前 root 管理器暂不支持自动 patch")
        }
        val ksudResult = withContext(Dispatchers.IO) {
            RootShell.run(
                """
                for p in /data/adb/ksud /data/adb/ksu/bin/ksud; do
                    [ -x "${'$'}p" ] && { echo "${'$'}p"; exit 0; }
                done
                command -v ksud 2>/dev/null && exit 0
                for pkg in com.sukisu.nova com.sukisu.nova.pr; do
                    apk="${'$'}(pm path "${'$'}pkg" 2>/dev/null | head -n 1 | sed 's/^package://')"
                    [ -n "${'$'}apk" ] || continue
                    dir="${'$'}(dirname "${'$'}apk")"
                    for bin in "${'$'}dir"/lib/*/libksud.so "${'$'}dir"/lib/libksud.so; do
                        [ -x "${'$'}bin" ] && { echo "${'$'}bin"; exit 0; }
                    done
                done
                """.trimIndent(),
                20000,
            )
        }
        val ksud = ksudResult.output.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }
            ?: return ShellResult(-1, "没有找到 ksud，无法自动 patch 新槽 root")
        val work = quote(WORK_DIR)
        val bootImg = quote("$WORK_DIR/boot.img")
        val patched = quote("$WORK_DIR/patched.img")
        val targetDev = quote("/dev/block/by-name/$targetBoot")
        val command = """
            set -e
            mkdir -p $work
            rm -f $bootImg $patched
            dd if=$targetDev of=$bootImg bs=1048576
            ${quote(ksud)} boot-patch -b $bootImg -o $work --out-name patched.img
            test -s $patched
            dd if=$patched of=$targetDev bs=1048576 conv=fsync
            sync
        """.trimIndent()
        val result = withContext(Dispatchers.IO) {
            RootShell.run(command, 15 * 60 * 1000L)
        }
        appendLog(log, "root patch ($targetBoot)", result.output)
        return result
    }

    private suspend fun preservePartitions(
        request: SystemUpdateRequest,
        log: StringBuilder,
        onStatus: suspend (String) -> Unit,
    ): ShellResult {
        val excluded = if (request.autoRoot) {
            setOfNotNull(SystemUpdatePlanner.rootPartitionBase(request.partitions))
        } else {
            emptySet()
        }
        val copies = SystemUpdatePlanner.preserveCopies(
            selected = request.preserve,
            currentSlot = request.currentSlot,
            targetSlot = request.targetSlot,
            partitions = request.partitions,
            excludedBases = excluded,
        )
        if (copies.isEmpty()) {
            log.append("没有需要回写的 A/B 分区\n")
            return ShellResult(0, "")
        }
        for ((index, copy) in copies.withIndex()) {
            onStatus("正在保留分区 ${copy.base}（${index + 1}/${copies.size}）")
            val command = "dd if=${quote("/dev/block/by-name/${copy.source}")} " +
                "of=${quote("/dev/block/by-name/${copy.target}")} bs=1048576 conv=fsync"
            val result = withContext(Dispatchers.IO) {
                RootShell.run(command, 20 * 60 * 1000L)
            }
            appendLog(log, "保留 ${copy.source} -> ${copy.target}", result.output)
            if (result.timedOut || result.exitCode != 0) return result
        }
        return ShellResult(0, "已回写 ${copies.size} 个分区")
    }

    private suspend fun setActiveSlot(
        targetSlot: String,
        log: StringBuilder,
    ): ShellResult {
        val result = withContext(Dispatchers.IO) {
            RootShell.run("command -v bootctl 2>/dev/null", 15000)
        }
        val bootctl = result.output.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }
            ?: return ShellResult(0, "bootctl 不存在，沿用 update_engine 的槽位切换")
        val index = SystemUpdatePlanner.slotIndex(targetSlot)
            ?: return ShellResult(-1, "目标槽位无法确定")
        val set = withContext(Dispatchers.IO) {
            RootShell.run("${quote(bootctl)} set-active-boot-slot $index", 30000)
        }
        appendLog(log, "bootctl set-active-boot-slot $index", set.output)
        return set
    }

    private suspend fun rollbackActiveSlot(
        currentSlot: String,
        log: StringBuilder,
    ): ShellResult {
        val bootctlResult = withContext(Dispatchers.IO) {
            RootShell.run("command -v bootctl 2>/dev/null", 15000)
        }
        val bootctl = bootctlResult.output.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }
            ?: return ShellResult(-1, "bootctl 不存在，无法自动回退槽位")
        val index = SystemUpdatePlanner.slotIndex(currentSlot)
            ?: return ShellResult(-1, "当前槽位无法确定")
        val result = withContext(Dispatchers.IO) {
            RootShell.run("${quote(bootctl)} set-active-boot-slot $index", 30000)
        }
        appendLog(log, "bootctl rollback to $index", result.output)
        return result
    }

    suspend fun run(
        request: SystemUpdateRequest,
        onStatus: suspend (String) -> Unit,
    ): SystemUpdateOutcome {
        val log = StringBuilder()
        val engine = withContext(Dispatchers.IO) { updateEngineClientPath() }
        if (engine == null) {
            return SystemUpdateOutcome(
                success = false,
                title = "系统包更新失败",
                content = "系统没有 update_engine_client，当前无法执行 B机 OTA 更新。",
            )
        }
        if (request.currentSlot !in listOf("a", "b") ||
            request.targetSlot !in listOf("a", "b")
        ) {
            return SystemUpdateOutcome(
                success = false,
                title = "系统包更新失败",
                content = "当前设备没有识别到 A/B 槽位。",
            )
        }

        onStatus("正在准备 payload")
        val copy = withContext(Dispatchers.IO) {
            RootShell.run(
                "mkdir -p ${quote(WORK_DIR)} ${quote("/data/ota_package")} && rm -f ${quote(ROOT_PAYLOAD)} && " +
                    "cp ${quote(request.packageInfo.payloadCachePath)} ${quote(ROOT_PAYLOAD)} && " +
                    "chmod 644 ${quote(ROOT_PAYLOAD)}",
                10 * 60 * 1000L,
            )
        }
        if (copy.exitCode != 0 || copy.timedOut) {
            return SystemUpdateOutcome(
                success = false,
                title = "系统包更新失败",
                content = "复制 payload 到 root 临时目录失败：\n${copy.output.takeLast(1500)}",
            )
        }
        appendLog(log, "copy payload", "ok")

        val preStatus = withContext(Dispatchers.IO) {
            RootShell.run("update_engine_client --status 2>&1", 20000)
        }
        appendLog(log, "pre-status", preStatus.output)
        val pre = SystemUpdatePlanner.parseUpdateStatus(preStatus.output)
        if (pre?.operation == "UPDATED_NEED_REBOOT") {
            return SystemUpdateOutcome(
                success = false,
                title = "系统包更新失败",
                content = "update_engine 当前处于“等待重启”状态，请先重启后再更新。",
            )
        }

        onStatus("正在写入另一槽，请勿重启手机")
        val updateCommand = "update_engine_client " +
            "--payload=${quote("file://$ROOT_PAYLOAD")} " +
            "--update --headers=${quote(request.packageInfo.headerArgument)}"
        val updateResult = withContext(Dispatchers.IO) {
            RootShell.run(updateCommand, MAX_UPDATE_WAIT_MS)
        }
        appendLog(log, "update_engine_client", updateResult.output)

        val finalStatus = waitForUpdate(log, onStatus)
        if (finalStatus == null || !SystemUpdatePlanner.isSuccessOperation(finalStatus.operation)) {
            val logs = withContext(Dispatchers.IO) {
                RootShell.run("logcat -d -t 120 -s update_engine 2>/dev/null", 20000)
            }
            appendLog(log, "update_engine logcat", logs.output)
            return SystemUpdateOutcome(
                success = false,
                title = "系统包更新失败",
                content = buildString {
                    append("update_engine 没有完成更新。\n")
                    if (finalStatus != null) append("状态：${finalStatus.operation}\n")
                    append(updateResult.output.takeLast(1000))
                }.trim(),
            )
        }

        var failure: String? = null
        if (request.autoRoot) {
            onStatus("正在 patch 新槽 root")
            val patch = patchRoot(request, log)
            if (patch.exitCode != 0 || patch.timedOut) {
                failure = "patch root 失败：${patch.output.takeLast(1200)}"
            }
        } else {
            log.append("未开启自动 root patch\n")
        }

        if (failure == null) {
            val preserve = preservePartitions(request, log, onStatus)
            if (preserve.exitCode != 0 || preserve.timedOut) {
                failure = "保留分区失败：${preserve.output.takeLast(1200)}"
            }
        }

        if (failure == null) {
            onStatus("正在确认下次启动槽位")
            val active = setActiveSlot(request.targetSlot, log)
            if (active.exitCode != 0 || active.timedOut) {
                failure = "设置新槽为启动槽失败：${active.output.takeLast(1000)}"
            }
        }

        if (failure != null) {
            onStatus("更新后处理失败，正在回退启动槽")
            val rollback = rollbackActiveSlot(request.currentSlot, log)
            val rollbackText = if (rollback.exitCode == 0 && !rollback.timedOut) {
                "已尝试将启动槽回退到当前槽 ${request.currentSlot}。"
            } else {
                "自动回退启动槽失败（${rollback.output.takeLast(300)}），请勿直接重启，先确认槽位状态。"
            }
            return SystemUpdateOutcome(
                success = false,
                title = "系统包更新失败",
                content = buildString {
                    append("系统包已写入另一槽，但完成后处理失败。\n")
                    append(failure).append('\n')
                    append(rollbackText).append('\n')
                    append("保留分区：${request.preserve.size} 项\n")
                }.trim(),
            )
        }

        return SystemUpdateOutcome(
            success = true,
            title = "系统包更新成功",
            content = buildString {
                append("时间：${PreviewStore.formatDateTime(System.currentTimeMillis())}\n")
                append("文件：${request.packageInfo.name}\n")
                append("写入槽位：${request.currentSlot} → ${request.targetSlot}\n")
                append("root：${if (request.autoRoot) "已 patch 新槽" else "未自动 patch"}\n")
                append("保留分区：${SystemUpdatePlanner.preservedBases(request.preserve).size} 项\n")
                append("下次启动：新槽 ${request.targetSlot}\n")
                append("\n重启后才会进入新系统。")
            },
        )
    }
}
