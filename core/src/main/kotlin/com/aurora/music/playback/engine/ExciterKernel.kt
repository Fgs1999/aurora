package com.aurora.music.playback.engine

import com.aurora.music.data.ExciterLedState
import com.aurora.music.data.RackExciter
import com.aurora.music.data.RackExciterChannel
import com.aurora.music.data.RackExciterMode
import com.aurora.music.data.RackExciterPhase
import com.aurora.music.data.RackExciterSlope
import com.aurora.music.data.RackExciterStereo
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Double precision biquad used for the pre/post filters, the all-pass phase matchers and the oversampling filters. */
internal class ExciterBiquad(rate: Double, frequencyHz: Double, q: Double, highPass: Boolean) {
    var b0 = 1.0; private set
    var b1 = 0.0; private set
    var b2 = 0.0; private set
    var a1 = 0.0; private set
    var a2 = 0.0; private set
    private val x1 = DoubleArray(2)
    private val x2 = DoubleArray(2)
    private val y1 = DoubleArray(2)
    private val y2 = DoubleArray(2)

    init {
        val f = frequencyHz.coerceIn(10.0, rate * 0.45)
        val w0 = 2.0 * PI * f / rate
        val c = cos(w0)
        val s = sin(w0)
        val alpha = s / (2.0 * q)
        val a0 = 1.0 + alpha
        if (highPass) {
            b0 = ((1.0 + c) * 0.5) / a0
            b1 = -(1.0 + c) / a0
            b2 = ((1.0 + c) * 0.5) / a0
        } else {
            b0 = ((1.0 - c) * 0.5) / a0
            b1 = (1.0 - c) / a0
            b2 = ((1.0 - c) * 0.5) / a0
        }
        a1 = (-2.0 * c) / a0
        a2 = (1.0 - alpha) / a0
    }

    fun tick(input: Double, channel: Int): Double {
        val output = b0 * input + b1 * x1[channel] + b2 * x2[channel] - a1 * y1[channel] - a2 * y2[channel]
        x2[channel] = x1[channel]
        x1[channel] = input
        y2[channel] = y1[channel]
        y1[channel] = output
        return output
    }

    /** Turns this section into the all-pass with the same poles and the mirrored zeros. */
    fun setAllPassFrom(filter: ExciterBiquad) {
        b0 = filter.a2
        b1 = filter.a1
        b2 = 1.0
        a1 = filter.a1
        a2 = filter.a2
    }

    fun reset() {
        x1.fill(0.0); x2.fill(0.0); y1.fill(0.0); y2.fill(0.0)
    }

    fun copyStateFrom(previous: ExciterBiquad) {
        previous.x1.copyInto(x1); previous.x2.copyInto(x2)
        previous.y1.copyInto(y1); previous.y2.copyInto(y2)
    }
}

/** Symmetric 33-tap linear phase FIR filter with one state ring per channel. */
internal class ExciterFir(private val taps: DoubleArray) {
    private val size = taps.size
    private val history = Array(2) { DoubleArray(size * 2) }
    private val position = IntArray(2)

    fun tick(input: Double, channel: Int): Double {
        val h = history[channel]
        val p = position[channel]
        val newest = p + size
        h[p] = input
        h[newest] = input
        var sum = 0.0
        for (tap in 0 until size) sum += taps[tap] * h[newest - tap]
        position[channel] = if (p + 1 == size) 0 else p + 1
        return sum
    }

    fun reset() {
        history.forEach { it.fill(0.0) }
        position.fill(0)
    }

    fun copyStateFrom(previous: ExciterFir) {
        if (previous.size != size) return
        for (channel in 0..1) {
            previous.history[channel].copyInto(history[channel])
            position[channel] = previous.position[channel]
        }
    }
}

internal class ExciterDelay(private val frames: Int) {
    private val data = Array(2) { DoubleArray(frames.coerceAtLeast(1)) }
    private val position = IntArray(2)

