package com.lab.abflash

import android.app.Activity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassNavigationBar
import top.yukonga.miuix.kmp.glass.GlassNavigationBarDefaults
import top.yukonga.miuix.kmp.glass.GlassNavigationItem
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.theme.LocalContentColor
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController

const val CONFIRM_PHRASE = "我已自愿承担所有后果"
const val BACKUP_DIR = "/sdcard/Download/fenqubeifen"

private const val HELP_A = """A机（主机）使用步骤
1. 目标机进入 bootloader（屏幕显示 FASTBOOT）。
2. 用 OTG 双头数据线连接两台手机。
3. 打开本页并授予 USB 权限，等待自动读取设备信息和分区。
4. 为分区选择镜像，点击“开始刷入”。
5. 确认弹窗输入：我已自愿承担所有后果。
6. 如果 BL 处于锁定状态：等待 10 秒后才能确认；点击确认后再等 5 秒才开始刷写。"""

private const val HELP_B = """B机使用步骤
1. 在要操作的手机上打开“分区刷写”。
2. 进入 B机 页，并用 SukiSU / Magisk / APatch 授予 root 权限。
3. 备份：勾选分区后点“备份选中”，保存到 /sdcard/Download/fenqubeifen/。
4. 刷入：切到“刷入”，为分区选择镜像后点“开始刷入”。
5. 确认弹窗输入：我已自愿承担所有后果。
6. 如果 BL 处于锁定状态：同样需要等待 10 秒 + 5 秒才真正刷写。"""

@Composable
fun AppRoot() {
    val isDark = isSystemInDarkTheme()
    val view = LocalView.current
    SideEffect {
        val window = (view.context as? Activity)?.window ?: return@SideEffect
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = !isDark
            isAppearanceLightNavigationBars = !isDark
        }
    }
    val controller = remember { ThemeController() }
    MiuixTheme(controller = controller) {
        CompositionLocalProvider(LocalContentColor provides MiuixTheme.colorScheme.onBackground) {
            MiuixMain()
        }
    }
}

@Composable
private fun MiuixMain() {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var showHelp by remember { mutableStateOf(false) }
    var screenModal by remember { mutableStateOf(false) }
    val scrollBehavior = key(tab) { MiuixScrollBehavior() }
    val backdrop = rememberLayerBackdrop()
    val navigationBarInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val bottomContentPadding = navigationBarInset + GlassNavigationBarDefaults.Height + 24.dp

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MiuixTheme.colorScheme.surface,
        contentWindowInsets = WindowInsets.systemBars
            .union(WindowInsets.displayCutout)
            .only(WindowInsetsSides.Horizontal),
        topBar = {
            GlassTopAppBar(
                title = "分区刷写",
                largeTitle = "分区刷写",
                subtitle = if (tab == 0) "A机（主机）" else "B机",
                scrollBehavior = scrollBehavior,
                backdrop = backdrop,
                progressiveBlur = true,
                actions = {
                    GlassIconButton(onClick = { showHelp = true }) {
                        Icon(
                            imageVector = AppIcons.Info,
                            contentDescription = "使用说明",
                            tint = MiuixTheme.colorScheme.onBackground,
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .layerBackdrop(backdrop),
            ) {
                when (tab) {
                    0 -> HostScreen(
                        innerPadding = innerPadding,
                        scrollBehavior = scrollBehavior,
                        bottomContentPadding = bottomContentPadding,
                        onScreenModal = { screenModal = it },
                    )
                    else -> LocalScreen(
                        innerPadding = innerPadding,
                        scrollBehavior = scrollBehavior,
                        bottomContentPadding = bottomContentPadding,
                        onScreenModal = { screenModal = it },
                    )
                }
                if (showHelp) {
                    AppHelpDialog(tab = tab, onDismiss = { showHelp = false })
                }
            }

            // Keep the glass dock inside the Scaffold content, below its popup host.
            // Also hide it while any dialog is open so it can never cover dialog buttons.
            if (!showHelp && !screenModal) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 24.dp)
                        .padding(bottom = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                GlassNavigationBar(
                    items = listOf(
                        GlassNavigationItem(
                            icon = AppIcons.Host,
                            label = "A机（主机）",
                            contentDescription = "A机（主机）",
                        ),
                        GlassNavigationItem(
                            icon = AppIcons.B,
                            label = "B机",
                            contentDescription = "B机",
                        ),
                    ),
                    selectedIndex = tab,
                    onSelect = { tab = it },
                    backdrop = backdrop,
                    defaultWindowInsetsPadding = false,
                    modifier = Modifier
                        .widthIn(max = 400.dp)
                        .fillMaxWidth(),
                )
                }
            }
        }
    }
}

