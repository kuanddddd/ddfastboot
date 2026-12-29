package com.lab.abflash

enum class RootManagerType {
    SukiSU,
    KernelSUNext,
    KernelSU,
    APatch,
    Magisk,
    Unknown,
}

data class RootManagerInfo(
    val type: RootManagerType,
    val label: String,
    val version: String? = null,
    val packageName: String? = null,
    val evidence: String? = null,
) {
    val displayName: String
        get() = if (version.isNullOrBlank()) label else "$label $version"
}

/**
 * 识别当前 root 是由哪个管理器实现的。
 * 后续“新槽位保留 root”会按这里的结果选择对应的 patch 流程。
 */
object RootManagerDetector {
    data class ManagerPackage(
        val packageName: String,
        val version: String? = null,
    )

    private data class Candidate(
        val packageName: String,
        val type: RootManagerType,
        val label: String,
    )

    private val candidates = listOf(
        Candidate("com.sukisu.nova", RootManagerType.SukiSU, "SukiSU Nova"),
        Candidate("com.sukisu.nova.pr", RootManagerType.SukiSU, "SukiSU Nova"),
        Candidate("com.sukisu.ultra", RootManagerType.SukiSU, "SukiSU Nova"),
        Candidate("com.rifsxd.ksunext", RootManagerType.KernelSUNext, "KernelSU Next"),
        Candidate("me.weishu.kernelsu", RootManagerType.KernelSU, "KernelSU"),
        Candidate("me.bmax.apatch", RootManagerType.APatch, "APatch"),
        Candidate("com.topjohnwu.magisk", RootManagerType.Magisk, "Magisk"),
        Candidate("io.github.vvb2060.magisk", RootManagerType.Magisk, "Magisk Alpha"),
    )

    private val script = """
        for p in com.sukisu.nova com.sukisu.nova.pr com.sukisu.ultra com.rifsxd.ksunext me.weishu.kernelsu me.bmax.apatch com.topjohnwu.magisk io.github.vvb2060.magisk; do
            if [ -n "${'$'}(pm path "${'$'}p" 2>/dev/null)" ]; then
                v=""
                if command -v dumpsys >/dev/null 2>&1; then
                    v="$(dumpsys package "${'$'}p" 2>/dev/null | grep -m1 'versionName=' | sed 's/^ *//')"
                fi
                echo "PKG|${'$'}p|${'$'}v"
            fi
        done
        [ -d /data/adb/ksu ] && echo "MARK|ksu"
        [ -d /data/adb/magisk ] && echo "MARK|magisk"
        [ -d /data/adb/ap ] && echo "MARK|ap"
        [ -x /data/adb/ksu/bin/ksud ] && echo "MARK|ksud"
        [ -x /data/adb/magisk/magisk64 ] && echo "MARK|magisk64"
    """.trimIndent()

    fun detect(): RootManagerInfo {
        val result = RootShell.run(script, 30000)
        val packages = mutableListOf<ManagerPackage>()
        val marks = mutableSetOf<String>()
        for (line in result.output.lineSequence()) {
            when {
                line.startsWith("PKG|") -> {
                    val parts = line.split("|", limit = 3)
                    if (parts.size >= 2) {
                        val version = parts.getOrNull(2)
                            ?.substringAfter("versionName=", "")
                            ?.trim()
                            ?.takeIf { it.isNotBlank() }
                        packages += ManagerPackage(parts[1].trim(), version)
                    }
                }
                line.startsWith("MARK|") -> {
                    line.substringAfter("MARK|").trim()
                        .takeIf { it.isNotBlank() }
                        ?.let { marks += it }
                }
            }
        }
        return resolve(packages, marks)
    }

    internal fun resolve(
        packages: List<ManagerPackage>,
        marks: Set<String>,
    ): RootManagerInfo {
        fun installed(type: RootManagerType): ManagerPackage? =
            packages.firstOrNull { pkg ->
                candidates.firstOrNull { it.packageName == pkg.packageName }?.type == type
            }

        fun infoFor(type: RootManagerType, pkg: ManagerPackage?, evidence: String): RootManagerInfo {
            val candidate = pkg?.let { p ->
                candidates.firstOrNull { it.packageName == p.packageName }
            }
            return RootManagerInfo(
                type = type,
                label = candidate?.label ?: labelFor(type),
                version = pkg?.version,
                packageName = pkg?.packageName,
                evidence = evidence,
            )
        }

        val suki = installed(RootManagerType.SukiSU)
        val next = installed(RootManagerType.KernelSUNext)
        val ksu = installed(RootManagerType.KernelSU)
        val apatch = installed(RootManagerType.APatch)
        val magisk = installed(RootManagerType.Magisk)

        val ksuInstalled = suki ?: next ?: ksu
        val ksuFamily = if (marks.contains("ksu") || marks.contains("ksud")) {
            ksuInstalled ?: return infoFor(RootManagerType.KernelSU, null, marks.joinToString(" "))
        } else {
            null
        }

        if (ksuFamily != null) {
            val type = candidates.first { it.packageName == ksuFamily.packageName }.type
            return infoFor(type, ksuFamily, marks.joinToString(" "))
        }
        if (suki != null) return infoFor(RootManagerType.SukiSU, suki, marks.joinToString(" "))
        if (next != null) return infoFor(RootManagerType.KernelSUNext, next, marks.joinToString(" "))
        if (ksu != null) return infoFor(RootManagerType.KernelSU, ksu, marks.joinToString(" "))

        if (marks.contains("ap") || marks.contains("apd")) {
            return infoFor(RootManagerType.APatch, apatch, marks.joinToString(" "))
        }
        if (marks.contains("magisk") || marks.contains("magisk64")) {
            return infoFor(RootManagerType.Magisk, magisk, marks.joinToString(" "))
        }
        if (apatch != null) return infoFor(RootManagerType.APatch, apatch, marks.joinToString(" "))
        if (magisk != null) return infoFor(RootManagerType.Magisk, magisk, marks.joinToString(" "))
        if (marks.contains("ksu") || marks.contains("ksud")) {
            return infoFor(RootManagerType.KernelSU, null, marks.joinToString(" "))
        }

        return RootManagerInfo(
            type = RootManagerType.Unknown,
            label = "未知 root",
            evidence = marks.joinToString(" ").takeIf { it.isNotBlank() },
        )
    }

    private fun labelFor(type: RootManagerType): String = when (type) {
        RootManagerType.SukiSU -> "SukiSU Nova"
        RootManagerType.KernelSUNext -> "KernelSU Next"
        RootManagerType.KernelSU -> "KernelSU 系"
        RootManagerType.APatch -> "APatch"
        RootManagerType.Magisk -> "Magisk"
        RootManagerType.Unknown -> "未知 root"
    }
}