    fun tick(input: Double, channel: Int): Double {
        if (frames <= 0) return input
        val p = position[channel]
        val output = data[channel][p]
        data[channel][p] = input
        position[channel] = if (p + 1 == frames) 0 else p + 1
        return output
    }

    fun reset() {
        data.forEach { it.fill(0.0) }
        position.fill(0)
    }

    fun copyStateFrom(previous: ExciterDelay) {
        if (previous.frames != frames) return
        for (channel in 0..1) {
            previous.data[channel].copyInto(data[channel])
            position[channel] = previous.position[channel]
        }
    }
}

private fun exciterFirTaps(rate: Double, frequencyHz: Double, highPass: Boolean): DoubleArray {
    val count = 33
    val half = count / 2
    val fc = frequencyHz.coerceIn(20.0, rate * 0.45) / rate
    val low = DoubleArray(count) { i ->
        val x = (i - half).toDouble()
        val sinc = if (x == 0.0) 2.0 * fc else sin(2.0 * PI * fc * x) / (PI * x)
        val t = i.toDouble() / (count - 1)
        val window = 0.35875 - 0.48829 * cos(2.0 * PI * t) + 0.14128 * cos(4.0 * PI * t) - 0.01168 * cos(6.0 * PI * t)
        sinc * window
    }
    val sum = low.sum()
    for (i in 0 until count) low[i] /= sum
    if (!highPass) return low
    val high = DoubleArray(count) { -low[it] }
    high[half] += 1.0
    return high
}

/**
 * Weiss-style transparent harmonic exciter. Every value on the audio path is a 64-bit double.
 * The audio loop makes no heap allocations and every parameter is smoothed exponentially.
 */
internal class ExciterKernel(private val settings: RackExciter, private val rate: Int) : AdvancedRackKernel {
    private val active = settings.amount > 0.0
    private val steep = settings.slope == RackExciterSlope.STEEP
    private val linear = settings.phase == RackExciterPhase.LINEAR
    private val sections = if (steep) 2 else 1
    private val factor = if (rate <= 48000) 4 else 2
    private val linearLatency = sections * 64
    override val latencyFrames: Int = if (active && linear) linearLatency else 0
    override val tailFrames: Int = if (!active) 0 else latencyFrames + (rate * 0.15).toInt()

    // - minimum phase path: biquad pre/post filters plus paired all-pass sections for DRY
    private val preHpMin = Array(sections) {
        ExciterBiquad(rate.toDouble(), settings.preHighPassHz, if (steep) BUTTERWORTH_4[it] else SQRT_HALF, true)
    }
    private val preLpMin = Array(sections) {
        ExciterBiquad(rate.toDouble(), settings.preLowPassHz, if (steep) BUTTERWORTH_4[it] else SQRT_HALF, false)
    }
    private val postHpMin = Array(sections) {
        ExciterBiquad(rate.toDouble(), settings.postHighPassHz, if (steep) BUTTERWORTH_4[it] else SQRT_HALF, true)
    }
    private val postLpMin = Array(sections) {
        ExciterBiquad(rate.toDouble(), settings.postLowPassHz, if (steep) BUTTERWORTH_4[it] else SQRT_HALF, false)
    }
    private val dryApf: Array<ExciterBiquad> = if (linear) emptyArray() else allPassSections()

    // - linear phase path: symmetric FIR pre/post filters plus exact sample delay for DRY
    private val preHpFir: Array<ExciterFir> = if (linear) Array(sections) { ExciterFir(exciterFirTaps(rate.toDouble(), settings.preHighPassHz, true)) } else emptyArray()
    private val preLpFir: Array<ExciterFir> = if (linear) Array(sections) { ExciterFir(exciterFirTaps(rate.toDouble(), settings.preLowPassHz, false)) } else emptyArray()
    private val postHpFir: Array<ExciterFir> = if (linear) Array(sections) { ExciterFir(exciterFirTaps(rate.toDouble(), settings.postHighPassHz, true)) } else emptyArray()
    private val postLpFir: Array<ExciterFir> = if (linear) Array(sections) { ExciterFir(exciterFirTaps(rate.toDouble(), settings.postLowPassHz, false)) } else emptyArray()
    private val dryDelay: ExciterDelay? = if (linear) ExciterDelay(linearLatency) else null

