package com.aurora.music.playback.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.zip.CRC32

/**
 * Guards the binary weight resource: every float/double bit pattern must match the original
 * BassXLiftNet.kt literals (SHA-256 over the raw little-endian IEEE 754 bits).
 */
class BassXLiftNetTest {
    private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }

    private fun sha256Floats(values: FloatArray): String {
        val buffer = ByteBuffer.allocate(values.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (value in values) buffer.putInt(value.toRawBits())
        return hex(MessageDigest.getInstance("SHA-256").digest(buffer.array()))
    }

    private fun sha256Doubles(values: DoubleArray): String {
        val buffer = ByteBuffer.allocate(values.size * 8).order(ByteOrder.LITTLE_ENDIAN)
        for (value in values) buffer.putLong(value.toRawBits())
        return hex(MessageDigest.getInstance("SHA-256").digest(buffer.array()))
    }

    private fun resourceBytes(): ByteArray =
        BassXLiftNet::class.java.getResourceAsStream(BassXLiftWeightsLoader.RESOURCE)
            ?.use { it.readBytes() } ?: error("missing weight resource")

    @Test fun weightsMatchTheOriginalBits() {
        assertEquals(1008, BassXLiftNet.Wih.size)
        assertEquals(6912, BassXLiftNet.Whh.size)
        assertEquals(144, BassXLiftNet.Bih.size)
        assertEquals(144, BassXLiftNet.Bhh.size)
        assertEquals(48, BassXLiftNet.Wout.size)
        assertEquals(225, BassXLiftNet.KOut.size)
        assertEquals("9f15c1345287e93077d9d6b5486036100cf927adaeb4e484b292a8808fc264d3", sha256Floats(BassXLiftNet.Wih))
        assertEquals("9a4e5c9f3720222d0a23a6d2260516727ecdbf20288d38d8e4b983b834a1829a", sha256Floats(BassXLiftNet.Whh))
        assertEquals("ddf9d64784ce3f8e9de73078058d9db571c9790357c53a66807d6cfb5b9034e2", sha256Floats(BassXLiftNet.Bih))
        assertEquals("126807e163eb661dfe104495315cb71f3017dfce06652994605915dfbdc10ea5", sha256Floats(BassXLiftNet.Bhh))
        assertEquals("c98183cc0064dab6e7bdaf00b3a949828cf856aee4ca67482b8ec423a2714eb0", sha256Floats(BassXLiftNet.Wout))
        assertEquals("e078dfefa7cf049834951b688f1a290372405f441c2c86e1ea2de462b2b8e237", sha256Doubles(BassXLiftNet.KOut))
        assertEquals(0x3f5999da, BassXLiftNet.BOUT.toRawBits())
    }

    @Test fun transposedMatricesKeepTheOriginalOrderAndBits() {
        for (k in 0 until BassXLiftNet.INPUTS) {
            for (j in 0 until 3 * BassXLiftNet.HIDDEN) {
                assertEquals(
                    BassXLiftNet.Wih[j * BassXLiftNet.INPUTS + k].toRawBits(),
                    BassXLiftNet.WihT[k][j].toRawBits(),
                )
            }
        }
        for (m in 0 until BassXLiftNet.HIDDEN) {
            for (j in 0 until 3 * BassXLiftNet.HIDDEN) {
                assertEquals(
                    BassXLiftNet.Whh[j * BassXLiftNet.HIDDEN + m].toRawBits(),
                    BassXLiftNet.WhhT[m][j].toRawBits(),
                )
            }
        }
    }

    @Test fun resourceHeaderAndSectionsMatchTheFormat() {
        val valid = resourceBytes()
        assertEquals(35000, valid.size)
        val buffer = ByteBuffer.wrap(valid).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(BassXLiftWeightsLoader.MAGIC, buffer.int)
        assertEquals(BassXLiftWeightsLoader.FORMAT_VERSION, buffer.int)
        assertEquals(BassXLiftNet.HIDDEN, buffer.int)
        assertEquals(BassXLiftNet.INPUTS, buffer.int)
        assertEquals(BassXLiftWeightsLoader.KOUT_COUNT, buffer.int)
        assertEquals(BassXLiftWeightsLoader.SECTION_COUNT, buffer.int)
        assertEquals(BassXLiftNet.BOUT.toRawBits(), buffer.int)
        val storedCrc = buffer.int
        val crc = CRC32().apply { update(valid, BassXLiftWeightsLoader.DATA_OFFSET, valid.size - BassXLiftWeightsLoader.DATA_OFFSET) }
        assertEquals(crc.value.toInt(), storedCrc)
        val expected = listOf(
            // id, type, rows, cols, count, offset
            listOf(1, 1, 144, 7, 1008, 176),
            listOf(2, 1, 144, 48, 6912, 4208),
            listOf(3, 1, 144, 1, 144, 31856),
            listOf(4, 1, 144, 1, 144, 32432),
            listOf(5, 1, 48, 1, 48, 33008),
            listOf(6, 2, 225, 1, 225, 33200),
        )
        for (entry in expected) {
            for (value in entry) assertEquals(value, buffer.int)
        }
        assertEquals(valid.size, BassXLiftWeightsLoader.DATA_OFFSET + 34824)
    }

    @Test fun loaderRejectsInvalidFormat() {
        val valid = resourceBytes()
        assertTrue(valid.size > 64)
        BassXLiftWeightsLoader.decode(valid) // sanity: the real resource is accepted

        fun rejects(bytes: ByteArray) {
            try {
                BassXLiftWeightsLoader.decode(bytes)
                fail("loader accepted an invalid resource")
            } catch (expected: IllegalArgumentException) {
                // expected
            }
        }

        fun corrupt(offset: Int, value: Int): ByteArray =
            valid.copyOf().also { putInt(it, offset, value) }

        rejects(valid.copyOf(16)) // too small
        rejects(valid.copyOf(valid.size - 4)) // truncated
        rejects(corrupt(0, 0)) // bad magic
        rejects(corrupt(4, 1)) // old version 1
        rejects(corrupt(4, 3)) // future version 3
        rejects(corrupt(8, 47)) // bad hidden size
        rejects(corrupt(12, 8)) // bad input size
        rejects(corrupt(16, 224)) // bad KOut count
        rejects(corrupt(20, 5)) // bad section count
        rejects(corrupt(28, 0)) // bad payload checksum
        rejects(corrupt(32, 2)) // bad section id
        rejects(corrupt(36, 2)) // wrong numeric type for a float32 section
        rejects(corrupt(40, 143)) // bad row count
        rejects(corrupt(44, 8)) // bad column count
        rejects(corrupt(48, 1007)) // bad element count
        rejects(corrupt(52, 0)) // bad offset
        rejects(valid.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }) // payload differs from checksum
    }

    private fun putInt(bytes: ByteArray, offset: Int, value: Int) {
        ByteBuffer.wrap(bytes, offset, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(value)
    }
}
