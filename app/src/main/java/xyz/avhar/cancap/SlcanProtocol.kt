package xyz.avhar.cancap

import java.util.Locale

data class CanFrame(
    val timestampMicros: Long,
    val channel: String = "can0",
    val identifier: String,
    val payloadHex: String,
    val isRemote: Boolean,
)

object SlcanProtocol {
    data class CanBitrateOption(
        val label: String,
        val slcanCode: Char,
    )

    val canBitrateOptions = listOf(
        CanBitrateOption("10 kbit/s", '0'),
        CanBitrateOption("20 kbit/s", '1'),
        CanBitrateOption("50 kbit/s", '2'),
        CanBitrateOption("100 kbit/s", '3'),
        CanBitrateOption("125 kbit/s", '4'),
        CanBitrateOption("250 kbit/s", '5'),
        CanBitrateOption("500 kbit/s", '6'),
        CanBitrateOption("800 kbit/s", '7'),
        CanBitrateOption("1 Mbit/s", '8'),
    )

    fun parseFrame(line: String, timestampMicros: Long): CanFrame? {
        if (line.isBlank()) return null

        return when (line.firstOrNull()) {
            't', 'r' -> parseStandardFrame(line, timestampMicros)
            'T', 'R' -> parseExtendedFrame(line, timestampMicros)
            else -> null
        }
    }

    fun formatCandump(frame: CanFrame): String {
        return String.format(
            Locale.US,
            "(%.6f) %s %s#%s",
            frame.timestampMicros / 1_000_000.0,
            frame.channel,
            frame.identifier,
            if (frame.isRemote) "R${frame.payloadHex}" else frame.payloadHex
        )
    }

    fun parseVersionReply(line: String): String? {
        return when (line.firstOrNull()) {
            'V', 'v' -> line.drop(1)
            else -> null
        }
    }

    private fun parseStandardFrame(line: String, timestampMicros: Long): CanFrame? {
        if (line.length < 5) return null
        val remote = line[0] == 'r'
        val identifier = line.substring(1, 4)
        val dlc = line[4].digitToIntOrNull(16) ?: return null
        val expectedPayloadChars = if (remote) 0 else dlc * 2
        if (line.length < 5 + expectedPayloadChars) return null
        val payloadHex = if (remote) {
            dlc.toString(16).uppercase(Locale.US)
        } else {
            line.substring(5, 5 + expectedPayloadChars)
        }
        return CanFrame(
            timestampMicros = timestampMicros,
            identifier = identifier,
            payloadHex = payloadHex.uppercase(Locale.US),
            isRemote = remote,
        )
    }

    private fun parseExtendedFrame(line: String, timestampMicros: Long): CanFrame? {
        if (line.length < 10) return null
        val remote = line[0] == 'R'
        val identifier = line.substring(1, 9)
        val dlc = line[9].digitToIntOrNull(16) ?: return null
        val expectedPayloadChars = if (remote) 0 else dlc * 2
        if (line.length < 10 + expectedPayloadChars) return null
        val payloadHex = if (remote) {
            dlc.toString(16).uppercase(Locale.US)
        } else {
            line.substring(10, 10 + expectedPayloadChars)
        }
        return CanFrame(
            timestampMicros = timestampMicros,
            identifier = identifier,
            payloadHex = payloadHex.uppercase(Locale.US),
            isRemote = remote,
        )
    }
}
