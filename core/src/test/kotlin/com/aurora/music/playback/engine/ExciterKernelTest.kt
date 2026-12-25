package com.aurora.music.playback.engine

import com.aurora.music.data.ExciterLedState
import com.aurora.music.data.ProcessingRack
import com.aurora.music.data.ProcessingRackCodec
import com.aurora.music.data.ProcessingRackNode
import com.aurora.music.data.RackExciter
import com.aurora.music.data.RackExciterMode
import com.aurora.music.data.RackExciterPhase
import com.aurora.music.data.RackExciterPresets
import com.aurora.music.data.RackNodeKind
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

class ExciterKernelTest {
    private val rate = 48000

    private fun render(kernel: ExciterKernel, input: DoubleArray, chunk: Int = 257): DoubleArray {
        val block = AudioBlock(AudioStreamFormat(rate, ChannelLayout.STEREO), chunk)
        val result = DoubleArray(input.size)
        var frame = 0
        while (frame < input.size / 2) {
            val count = minOf(chunk, input.size / 2 - frame)
            block.begin(count)
            input.copyInto(block.samples, 0, frame * 2, (frame + count) * 2)
            kernel.process(block)
            block.samples.copyInto(result, frame * 2, 0, count * 2)
            frame += count
        }
        return result
    }

    private fun renderRack(rack: ProcessingRack, input: DoubleArray): Pair<ProductionSerialRack, DoubleArray> {
        val graph = ProductionSerialRack.compile(rack, rate, null)
        val block = AudioBlock(AudioStreamFormat(rate, ChannelLayout.STEREO), 256)
        val output = ArrayList<Double>()
        fun drain() {
            var guard = 0
            while (guard++ < 10000) {
                val result = graph.getOutput() ?: break
                for (j in 0 until result.sampleCount) output.add(result.samples[j])
            }
        }
        var position = 0
        while (position < input.size / 2) {
            val count = minOf(251, input.size / 2 - position)
            block.begin(count)
            input.copyInto(block.samples, 0, position * 2, (position + count) * 2)
            assertTrue(graph.queueInput(block))
            drain()
            position += count
        }
        graph.queueEndOfStream()
        drain()
        assertTrue(graph.isEnded)
        return graph to output.toDoubleArray()
    }

    private fun tone(frames: Int, hz: Double, level: Double = 0.25): DoubleArray =
        DoubleArray(frames * 2) { level * sin(2.0 * PI * hz * (it / 2) / rate) }

    private fun magnitude(data: DoubleArray, hz: Double, fromFrame: Int, toFrame: Int, channel: Int = 0): Double {
        var real = 0.0
        var imaginary = 0.0
        for (frame in fromFrame until toFrame) {
            val sample = data[frame * 2 + channel]
            val phase = 2.0 * PI * hz * frame / rate
            real += sample * cos(phase)
            imaginary -= sample * sin(phase)
        }
        val count = (toFrame - fromFrame).coerceAtLeast(1)
        return 2.0 * sqrt(real * real + imaginary * imaginary) / count
    }

    private fun rms(data: DoubleArray, fromFrame: Int, toFrame: Int, channel: Int = 0): Double {
        var sum = 0.0
        for (frame in fromFrame until toFrame) {
            val sample = data[frame * 2 + channel]
            sum += sample * sample
        }
        return sqrt(sum / (toFrame - fromFrame).coerceAtLeast(1))
    }

    private fun exciterNode(settings: RackExciter) = ProcessingRackNode(
        UUID.randomUUID().toString(), "Harmonic Exciter", RackNodeKind.EXCITER, exciter = settings,
    )

    @Test fun linearPhaseWithZeroAmountIsBitIdenticalThroughTheRack() {
        val input = DoubleArray(4096 * 2) { 0.4 * sin(it * 0.07) + 0.2 * sin(it * 0.31) }
        val kernel = ExciterKernel(RackExciter(amount = 0.0, phase = RackExciterPhase.LINEAR), rate)
        assertEquals(0, kernel.latencyFrames)
        assertArrayEquals(input, render(kernel, input), 0.0)
        val rack = ProcessingRack(enabled = true, nodes = listOf(exciterNode(RackExciter(amount = 0.0, phase = RackExciterPhase.LINEAR))))
        val (graph, output) = renderRack(rack, input)
        assertEquals(0, graph.latencyFrames)
        assertTrue(output.size >= input.size)
        for (i in input.indices) assertEquals(input[i].toBits(), output[i].toBits())
    }

