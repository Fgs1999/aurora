package com.aurora.music.playback.engine

import com.aurora.music.data.ProcessingRack
import com.aurora.music.data.ProcessingRackCodec
import com.aurora.music.data.ProcessingRackNode
import com.aurora.music.data.RackBassXHighPass
import com.aurora.music.data.RackBassXMonitor
import com.aurora.music.data.RackBassXPresets
import com.aurora.music.data.RackBassXLift
import com.aurora.music.data.RackNodeKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

class BassXLiftKernelTest {
    private val rate = 48000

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

    private fun run(input: DoubleArray, settings: RackBassXLift, blockSize: Int = 512,
        sampleRate: Int = rate, fixedGain: Double = -1.0): DoubleArray {
        val kernel = BassXLiftKernel(settings, sampleRate)
        kernel.fixedGain = fixedGain
        return render(kernel, input, blockSize, sampleRate)
    }

    private fun tone(hz: Double, seconds: Double = 1.0, db: Double = -20.0, sampleRate: Int = rate): DoubleArray {
        val frames = (sampleRate * seconds).toInt()
        val level = 10.0.pow(db / 20.0)
        return DoubleArray(frames * 2) { level * sin(2.0 * PI * hz * (it / 2) / sampleRate) }
    }

    private fun component(data: DoubleArray, hz: Double, seconds: Double = 0.5, sampleRate: Int = rate): Double {
        val frames = data.size / 2
        val n = kotlin.math.round(kotlin.math.floor(seconds * hz) * sampleRate / hz).toInt()
        var real = 0.0
        var imaginary = 0.0
        for (frame in frames - n until frames) {
            val value = data[frame * 2]
            val phase = 2.0 * PI * hz * frame / sampleRate
            real += value * cos(phase)
            imaginary -= value * sin(phase)
        }
        return 2.0 * sqrt(real * real + imaginary * imaginary) / n
    }

    private fun db(value: Double): Double = 20.0 * log10(maxOf(value, 1.0e-30))

    private fun rmsDiffDb(a: DoubleArray, b: DoubleArray, skipFrames: Int = 4800): Double {
        var error = 0.0
        var reference = 0.0
        for (frame in skipFrames until a.size / 2) {
            val diff = a[frame * 2] - b[frame * 2]
            error += diff * diff
            reference += b[frame * 2] * b[frame * 2]
        }
        return 10.0 * log10(maxOf(error, 1.0e-40) / maxOf(reference, 1.0e-40))
    }

    private fun settings(
        monitor: RackBassXMonitor = RackBassXMonitor.AUDIO,
        harmonicsDb: Double = -100.0,
        originalBassDb: Double = 0.0,
        highPass: RackBassXHighPass = RackBassXHighPass.TWELVE,
        frequencyHz: Double = 80.0,
        decayDb: Double = -15.0,
        responseMs: Double = 20.0,
        ratio: Double = 1.0,
        inputDb: Double = 0.0,
    ) = RackBassXLift(inputDb = inputDb, frequencyHz = frequencyHz, decayDb = decayDb, responseMs = responseMs,
        ratio = ratio, monitor = monitor, highPass = highPass, originalBassDb = originalBassDb, harmonicsDb = harmonicsDb)

    @Test fun originalPathIsButterworthCrossoverAndFlatAllPass() {
        for (hz in listOf(20.0, 80.0, 300.0, 1000.0)) {
            val x = tone(hz, 1.0, -20.0)
            val flat = settings(originalBassDb = 0.0)
            assertEquals("all-pass at 0 dB, $hz Hz", -20.0, db(abs(component(run(x, flat), hz))), 0.01)
            val lowOnly = settings(originalBassDb = -100.0)
            val expected = -20.0 - 10.0 * log10(1.0 + (80.0 / hz).pow(6.0))
            assertEquals("HP3 at $hz Hz", expected, db(abs(component(run(x, lowOnly), hz))), 0.05)
        }
        val boosted = settings(originalBassDb = 12.0)
        assertEquals(-30.0 + 12.0, db(abs(component(run(tone(20.0, 1.0, -30.0), boosted), 20.0))), 0.05)
        for (origDb in listOf(-100.0, -6.0, 12.0)) {
            val monitor = settings(monitor = RackBassXMonitor.ORIGINAL_BASS, originalBassDb = origDb)
            assertEquals("Original Bass monitor is pre-fader", -23.01, db(abs(component(run(tone(80.0, 1.0, -20.0), monitor), 80.0))), 0.05)
        }
    }

