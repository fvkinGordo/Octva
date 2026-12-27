package com.music.bitchord.data.sources.paid

import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.io.RandomAccessFile

/**
 * Helpers for native single-file audio containers:
 * - extracting FLAC STREAMINFO from a Tidal DASH fMP4 init segment (`dfLa` box) and
 *   building the `fLaC` + STREAMINFO header with real 36-bit `totalSamples`;
 * - stripping fMP4 boxes (`mdat` payloads) for raw E-AC-3 JOC / FLAC;
 * - sniffing headers (`fLaC`, ID3/MPEG sync, `ftyp`, E-AC-3).
 */
internal object NativeAudio {

    data class Box(val type: String, val payloadStart: Int, val end: Int)
    data class SegmentLayout(val totalBytes: Long, val payloads: List<IntRange>, val outputBytes: Long)

    fun sniff(header: ByteArray): String? {
        if (header.size >= 4) {
            if (header[0] == 'f'.code.toByte() && header[1] == 'L'.code.toByte() &&
                header[2] == 'a'.code.toByte() && header[3] == 'C'.code.toByte()
            ) return "flac"
            if (header[0] == 'f'.code.toByte() && header[1] == 't'.code.toByte() &&
                header[2] == 'y'.code.toByte() && header[3] == 'p'.code.toByte()
            ) return "mp4"
        }
        if (header.size >= 3 && header[0] == 'I'.code.toByte() && header[1] == 'D'.code.toByte() &&
            header[2] == '3'.code.toByte()
        ) return "mp3"
        if (header.size >= 2) {
            if (header[0] == 0x0B.toByte() && header[1] == 0x77.toByte()) return "eac3"
            val a = header[0].toInt() and 0xff
            val b = header[1].toInt() and 0xff
            if (a == 0xff && (b and 0xe0) == 0xe0 && (b and 0x18) != 0x08 && (b and 0x06) != 0x00) {
                return "mp3"
            }
        }
        return null
    }

    fun flacHeader(streamInfo: ByteArray): ByteArray {
        require(streamInfo.size >= 34) { "STREAMINFO must be 34 bytes" }
        val out = ByteArray(8 + 34)
        out[0] = 'f'.code.toByte()
        out[1] = 'L'.code.toByte()
        out[2] = 'a'.code.toByte()
        out[3] = 'C'.code.toByte()
        out[4] = 0x80.toByte()
        out[5] = 0x00
        out[6] = 0x00
        out[7] = 34
        System.arraycopy(streamInfo, 0, out, 8, 34)
        return out
    }

    fun streamInfoFromInit(init: ByteArray): ByteArray? {
        findBox(init, 0, init.size, "dfLa")?.let { (start, end) ->
            var pos = start + 4
            while (pos + 4 <= end) {
                val b = init[pos].toInt() and 0xff
                val type = b and 0x7f
                val len = ((init[pos + 1].toInt() and 0xff) shl 16) or
                    ((init[pos + 2].toInt() and 0xff) shl 8) or
                    (init[pos + 3].toInt() and 0xff)
                if (type == 0 && len >= 34 && pos + 4 + 34 <= end) {
                    return init.copyOfRange(pos + 4, pos + 4 + 34)
                }
                pos += 4 + len
                if (b and 0x80 != 0) break
            }
        }
        val magic = indexOf(init, byteArrayOf('f'.code.toByte(), 'L'.code.toByte(), 'a'.code.toByte(), 'C'.code.toByte()))
        if (magic >= 0 && magic + 8 + 34 <= init.size) {
            val b = init[magic + 4].toInt() and 0xff
            if ((b and 0x7f) == 0 && magic + 8 + 34 <= init.size) {
                return init.copyOfRange(magic + 8, magic + 8 + 34)
            }
        }
        return null
    }

    fun flacSampleRate(header: ByteArray): Int? {
        if (header.size < 26 || sniff(header) != "flac") return null
        val a = header[18].toInt() and 0xff
        val b = header[19].toInt() and 0xff
        val c = header[20].toInt() and 0xff
        val rate = (a shl 12) or (b shl 4) or (c shr 4)
        return rate.takeIf { it in 8000..655350 }
    }

