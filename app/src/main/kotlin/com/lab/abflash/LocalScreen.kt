package com.lab.abflash

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

data class LocalFlashRequest(
    val images: Map<String, ImagePick>,
    val locked: Boolean,
)

@Composable
fun LocalScreen(
    innerPadding: PaddingValues,
    scrollBehavior: ScrollBehavior,
    bottomContentPadding: Dp,
    onScreenModal: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var loadTick by remember { mutableIntStateOf(0) }
    var rootOk by remember { mutableStateOf<Boolean?>(null) }
    var info by remember { mutableStateOf<TargetInfo?>(null) }
    var partitions by remember { mutableStateOf<List<PartitionInfo>>(emptyList()) }
    var status by remember { mutableStateOf("正在检查 root 权限…") }
    var busy by remember { mutableStateOf(false) }
    var resultText by remember { mutableStateOf("") }
    var actionPartition by remember { mutableStateOf<PartitionInfo?>(null) }
    var pendingPickPartition by remember { mutableStateOf<String?>(null) }
    var pendingFlash by remember { mutableStateOf<LocalFlashRequest?>(null) }
    var previewSavedAt by remember { mutableStateOf<Long?>(null) }
    var operationResult by remember { mutableStateOf<OperationResult?>(null) }
    var partitionQuery by remember { mutableStateOf("") }
    var rootManager by remember { mutableStateOf<RootManagerInfo?>(null) }

    LaunchedEffect(actionPartition != null, pendingFlash != null, operationResult != null) {
        onScreenModal(
            actionPartition != null || pendingFlash != null || operationResult != null
        )
    }
    DisposableEffect(Unit) {
        onDispose { onScreenModal(false) }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val partition = pendingPickPartition
        pendingPickPartition = null
        if (uri != null && partition != null) {
            val pick = ImageUtils.resolve(context, uri)
            val partInfo = partitions.firstOrNull { it.name == partition }
            val targetInfo = info
            if (pick.size <= 0) {
                status = "无法读取镜像大小：${pick.name}"
            } else if (partInfo != null && pick.size > partInfo.size) {
                status = "镜像（${formatBytes(pick.size)}）大于分区（${formatBytes(partInfo.size)}），已拒绝"
            } else if (targetInfo != null) {
                resultText = ""
                pendingFlash = LocalFlashRequest(
                    images = mapOf(partition to pick),
                    locked = targetInfo.unlocked != true,
                )
            } else {
                status = "未读取到设备信息"
            }
        }
    }

    fun startBackup(partition: String) {
        val part = partitions.firstOrNull { it.name == partition } ?: return
        scope.launch {
            busy = true
            resultText = ""
            operationResult = null
            status = "正在备份 ${part.name}"
            val now = System.currentTimeMillis()
            val result = withContext(Dispatchers.IO) {
                LocalDevice.backupPartition(part.name, BACKUP_DIR)
            }
            val success = !result.timedOut && result.exitCode == 0
            val reason = result.output.trim().takeLast(160).ifEmpty { "退出码 ${result.exitCode}" }
            val message = when {
                result.timedOut -> "✗ ${part.name}：超时"
                result.exitCode != 0 -> "✗ ${part.name}：$reason"
                else -> "✓ ${part.name} → $BACKUP_DIR/${part.name}.img"
            }
            resultText = message
            busy = false
            status = if (success) "备份成功" else "备份失败"
            operationResult = OperationResult(
                success = success,
                title = if (success) "备份成功" else "备份失败",
                content = buildString {
                    append("时间：${PreviewStore.formatDateTime(now)}\n")
                    append("设备：${info?.model ?: info?.product ?: "本机"}（B机本机）\n")
                    append("操作：备份分区\n\n")
                    append("分区：${part.name}\n")
                    append("文件：$BACKUP_DIR/${part.name}.img\n")
                    append("结果：${if (success) "成功" else "失败：$reason"}\n")
                }.trim(),
            )
        }
    }

    fun startLocalFlash(req: LocalFlashRequest) {
        scope.launch {
            busy = true
            resultText = ""
            operationResult = null
            val output = StringBuilder()
            val record = StringBuilder()
            var failed = false
            for ((index, entry) in req.images.entries.withIndex()) {
                val (partition, pick) = entry
                status = "正在刷入 $partition（${index + 1}/${req.images.size}）"
                val partInfo = partitions.firstOrNull { it.name == partition }
                try {
                    val message = FlashOps.flashLocal(context, partition, pick, partInfo?.size)
                    output.append("✓ $partition：$message\n")
                    record.append("分区：$partition\n")
                    record.append("镜像：${pick.name}（${formatBytes(pick.size)}）\n")
                    record.append("结果：成功\n\n")
                } catch (e: Throwable) {
                    failed = true
                    val reason = e.message ?: e.javaClass.simpleName
                    output.append("✗ $partition：$reason\n")
                    record.append("分区：$partition\n")
                    record.append("镜像：${pick.name}（${formatBytes(pick.size)}）\n")
                    record.append("结果：失败：$reason\n\n")
                    resultText = output.toString()
                    break
                }
                resultText = output.toString()
            }
            busy = false
            status = if (failed) "刷写失败" else "刷写成功"
            val now = System.currentTimeMillis()
            operationResult = OperationResult(
                success = !failed,
                title = if (failed) "刷写失败" else "刷写成功",
                content = buildString {
                    append("时间：${PreviewStore.formatDateTime(now)}\n")
                    append("设备：${info?.model ?: info?.product ?: "本机"}（B机本机）\n")
                    append("操作：刷入 ${req.images.size} 个分区\n\n")
                    append(record)
                }.trim(),
            )
        }
    }

    LaunchedEffect(loadTick) {
        busy = true
        rootOk = null
        info = null
        partitions = emptyList()
        actionPartition = null
        pendingPickPartition = null
        partitionQuery = ""
        resultText = ""
        rootManager = null
        status = "正在检查 root 权限…"
        val cached = withContext(Dispatchers.IO) { PreviewStore.loadLocal(context) }
        previewSavedAt = cached?.savedAt
        val rooted = withContext(Dispatchers.IO) { RootShell.isRoot() }
        rootOk = rooted
        if (rooted) {
            status = "正在识别 root 管理器…"
            rootManager = withContext(Dispatchers.IO) { RootManagerDetector.detect() }
            status = "正在读取本机信息和分区"
            try {
                val result = withContext(Dispatchers.IO) { LocalDevice.readTargetInfo() }
                info = result
                partitions = result.partitions
                val now = System.currentTimeMillis()
                PreviewStore.saveLocal(context, result, now)
                previewSavedAt = now
                status = "已读取本机信息"
            } catch (e: Throwable) {
                status = "读取失败：${e.message ?: e.javaClass.simpleName}"
            }
        } else {
            val preview = LocalDevice.readNoRootInfo(cached?.info)
            info = preview
            partitions = preview.partitions
            status = "未获取 root，仅可预览"
        }
        busy = false
    }

    val heroActive = rootOk == true
    val rootMissingMessage = "未获取 root，仅可预览" +
        (previewSavedAt?.let { "（分区列表来自上次读取于 ${PreviewStore.formatTime(it)}）" } ?: "") +
        "。授予 root 后才能刷入/备份。"
    val filteredPartitions = if (partitionQuery.isBlank()) {
        partitions
    } else {
        val needle = partitionQuery.trim()
        partitions.filter { it.name.contains(needle, ignoreCase = true) }
    }
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp)
            .nestedScroll(scrollBehavior.nestedScrollConnection)
            .overScrollVertical()
            .scrollEndHaptic(),
        contentPadding = innerPadding,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            HeroStatusCard(
                active = heroActive,
                preview = rootOk != true,
                busy = busy,
                bigText = when {
                    rootOk == true -> "已授权"
                    rootOk == null -> "检查中"
                    else -> "预览"
                },
                hint = status,
                detail = when {
                    rootOk == true && busy -> status
                    rootOk == true -> localDetail(info, rootManager)
                    else -> ""
                },
                tag = "ROOT",
                onRefresh = { loadTick++ },
            )
        }

        if (rootOk == false) {
            item {
                MiuixWarningCard(
                    message = rootMissingMessage,
                    level = MiuixWarningLevel.Notice,
                )
            }
        }
        if (rootOk == true && info != null && info!!.unlocked != true) {
            item {
                MiuixWarningCard(
                    message = "BL 处于锁定状态（或状态未知）：刷入前需等待 10 秒才能确认，点击确认后再等 5 秒才真正刷入。",
                    level = MiuixWarningLevel.Error,
                )
            }
        }
        if (rootOk == true && partitions.isEmpty() && !busy) {
            item {
                MiuixWarningCard(
                    message = "未读取到分区列表，请检查 root 后重新读取。",
                    level = MiuixWarningLevel.Notice,
                )
            }
        }

        item {
            StatsRow(
                items = listOf(
                    partitions.size.toString() to "分区",
                    when (info?.unlocked) {
                        true -> "已解锁"
                        false -> "已锁定"
                        else -> "未知"
                    } to "BL",
                )
            )
        }

        if (info != null) {
            item { SectionTitle("设备信息") }
            item { SpecCard(rows = localInfoRows(info, rootOk, rootManager)) }
        }

        if (partitions.isNotEmpty()) {
            item { SectionTitle("分区列表（${partitions.size}）") }
            item {
                PartitionSearchField(
                    query = partitionQuery,
                    onQueryChange = { partitionQuery = it },
                    onClear = { partitionQuery = "" },
                )
            }
            if (partitionQuery.isNotBlank()) {
                item {
                    Text(
                        text = "匹配 ${filteredPartitions.size} / ${partitions.size} 个分区",
                        modifier = Modifier.padding(horizontal = 4.dp),
                        fontSize = 12.sp,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            }
            if (filteredPartitions.isEmpty()) {
                item {
                    Text(
                        text = "没有匹配的分区",
                        modifier = Modifier.padding(horizontal = 4.dp),
                        fontSize = 13.sp,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            } else {
                item {
                    PartitionGrid(
                        partitions = filteredPartitions,
                        selectedName = actionPartition?.name,
                        enabled = !busy,
                        onSelect = { part -> actionPartition = part },
                    )
                }
            }
            item {
                Text(
                    text = if (rootOk == true) {
                        "点分区选择刷入或备份。备份保存到 $BACKUP_DIR（自动创建）。"
                    } else {
                        "当前只能预览；授予 root 后才能刷入/备份。"
                    },
                    modifier = Modifier.padding(horizontal = 4.dp),
                    fontSize = 12.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        }

        if (resultText.isNotBlank()) {
            item { SectionTitle("操作结果") }
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.defaultColors(),
                ) {
                    Text(
                        text = resultText.trim(),
                        modifier = Modifier.padding(16.dp),
                        fontSize = 13.sp,
                        fontFamily = FontFamily.Monospace,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            }
        }

        item { Spacer(Modifier.height(bottomContentPadding)) }
    }

    actionPartition?.let { part ->
        PartitionActionDialog(
            partition = part,
            canBackup = true,
            previewOnly = rootOk != true,
            onDismiss = { actionPartition = null },
            onFlash = {
                actionPartition = null
                pendingPickPartition = part.name
                picker.launch(arrayOf("*/*"))
            },
            onBackup = {
                actionPartition = null
                startBackup(part.name)
            },
        )
    }

    pendingFlash?.let { req ->
        FlashConfirmDialog(
            show = true,
            locked = req.locked,
            summary = buildString {
                append("将刷入 ${req.images.size} 个分区（本机 root dd）：\n")
                req.images.forEach { (partition, pick) ->
                    append("• $partition ← ${pick.name}\n")
                }
            }.trim(),
            onDismiss = { pendingFlash = null },
            onConfirm = {
                pendingFlash = null
                startLocalFlash(req)
            },
        )
    }

    operationResult?.let { result ->
        OperationResultDialog(
            result = result,
            onDismiss = { operationResult = null },
        )
    }
}

private fun localDetail(info: TargetInfo?, rootManager: RootManagerInfo?): String {
    val parts = mutableListOf<String>()
    (info?.model ?: info?.product)?.let { parts += it }
    info?.systemVersion?.let { parts += it }
    info?.slot?.let { parts += "槽位 $it" }
    rootManager?.let { parts += it.displayName }
    return parts.joinToString(" · ")
}

private fun localInfoRows(
    info: TargetInfo?,
    rootOk: Boolean?,
    rootManager: RootManagerInfo?,
): List<Pair<String, String>> {
    val rows = mutableListOf<Pair<String, String>>()
    rows += "当前模式" to "B机（本机）"
    rows += "Root 权限" to when (rootOk) {
        true -> "已获取"
        false -> "未获取"
        null -> "检查中…"
    }
    rows += "Root 管理器" to when {
        rootOk == true && rootManager != null -> rootManager.displayName
        rootOk == true -> "未识别"
        rootOk == false -> "未获取"
        else -> "检查中…"
    }
    if (info != null) {
        rows += "机型" to (info.model ?: info.product ?: "未知")
        rows += "机型代号" to (info.product ?: "未知")
        rows += "系统版本" to (info.systemVersion ?: "未知")
        rows += "当前槽位" to (info.slot?.let { "_$it" } ?: "未知 / 非 A/B")
        rows += "BL 锁状态" to when (info.unlocked) {
            true -> "已解锁"
            false -> "已锁定"
            null -> "未知（按已锁定处理）"
        }
        rows += "Bootloader 版本" to (info.bootloaderVersion ?: "未知")
        rows += "分区数量" to info.partitions.size.toString()
    }
    rows += "备份目录" to BACKUP_DIR
    return rows
}
