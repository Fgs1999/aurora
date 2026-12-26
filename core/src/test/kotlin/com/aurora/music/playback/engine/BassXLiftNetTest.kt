package com.aurora.music.playback.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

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

        rejects(valid.copyOf(16)) // too small
        rejects(valid.copyOf(valid.size - 4)) // truncated
        rejects(ByteArray(valid.size).also { valid.copyInto(it); putInt(it, 0, 0) }) // bad magic
        rejects(ByteArray(valid.size).also { valid.copyInto(it); putInt(it, 4, 2) }) // bad version
        rejects(ByteArray(valid.size).also { valid.copyInto(it); putInt(it, 8, 47) }) // bad hidden size
        rejects(ByteArray(valid.size).also { valid.copyInto(it); putInt(it, 12, 8) }) // bad input size
        rejects(ByteArray(valid.size).also { valid.copyInto(it); putInt(it, 16, 224) }) // bad KOut count
        rejects(ByteArray(valid.size).also { valid.copyInto(it); putInt(it, 20, 5) }) // bad section count
        rejects(ByteArray(valid.size).also { valid.copyInto(it); putInt(it, 28, 2) }) // bad section id
        rejects(ByteArray(valid.size).also { valid.copyInto(it); putInt(it, 32, 8) }) // bad element size
        rejects(ByteArray(valid.size).also { valid.copyInto(it); putInt(it, 36, 1007) }) // bad count
        rejects(ByteArray(valid.size).also { valid.copyInto(it); putInt(it, 40, 0) }) // bad offset
    }

    private fun putInt(bytes: ByteArray, offset: Int, value: Int) {
        ByteBuffer.wrap(bytes, offset, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(value)
    }
}