    fun flacTotalSamples(streamInfo: ByteArray): Long {
        if (streamInfo.size < 18) return 0L
        val b13 = streamInfo[13].toInt() and 0xff
        var v = (b13 and 0x0f).toLong() shl 32
        for (i in 14..17) v = v or ((streamInfo[i].toLong() and 0xff) shl (8 * (17 - i)))
        return v
    }

    fun withFlacTotalSamples(streamInfo: ByteArray, totalSamples: Long): ByteArray {
        require(streamInfo.size >= 34) { "STREAMINFO must be 34 bytes" }
        val out = streamInfo.copyOf()
        val n = totalSamples.coerceIn(0L, 0xFFFFFFFFFL)
        out[13] = ((out[13].toInt() and 0xf0) or ((n ushr 32) and 0x0f).toInt()).toByte()
        out[14] = ((n ushr 24) and 0xff).toByte()
        out[15] = ((n ushr 16) and 0xff).toByte()
        out[16] = ((n ushr 8) and 0xff).toByte()
        out[17] = (n and 0xff).toByte()
        return out
    }

    /**
     * Patches `mvhd.duration` inside an fMP4 `init` segment when it is 0 and [durationMs] is
     * known from the DASH MPD, so ExoPlayer's `FragmentedMp4Extractor` reports a known duration
     * immediately on progressive playback (needed by BitChord's `QualityUpgrade` audition).
     */
    fun withMp4Duration(init: ByteArray, durationMs: Long?): ByteArray {
        if (durationMs == null || durationMs <= 0L || init.isEmpty()) return init
        val mvhd = findBox(init, 0, init.size, "mvhd") ?: return init
        val start = mvhd.first
        val end = mvhd.second
        if (start + 20 > end) return init
        val version = init[start].toInt() and 0xff
        val out = init.copyOf()
        if (version == 0 && start + 20 <= end) {
            val timescale = readU32(out, start + 12)
            val existing = readU32(out, start + 16)
            if (timescale > 0L && existing == 0L) {
                val ticks = ((durationMs * timescale) / 1000L).coerceIn(1L, 0xFFFFFFFFL)
                out[start + 16] = ((ticks ushr 24) and 0xff).toByte()
                out[start + 17] = ((ticks ushr 16) and 0xff).toByte()
                out[start + 18] = ((ticks ushr 8) and 0xff).toByte()
                out[start + 19] = (ticks and 0xff).toByte()
            }
        } else if (version == 1 && start + 32 <= end) {
            val timescale = readU32(out, start + 20)
            val existing = readU64(out, start + 24)
            if (timescale > 0L && existing == 0L) {
                val ticks = ((durationMs * timescale) / 1000L).coerceAtLeast(1L)
                for (i in 0 until 8) {
                    out[start + 24 + i] = ((ticks ushr (8 * (7 - i))) and 0xff).toByte()
                }
            }
        }
        return out
    }

    fun flacBitDepth(header: ByteArray): Int? {
        if (header.size < 26 || sniff(header) != "flac") return null
        val b12 = header[20].toInt() and 0xff
        val b13 = header[21].toInt() and 0xff
        val depth = (((b12 and 0x01) shl 4) or (b13 shr 4)) + 1
        return depth.takeIf { it in 4..32 }
    }

    fun topLevelBoxes(data: ByteArray, size: Int = data.size, from: Int = 0): List<Box> {
        val out = ArrayList<Box>()
        var pos = from
        while (pos + 8 <= size) {
            var boxSize = readU32(data, pos)
            val type = String(data, pos + 4, 4, Charsets.ISO_8859_1)
            var header = 8
            if (boxSize == 1L) {
                if (pos + 16 > size) break
                boxSize = readU64(data, pos + 8)
                header = 16
            } else if (boxSize == 0L) {
                boxSize = (size - pos).toLong()
            }
            if (boxSize < header || pos + boxSize > size) break
            out += Box(type, pos + header, (pos + boxSize).toInt())
            pos += boxSize.toInt()
        }
        return out
    }