    @Test fun polyFiveAtNineKilohertzDoesNotFoldTheFifthHarmonicIntoThreeKilohertz() {
        val settings = RackExciter(
            amount = 1.0, harmonics = 0.45, mode = RackExciterMode.POLY5,
            preHighPassHz = 100.0, preLowPassHz = 20000.0,
            postHighPassHz = 100.0, postLowPassHz = 20000.0,
            phase = RackExciterPhase.MINIMUM, adaptive = true, monitor = true,
        )
        val input = tone(rate * 2, 9000.0)
        val output = render(ExciterKernel(settings, rate), input)
        val alias = magnitude(output, 3000.0, rate, rate * 2)
        val level = rms(output, rate, rate * 2)
        assertTrue("the wet path must contain harmonics", level > 1e-4)
        assertTrue("alias at 3 kHz is $alias (level $level)", alias < level * 0.002)
        assertTrue("alias at 3 kHz is $alias", alias < 5e-4)
    }

    @Test fun polyModesAreSelectiveAndMasteringSuppressesTheFundamentalInWet() {
        val input = tone(rate * 2, 1000.0, 0.4)
        fun wet(mode: RackExciterMode, mastering: Boolean): DoubleArray = render(ExciterKernel(RackExciter(
            amount = 1.0, harmonics = 0.5, mode = mode, mastering = mastering,
            preHighPassHz = 100.0, preLowPassHz = 18000.0,
            postHighPassHz = 100.0, postLowPassHz = 18000.0,
            phase = RackExciterPhase.MINIMUM, adaptive = false, monitor = true,
        ), rate), input)
        val poly3Off = wet(RackExciterMode.POLY3, false)
        val poly3On = wet(RackExciterMode.POLY3, true)
        val poly5Off = wet(RackExciterMode.POLY5, false)
        val poly5On = wet(RackExciterMode.POLY5, true)
        val third3 = magnitude(poly3On, 3000.0, rate / 2, rate)
        val fifth3 = magnitude(poly3On, 5000.0, rate / 2, rate)
        val third5 = magnitude(poly5On, 3000.0, rate / 2, rate)
        val fifth5 = magnitude(poly5On, 5000.0, rate / 2, rate)
        assertTrue("Poly 3 must generate the third harmonic", third3 > 1e-3)
        assertTrue("Poly 3 must not generate the fifth harmonic", fifth3 < third3 * 0.1)
        assertTrue("Poly 5 must generate the third harmonic", third5 > 1e-3)
        assertTrue("Poly 5 must generate the fifth harmonic", fifth5 > fifth3 * 5.0)
        val fundamentalOff = magnitude(poly3Off, 1000.0, rate / 2, rate)
        val fundamentalOn = magnitude(poly3On, 1000.0, rate / 2, rate)
        assertTrue("Mastering must reduce the fundamental in wet: $fundamentalOff -> $fundamentalOn", fundamentalOn < fundamentalOff * 0.25)
        val fundamentalOff5 = magnitude(poly5Off, 1000.0, rate / 2, rate)
        val fundamentalOn5 = magnitude(poly5On, 1000.0, rate / 2, rate)
        assertTrue("Mastering must reduce the fundamental in Poly 5: $fundamentalOff5 -> $fundamentalOn5", fundamentalOn5 < fundamentalOff5 * 0.25)
    }

    @Test fun secondHarmonicHasNoDcOffset() {
        val settings = RackExciter(
            amount = 1.0, harmonics = 0.6, mode = RackExciterMode.SOFT,
            preHighPassHz = 20.0, preLowPassHz = 20000.0,
            postHighPassHz = 20.0, postLowPassHz = 20000.0,
            secondEnabled = true, secondLevel = 0.8, adaptive = true,
        )
        val input = tone(rate * 2, 1000.0, 0.3)
        val output = render(ExciterKernel(settings, rate), input)
        var sum = 0.0
        for (frame in rate until rate * 2) sum += output[frame * 2]
        val mean = sum / rate
        assertTrue("DC offset after the DC blocker is $mean", abs(mean) < 1e-6)
    }

