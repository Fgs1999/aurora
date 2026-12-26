package com.aurora.music.playback.engine

import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Raw weight data decoded from the binary resource. Every value is read with [Float.fromBits] /
 * [Double.fromBits] so the IEEE 754 bit pattern is preserved exactly.
 */
internal class BassXLiftWeightData(
    val wih: FloatArray,
    val whh: FloatArray,
    val bih: FloatArray,
    val bhh: FloatArray,
    val wout: FloatArray,
    val kOut: DoubleArray,
    val bout: Float,
)

/**
 * Reader for `bassxlift_weights.bin`. The file stores the Flatwater BassX Lift GRU weights and the
 * measured output scale K(F), generated from the original `dsp/Net.h` data (AGPL-3.0).
 *
 * Layout (little endian):
 * - header, 28 bytes: magic `0x42584C57`, format version, HIDDEN, INPUTS, KOut count, section count,
 *   BOUT (float32 bits)
 * - section table, 6 entries of 16 bytes: id, element size (bytes), element count, absolute byte offset
 * - data, in section order: Wih (float32), Whh (float32), Bih (float32), Bhh (float32), Wout (float32),
 *   KOut (float64, one value per integer frequency 32..256 Hz)
 */
internal object BassXLiftWeightsLoader {
    const val FORMAT_VERSION = 1
    const val KOUT_COUNT = 225
    const val RESOURCE = "/com/aurora/music/playback/engine/bassxlift_weights.bin"

    private const val MAGIC = 0x42584C57
    private const val SECTION_COUNT = 6
    private const val HEADER_BYTES = 28
    private const val TABLE_ENTRY_BYTES = 16

    private val EXPECTED_COUNTS = intArrayOf(
        3 * BassXLiftNet.HIDDEN * BassXLiftNet.INPUTS,
        3 * BassXLiftNet.HIDDEN * BassXLiftNet.HIDDEN,
        3 * BassXLiftNet.HIDDEN,
        3 * BassXLiftNet.HIDDEN,
        BassXLiftNet.HIDDEN,
        KOUT_COUNT,
    )
    private val EXPECTED_SIZES = intArrayOf(4, 4, 4, 4, 4, 8)

    fun load(stream: InputStream): BassXLiftWeightData = decode(stream.use { it.readBytes() })

    fun loadResource(): BassXLiftWeightData {
        val stream = BassXLiftNet::class.java.getResourceAsStream(RESOURCE)
            ?: error("Missing BassX Lift weight resource: $RESOURCE")
        return load(stream)
    }

    fun decode(bytes: ByteArray): BassXLiftWeightData {
        val tableEnd = HEADER_BYTES + TABLE_ENTRY_BYTES * SECTION_COUNT
        require(bytes.size >= tableEnd) { "BassX weight resource is too small: ${bytes.size} bytes" }
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)

        val magic = buffer.int
        require(magic == MAGIC) { "Bad BassX weight magic: 0x${Integer.toHexString(magic)}" }
        val version = buffer.int
        require(version == FORMAT_VERSION) { "Unsupported BassX weight format version: $version" }
        val hidden = buffer.int
        require(hidden == BassXLiftNet.HIDDEN) { "Bad hidden size: $hidden" }
        val inputs = buffer.int
        require(inputs == BassXLiftNet.INPUTS) { "Bad input size: $inputs" }
        val kCount = buffer.int
        require(kCount == KOUT_COUNT) { "Bad KOut count: $kCount" }
        val sections = buffer.int
        require(sections == SECTION_COUNT) { "Bad section count: $sections" }
        val bout = Float.fromBits(buffer.int)

        // validate the section table before reading any data
        var expectedOffset = tableEnd
        for (index in 0 until SECTION_COUNT) {
            val id = buffer.int
            require(id == index + 1) { "Bad section id at $index: $id" }
            val elementSize = buffer.int
            require(elementSize == EXPECTED_SIZES[index]) { "Bad element size for section $id: $elementSize" }
            val count = buffer.int
            require(count == EXPECTED_COUNTS[index]) { "Bad element count for section $id: $count" }
            val offset = buffer.int
            require(offset == expectedOffset) { "Bad offset for section $id: $offset (expected $expectedOffset)" }
            expectedOffset += count * elementSize
        }
        require(expectedOffset == bytes.size) {
            "BassX weight resource size mismatch: ${bytes.size} bytes (expected $expectedOffset)"
        }

        val wih = readFloats(buffer, EXPECTED_COUNTS[0])
        val whh = readFloats(buffer, EXPECTED_COUNTS[1])
        val bih = readFloats(buffer, EXPECTED_COUNTS[2])
        val bhh = readFloats(buffer, EXPECTED_COUNTS[3])
        val wout = readFloats(buffer, EXPECTED_COUNTS[4])
        val kOut = DoubleArray(EXPECTED_COUNTS[5])
        for (i in kOut.indices) kOut[i] = Double.fromBits(buffer.long)
        require(!buffer.hasRemaining()) { "Unexpected trailing bytes in BassX weight resource" }

        return BassXLiftWeightData(wih, whh, bih, bhh, wout, kOut, bout)
    }

    private fun readFloats(buffer: ByteBuffer, count: Int): FloatArray {
        val values = FloatArray(count)
        for (i in 0 until count) values[i] = Float.fromBits(buffer.int)
        return values
    }
}

/**
 * GRU weights of the BassX Lift level control and the measured scale K(F). The data lives in a binary
 * resource and is loaded once, on first use. The engine touches this object while it builds the
 * kernel, so the resource is never read from the audio callback.
 */
internal object BassXLiftNet {
    const val HIDDEN = 48
    const val INPUTS = 7
    const val KOUT_COUNT = BassXLiftWeightsLoader.KOUT_COUNT
    const val RESOURCE = BassXLiftWeightsLoader.RESOURCE

    val Wih: FloatArray
    val Whh: FloatArray
    val Bih: FloatArray
    val Bhh: FloatArray
    val Wout: FloatArray
    val KOut: DoubleArray
    val BOUT: Float

    /** Transposed GRU weights, built once and shared by every channel. */
    val WihT: Array<FloatArray>
    val WhhT: Array<FloatArray>

    init {
        val data = BassXLiftWeightsLoader.loadResource()
        Wih = data.wih
        Whh = data.whh
        Bih = data.bih
        Bhh = data.bhh
        Wout = data.wout
        KOut = data.kOut
        BOUT = data.bout
        WihT = Array(INPUTS) { k -> FloatArray(3 * HIDDEN) { j -> Wih[j * INPUTS + k] } }
        WhhT = Array(HIDDEN) { m -> FloatArray(3 * HIDDEN) { j -> Whh[j * HIDDEN + m] } }
    }
}
