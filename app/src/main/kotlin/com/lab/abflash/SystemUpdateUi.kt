package com.lab.abflash

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun SystemUpdateCard(
    rootManager: RootManagerInfo?,
    updateEngineAvailable: Boolean?,
    busy: Boolean,
    onSelectPackage: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.defaultColors(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = "B机系统包更新",
                style = MiuixTheme.textStyles.body1,
            )
            Text(
                text = "选择卡刷 ZIP（含 payload.bin），写入另一槽；自动 patch 新槽 root，可选保留分区。完成后无论怎样重启都进新槽。",
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Text(
                text = when {
                    rootManager == null -> "Root 管理器：未识别"
                    else -> "Root 管理器：${rootManager.displayName}"
                },
                fontSize = 12.sp,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Text(
                text = when (updateEngineAvailable) {
                    true -> "update_engine_client：可用"
                    false -> "update_engine_client：不可用，暂时不能更新"
                    null -> "update_engine_client：检查中"
                },
                fontSize = 12.sp,
                color = if (updateEngineAvailable == false) {
                    MiuixTheme.colorScheme.error
                } else {
                    MiuixTheme.colorScheme.onSurfaceVariantSummary
                },
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                Button(
                    onClick = onSelectPackage,
                    enabled = !busy && updateEngineAvailable != false,
                ) {
                    Text("选择卡刷 ZIP")
                }
            }
        }
    }
}

@Composable
fun SystemPackageDialog(
    packageInfo: SystemPackageInfo,
    rootManager: RootManagerInfo?,
    currentSlot: String?,
    targetSlot: String?,
    autoRoot: Boolean,
    autoRootSupported: Boolean,
    preserveCount: Int,
    updateEngineAvailable: Boolean?,
    conflict: String?,
    error: String?,
    onAutoRootChange: (Boolean) -> Unit,
    onSelectPreserve: () -> Unit,
    onDismiss: () -> Unit,
    onStart: () -> Unit,
) {
    OverlayDialog(
        show = true,
        title = "B机系统包更新",
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
        ) {
            Text(
                text = packageInfo.name,
                style = MiuixTheme.textStyles.body1,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "payload ${formatBytes(packageInfo.payloadSize)} · ZIP ${formatBytes(packageInfo.zipSize)}",
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            packageInfo.deviceHint?.let {
                Text(
                    text = "包设备：$it",
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
            Text(
                text = "槽位：${currentSlot ?: "未知"} → ${targetSlot ?: "未知"}",
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Text(
                text = "Root 管理器：${rootManager?.displayName ?: "未识别"}",
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Spacer(Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(
                    state = if (autoRoot) ToggleableState.On else ToggleableState.Off,
                    onClick = { if (autoRootSupported) onAutoRootChange(!autoRoot) },
                    enabled = autoRootSupported,
                )
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("自动保留 root", style = MiuixTheme.textStyles.body1)
                    Text(
                        text = if (autoRootSupported) {
                            "识别到 ${rootManager?.label ?: "root 管理器"}，更新后自动 patch 新槽 init_boot/boot。"
                        } else {
                            "当前 root 管理器暂不支持自动 patch，需关闭此项。"
                        },
                        fontSize = 12.sp,
                        color = if (autoRootSupported) {
                            MiuixTheme.colorScheme.onSurfaceVariantSummary
                        } else {
                            MiuixTheme.colorScheme.error
                        },
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("保留分区", style = MiuixTheme.textStyles.body1)
                    Text(
                        text = "已选 $preserveCount 个；更新后从当前槽复制到新槽（不是不写）",
                        fontSize = 12.sp,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
                TextButton(
                    text = "选择",
                    onClick = onSelectPreserve,
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
            }

            if (updateEngineAvailable == false) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "系统没有 update_engine_client，当前不能执行 B机 OTA 更新。",
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.error,
                )
            }
            if (!conflict.isNullOrBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = conflict,
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.error,
                )
            }
            if (!error.isNullOrBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = error,
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.error,
                )
            }

            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(
                    text = "取消",
                    onClick = onDismiss,
                )
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = onStart,
                    enabled = updateEngineAvailable == true &&
                        conflict.isNullOrBlank() &&
                        (!autoRoot || autoRootSupported),
                ) {
                    Text("开始更新")
                }
            }
        }
    }
}

@Composable
fun PreservePartitionsDialog(
    partitions: List<PartitionInfo>,
    selected: Set<String>,
    onToggle: (String) -> Unit,
    onSelectAll: () -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    OverlayDialog(
        show = true,
        title = "保留分区",
        summary = "勾选的分区会在更新后从当前槽复制到新槽",
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp),
        ) {
            Text(
                text = "只有 A/B 槽分区会回写；共享/动态分区（例如 super）当前无法通过回写保留。回写旧分区可能导致新系统无法启动。",
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextButton(
                    text = "全选",
                    onClick = onSelectAll,
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
                TextButton(
                    text = "清空",
                    onClick = onClear,
                )
                Text(
                    text = "已选 ${selected.size}",
                    modifier = Modifier.padding(top = 10.dp),
                    fontSize = 12.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                partitions.forEach { partition ->
                    val checked = partition.name in selected
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onToggle(partition.name) }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            state = if (checked) ToggleableState.On else ToggleableState.Off,
                            onClick = { onToggle(partition.name) },
                        )
                        Spacer(Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(partition.name, style = MiuixTheme.textStyles.body2)
                            Text(
                                text = formatBytes(partition.size),
                                fontSize = 11.sp,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                Button(onClick = onDismiss) {
                    Text("完成")
                }
            }
        }
    }
}