@Composable
private fun AppHelpDialog(tab: Int, onDismiss: () -> Unit) {
    OverlayDialog(
        show = true,
        title = "使用说明",
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
        ) {
            Text(
                text = if (tab == 0) HELP_A else HELP_B,
                style = MiuixTheme.textStyles.body1,
                color = MiuixTheme.colorScheme.onBackground,
            )
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(
                    text = "知道了",
                    onClick = onDismiss,
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
            }
        }
    }
}

@Composable
fun HeroStatusCard(
    active: Boolean,
    preview: Boolean = false,
    busy: Boolean,
    bigText: String,
    hint: String,
    detail: String,
    tag: String,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val dynamic = MiuixTheme.isDynamicColor
    val dark = isSystemInDarkTheme()
    val colors = when {
        active -> {
            val background = when {
                dynamic -> MiuixTheme.colorScheme.secondaryContainerVariant
                dark -> Color(0xFF1A3825)
                else -> Color(0xFFDFFAE4)
            }
            CardDefaults.defaultColors(color = background)
        }
        preview -> CardDefaults.defaultColors()
        else -> {
            if (dynamic) {
                CardDefaults.defaultColors(
                    color = MiuixTheme.colorScheme.errorContainer,
                    contentColor = MiuixTheme.colorScheme.onErrorContainer,
                )
            } else {
                CardDefaults.defaultColors()
            }
        }
    }
    val accent = if (dynamic) MiuixTheme.colorScheme.primary else Color(0xFF36D167)
    val tagBackground = accent
    val tagContent = if (dynamic) MiuixTheme.colorScheme.onPrimary else Color.White
    val hintColor = when {
        preview -> MiuixTheme.colorScheme.primary
        busy -> MiuixTheme.colorScheme.primary
        else -> MiuixTheme.colorScheme.error
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        colors = colors,
        insideMargin = PaddingValues(0.dp),
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            if (active) {
                Icon(
                    imageVector = AppIcons.CheckCircleOutline,
                    contentDescription = null,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .offset(27.dp, 31.dp)
                        .size(150.dp),
                    tint = accent.copy(alpha = if (dynamic) 0.8f else 1f),
                )
            }
            if (active) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 188.dp)
                        .padding(22.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (tag.isNotBlank()) {
                            Text(
                                text = tag,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(tagBackground)
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                                color = tagContent,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        TextButton(
                            text = if (busy) "处理中…" else "重新读取",
                            onClick = onRefresh,
                            enabled = !busy,
                            colors = ButtonDefaults.textButtonColorsPrimary(),
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = bigText,
                            fontSize = 36.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        if (detail.isNotBlank()) {
                            Text(
                                text = detail,
                                fontSize = 14.sp,
                                fontFamily = FontFamily.Monospace,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            )
                        }
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 188.dp)
                        .padding(22.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = if (preview) AppIcons.Info else AppIcons.ErrorOutline,
                            contentDescription = null,
                            tint = hintColor,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = hint,
                            fontSize = 14.sp,
                            color = hintColor,
                        )
                    }
                    Text(
                        text = bigText,
                        modifier = Modifier.padding(vertical = 12.dp),
                        fontSize = 36.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Row {
                        TextButton(
                            text = if (busy) "处理中…" else "重新读取",
                            onClick = onRefresh,
                            enabled = !busy,
                            colors = ButtonDefaults.textButtonColorsPrimary(),
                        )
                    }
                }
            }
        }
    }
}

enum class MiuixWarningLevel {
    Error,
    Notice,
}

@Composable
fun MiuixWarningCard(
    message: String,
    level: MiuixWarningLevel = MiuixWarningLevel.Error,
    modifier: Modifier = Modifier,
) {
    val dynamic = MiuixTheme.isDynamicColor
    val dark = isSystemInDarkTheme()
    val background = when {
        dynamic -> if (level == MiuixWarningLevel.Error) {
            MiuixTheme.colorScheme.errorContainer
        } else {
            MiuixTheme.colorScheme.tertiaryContainer
        }
        dark -> if (level == MiuixWarningLevel.Error) Color(0xFF310808) else Color(0xFF3E2F1B)
        else -> if (level == MiuixWarningLevel.Error) Color(0xFFF8E2E2) else Color(0xFFFFF0DB)
    }
    val content = when {
        dynamic -> if (level == MiuixWarningLevel.Error) {
            MiuixTheme.colorScheme.onErrorContainer
        } else {
            MiuixTheme.colorScheme.onTertiaryContainer
        }
        else -> if (level == MiuixWarningLevel.Error) Color(0xFFF72727) else Color(0xFFF5A623)
    }
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.defaultColors(color = background, contentColor = content),
    ) {
        Text(
            text = message,
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            fontSize = 14.sp,
            color = content,
        )
    }
}