    // - antialiasing: 4x for rates up to 48 kHz, 2x above, with 12th order Butterworth up/down filters
    private val osRate = rate.toDouble() * factor
    private val osCutoff = (rate * 0.40).coerceAtMost(osRate * 0.45)
    private val upFilters = Array(6) { ExciterBiquad(osRate, osCutoff, BUTTERWORTH_12[it], false) }
    private val downFilters = Array(6) { ExciterBiquad(osRate, osCutoff, BUTTERWORTH_12[it], false) }

    // - generator, detector, DC blocker and mastering projection state
    private val mainPrevU = DoubleArray(2)
    private val mainPrevF = DoubleArray(2) { mainAntiderivative(0.0) }
    private val secondPrevU = DoubleArray(2)
    private val secondPrevF = DoubleArray(2)
    private val attackCoefficient = exp(-1.0 / (0.001 * osRate))
    private val releaseCoefficient = exp(-1.0 / (0.080 * osRate))
    private val envelope = DoubleArray(2)
    private val dcPreviousInput = DoubleArray(2)
    private val dcPreviousOutput = DoubleArray(2)
    private val dcR = 0.995.pow(48000.0 / rate)
    // - DC blocker on the gained wet path (about 1.5 Hz at 48 kHz) removes the DC made by gain riding and 2nd harmonic distortion
    private val wetDcInput = DoubleArray(2)
    private val wetDcOutput = DoubleArray(2)
    private val wetDcR = 0.9998.pow(48000.0 / rate)
    private val betaCoefficient = exp(-1.0 / (0.050 * osRate))
    private val masteringNumerator = DoubleArray(2)
    private val masteringDenominator = DoubleArray(2)

    // - output gain smoothing and true-peak guard
    private val gainCoefficient = exp(-1.0 / (0.020 * rate))
    private val guardReleaseCoefficient = exp(-1.0 / (0.030 * rate))
    private val ceiling = 10.0.pow(-0.2 / 20.0)
    private val drive = (0.2 + 1.8 * settings.harmonics) * (if (settings.subtle) 10.0.pow(settings.subtleGainDb / 20.0) else 1.0)
    private var smoothedGain = 0.0
    private var effectiveGain = 0.0
    private var previousLeft = 0.0
    private var previousRight = 0.0
    private var frameActive = false
    private var frameClip = false

    @Volatile var ledState: ExciterLedState = ExciterLedState.IDLE
        private set

    private fun allPassSections(): Array<ExciterBiquad> {
        val list = ArrayList<ExciterBiquad>()
        fun add(source: Array<ExciterBiquad>) {
            for (section in source) {
                val apf = ExciterBiquad(rate.toDouble(), 1000.0, SQRT_HALF, false)
                apf.setAllPassFrom(section)
                list.add(apf)
            }
        }
        add(preHpMin); add(preLpMin); add(postHpMin); add(postLpMin)
        return list.toTypedArray()
    }

