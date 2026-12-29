# 分区刷写

Android 手机通过 OTG 互相刷写分区 / 在本机备份分区的工具。当前版本 v1.4。

## 下载

最新 APK：[GitHub Releases](https://github.com/kuanddddd/ddfastboot/releases/latest)

项目网站：[kuanddddd.github.io/ddfastboot](https://kuanddddd.github.io/ddfastboot/)

v1.4 SHA-256：`bfeb7c6776d6614c8923cf30567fdd0d88c055138c4f968eac249bce8231c91a`

界面参考 **SukiSU Nova 的 Miuix 模式**：Miuix 0.9.5 的玻璃顶栏、玻璃悬浮胶囊底栏、大圆角卡片、绿色状态卡、统计卡和设备信息 SpecSheet。

## 两个 Tab

### A机（主机）

- 主机免 root，APK 装在主机上。
- 用 OTG 双头数据线连接另一台手机（目标机）。
- 自动识别目标机当前模式：
  - Android 系统（ADB，需要目标机开启 USB 调试并授权）
  - bootloader（fastboot）
  - fastbootd（用户空间 fastboot，禁止刷写）
- 自动读取：机型代号、机型、系统版本（仅 ADB 模式下可读）、槽位、BL 锁状态、分区列表。
- 分区列表来自 bootloader 的 `getvar:all`；如果该 bootloader 不返回分区信息，会尝试探测一批常见分区名。
- 分区以 4 列横向网格显示；点一个分区弹出操作窗（A机只有“刷入”），
  点“刷入”选择镜像后进入确认流程；仅允许在 bootloader fastboot 下刷写。

### B机

- APK 装在被刷的手机上，不连 OTG。
- 需要 root（SukiSU / Magisk / APatch）。
- 分区以 4 列横向网格显示；点一个分区弹出操作窗，里面同时有“刷入”和“备份”。
- 备份：直接导出到 `/sdcard/Download/fenqubeifen/`，目录不存在会自动创建。
- 刷入：选择镜像后通过 root `dd` 直接写入本机分区。

底部导航栏在打开任何弹窗（分区操作、刷入确认、使用说明）时会自动隐藏，避免遮挡弹窗按钮。

A机 / B机 的分区列表上方都有“搜索分区”输入框，输入名称片段即可实时过滤（不区分大小写），支持“清空”，并显示匹配数量；预览模式也可搜索。

### 预览模式（没有 OTG 或没有 root）

- A机 未连接 OTG 时：显示上次成功连接读取的设备信息和分区列表，标注“离线预览”和读取时间；点分区只显示只读信息，不能刷入。
- B机 未获取 root 时：显示本机型号、系统版本等信息；分区列表来自上次 root 读取的缓存（如果有）；点分区只读预览，不能刷入/备份。
- 预览数据保存在本机；连接 OTG / 授予 root 后恢复正常操作，并刷新缓存。
- A机 始终不能备份目标机（bootloader fastboot 不能读取分区内容），备份需要 B机 本机操作。

## 刷入确认（两个 Tab 都一样）

1. 弹窗说明刷写后果。
2. 必须输入：`我已自愿承担所有后果`，确认按钮才可点击。
3. 如果检测到 bootloader 处于锁定状态（或状态未知）：
   - 等待 10 秒后确认按钮才可点击；
   - 点击确认后，再等待 5 秒才真正开始刷写；
   - 这 5 秒倒计时期间仍可点“取消”，取消后不会刷写。
4. 解锁状态：输入确认文字后即可确认刷写。

## 操作记录

刷写或备份完成后，会以弹窗的形式显示本次操作记录：时间、设备、分区、镜像/文件、结果；失败时也会显示失败原因。

## 使用步骤

### 主机 A 刷目标 B

1. 目标机进入 bootloader（屏幕显示 `FASTBOOT` 白字）。
2. OTG 双头线连接两台手机。
3. 打开主机上的“分区刷写”，A机（主机）页会自动请求 USB 权限。
4. 读取完成后点选分区，在操作窗点“刷入”，再选择镜像。
5. 按上面的确认流程操作。

如果目标机在 Android 系统里且开启了 USB 调试，可以读取机型、系统版本等信息，但分区列表和刷写仍需要进入 bootloader fastboot。

### B机 本机操作

1. 在要操作的手机上打开“分区刷写”，进入 B机 页。
2. 授予 root 权限。
3. 在分区网格中点击一个分区，弹出操作窗。
4. 点“备份”直接开始备份；点“刷入”后选择镜像并进入确认流程。

## 目录与输出

- 备份目录：`/sdcard/Download/fenqubeifen/`
- 备份文件名：`<分区名>.img`
- 构建产物：`app/build/outputs/apk/release/app-release.apk`

## 已知限制

- 刷写只走 fastboot / 本机 root dd，不支持 MTK BROM、高通 EDL、三星 Download 模式。
- A机（主机）不能备份目标机分区（bootloader fastboot 不提供读取命令）；备份请在 B机 本机操作。
- 没有 OTG / 没有 root 时无法读取新数据，只能显示本机信息或上次读取的预览缓存。
- 不支持 Android sparse 镜像（会直接拒绝，避免写错）。
- 本机 root 刷写覆盖正在使用的分区（例如 `system`、`super`）风险更高，可能当场崩溃。
- 目标机在 fastboot 模式下 bootloader 不提供 Android 系统版本号，只能显示“未知”；在系统里用 ADB 才能读取。
- 自动读取“所有分区”依赖 bootloader 的 `getvar:all`；部分 bootloader 不返回分区，软件会尝试常见分区名回退。
- B机 列出的是 `/dev/block/by-name` 下的物理分区；`system`、`vendor`、`product` 等动态分区位于 `super` 内，不会单独列出，需要整体刷/备 `super`。
- 刷写后没有做分区回读校验（fastboot 协议也不支持读分区）。
- 解锁方式为修改 lk 的手机，OTA 后分区布局/固件可能变化，请重新确认。

## 第一次使用建议

1. 先在目标机（B机）测试“备份”，选一个小的只读分区（例如 `misc`），确认 `/sdcard/Download/fenqubeifen/misc.img` 能生成。
2. 在主机（A机）连接处于 bootloader 的另一台手机，只测试读取机型、槽位、BL 状态和分区列表，先不要刷写。
3. 确认读到的分区和镜像匹配后，再选择要刷的分区；不要直接刷 `preloader`、`lk` 等底层分区。

## 构建

需要 JDK 21、Android SDK（platform 37.2 / build-tools）和 Gradle。

```sh
gradle :app:assembleDebug
```

工程使用 Miuix 0.9.5-rc06（miuix-ui / miuix-glass / miuix-blur）、Kotlin 2.5.0、AGP 9.4.1、compileSdk 37（minor 2）。

Release 签名需要本地 `keystore.properties`，格式见 `keystore.properties.example`。签名密钥、密码、`local.properties` 和构建产物都不会提交到仓库；没有 `keystore.properties` 时 release 产物不签名。

## 已验证

- `assembleRelease` 构建成功，正式签名 APK 已生成。
- APK 的包名、应用名“分区刷写”、USB Host 特性、确认文案均已检查。
- JVM 单元测试 7/7 通过：分区列表解析、fastboot 数字解析、字节格式化、分区名校验、确认文案/备份目录常量、ADB 公钥二进制格式。

真机上的 OTG fastboot 通信、ADB 授权和 B机 root dd 仍需在两台手机上实际测试。