    @Test fun inputTrimStopsAtZeroDbAndOutputClipsAtFullScale() {
        val trimmed = settings(inputDb = -6.0)
        assertEquals(-26.0, db(abs(component(run(tone(1000.0, 0.5, -20.0), trimmed), 1000.0))), 0.01)
        assertEquals(-20.0, db(abs(component(run(tone(1000.0, 0.5, -20.0), settings()), 1000.0))), 0.01)
        val loud = DoubleArray(rate * 2) { 2.0 * sin(2.0 * PI * 1000.0 * (it / 2) / rate) }
        val output = run(loud, settings())
        var peak = 0.0
        for (sample in output) peak = maxOf(peak, abs(sample))
        assertEquals(1.0, peak, 1e-7)
    }

    @Test fun harmonicsFaderMonitorAndCapFollowTheModel() {
        val x = tone(50.0, 1.5, -20.0)
        val dry = run(x, settings())
        val generated = run(x, settings(monitor = RackBassXMonitor.HARMONICS))
        val withSix = run(x, settings(harmonicsDb = 6.0))
        val predicted = DoubleArray(withSix.size) { dry[it] + 10.0.pow(6.0 / 20.0) * generated[it] }
        assertTrue("Audio = original + Harmonics * G", rmsDiffDb(withSix, predicted) < -100.0)
        val generatedWithFader = run(x, settings(monitor = RackBassXMonitor.HARMONICS, harmonicsDb = 6.0))
        assertTrue("monitor ignores the fader", rmsDiffDb(generatedWithFader, generated) < -200.0)
        val eleven = run(x, settings(harmonicsDb = 11.0))
        val twelve = run(x, settings(harmonicsDb = 12.0))
        assertTrue("harmonics cap", rmsDiffDb(eleven, twelve) < -200.0)
        assertTrue("generated fundamental", abs(component(generated, 50.0)) > 0.01)
        assertTrue("generated 2nd harmonic", abs(component(generated, 100.0)) > 1.0e-4)
    }

    @Test fun decayScalesTheEvenHarmonicProduct() {
        val x = tone(40.0, 1.5, -40.0)
        val a = run(x, settings(monitor = RackBassXMonitor.HARMONICS, decayDb = -15.0))
        val b = run(x, settings(monitor = RackBassXMonitor.HARMONICS, decayDb = -9.0))
        assertEquals(6.0, db(abs(component(b, 80.0))) - db(abs(component(a, 80.0))), 0.3)
        assertEquals(0.0, db(abs(component(b, 40.0))) - db(abs(component(a, 40.0))), 0.05)
    }

    @Test fun highPassActsOnTheGeneratedPartOnly() {
        val x = tone(20.0, 1.5, -30.0)
        val six = run(x, settings(monitor = RackBassXMonitor.HARMONICS, highPass = RackBassXHighPass.SIX))
        val twentyFour = run(x, settings(monitor = RackBassXMonitor.HARMONICS, highPass = RackBassXHighPass.TWENTY_FOUR))
        val h0 = db(abs(component(six, 20.0)))
        val h2 = db(abs(component(twentyFour, 20.0)))
        assertTrue("24 dB/oct must be far below 6 dB/oct at 20 Hz: $h0 vs $h2", h0 - h2 > 20.0)
    }