    fun layoutFromPrefix(prefix: ByteArray, totalBytes: Long): SegmentLayout? {
        if (totalBytes <= 0) return null
        val payloads = ArrayList<IntRange>()
        var pos = 0
        var headerFoundAny = false
        while (pos + 8 <= prefix.size || (pos + 8 <= totalBytes && pos < prefix.size)) {
            if (pos + 8 > prefix.size) return null
            var boxSize = readU32(prefix, pos)
            val type = String(prefix, pos + 4, 4, Charsets.ISO_8859_1)
            var header = 8
            if (boxSize == 1L) {
                if (pos + 16 > prefix.size) return null
                boxSize = readU64(prefix, pos + 8)
                header = 16
            } else if (boxSize == 0L) {
                boxSize = totalBytes - pos
            }
            if (boxSize < header || pos + boxSize > totalBytes) return null
            if (type == "mdat") {
                headerFoundAny = true
                val start = pos + header
                val end = (pos + boxSize - 1).toInt()
                if (start <= end) payloads += start..end
            }
            val next = pos + boxSize.toInt()
            if (next <= pos) return null
            pos = next
            if (pos >= totalBytes) break
            if (pos + 8 > prefix.size) return null
        }
        if (!headerFoundAny || payloads.isEmpty()) return null
        val outBytes = payloads.sumOf { (it.last - it.first + 1).toLong() }
        return SegmentLayout(totalBytes, payloads, outBytes)
    }

    fun writePayloads(segment: ByteArray, layout: SegmentLayout, out: OutputStream): Long {
        var written = 0L
        for (range in layout.payloads) {
            if (range.first < 0 || range.last >= segment.size) continue
            val len = range.last - range.first + 1
            out.write(segment, range.first, len)
            written += len
        }
        return written
    }

    fun payloadRanges(segment: ByteArray): List<IntRange> =
        topLevelBoxes(segment).filter { it.type == "mdat" && it.end > it.payloadStart }
            .map { it.payloadStart..(it.end - 1) }

    private fun readU32(data: ByteArray, at: Int): Long =
        ((data[at].toLong() and 0xff) shl 24) or ((data[at + 1].toLong() and 0xff) shl 16) or
            ((data[at + 2].toLong() and 0xff) shl 8) or (data[at + 3].toLong() and 0xff)

    private fun readU64(data: ByteArray, at: Int): Long {
        var v = 0L
        for (i in 0 until 8) v = (v shl 8) or (data[at + i].toLong() and 0xff)
        return v
    }

    private val AUDIO_ENTRIES = setOf("alac", "mp4a", "ec-3", "ac-3", "enca", "mp4s")

    private fun indexOf(data: ByteArray, needle: ByteArray): Int {
        if (needle.isEmpty() || data.size < needle.size) return -1
        outer@ for (i in 0..data.size - needle.size) {
            for (j in needle.indices) if (data[i + j] != needle[j]) continue@outer
            return i
        }
        return -1
    }

    fun findBox(data: ByteArray, from: Int, to: Int, type: String): Pair<Int, Int>? {
        var pos = from
        val limit = minOf(to, data.size)
        while (pos + 8 <= limit) {
            var size = readU32(data, pos)
            val boxType = String(data, pos + 4, 4, Charsets.ISO_8859_1)
            var header = 8
            if (size == 1L) {
                if (pos + 16 > limit) return null
                size = readU64(data, pos + 8)
                header = 16
            } else if (size == 0L) {
                size = (limit - pos).toLong()
            }
            if (size < header || pos + size > limit) return null
            val start = pos + header
            val end = (pos + size).toInt()
            if (boxType == type) return start to end
            if (boxType == "stsd") {
                findBox(data, start + 8, end, type)?.let { return it }
            } else if (boxType == "moov" || boxType == "trak" || boxType == "mdia" || boxType == "minf" ||
                boxType == "stbl" || boxType == "udta" || boxType == "edts"
            ) {
                findBox(data, start, end, type)?.let { return it }
            } else if (boxType.equals("fLaC", true) || boxType in AUDIO_ENTRIES) {
                findBox(data, start + 28, end, type)?.let { return it }
            }
            pos = end
        }
        return null
    }
}