    override fun process(block: AudioBlock, volume: Double) {
        if (!active) {
            ledState = ExciterLedState.IDLE
            return
        }
        val lr = settings.stereoMode == RackExciterStereo.LR
        val processA = settings.ganged || settings.channel == RackExciterChannel.CH1
        val processB = settings.ganged || settings.channel == RackExciterChannel.CH2
        var i = 0
        var blockActive = false
        var blockClip = false
        while (i < block.sampleCount) {
            frameActive = false
            frameClip = false
            val dryL = block.samples[i]
            val dryR = block.samples[i + 1]
            val inputA = if (lr) dryL else (dryL + dryR) * 0.5
            val inputB = if (lr) dryR else (dryL - dryR) * 0.5
            val generatedA = if (processA) processChannel(inputA, 0) else 0.0
            val generatedB = if (processB) processChannel(inputB, 1) else 0.0
            val wetL: Double
            val wetR: Double
            if (lr) {
                val mid = (generatedA + generatedB) * 0.5
                val side = (generatedA - generatedB) * 0.5 * settings.width
                wetL = mid + side
                wetR = mid - side
            } else {
                val side = generatedB * settings.width
                wetL = generatedA + side
                wetR = generatedA - side
            }
            val phasedL = alignedDry(dryL, 0)
            val phasedR = alignedDry(dryR, 1)
            var dryOutL = if (settings.monitor) 0.0 else phasedL
            var dryOutR = if (settings.monitor) 0.0 else phasedR
            // the all-pass phase matchers can overshoot on a sudden start; keep DRY under the ceiling by scaling the pair
            val dryOverflow = maxOf(abs(dryOutL), abs(dryOutR))
            if (dryOverflow > ceiling) { val scale = ceiling / dryOverflow; dryOutL *= scale; dryOutR *= scale }
            smoothedGain = settings.amount + gainCoefficient * (smoothedGain - settings.amount)
            var allowed = maxGain(dryOutL, wetL, previousLeft)
            allowed = minOf(allowed, maxGain(dryOutR, wetR, previousRight))
            val desired = minOf(smoothedGain, allowed)
            effectiveGain = if (desired < effectiveGain) desired
            else desired + guardReleaseCoefficient * (effectiveGain - desired)
            if (effectiveGain < 0.0) effectiveGain = 0.0
            val wetOutL = effectiveGain * wetL
            val wetOutR = effectiveGain * wetR
            val filteredWetL = wetOutL - wetDcInput[0] + wetDcR * wetDcOutput[0]
            wetDcInput[0] = wetOutL; wetDcOutput[0] = filteredWetL
            val filteredWetR = wetOutR - wetDcInput[1] + wetDcR * wetDcOutput[1]
            wetDcInput[1] = wetOutR; wetDcOutput[1] = filteredWetR
            val outL = dryOutL + filteredWetL
            val outR = dryOutR + filteredWetR
            previousLeft = outL
            previousRight = outR
            blockActive = blockActive || frameActive
            blockClip = blockClip || frameClip
            block.samples[i] = outL
            block.samples[i + 1] = outR
            i += 2
        }
        ledState = when {
            blockClip -> ExciterLedState.CLIPPING
            blockActive -> ExciterLedState.ACTIVE
            else -> ExciterLedState.IDLE
        }
    }

    private fun alignedDry(input: Double, channel: Int): Double {
        val delay = dryDelay
        if (delay != null) return delay.tick(input, channel)
        var value = input
        for (apf in dryApf) value = apf.tick(value, channel)
        return value
    }

    private fun maxGain(dry: Double, wet: Double, previous: Double): Double {
        val w = abs(wet)
        if (w < 1e-15) return Double.MAX_VALUE
        val dryAbs = abs(dry)
        val sampleLimit = if (dryAbs >= ceiling) 0.0 else (ceiling - dryAbs) / w
        val midBase = abs(previous + dry)
        val midLimit = if (midBase >= 2.0 * ceiling) 0.0 else (2.0 * ceiling - midBase) / w
        return minOf(sampleLimit, midLimit)
    }

