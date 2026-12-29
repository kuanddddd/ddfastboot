package com.lab.abflash

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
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
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

private const val ACTION_USB_PERMISSION = "com.lab.abflash.USB_PERMISSION"

data class HostFlashRequest(
    val device: UsbDevice,
    val images: Map<String, ImagePick>,
    val locked: Boolean,
    val partitions: List<PartitionInfo>,
    val deviceLabel: String,
    val modeLabel: String,
)

@Composable
fun HostScreen(
    innerPadding: PaddingValues,
    scrollBehavior: ScrollBehavior,
    bottomContentPadding: Dp,
    onScreenModal: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val usbManager = remember { context.getSystemService(Context.USB_SERVICE) as UsbManager }
    val scope = rememberCoroutineScope()

    var target by remember { mutableStateOf<TargetInfo?>(null) }
    var targetDevice by remember { mutableStateOf<UsbDevice?>(null) }
    var status by remember { mutableStateOf("等待 OTG 连接") }
    var busy by remember { mutableStateOf(false) }
    var deviceKey by remember { mutableStateOf<Int?>(null) }
    var attemptedKey by remember { mutableStateOf<Int?>(null) }
    var requestedKey by remember { mutableStateOf<Int?>(null) }
    var deniedKey by remember { mutableStateOf<Int?>(null) }
    var pendingFlash by remember { mutableStateOf<HostFlashRequest?>(null) }
    var resultText by remember { mutableStateOf("") }
    var actionPartition by remember { mutableStateOf<PartitionInfo?>(null) }
    var pendingPickPartition by remember { mutableStateOf<String?>(null) }
    var cachedPreview by remember { mutableStateOf<CachedPreview?>(null) }
    var operationResult by remember { mutableStateOf<OperationResult?>(null) }
    var partitionQuery by remember { mutableStateOf("") }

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
            val info = target
            val device = targetDevice
            val partInfo = info?.partitions?.firstOrNull { it.name == partition }
            if (pick.size <= 0) {
                status = "无法读取镜像大小：${pick.name}"
            } else if (partInfo != null && pick.size > partInfo.size) {
                status = "镜像（${formatBytes(pick.size)}）大于分区（${formatBytes(partInfo.size)}），已拒绝"
            } else if (info != null && device != null) {
                resultText = ""
                pendingFlash = HostFlashRequest(
                    device = device,
                    images = mapOf(partition to pick),
                    locked = info.unlocked != true,
                    partitions = info.partitions,
                    deviceLabel = info.model ?: info.product ?: "未知",
                    modeLabel = hostModeTag(info.mode),
                )
            } else {
                status = "目标机已断开"
            }
        }
    }

    val permissionReceiver = remember {
        object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                if (intent?.action != ACTION_USB_PERMISSION) return
                val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                val key = requestedKey
                requestedKey = null
                attemptedKey = null
                if (granted) {
                    deniedKey = null
                } else {
                    deniedKey = key
                    status = "USB 授权被拒绝"
                }
            }
        }
    }

    DisposableEffect(Unit) {
        val filter = IntentFilter(ACTION_USB_PERMISSION)
        ContextCompat.registerReceiver(
            context,
            permissionReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        onDispose {
            try {
                context.unregisterReceiver(permissionReceiver)
            } catch (_: Throwable) {
            }
        }
    }

    fun refresh() {
        attemptedKey = null
        requestedKey = null
        deniedKey = null
        target = null
        actionPartition = null
        pendingPickPartition = null
        partitionQuery = ""
        resultText = ""
        status = "重新读取…"
    }

    fun startHostFlash(req: HostFlashRequest) {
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
                val partInfo = req.partitions.firstOrNull { it.name == partition }
                try {
                    val message = FlashOps.flashFastboot(
                        context = context,
                        manager = usbManager,
                        device = req.device,
                        partition = partition,
                        pick = pick,
                        partitionSize = partInfo?.size,
                    )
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
                    append("设备：${req.deviceLabel}（${req.modeLabel}）\n")
                    append("操作：刷入 ${req.images.size} 个分区\n\n")
                    append(record)
                }.trim(),
            )
        }
    }

    LaunchedEffect(Unit) {
        cachedPreview = PreviewStore.loadHost(context)
        while (isActive) {
            val dev = findTargetDevice(usbManager)
            if (dev == null) {
                if (deviceKey != null) {
                    deviceKey = null
                    target = null
                    targetDevice = null
                    actionPartition = null
                    pendingPickPartition = null
                    partitionQuery = ""
                    resultText = ""
                    status = "未检测到目标设备"
                }
                attemptedKey = null
                requestedKey = null
                deniedKey = null
            } else {
                val key = deviceKindKey(dev)
                if (key != deviceKey) {
                    deviceKey = key
                    target = null
                    targetDevice = dev
                    actionPartition = null
                    pendingPickPartition = null
                    partitionQuery = ""
                    resultText = ""
                    attemptedKey = null
                    requestedKey = null
                    deniedKey = null
                    status = "检测到 USB 设备"
                }
                if (!usbManager.hasPermission(dev)) {
                    if (deniedKey == key) {
                        status = "USB 授权被拒绝"
                    } else if (requestedKey != key) {
                        requestedKey = key
                        status = "等待 USB 授权…"
                        requestUsbPermission(context, usbManager, dev)
                    }
                } else if (attemptedKey != key && !busy) {
                    attemptedKey = key
                    busy = true
                    status = "正在读取设备信息"
                    try {
                        val info = readTargetDevice(context, usbManager, dev)
                        val now = System.currentTimeMillis()
                        PreviewStore.saveHost(context, info, now)
                        cachedPreview = CachedPreview(info, now)
                        target = info
                        targetDevice = dev
                        status = when {
                            info.mode.startsWith("fastbootd") -> "已连接：fastbootd"
                            info.mode.startsWith("bootloader") -> "已连接：bootloader"
                            else -> "已连接：${info.mode}"
                        }
                    } catch (e: Throwable) {
                        target = null
                        status = "读取失败：${e.message ?: e.javaClass.simpleName}"
                    } finally {
                        busy = false
                    }
                }
            }
            delay(800)
        }
    }

    val targetInfo = target
    val preview = cachedPreview
    val info = targetInfo ?: preview?.info
    val previewOnly = targetInfo == null
    val allPartitions = info?.partitions ?: emptyList()
    val filteredPartitions = if (partitionQuery.isBlank()) {
        allPartitions
    } else {
        val needle = partitionQuery.trim()
        allPartitions.filter { it.name.contains(needle, ignoreCase = true) }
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
                active = targetInfo != null,
                preview = targetInfo == null,
                busy = busy,
                bigText = when {
                    targetInfo != null && busy -> "刷写中"
                    targetInfo != null -> "已连接"
                    busy -> "读取中"
                    preview != null -> "预览"
                    else -> "未连接"
                },
                hint = status,
                detail = when {
                    targetInfo != null && busy -> status
                    targetInfo != null -> hostDetail(targetInfo)
                    else -> ""
                },
                tag = targetInfo?.let { hostModeTag(it.mode) } ?: "A机",
                onRefresh = { refresh() },
            )
        }

        if (targetInfo != null) {
            val mode = targetInfo.mode
            if (mode.startsWith("fastbootd")) {
                item {
                    MiuixWarningCard(
                        message = "当前是 fastbootd（用户空间 fastboot），不能刷写。请进入 bootloader（屏幕显示 FASTBOOT）。",
                        level = MiuixWarningLevel.Error,
                    )
                }
            } else if (mode.startsWith("Android")) {
                item {
                    MiuixWarningCard(
                        message = "当前在 Android 系统（ADB）：可以读取系统版本，但分区列表需进入 bootloader 后读取。",
                        level = MiuixWarningLevel.Notice,
                    )
                }
            }
            if (targetInfo.unlocked != true) {
                item {
                    MiuixWarningCard(
                        message = "BL 处于锁定状态（或状态未知）：刷入前需等待 10 秒才能确认，点击确认后再等 5 秒才真正刷入。",
                        level = MiuixWarningLevel.Error,
                    )
                }
            }
            if (mode.startsWith("bootloader") && targetInfo.partitions.isEmpty()) {
                item {
                    MiuixWarningCard(
                        message = targetInfo.note ?: "未读取到分区列表。",
                        level = MiuixWarningLevel.Notice,
                    )
                }
            }
        } else if (preview != null) {
            item {
                MiuixWarningCard(
                    message = "离线预览：上次读取于 ${PreviewStore.formatTime(preview.savedAt)}，连接 OTG 后才能刷入/备份。",
                    level = MiuixWarningLevel.Notice,
                )
            }
        }

        item {
            StatsRow(
                items = listOf(
                    (info?.partitions?.size ?: 0).toString() to "分区",
                    (info?.slot?.let { "_$it" } ?: "—") to "槽位",
                )
            )
        }

        if (info != null) {
            item { SectionTitle("设备信息") }
            item { SpecCard(rows = hostInfoRows(info)) }
            val showGrid = info.partitions.isNotEmpty() &&
                (targetInfo == null || info.mode.startsWith("bootloader"))
            if (showGrid) {
                item { SectionTitle("分区列表（${info.partitions.size}）") }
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
                            text = "匹配 ${filteredPartitions.size} / ${info.partitions.size} 个分区",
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
            }
        }

        if (resultText.isNotBlank()) {
            item { SectionTitle("刷写结果") }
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
            canBackup = false,
            previewOnly = previewOnly,
            onDismiss = { actionPartition = null },
            onFlash = {
                actionPartition = null
                pendingPickPartition = part.name
                picker.launch(arrayOf("*/*"))
            },
            onBackup = {},
        )
    }

    pendingFlash?.let { req ->
        FlashConfirmDialog(
            show = true,
            locked = req.locked,
            summary = buildString {
                append("将刷入 ${req.images.size} 个分区：\n")
                req.images.forEach { (partition, pick) ->
                    append("• $partition ← ${pick.name}\n")
                }
            }.trim(),
            onDismiss = { pendingFlash = null },
            onConfirm = {
                pendingFlash = null
                startHostFlash(req)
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

private fun hostModeTag(mode: String): String = when {
    mode.startsWith("fastbootd") -> "fastbootd"
    mode.startsWith("bootloader") -> "fastboot"
    mode.startsWith("Android") -> "ADB"
    else -> "A机"
}

private fun hostDetail(info: TargetInfo): String {
    val parts = mutableListOf<String>()
    parts += hostModeTag(info.mode)
    (info.product ?: info.model)?.let { parts += it }
    info.systemVersion?.let { parts += it }
    info.slot?.let { parts += "槽位 $it" }
    return parts.joinToString(" · ")
}

private fun hostInfoRows(info: TargetInfo): List<Pair<String, String>> {
    val rows = mutableListOf<Pair<String, String>>()
    rows += "当前模式" to info.mode
    rows += "机型" to (info.model ?: info.product ?: "未知")
    rows += "机型代号" to (info.product ?: "未知")
    rows += "系统版本" to (info.systemVersion ?: "未知（fastboot 模式不提供）")
    rows += "当前槽位" to (info.slot?.let { "_$it" } ?: "未知 / 非 A/B")
    rows += "BL 锁状态" to when (info.unlocked) {
        true -> "已解锁"
        false -> "已锁定"
        null -> "未知（按已锁定处理）"
    }
    rows += "Bootloader 版本" to (info.bootloaderVersion ?: "未知")
    rows += "分区数量" to info.partitions.size.toString()
    info.note?.let { rows += "说明" to it }
    return rows
}

private fun deviceKindKey(device: UsbDevice): Int {
    val kind = if (FastbootUsb.findInterface(device) != null) 1 else 2
    return device.deviceId * 10 + kind
}

private fun findTargetDevice(manager: UsbManager): UsbDevice? =
    manager.deviceList.values.firstOrNull {
        FastbootUsb.findInterface(it) != null || AdbUsb.findInterface(it) != null
    }

private fun requestUsbPermission(context: Context, manager: UsbManager, device: UsbDevice) {
    val intent = Intent(ACTION_USB_PERMISSION).setPackage(context.packageName)
    val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
    } else {
        PendingIntent.FLAG_UPDATE_CURRENT
    }
    val pendingIntent = PendingIntent.getBroadcast(context, device.deviceId, intent, flags)
    manager.requestPermission(device, pendingIntent)
}

private suspend fun readTargetDevice(
    context: Context,
    manager: UsbManager,
    device: UsbDevice,
): TargetInfo = withContext(Dispatchers.IO) {
    if (FastbootUsb.findInterface(device) != null) {
        val fb = FastbootUsb.open(device, manager)
        try {
            val userspace = fb.isUserspace()
            val product = fb.getVar("product")?.takeIf { it.isNotBlank() && it != "unknown" }
            val slot = fb.getVar("current-slot")
                ?.takeIf { it.isNotBlank() && it != "none" }
            val unlocked = when (fb.getVar("unlocked")?.trim()?.lowercase()) {
                "yes", "true", "1" -> true
                "no", "false", "0" -> false
                else -> null
            }
            val bootloaderVersion = fb.getVar("version-bootloader")?.takeIf { it.isNotBlank() }
            val all = try {
                fb.getVarAll()
            } catch (_: Throwable) {
                ""
            }
            var partitions = FastbootUsb.parsePartitions(all)
            if (partitions.isEmpty()) {
                partitions = try {
                    fb.queryCommonPartitions()
                } catch (_: Throwable) {
                    emptyList()
                }
            }
            TargetInfo(
                mode = if (userspace) "fastbootd（用户空间）" else "bootloader（fastboot）",
                product = product,
                model = null,
                systemVersion = null,
                slot = slot,
                unlocked = unlocked,
                bootloaderVersion = bootloaderVersion,
                partitions = partitions,
                note = if (partitions.isEmpty()) {
                    "getvar:all 未返回分区列表，常见分区回退探测也没有结果"
                } else {
                    null
                },
            )
        } finally {
            fb.close()
        }
    } else {
        val adb = AdbUsb.open(context, device, manager)
        try {
            adb.connect()
            val script = LocalDevice.propNames.joinToString("; ") {
                "echo \"$it=\$(getprop $it)\""
            }
            val output = adb.shell(script, 20000)
            val props = parseProps(output)
            val model = props["ro.product.marketname"].orEmpty()
                .ifBlank { props["ro.product.model"].orEmpty() }
            val systemVersion = props["ro.mi.os.version.name"].orEmpty()
                .ifBlank { props["ro.mi.os.build.version"].orEmpty() }
                .ifBlank { props["ro.build.display.id"].orEmpty() }
                .ifBlank { props["ro.miui.ui.version.name"].orEmpty() }
            val slot = props["ro.boot.slot_suffix"].orEmpty()
                .removePrefix("_")
                .takeIf { it.isNotBlank() }
            val unlocked = when {
                props["ro.boot.flash.locked"] == "0" -> true
                props["ro.boot.verifiedbootstate"].equals("orange", ignoreCase = true) -> true
                props["ro.boot.flash.locked"] == "1" -> false
                props["ro.boot.verifiedbootstate"].equals("green", ignoreCase = true) -> false
                else -> null
            }
            TargetInfo(
                mode = "Android 系统（ADB）",
                product = props["ro.product.device"]?.takeIf { it.isNotBlank() },
                model = model.takeIf { it.isNotBlank() },
                systemVersion = systemVersion.takeIf { it.isNotBlank() },
                slot = slot,
                unlocked = unlocked,
                bootloaderVersion = props["ro.bootloader"]?.takeIf { it.isNotBlank() },
                partitions = emptyList(),
                note = "分区列表需进入 bootloader fastboot 后读取",
            )
        } finally {
            adb.close()
        }
    }
}

private fun parseProps(output: String): Map<String, String> {
    val values = linkedMapOf<String, String>()
    for (line in output.lineSequence()) {
        val index = line.indexOf('=')
        if (index > 0) {
            values[line.substring(0, index).trim()] = line.substring(index + 1).trim()
        }
    }
    return values
}
