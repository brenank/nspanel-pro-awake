package dev.nspanel.wakecontroller

import java.util.concurrent.TimeUnit

object RootShell {
    fun run(command: String, timeoutMs: Long = DEFAULT_TIMEOUT_MS): ShellResult {
        var process: Process? = null
        return try {
            process = ProcessBuilder("su", "-c", command)
                .redirectErrorStream(true)
                .start()

            val finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
            if (!finished) {
                process.destroy()
                return ShellResult(exitCode = -1, output = "Timed out: $command")
            }

            ShellResult(
                exitCode = process.exitValue(),
                output = process.inputStream.bufferedReader().use { it.readText().trim() }
            )
        } catch (t: Throwable) {
            ShellResult(exitCode = -1, output = t.message.orEmpty())
        } finally {
            process?.destroy()
        }
    }

    fun isRootAvailable(): Boolean {
        val result = run("id")
        return result.exitCode == 0 && result.output.contains("uid=0")
    }

    data class ShellResult(
        val exitCode: Int,
        val output: String
    ) {
        val success: Boolean
            get() = exitCode == 0
    }

    private const val DEFAULT_TIMEOUT_MS = 3_000L
}
