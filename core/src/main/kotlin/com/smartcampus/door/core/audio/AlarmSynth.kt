package com.smartcampus.door.core.audio

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * One loop of each emergency alarm, played from sound files that ship inside the app (`resources/alarms/<kind>.wav`), so the
 * alarm still works offline, cannot be tampered with in transit and starts instantly.
 *
 * The loops are the campus alarms: each was made from the campus sound files (cut, re-pitched and layered into a new sound) and
 * is cut to an exact loop cell, whose end runs into its start without a click, with every gap in the pattern a whole number of
 * beats. They replace the oscillator alarms this object used to render. The object keeps its name and its two entry points,
 * [SAMPLE_RATE] and [cycle], so callers did not change.
 *
 * The Faculty screens play the same loops (the same files, `apps/display/src/assets/alarms`): keep the two in step.
 */
object AlarmSynth {
    const val SAMPLE_RATE = 22_050

    /** The kind that sounds for a kind this version does not know: an unknown kind from a newer server is still an alarm. */
    private const val FALLBACK_KIND = "fire"

    /** Headroom below full scale, so the speaker amplifier does not clip the loudest note. */
    private const val PEAK_LEVEL = 0.9

    private val loops = HashMap<String, ShortArray>()

    /** One loop of the alarm for [kind] at [sampleRate], set to the same peak whatever the recording's own level. */
    fun cycle(kind: String, sampleRate: Int = SAMPLE_RATE): ShortArray {
        val loop = synchronized(loops) { loops.getOrPut(kind) { load(kind) } }
        return if (sampleRate == SAMPLE_RATE) loop.copyOf() else resample(loop, SAMPLE_RATE, sampleRate)
    }

    private fun load(kind: String): ShortArray {
        val stream = AlarmSynth::class.java.getResourceAsStream("/alarms/$kind.wav")
            ?: AlarmSynth::class.java.getResourceAsStream("/alarms/$FALLBACK_KIND.wav")
            ?: error("The alarm sounds are missing from the app: resources/alarms/$FALLBACK_KIND.wav")
        return stream.use { normalise(readPcm16(it.readBytes())) }
    }

    /** The samples of a mono 16-bit PCM WAV at [SAMPLE_RATE]. The files are ours, so anything else is a build mistake. */
    private fun readPcm16(file: ByteArray): ShortArray {
        val buffer = ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN)
        require(file.size > 44 && String(file, 0, 4) == "RIFF" && String(file, 8, 4) == "WAVE") { "An alarm file is not a WAV file" }
        var offset = 12
        var rate = 0
        while (offset + 8 <= file.size) {
            val id = String(file, offset, 4)
            val size = buffer.getInt(offset + 4)
            if (id == "fmt ") {
                require(buffer.getShort(offset + 8).toInt() == 1 && buffer.getShort(offset + 10).toInt() == 1 && buffer.getShort(offset + 22).toInt() == 16) { "An alarm file is not mono 16-bit PCM" }
                rate = buffer.getInt(offset + 12)
            }
            if (id == "data") {
                require(rate == SAMPLE_RATE) { "An alarm file is at $rate Hz, not $SAMPLE_RATE Hz" }
                val count = min(size, file.size - offset - 8) / Short.SIZE_BYTES
                return ShortArray(count) { buffer.getShort(offset + 8 + it * Short.SIZE_BYTES) }
            }
            offset += 8 + size + (size and 1)
        }
        error("An alarm file has no sound in it")
    }

    private fun normalise(samples: ShortArray): ShortArray {
        val peak = max(1, samples.maxOf { abs(it.toInt()) })
        return ShortArray(samples.size) { (samples[it] * (PEAK_LEVEL * Short.MAX_VALUE / peak)).toInt().toShort() }
    }

    /** Linear resampling, for a speaker path that asks for another rate. Going down, the old samples a new one covers are averaged. */
    private fun resample(input: ShortArray, from: Int, to: Int): ShortArray {
        val ratio = from.toDouble() / to
        return ShortArray(max(1, (input.size / ratio).toInt())) { i ->
            val start = i * ratio
            if (ratio > 1) {
                val first = floor(start).toInt()
                val last = min(input.size, max(first + 1, ceil(start + ratio).toInt()))
                var sum = 0L
                for (k in first until last) sum += input[k]
                (sum / (last - first)).toInt().toShort()
            } else {
                val k = floor(start).toInt()
                val frac = start - k
                (input[k] * (1 - frac) + input[min(k + 1, input.size - 1)] * frac).toInt().toShort()
            }
        }
    }
}