    @Test fun blocksAndChannelsAreIndependentAnd96kHzStaysClose() {
        val x = tone(55.0, 1.0, -12.0)
        val s = settings(harmonicsDb = 0.0, ratio = 2.0)
        assertTrue("no block size dependence", rmsDiffDb(run(x, s, 37), run(x, s, 512)) < -200.0)
        val left = DoubleArray(x.size) { if (it % 2 == 0) x[it] else 0.0 }
        val stereo = run(left, s)
        for (i in stereo.indices) if (i % 2 == 1) assertEquals(0.0, stereo[i], 0.0)
        val monitor = settings(monitor = RackBassXMonitor.HARMONICS)
        val g48 = db(abs(component(run(tone(50.0, 1.5, -20.0), monitor), 50.0)))
        val g96 = db(abs(component(run(tone(50.0, 1.5, -20.0, 96000), monitor, 512, 96000), 50.0, 0.5, 96000)))
        assertEquals(g48, g96, 0.5)
    }

    @Test fun matchesTheReferenceStructureAtRestAndWithFeedback() {
        val rows = listOf(
            Triple(80.0, RackBassXHighPass.TWELVE, listOf(20.0 to -12.52, 40.0 to 0.63, 60.0 to 6.2, 80.0 to 7.1, 120.0 to 1.41, 240.0 to -15.56, 640.0 to -41.07)),
            Triple(80.0, RackBassXHighPass.SIX, listOf(20.0 to 10.13, 40.0 to 12.83, 80.0 to 10.1, 160.0 to -5.0, 640.0 to -41.07)),
            Triple(80.0, RackBassXHighPass.TWENTY_FOUR, listOf(20.0 to -27.36, 40.0 to -4.5, 80.0 to 7.13, 160.0 to -5.22)),
            Triple(256.0, RackBassXHighPass.TWELVE, listOf(20.0 to -30.88, 60.0 to -10.29, 160.0 to 5.92, 240.0 to 9.09, 640.0 to -9.06)),
        )
        for ((freq, hp, mags) in rows) {
            val s = settings(monitor = RackBassXMonitor.HARMONICS, frequencyHz = freq, highPass = hp)
            for ((hz, reference) in mags) {
                val y = run(tone(hz, 1.5, -100.0), s, 512, 48000, fixedGain = 1.0)
                val actual = db(abs(component(y, hz, 0.5))) + 100.0
                assertEquals("Freq $freq, ${hp.label}, $hz Hz", reference, actual, 0.15)
            }
        }
        val feedback = listOf(-15.0 to (-22.2 to -53.8), -9.0 to (-16.2 to -42.2))
        for ((decayDb, expected) in feedback) {
            val s = settings(monitor = RackBassXMonitor.HARMONICS, decayDb = decayDb)
            val y = run(tone(50.0, 1.5, -30.0), s, 512, 48000, fixedGain = 10.0.pow(-0.04 / 20.0))
            assertEquals("h2 at Decay $decayDb", expected.first, db(abs(component(y, 100.0))) + 30.0, 0.3)
            assertEquals("h3 at Decay $decayDb", expected.second, db(abs(component(y, 150.0))) + 30.0, 0.6)
        }
    }

    @Test fun learnedLevelControlIsFiniteStableAndRecoversAfterReset() {
        val x = tone(50.0, 1.5, -20.0)
        val s = settings(monitor = RackBassXMonitor.HARMONICS, harmonicsDb = 0.0, ratio = 2.0, responseMs = 15.0)
        val kernel = BassXLiftKernel(s, rate)
        val first = render(kernel, x)
        assertTrue(first.all(Double::isFinite))
        assertTrue(abs(component(first, 50.0)) > 0.01)
        val fresh = render(BassXLiftKernel(s, rate), x, 131)
        assertArrayEquals(first, fresh, 0.0)
        kernel.reset()
        assertArrayEquals(first, render(kernel, x), 0.0)
        val continued = BassXLiftKernel(s, rate)
        continued.copyStateFrom(kernel)
        assertArrayEquals(render(kernel, x), render(continued, x), 0.0)
    }