    private fun processChannel(input: Double, channel: Int): Double {
        var filtered = input
        if (linear) {
            for (filter in preHpFir) filtered = filter.tick(filtered, channel)
            for (filter in preLpFir) filtered = filter.tick(filtered, channel)
        } else {
            for (filter in preHpMin) filtered = filter.tick(filtered, channel)
            for (filter in preLpMin) filtered = filter.tick(filtered, channel)
        }
        val poly = settings.mode == RackExciterMode.POLY3 || settings.mode == RackExciterMode.POLY5
        var wet = 0.0
        var phase = 0
        while (phase < factor) {
            var oversampled = if (phase == 0) filtered * factor else 0.0
            for (filter in upFilters) oversampled = filter.tick(oversampled, channel)
            val magnitude = abs(oversampled)
            val detectorCoefficient = if (magnitude > envelope[channel]) attackCoefficient else releaseCoefficient
            envelope[channel] = magnitude + detectorCoefficient * (envelope[channel] - magnitude)
            if (magnitude > IDLE_LEVEL) frameActive = true
            val adaptive = envelope[channel]
            val raw = if (settings.adaptive) oversampled / sqrt(oversampled * oversampled + adaptive * adaptive + 1e-24) * drive
            else oversampled * drive
            if (abs(raw) > 1.0) frameClip = true
            val clamped = if (poly) raw.coerceIn(-1.0, 1.0) else raw
            var generated = mainAday(clamped, channel)
            if (settings.secondEnabled) generated += settings.secondLevel * secondAday(raw.coerceIn(-1.0, 1.0), channel)
            if (settings.mastering) {
                val smoothing = betaCoefficient
                masteringNumerator[channel] = smoothing * masteringNumerator[channel] + (1.0 - smoothing) * generated * oversampled
                masteringDenominator[channel] = smoothing * masteringDenominator[channel] + (1.0 - smoothing) * oversampled * oversampled
                val beta = masteringNumerator[channel] / (masteringDenominator[channel] + 1e-12)
                generated -= beta * oversampled
            }
            var shaped = generated
            for (filter in downFilters) shaped = filter.tick(shaped, channel)
            if (phase == 0) wet = shaped
            phase++
        }
        if (settings.secondEnabled) {
            val dc = wet - dcPreviousInput[channel] + dcR * dcPreviousOutput[channel]
            dcPreviousInput[channel] = wet
            dcPreviousOutput[channel] = dc
            wet = dc
        }
        if (linear) {
            for (filter in postHpFir) wet = filter.tick(wet, channel)
            for (filter in postLpFir) wet = filter.tick(wet, channel)
        } else {
            for (filter in postHpMin) wet = filter.tick(wet, channel)
            for (filter in postLpMin) wet = filter.tick(wet, channel)
        }
        return wet
    }

    private fun mainValue(u: Double): Double = when (settings.mode) {
        RackExciterMode.SOFT -> u / sqrt(1.0 + u * u)
        RackExciterMode.HARD -> u / sqrt(1.0 + 2.0 * u * u)
        RackExciterMode.POLY3 -> u * (4.0 * u * u - 3.0)
        RackExciterMode.POLY5 -> {
            val u2 = u * u
            u * (16.0 * u2 * u2 - 16.0 * u2 + 2.0)
        }
    }

    private fun mainAntiderivative(u: Double): Double = when (settings.mode) {
        RackExciterMode.SOFT -> sqrt(1.0 + u * u)
        RackExciterMode.HARD -> 0.5 * sqrt(1.0 + 2.0 * u * u)
        RackExciterMode.POLY3 -> {
            val u2 = u * u
            u2 * u2 - 1.5 * u2
        }
        RackExciterMode.POLY5 -> {
            val u2 = u * u
            val u4 = u2 * u2
            (8.0 / 3.0) * u4 * u2 - 4.0 * u4 + u2
        }
    }

    private fun mainAday(input: Double, channel: Int): Double {
        val previousU = mainPrevU[channel]
        val previousF = mainPrevF[channel]
        val currentF = mainAntiderivative(input)
        val delta = input - previousU
        val output = if (abs(delta) > 1e-9) (currentF - previousF) / delta else mainValue(0.5 * (input + previousU))
        mainPrevU[channel] = input
        mainPrevF[channel] = currentF
        return output
    }