@Composable
fun StatsRow(
    items: List<Pair<String, String>>,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items.forEach { (number, label) ->
            Card(
                modifier = Modifier.weight(1f),
                colors = CardDefaults.defaultColors(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(88.dp)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = number,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Bold,
                        color = MiuixTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = label,
                        fontSize = MiuixTheme.textStyles.body2.fontSize,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
fun SectionTitle(text: String) {
    SmallTitle(text = text)
}

@Composable
fun SpecCard(
    rows: List<Pair<String, String>>,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.defaultColors(),
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
            rows.forEachIndexed { index, (label, value) ->
                if (index > 0) HorizontalDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Text(
                        text = label,
                        fontSize = MiuixTheme.textStyles.body2.fontSize,
                        fontWeight = FontWeight.Medium,
                        color = MiuixTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = value,
                        modifier = Modifier.weight(1f),
                        fontSize = 13.sp,
                        fontFamily = FontFamily.Monospace,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        textAlign = TextAlign.End,
                    )
                }
            }
        }
    }
}

@Composable
fun PillChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Text(
        text = label,
        modifier = Modifier
            .clip(CircleShape)
            .background(
                if (selected) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.surfaceContainer
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp),
        fontSize = 14.sp,
        fontWeight = FontWeight.Medium,
        color = if (selected) {
            MiuixTheme.colorScheme.onPrimary
        } else {
            MiuixTheme.colorScheme.onSurfaceVariantSummary
        },
    )
}

@Composable
private fun PartitionIcon() {
    Box(
        modifier = Modifier
            .padding(end = 2.dp)
            .size(40.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(MiuixTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = AppIcons.Chip,
            contentDescription = null,
            tint = MiuixTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.size(22.dp),
        )
    }
}

@Composable
fun PartitionFlashCard(
    part: PartitionInfo,
    image: ImagePick?,
    enabled: Boolean,
    onPick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.defaultColors(),
    ) {
        BasicComponent(
            title = part.name,
            summary = if (image != null) {
                "已选：${image.name}"
            } else {
                formatBytes(part.size)
            },
            startAction = { PartitionIcon() },
            endActions = {
                TextButton(
                    text = if (image == null) "选择镜像" else "重选",
                    onClick = onPick,
                    enabled = enabled,
                )
            },
            insideMargin = PaddingValues(horizontal = 12.dp),
        )
    }
}

@Composable
fun PartitionBackupCard(
    part: PartitionInfo,
    checked: Boolean,
    enabled: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.defaultColors(),
    ) {
        BasicComponent(
            title = part.name,
            summary = formatBytes(part.size),
            startAction = { PartitionIcon() },
            endActions = {
                Checkbox(
                    state = if (checked) ToggleableState.On else ToggleableState.Off,
                    onClick = { onToggle() },
                    enabled = enabled,
                )
            },
            insideMargin = PaddingValues(horizontal = 12.dp),
            onClick = { if (enabled) onToggle() },
        )
    }
}

@Composable
fun PartitionSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        TextField(
            value = query,
            onValueChange = onQueryChange,
            label = "搜索分区",
            singleLine = true,
            modifier = Modifier.weight(1f),
        )
        if (query.isNotEmpty()) {
            TextButton(text = "清空", onClick = onClear)
        }
    }
}

