package com.aurora.music.playback.engine

import com.aurora.music.data.RackBassXLift
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * Deterministic DSP checks for the BassX Lift port after moving the weights to a binary resource.
 * The kernel math is unchanged; these vectors guard silence, impulse, tones, noise, stereo channel
 * independence, block-size invariance and the GRU hidden state.
 */
class BassXLiftEquivalenceTest {
    private val rate = 48000
    private val settings = RackBassXLift(
        inputDb = 0.0,
        frequencyHz = 80.0,
        decayDb = -15.0,
        responseMs = 20.0,
        ratio = 2.0,
        originalBassDb = 0.0,
        harmonicsDb = 0.0,
    )

    private fun render(kernel: BassXLiftKernel, input: DoubleArray, blockSize: Int = 512, sampleRate: Int = rate): DoubleArray {
        val block = AudioBlock(AudioStreamFormat(sampleRate, ChannelLayout.STEREO), blockSize)
        val result = DoubleArray(input.size)
        var frame = 0
        while (frame < input.size / 2) {
            val count = minOf(blockSize, input.size / 2 - frame)
            block.begin(count)
            input.copyInto(block.samples, 0, frame * 2, (frame + count) * 2)
            kernel.process(block)
            block.samples.copyInto(result, frame * 2, 0, count * 2)
            frame += count
        }
        return result
    }

    private fun silence(seconds: Double = 0.5): DoubleArray = DoubleArray((rate * seconds).toInt() * 2)

    private fun impulse(seconds: Double = 0.25): DoubleArray = DoubleArray((rate * seconds).toInt() * 2).also {
        it[0] = 1.0
        it[1] = -0.5
    }

    private fun sine(hz: Double, seconds: Double = 0.75, db: Double = -20.0, phase: Double = 0.0): DoubleArray {
        val frames = (rate * seconds).toInt()
        val level = Math.pow(10.0, db / 20.0)
        return DoubleArray(frames * 2) { level * sin(2.0 * PI * hz * (it / 2) / rate + phase) }
    }

    private fun multisinusoid(seconds: Double = 0.75): DoubleArray {
        val frames = (rate * seconds).toInt()
        return DoubleArray(frames * 2) { index ->
            val frame = index / 2
            val t = frame.toDouble() / rate
            0.2 * sin(2.0 * PI * 50.0 * t) +
                0.1 * sin(2.0 * PI * 110.0 * t + 0.3) +
                0.05 * sin(2.0 * PI * 1000.0 * t + 1.1)
        }
    }

    private fun noise(seconds: Double = 0.75, seed: Long = 0x5EED1234L): DoubleArray {
        val frames = (rate * seconds).toInt()
        var state = seed
        return DoubleArray(frames * 2) {
            state = state * 6364136223846793005L + 1442695040888963407L
            val unit = (state ushr 40).toDouble() / (1 shl 23).toDouble() - 1.0
            unit * 0.25
        }
    }

    private fun stereoDifferent(seconds: Double = 0.5): DoubleArray {
        val frames = (rate * seconds).toInt()
        val result = DoubleArray(frames * 2)
        var state = 0x1234567L
        for (frame in 0 until frames) {
            result[frame * 2] = 0.2 * sin(2.0 * PI * 50.0 * frame / rate)
            state = state * 6364136223846793005L + 1442695040888963407L
            val unit = (state ushr 40).toDouble() / (1 shl 23).toDouble() - 1.0
            result[frame * 2 + 1] = 0.1 * sin(2.0 * PI * 173.0 * frame / rate) + 0.05 * unit
        }
        return result
    }

    private fun assertBitEqual(message: String, expected: DoubleArray, actual: DoubleArray) {
        assertEquals(message + " length", expected.size, actual.size)
        for (i in expected.indices) assertEquals("$message sample $i", expected[i], actual[i], 0.0)
    }

    @Test fun silenceStaysExactlySilent() {
        val output = render(BassXLiftKernel(settings, rate), silence())
        assertTrue("silence output is zero", output.all { it == 0.0 })
    }

    @Test fun deterministicVectorsAreFiniteAndBlockIndependent() {
        val vectors = mapOf(
            "silence" to silence(),
            "impulse" to impulse(),
            "low sine 50 Hz" to sine(50.0),
            "mid sine 1 kHz" to sine(1000.0),
            "multi-sinusoid" to multisinusoid(),
            "noise" to noise(),
            "stereo different" to stereoDifferent(),
        )
        for ((name, input) in vectors) {
            val first = render(BassXLiftKernel(settings, rate), input)
            assertTrue("$name is finite", first.all(Double::isFinite))
            if (input.any { it != 0.0 }) assertTrue("$name has signal", first.any { it != 0.0 })
            val second = render(BassXLiftKernel(settings, rate), input, 131)
            assertBitEqual("$name deterministic", first, second)
        }
    }

    @Test fun stereoChannelsAreIndependentAndMonoCompatible() {
        val input = stereoDifferent()
        val stereo = render(BassXLiftKernel(settings, rate), input)
        val leftOnly = DoubleArray(input.size) { if (it % 2 == 0) input[it] else 0.0 }
        val rightOnly = DoubleArray(input.size) { if (it % 2 == 1) input[it] else 0.0 }
        val left = render(BassXLiftKernel(settings, rate), leftOnly)
        val right = render(BassXLiftKernel(settings, rate), rightOnly)
        for (i in input.indices step 2) {
            assertEquals("left sample $i", left[i], stereo[i], 0.0)
            assertEquals("right sample ${i + 1}", right[i + 1], stereo[i + 1], 0.0)
        }
        // the same signal in both channels gives bit-identical left and right outputs
        val mono = sine(80.0)
        val same = DoubleArray(mono.size) { mono[it - (it % 2)] }
        val both = render(BassXLiftKernel(settings, rate), same)
        for (i in both.indices step 2) assertEquals("mono sample $i", both[i], both[i + 1], 0.0)
    }

    @Test fun gruHiddenStateIsDeterministicAndTravelsWithCopiedState() {
        val input = sine(50.0, 0.5, -12.0)
        val kernel = BassXLiftKernel(settings, rate)
        render(kernel, input)
        val state = kernel.gruHiddenState()
        assertEquals(2, state.size)
        for (channel in state) {
            assertEquals(BassXLiftNet.HIDDEN, channel.size)
            assertTrue(channel.all(Float::isFinite))
        }
        assertTrue("GRU hidden state reacts to input", state.any { channel -> channel.any { abs(it) > 1e-6f } })

        val fresh = BassXLiftKernel(settings, rate)
        render(fresh, input)
        val freshState = fresh.gruHiddenState()
        for (c in state.indices) {
            for (j in state[c].indices) {
                assertEquals("hidden state channel $c unit $j", state[c][j].toRawBits(), freshState[c][j].toRawBits())
            }
        }

        val continued = BassXLiftKernel(settings, rate)
        continued.copyStateFrom(kernel)
        val copied = continued.gruHiddenState()
        for (c in state.indices) {
            for (j in state[c].indices) {
                assertEquals("copied hidden state $c/$j", state[c][j].toRawBits(), copied[c][j].toRawBits())
            }
        }
        val tail = sine(70.0, 0.25, -18.0)
        assertBitEqual("continued kernel", render(kernel, tail), render(continued, tail))

        kernel.reset()
        assertTrue("reset clears GRU state", kernel.gruHiddenState().all { channel -> channel.all { it == 0.0f } })
    }
}
