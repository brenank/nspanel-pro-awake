package dev.nspanel.wakecontroller

object TouchDeviceDetector {
    fun detect(): List<TouchDevice> {
        val result = RootShell.run(GETEVENT_PROBE_COMMAND)
        if (!result.success) return emptyList()
        return parse(result.output)
    }

    fun parse(output: String): List<TouchDevice> {
        val devices = mutableListOf<TouchDevice>()
        var path: String? = null
        var name: String? = null
        val details = mutableListOf<String>()

        fun flush() {
            val devicePath = path
            if (devicePath != null && looksLikeTouchscreen(details)) {
                devices += TouchDevice(devicePath, name ?: devicePath)
            }
            path = null
            name = null
            details.clear()
        }

        output.lineSequence().forEach { line ->
            if (line.startsWith("add device")) {
                flush()
                path = DEVICE_PATH_REGEX.find(line)?.value
            } else {
                if (line.trimStart().startsWith("name:")) {
                    name = line.substringAfter("name:").trim().trim('"')
                }
                details += line
            }
        }
        flush()

        return devices
    }

    private fun looksLikeTouchscreen(lines: List<String>): Boolean {
        val joined = lines.joinToString("\n")
        val hasMultitouchPosition =
            joined.contains("ABS_MT_POSITION_X") || joined.contains("ABS_MT_POSITION_Y")
        val hasTracking = joined.contains("ABS_MT_TRACKING_ID") || joined.contains("ABS_MT_SLOT")
        return hasMultitouchPosition && hasTracking
    }

    data class TouchDevice(
        val path: String,
        val name: String
    )

    private val DEVICE_PATH_REGEX = Regex("/dev/input/event\\d+")
    private const val GETEVENT_PROBE_COMMAND = "getevent -pl"
}
