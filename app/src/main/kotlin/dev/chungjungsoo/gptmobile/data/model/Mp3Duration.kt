package dev.chungjungsoo.gptmobile.data.model

import java.io.DataInputStream
import java.io.File

private val mpeg1Rates = intArrayOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 0)
private val mpeg2Rates = intArrayOf(0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160, 0)
private val sampleRates = intArrayOf(44100, 48000, 32000, 0)

// Count every Layer III frame rather than trusting a VBR header, ID3 duration or the first bitrate.
internal fun mp3Duration(file: File): Long = DataInputStream(file.inputStream().buffered()).use { input ->
    var remaining = file.length()
    require(remaining in 1..AstraAudio.MAX_BYTES)
    var rate = 0
    var samples = 0L
    var frames = 0
    while (remaining > 0) {
        val header = input.readInt()
        if (frames == 0 && header ushr 8 == 0x494433) {
            val version = header and 255
            require(version in 2..4)
            input.readUnsignedByte()
            val flags = input.readUnsignedByte()
            var length = 0
            repeat(4) {
                val byte = input.readUnsignedByte()
                require(byte < 128)
                length = length * 128 + byte
            }
            if (version == 4 && flags and 16 != 0) length += 10
            require(length + 10 < remaining && input.skipBytes(length) == length)
            remaining -= length + 10
            continue
        }
        if (remaining == 128L && header ushr 8 == 0x544147) break
        val version = (header ushr 19) and 3
        require(header ushr 21 == 0x7ff && version != 1 && (header ushr 17) and 3 == 1)
        val mpeg1 = version == 3
        val bitrate = (if (mpeg1) mpeg1Rates else mpeg2Rates)[(header ushr 12) and 15]
        val rateShift = when (version) {
            3 -> 0
            2 -> 1
            else -> 2
        }
        val sampleRate = sampleRates[(header ushr 10) and 3] shr rateShift
        require(bitrate > 0 && sampleRate > 0 && (rate == 0 || rate == sampleRate))
        rate = sampleRate
        val length = (if (mpeg1) 144000 else 72000) * bitrate / rate + ((header ushr 9) and 1)
        require(length <= remaining && input.skipBytes(length - 4) == length - 4)
        remaining -= length
        samples += if (mpeg1) 1152 else 576
        if (samples * 1000 > AstraAudio.MAX_DURATION_MS * rate) throw AstraAudio.TooLong()
        frames++
    }
    require(frames >= 2)
    (samples * 1000 + rate - 1) / rate
}