@Composable
fun PartitionGrid(
    partitions: List<PartitionInfo>,
    selectedName: String?,
    enabled: Boolean,
    onSelect: (PartitionInfo) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        partitions.chunked(4).forEach { rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                rowItems.forEach { part ->
                    PartitionTile(
                        part = part,
                        selected = part.name == selectedName,
                        modifier = Modifier.weight(1f),
                        enabled = enabled,
                        onClick = { onSelect(part) },
                    )
                }
                repeat(4 - rowItems.size) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun PartitionTile(
    part: PartitionInfo,
    selected: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Card(
        modifier = modifier.height(60.dp),
        colors = if (selected) {
            CardDefaults.defaultColors(
                color = MiuixTheme.colorScheme.primaryContainer,
                contentColor = MiuixTheme.colorScheme.onPrimaryContainer,
            )
        } else {
            CardDefaults.defaultColors()
        },
        onClick = { if (enabled) onClick() },
        showIndication = true,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = part.name,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun PartitionActionDialog(
    partition: PartitionInfo,
    canBackup: Boolean,
    previewOnly: Boolean = false,
    onDismiss: () -> Unit,
    onFlash: () -> Unit,
    onBackup: () -> Unit,
) {
    OverlayDialog(
        show = true,
        title = if (previewOnly) "分区信息" else "选择操作",
        summary = "${partition.name} · ${formatBytes(partition.size)}",
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp),
        ) {
            if (previewOnly) {
                Text(
                    text = "当前没有连接 OTG 或没有 root 权限，只能预览。",
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    Button(onClick = onDismiss) {
                        Text("关闭")
                    }
                }
            } else {
                if (!canBackup) {
                    Text(
                        text = "A机（主机）不能备份目标机分区，备份请使用 B机。",
                        style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                    Spacer(Modifier.height(8.dp))
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(text = "取消", onClick = onDismiss)
                    if (canBackup) {
                        TextButton(
                            text = "备份",
                            onClick = onBackup,
                            colors = ButtonDefaults.textButtonColorsPrimary(),
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(onClick = onFlash) {
                        Text("刷入")
                    }
                }
            }
        }
    }
}

data class OperationResult(
    val success: Boolean,
    val title: String,
    val content: String,
)

@Composable
fun OperationResultDialog(
    result: OperationResult,
    onDismiss: () -> Unit,
) {
    OverlayDialog(
        show = true,
        title = result.title,
        titleColor = if (result.success) {
            MiuixTheme.colorScheme.primary
        } else {
            MiuixTheme.colorScheme.error
        },
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
        ) {
            Text(
                text = "操作记录",
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = result.content,
                fontSize = 13.sp,
                fontFamily = FontFamily.Monospace,
                color = MiuixTheme.colorScheme.onBackground,
            )
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                Button(onClick = onDismiss) {
                    Text("关闭")
                }
            }
        }
    }
}

@Composable
fun FlashConfirmDialog(
    show: Boolean,
    locked: Boolean,
    summary: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    var input by remember(show) { mutableStateOf("") }
    var preLeft by remember(show) { mutableIntStateOf(if (locked) 10 else 0) }
    var postLeft by remember(show) { mutableIntStateOf(0) }
    var confirming by remember(show) { mutableStateOf(false) }

    LaunchedEffect(show, locked) {
        if (show && locked) {
            preLeft = 10
            while (preLeft > 0) {
                delay(1000)
                preLeft -= 1
            }
        } else if (show) {
            preLeft = 0
        }
    }

    LaunchedEffect(confirming) {
        if (confirming) {
            postLeft = 5
            while (postLeft > 0) {
                delay(1000)
                postLeft -= 1
            }
            if (confirming) onConfirm()
        }
    }

    OverlayDialog(
        show = show,
        title = "确认刷入",
        onDismissRequest = {
            if (confirming) {
                confirming = false
                postLeft = 0
            }
            onDismiss()
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
        ) {
            Text(summary, style = MiuixTheme.textStyles.body1)
            Spacer(Modifier.height(8.dp))
            Text(
                "刷入分区可能导致设备无法开机、数据丢失、需要救砖。\n" +
                    "请确认镜像与机型、系统版本完全匹配，并已备份原厂分区。",
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.error,
            )
            if (locked) {
                Spacer(Modifier.height(8.dp))
                Text(
                    if (preLeft > 0) {
                        "检测到 bootloader 处于锁定状态，请仔细阅读，$preLeft 秒后才能确认。"
                    } else {
                        "检测到 bootloader 处于锁定状态，现已可以确认。"
                    },
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.error,
                )
            }
            Spacer(Modifier.height(12.dp))
            Text(
                "请输入：$CONFIRM_PHRASE",
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Spacer(Modifier.height(6.dp))
            TextField(
                value = input,
                onValueChange = { input = it },
                label = "确认文字",
                singleLine = true,
                enabled = !confirming,
                modifier = Modifier.fillMaxWidth(),
            )
            if (confirming) {
                Spacer(Modifier.height(8.dp))
                Text(
                    if (locked) "$postLeft 秒后开始刷入（可点取消）…" else "正在开始刷入…",
                    color = MiuixTheme.colorScheme.error,
                    style = MiuixTheme.textStyles.body2,
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(
                    text = "取消",
                    onClick = {
                        if (confirming) {
                            confirming = false
                            postLeft = 0
                        }
                        onDismiss()
                    },
                    enabled = true,
                )
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = {
                        if (confirming) return@Button
                        if (locked) {
                            confirming = true
                        } else {
                            onConfirm()
                        }
                    },
                    enabled = !confirming &&
                        input == CONFIRM_PHRASE &&
                        (!locked || preLeft == 0),
                ) {
                    Text("确认刷入")
                }
            }
        }
    }
}