    @Test fun widthScalesOnlyTheSideOfWetAndMidSideModeKeepsBothChannelsAligned() {
        val frames = rate
        val input = DoubleArray(frames * 2) { val value = 0.2 * sin(2.0 * PI * 1000.0 * (it / 2) / rate); if (it % 2 == 0) value else -value }
        fun renderWith(width: Double) = render(ExciterKernel(RackExciter(
            amount = 0.6, harmonics = 0.5, mode = RackExciterMode.SOFT, width = width,
            preHighPassHz = 100.0, preLowPassHz = 18000.0,
            postHighPassHz = 100.0, postLowPassHz = 18000.0,
            stereoMode = com.aurora.music.data.RackExciterStereo.LR, ganged = true,
        ), rate), input)
        val zeroWidth = renderWith(0.0)
        // width 0 leaves only the dry path: its all-pass phase matcher keeps magnitude but adds no gain
        assertEquals(rms(input, frames / 2, frames), rms(zeroWidth, frames / 2, frames), 1e-4)
        assertEquals(magnitude(input, 1000.0, frames / 2, frames), magnitude(zeroWidth, 1000.0, frames / 2, frames), 1e-4)
        val wide = renderWith(2.0)
        val narrowSide = rms(zeroWidth, frames / 2, frames)
        val wideSide = rms(wide, frames / 2, frames)
        assertTrue("width must scale the wet side only", wideSide > narrowSide * 1.05)
        var peakDifference = 0.0
        for (i in wide.indices) peakDifference = maxOf(peakDifference, abs(wide[i] - zeroWidth[i]))
        assertTrue("width must still add wet harmonics", peakDifference > 1e-4)
        val ms = render(ExciterKernel(RackExciter(
            amount = 0.4, harmonics = 0.5, mode = RackExciterMode.POLY3, width = 1.0,
            preHighPassHz = 100.0, preLowPassHz = 18000.0,
            postHighPassHz = 100.0, postLowPassHz = 18000.0,
            stereoMode = com.aurora.music.data.RackExciterStereo.MS, ganged = true,
        ), rate), input)
        assertTrue(ms.all(Double::isFinite))
        assertTrue(ms.any { abs(it) > 1e-6 })
    }

    @Test fun truePeakGuardAttenuatesOnlyWetGainAndNeverTouchesDry() {
        val input = tone(rate, 1000.0, 0.95)
        val settings = RackExciter(
            amount = 1.0, harmonics = 1.0, mode = RackExciterMode.HARD, adaptive = false,
            preHighPassHz = 20.0, preLowPassHz = 20000.0,
            postHighPassHz = 20.0, postLowPassHz = 20000.0,
        )
        val output = render(ExciterKernel(settings, rate), input)
        var peak = 0.0
        for (sample in output) peak = maxOf(peak, abs(sample))
        assertTrue("output peak $peak exceeds full scale", peak <= 1.0)
        assertTrue("output peak $peak must respect the -0.2 dBTP ceiling", peak <= 0.978)
        val dryOnly = ExciterKernel(settings.copy(amount = 0.0), rate)
        assertArrayEquals(input, render(dryOnly, input), 0.0)
        val quietInput = tone(rate, 1000.0, 0.1)
        val quiet = render(ExciterKernel(settings.copy(adaptive = true), rate), quietInput)
        var quietPeak = 0.0
        for (sample in quiet) quietPeak = maxOf(quietPeak, abs(sample))
        assertTrue("quiet signals must not be held back by the guard: $quietPeak", quietPeak > 0.1)
    }

    @Test fun harmonicsLedReportsIdleActiveAndClippingWithoutLocks() {
        val idleKernel = ExciterKernel(RackExciter(amount = 0.5, harmonics = 0.5), rate)
        render(idleKernel, DoubleArray(1024 * 2))
        assertEquals(ExciterLedState.IDLE, idleKernel.ledState)
        val activeKernel = ExciterKernel(RackExciter(amount = 0.5, harmonics = 0.2, adaptive = true), rate)
        render(activeKernel, tone(rate / 2, 1000.0, 0.1))
        assertEquals(ExciterLedState.ACTIVE, activeKernel.ledState)
        val clippingKernel = ExciterKernel(RackExciter(amount = 0.5, harmonics = 1.0, adaptive = false), rate)
        render(clippingKernel, tone(rate / 2, 1000.0, 0.8))
        assertEquals(ExciterLedState.CLIPPING, clippingKernel.ledState)
    }

    @Test fun settingsRoundTripInTheRackAndSignalPathReportsPrecisionModeAndPhase() {
        val settings = RackExciterPresets.presets.first().settings
        val node = exciterNode(settings)
        val rack = ProcessingRack(enabled = true, nodes = listOf(node))
        assertEquals(rack, ProcessingRackCodec.decode(ProcessingRackCodec.encode(rack)).getOrThrow())
        val linear = node.copy(exciter = settings.copy(phase = RackExciterPhase.LINEAR))
        val graph = ProductionSerialRack.compile(ProcessingRack(enabled = true, nodes = listOf(linear)), rate, null)
        assertTrue(graph.description.contains("64-bit"))
        assertTrue(graph.description.contains("POLY5"))
        assertTrue(graph.description.contains("Linear Phase"))
        assertEquals(128, graph.latencyFrames)
    }
}
