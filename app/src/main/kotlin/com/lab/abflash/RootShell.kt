package com.lab.abflash

import java.io.InputStream
import java.util.concurrent.TimeUnit

data class ShellResult(
    val exitCode: Int,
    val output: String,
    val timedOut: Boolean = false,
)

object RootShell {
    fun run(command: String, timeoutMs: Long = 30000): ShellResult {
        return try {
            val process = ProcessBuilder("su", "-c", command)
                .redirectErrorStream(true)
                .start()
            val builder = StringBuilder()
            val readerThread = Thread {
                try {
                    process.inputStream.bufferedReader().useLines { lines ->
                        lines.forEach { builder.append(it).append('\n') }
                    }
                } catch (_: Throwable) {
                }
            }
            readerThread.start()
            val finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
            if (!finished) {
                process.destroyForcibly()
                readerThread.join(1000)
                ShellResult(-1, builder.toString(), timedOut = true)
            } else {
                readerThread.join(2000)
                ShellResult(process.exitValue(), builder.toString())
            }
        } catch (e: Throwable) {
            ShellResult(-1, e.message ?: e.toString())
        }
    }

    fun isRoot(): Boolean {
        val result = run("id", 20000)
        return !result.timedOut && result.output.contains("uid=0")
    }

    fun runWithInput(
        command: String,
        input: InputStream,
        timeoutMs: Long = 1_800_000,
        onBytes: (Long) -> Unit = {},
    ): ShellResult {
        return try {
            val process = ProcessBuilder("su", "-c", command)
                .redirectErrorStream(true)
                .start()
            val builder = StringBuilder()
            val readerThread = Thread {
                try {
                    process.inputStream.bufferedReader().useLines { lines ->
                        lines.forEach { builder.append(it).append('\n') }
                    }
                } catch (_: Throwable) {
                }
            }
            readerThread.start()
            var writeError: Throwable? = null
            try {
                val out = process.outputStream
                val buffer = ByteArray(65536)
                var total = 0L
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    if (n == 0) continue
                    out.write(buffer, 0, n)
                    total += n
                    onBytes(total)
                }
                out.flush()
                out.close()
            } catch (e: Throwable) {
                writeError = e
            }
            val finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
            if (!finished) {
                process.destroyForcibly()
                readerThread.join(1000)
                ShellResult(-1, builder.toString(), timedOut = true)
            } else {
                readerThread.join(2000)
                val code = process.exitValue()
                if (writeError != null && code != 0) {
                    ShellResult(code, builder.toString() + "\n" + (writeError.message ?: ""))
                } else {
                    ShellResult(code, builder.toString())
                }
            }
        } catch (e: Throwable) {
            ShellResult(-1, e.message ?: e.toString())
        }
    }
}