    private fun secondAday(input: Double, channel: Int): Double {
        val previousU = secondPrevU[channel]
        val previousF = secondPrevF[channel]
        val currentF = (2.0 / 3.0) * input * input * input
        val delta = input - previousU
        val mid = 0.5 * (input + previousU)
        val output = if (abs(delta) > 1e-9) (currentF - previousF) / delta else 2.0 * mid * mid
        secondPrevU[channel] = input
        secondPrevF[channel] = currentF
        return output
    }

    override fun reset() {
        preHpMin.forEach { it.reset() }; preLpMin.forEach { it.reset() }
        postHpMin.forEach { it.reset() }; postLpMin.forEach { it.reset() }
        preHpFir.forEach { it.reset() }; preLpFir.forEach { it.reset() }
        postHpFir.forEach { it.reset() }; postLpFir.forEach { it.reset() }
        dryApf.forEach { it.reset() }
        dryDelay?.reset()
        upFilters.forEach { it.reset() }; downFilters.forEach { it.reset() }
        mainPrevU.fill(0.0)
        for (channel in 0..1) mainPrevF[channel] = mainAntiderivative(0.0)
        secondPrevU.fill(0.0); secondPrevF.fill(0.0)
        envelope.fill(0.0)
        dcPreviousInput.fill(0.0); dcPreviousOutput.fill(0.0)
        wetDcInput.fill(0.0); wetDcOutput.fill(0.0)
        masteringNumerator.fill(0.0); masteringDenominator.fill(0.0)
        smoothedGain = 0.0; effectiveGain = 0.0
        previousLeft = 0.0; previousRight = 0.0
        frameActive = false; frameClip = false
        ledState = ExciterLedState.IDLE
    }

    override fun copyStateFrom(previous: AdvancedRackKernel) {
        if (previous !is ExciterKernel || previous.settings != settings || previous.rate != rate) return
        for (index in preHpMin.indices) {
            preHpMin[index].copyStateFrom(previous.preHpMin[index])
            preLpMin[index].copyStateFrom(previous.preLpMin[index])
            postHpMin[index].copyStateFrom(previous.postHpMin[index])
            postLpMin[index].copyStateFrom(previous.postLpMin[index])
        }
        for (index in preHpFir.indices) {
            preHpFir[index].copyStateFrom(previous.preHpFir[index])
            preLpFir[index].copyStateFrom(previous.preLpFir[index])
            postHpFir[index].copyStateFrom(previous.postHpFir[index])
            postLpFir[index].copyStateFrom(previous.postLpFir[index])
        }
        for (index in dryApf.indices) dryApf[index].copyStateFrom(previous.dryApf[index])
        val delay = dryDelay
        if (delay != null) {
            val previousDelay = previous.dryDelay ?: return
            delay.copyStateFrom(previousDelay)
        }
        for (index in upFilters.indices) {
            upFilters[index].copyStateFrom(previous.upFilters[index])
            downFilters[index].copyStateFrom(previous.downFilters[index])
        }
        previous.mainPrevU.copyInto(mainPrevU); previous.mainPrevF.copyInto(mainPrevF)
        previous.secondPrevU.copyInto(secondPrevU); previous.secondPrevF.copyInto(secondPrevF)
        previous.envelope.copyInto(envelope)
        previous.dcPreviousInput.copyInto(dcPreviousInput); previous.dcPreviousOutput.copyInto(dcPreviousOutput)
        previous.masteringNumerator.copyInto(masteringNumerator)
        previous.masteringDenominator.copyInto(masteringDenominator)
        smoothedGain = previous.smoothedGain; effectiveGain = previous.effectiveGain
        previousLeft = previous.previousLeft; previousRight = previous.previousRight
        ledState = previous.ledState
    }

    private companion object {
        const val SQRT_HALF = 0.7071067811865476
        const val IDLE_LEVEL = 1e-4
        val BUTTERWORTH_4 = doubleArrayOf(0.541196100146197, 1.306562964876377)
        val BUTTERWORTH_12 = doubleArrayOf(0.504314480290076, 0.541196100146197, 0.630236207005132,
            0.821339815852211, 1.306562964876377, 3.830648787770194)
    }
}