    @Test fun macroStepLevelControlKeepsTheReferenceResponse() {
        val s = settings(harmonicsDb = 6.0, ratio = 2.0, responseMs = 15.0)
        val x = tone(60.0, 1.5, -12.0)
        val reference = BassXLiftKernel(s, rate).also { it.macroTicks = 1 }
        val reduced = BassXLiftKernel(s, rate)
        val diff = rmsDiffDb(render(reduced, x), render(reference, x))
        assertTrue("macro step level control error $diff dB", diff < -40.0)
        val mono = DoubleArray(x.size) { x[it - (it % 2)] }
        val both = render(BassXLiftKernel(s, rate), mono)
        for (i in both.indices step 2) assertEquals("mono sample $i", both[i], both[i + 1], 0.0)
    }

    @Test fun fastGruMathStaysWithinFloatTolerance() {
        var maxTanh = 0.0
        var maxSigmoid = 0.0
        var x = -10.0
        while (x <= 10.0) {
            maxTanh = maxOf(maxTanh, abs(BassXMath.tanh(x.toFloat()) - StrictMath.tanh(x)))
            maxSigmoid = maxOf(maxSigmoid, abs(BassXMath.sigmoid(x.toFloat()) - 1.0 / (1.0 + StrictMath.exp(-x))))
            x += 0.001
        }
        assertTrue("tanh error $maxTanh", maxTanh < 2.5e-6)
        assertTrue("sigmoid error $maxSigmoid", maxSigmoid < 1.5e-6)
    }

    @Test fun settingsRoundTripInRackAndSignalPathReportsBassXLift() {
        assertEquals(22, RackBassXPresets.presets.size)
        val preset = RackBassXPresets.presets[1]
        val current = RackBassXLift(inputDb = -6.0)
        assertEquals(-6.0, preset.applyTo(current).inputDb, 0.0)
        val settings = preset.applyTo(current)
        val node = ProcessingRackNode(UUID.randomUUID().toString(), "BassX Lift", RackNodeKind.BASS_XLIFT, bassX = settings)
        val rack = ProcessingRack(enabled = true, nodes = listOf(node))
        assertEquals(rack, ProcessingRackCodec.decode(ProcessingRackCodec.encode(rack)).getOrThrow())
        val graph = ProductionSerialRack.compile(rack, rate, null)
        assertTrue(graph.description.contains("64-bit"))
        assertTrue(graph.description.contains("BassX Lift"))
        assertTrue(graph.description.contains("80 Hz"))
        assertEquals(0, graph.latencyFrames)
        val block = AudioBlock(AudioStreamFormat(rate, ChannelLayout.STEREO), 256)
        val input = tone(200.0, 0.5, -20.0)
        val output = ArrayList<Double>()
        var position = 0
        while (position < input.size / 2) {
            val count = minOf(251, input.size / 2 - position)
            block.begin(count)
            input.copyInto(block.samples, 0, position * 2, (position + count) * 2)
            if (graph.queueInput(block)) {
                repeat(100) {
                    val result = graph.getOutput() ?: return@repeat
                    for (i in 0 until result.sampleCount) output.add(result.samples[i])
                }
            }
            position += count
        }
        graph.queueEndOfStream()
        repeat(1000) {
            val result = graph.getOutput() ?: return@repeat
            for (i in 0 until result.sampleCount) output.add(result.samples[i])
        }
        assertTrue(graph.isEnded)
        assertTrue(output.isNotEmpty())
        assertTrue(output.all(Double::isFinite))
        for (bad in listOf(settings.copy(frequencyHz = 300.0), settings.copy(harmonicsDb = 13.0), settings.copy(ratio = 0.5))) {
            assertTrue(runCatching { ProcessingRackCodec.validate(rack.copy(nodes = listOf(node.copy(bassX = bad)))) }.isFailure)
        }
        assertTrue(runCatching { ProcessingRackCodec.validate(rack.copy(nodes = listOf(node.copy(kind = RackNodeKind.GAIN)))) }.isFailure)
    }
}
