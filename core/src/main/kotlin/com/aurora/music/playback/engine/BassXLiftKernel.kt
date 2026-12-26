package com.aurora.music.playback.engine

import com.aurora.music.data.RackBassXHighPass
import com.aurora.music.data.RackBassXMonitor
import com.aurora.music.data.RackBassXLift
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asinh
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.tan

/** Direct-form II transposed biquad, double precision. */
private class BassXBiquad {
    var b0 = 1.0; var b1 = 0.0; var b2 = 0.0; var a1 = 0.0; var a2 = 0.0
    var z1 = 0.0; var z2 = 0.0
    fun reset() { z1 = 0.0; z2 = 0.0 }
    fun run(x: Double): Double {
        val y = b0 * x + z1
        z1 = b1 * x - a1 * y + z2
        z2 = b2 * x - a2 * y
        return y
    }
    fun copyStateFrom(previous: BassXBiquad) { z1 = previous.z1; z2 = previous.z2 }
}

private object BassXFilterDesign {
    // bilinear designs with pre-warping, identical to Flatwater BassX Lift (dsp/Engine.h)
    fun first(s: BassXBiquad, high: Boolean, fc: Double, fs: Double) {
        val k = tan(PI * fc / fs)
        val norm = 1.0 / (1.0 + k)
        if (high) { s.b0 = norm; s.b1 = -norm } else { s.b0 = k * norm; s.b1 = k * norm }
        s.b2 = 0.0; s.a1 = (k - 1.0) * norm; s.a2 = 0.0
    }
    fun second(s: BassXBiquad, high: Boolean, fc: Double, fs: Double, q: Double) {
        val k = tan(PI * fc / fs)
        val k2 = k * k
        val norm = 1.0 / (1.0 + k / q + k2)
        if (high) { s.b0 = norm; s.b1 = -2.0 * norm; s.b2 = norm }
        else { s.b0 = k2 * norm; s.b1 = 2.0 * k2 * norm; s.b2 = k2 * norm }
        s.a1 = 2.0 * (k2 - 1.0) * norm
        s.a2 = (1.0 - k / q + k2) * norm
    }
    fun copyKeepState(dst: BassXBiquad, src: BassXBiquad) {
        val z1 = dst.z1; val z2 = dst.z2
        dst.b0 = src.b0; dst.b1 = src.b1; dst.b2 = src.b2; dst.a1 = src.a1; dst.a2 = src.a2
        dst.z1 = z1; dst.z2 = z2
    }
}

private class BassXButter3 {
    val first = BassXBiquad()
    val second = BassXBiquad()
    fun design(high: Boolean, fc: Double, fs: Double) {
        BassXFilterDesign.first(first, high, fc, fs)
        BassXFilterDesign.second(second, high, fc, fs, 1.0)
    }
    fun reset() { first.reset(); second.reset() }
    fun run(x: Double): Double = second.run(first.run(x))
    fun copyStateFrom(previous: BassXButter3) { first.copyStateFrom(previous.first); second.copyStateFrom(previous.second) }
}

/**
 * The learned level control: one GRU step per 48 kHz tick. All scratch arrays are preallocated and
 * the weights are captured once at construction, so the audio loop makes no heap allocations, no
 * I/O, no hash checks and no lazy model setup.
 */
private class BassXGainNet {
    val h = FloatArray(BassXLiftNet.HIDDEN)
    private val gi = FloatArray(3 * BassXLiftNet.HIDDEN)
    private val gh = FloatArray(3 * BassXLiftNet.HIDDEN)
    private val wihT = BassXLiftNet.WihT
    private val whhT = BassXLiftNet.WhhT
    private val bhh = BassXLiftNet.Bhh
    private val wout = BassXLiftNet.Wout
    private val bout = BassXLiftNet.BOUT
    private var out = 0.0f

    fun reset() {
        h.fill(0.0f); out = 0.0f
    }

    fun copyStateFrom(previous: BassXGainNet) {
        previous.h.copyInto(h); out = previous.out
    }

    /**
     * One GRU tick for a stereo pair. Both channels use the same weight rows, so each weight is
     * loaded once and applied to both hidden states. The per-channel arithmetic is unchanged.
     * [constGi] holds the bias plus the four constant inputs (Ratio, Response, Frequency, High-pass).
     */
    fun stepPair(other: BassXGainNet, inA: FloatArray, inB: FloatArray, constGi: FloatArray, macroTicks: Int = 1) {
        val H = BassXLiftNet.HIDDEN
        val J = 3 * H
        val giA = gi; val giB = other.gi
        val ghA = gh; val ghB = other.gh
        val hA = h; val hB = other.h
        for (j in 0 until J) {
            giA[j] = constGi[j]; giB[j] = constGi[j]
            ghA[j] = bhh[j]; ghB[j] = bhh[j]
        }
        for (index in BassXLiftNet.VARYING_INPUTS) {
            val va = inA[index]; val vb = inB[index]; val row = wihT[index]
            for (j in 0 until J) { val w = row[j]; giA[j] += w * va; giB[j] += w * vb }
        }
        for (m in 0 until H) {
            val va = hA[m]; val vb = hB[m]; val row = whhT[m]
            for (j in 0 until J) { val w = row[j]; ghA[j] += w * va; ghB[j] += w * vb }
        }
        for (t in 0 until H) {
            val rA = BassXMath.sigmoid(giA[t] + ghA[t])
            var zA = BassXMath.sigmoid(giA[H + t] + ghA[H + t])
            val nA = BassXMath.tanh(giA[2 * H + t] + rA * ghA[2 * H + t])
            val rB = BassXMath.sigmoid(giB[t] + ghB[t])
            var zB = BassXMath.sigmoid(giB[H + t] + ghB[H + t])
            val nB = BassXMath.tanh(giB[2 * H + t] + rB * ghB[2 * H + t])
            if (macroTicks > 1) {
                val baseA = zA; val baseB = zB
                var e = macroTicks
                while (e > 1) { zA *= baseA; zB *= baseB; e-- }
            }
            hA[t] = (1.0f - zA) * nA + zA * hA[t]
            hB[t] = (1.0f - zB) * nB + zB * hB[t]
        }
        var aA = bout; var aB = bout
        for (t in 0 until H) {
            val w = wout[t]
            aA += w * hA[t]
            aB += w * hB[t]
        }
        out = aA; other.out = aB
    }

    /** Tests only: copy of the GRU hidden state. */
    fun hiddenState(): FloatArray = h.copyOf()

    /** g = exp(-softplus(out)) = sigmoid(-out), so g is at most 1. */
    fun gain(): Double = BassXMath.sigmoid(-out).toDouble()
}

private class BassXChannelState {
    val lp = BassXButter3()
    val hp = BassXButter3()
    val hpB = BassXBiquad()
    val hpG1 = BassXBiquad()
    val hpG2 = BassXBiquad()
    val zG1 = BassXBiquad()
    val zG2 = BassXBiquad()
    val net = BassXGainNet()
    var tNow = 0.0
    var vPrev = 0.0
    val fPrev = FloatArray(BassXLiftNet.INPUTS)
    val fCur = FloatArray(BassXLiftNet.INPUTS)
    val netIn = FloatArray(BassXLiftNet.INPUTS)

    fun reset() {
        lp.reset(); hp.reset(); hpB.reset(); hpG1.reset(); hpG2.reset(); zG1.reset(); zG2.reset()
        net.reset(); tNow = 0.0; vPrev = 0.0; fPrev.fill(0.0f)
    }

    fun copyStateFrom(previous: BassXChannelState) {
        lp.copyStateFrom(previous.lp); hp.copyStateFrom(previous.hp); hpB.copyStateFrom(previous.hpB)
        hpG1.copyStateFrom(previous.hpG1); hpG2.copyStateFrom(previous.hpG2)
        zG1.copyStateFrom(previous.zG1); zG2.copyStateFrom(previous.zG2)
        net.copyStateFrom(previous.net); tNow = previous.tNow; vPrev = previous.vPrev
        previous.fPrev.copyInto(fPrev)
    }
}

/** Table tanh and sigmoid for the GRU, accurate to about 2e-6 and faster than libm on the audio thread. */
internal object BassXMath {
    private const val SIZE = 4096
    private const val RANGE = 8.0
    private const val SCALE = SIZE / (2 * RANGE)
    private val TANH = FloatArray(SIZE + 1) { StrictMath.tanh(-RANGE + it / SCALE).toFloat() }

    fun tanh(x: Float): Float {
        if (x <= -RANGE.toFloat()) return -1.0f
        if (x >= RANGE.toFloat()) return 1.0f
        val p = (x + RANGE.toFloat()) * SCALE.toFloat()
        val i = p.toInt()
        return TANH[i] + (TANH[i + 1] - TANH[i]) * (p - i)
    }

    fun sigmoid(x: Float): Float = 0.5f + 0.5f * tanh(0.5f * x)
}

/**
 * BassX Lift psychoacoustic bass enhancer: port of Flatwater BassX Lift (AGPL-3.0), 64-bit double path.
 *
 * Per channel: an original path HP3(F) x + Original Bass * LP3(F) x, and a generated part G = -K(F) HP_G(y)
 * with y = g * LP3(F) x * (1 + 8 D HP_B(y)) and a 48 kHz GRU level control g (Ratio, Response).
 * The high-pass only filters G; the Audio output is the original path plus Harmonics * G. The level control
 * runs on its own 48 kHz clock at any sample rate. The audio loop makes no heap allocations.
 */
internal class BassXLiftKernel(private val settings: RackBassXLift, private val rate: Int) : AdvancedRackKernel {
    private val fs = rate.toDouble()
    private val channels = Array(2) { BassXChannelState() }
    private val inputGain: Double
    private val originalGain: Double
    private val harmonicsGain: Double
    private val decay: Double
    private val a: Double
    private val lnRatio: Float
    private val respFeat: Float
    private val monitor: RackBassXMonitor
    private var freq: Double
    private var hpMode: Int
    private var logF = 0.0f
    private var kOut = 1.0
    private var step48 = 48000.0 / rate
    private val constGi = FloatArray(3 * BassXLiftNet.HIDDEN)

    /** Tests only: >= 0 replaces the learned level control with this gain. */
    internal var fixedGain = -1.0

    /**
     * The GRU level control runs once every this many 48 kHz ticks. The update gate is raised to
     * the power of the step (z^k), so the learned time constants stay the same as at 48 kHz.
     * Tests can set 1 to compare with the full-rate reference.
     */
    internal var macroTicks = MACRO_TICKS

    init {
        val s = settings.validate()
        inputGain = if (s.inputDb <= -99.9) 0.0 else 10.0.pow(minOf(s.inputDb, 0.0) / 20.0)
        originalGain = if (s.originalBassDb <= -99.9) 0.0 else 10.0.pow(s.originalBassDb / 20.0)
        harmonicsGain = if (s.harmonicsDb <= -99.9) 0.0 else 10.0.pow(minOf(s.harmonicsDb, HARMONICS_CAP_DB) / 20.0)
        decay = 10.0.pow(s.decayDb.coerceIn(-24.0, -9.0) / 20.0)
        a = 8.0 * decay
        lnRatio = ln(s.ratio.coerceIn(1.0, 4.0)).toFloat()
        respFeat = ((s.responseMs.coerceIn(10.0, 30.0) - 20.0) / 10.0).toFloat()
        monitor = s.monitor
        freq = kotlin.math.round(s.frequencyHz).coerceIn(32.0, 256.0)
        hpMode = s.highPass.ordinal.coerceIn(0, 2)
        design()
        val hpConst = (hpMode - 1).toFloat()
        for (j in constGi.indices) {
            constGi[j] = BassXLiftNet.Bih[j] +
                BassXLiftNet.WihT[2][j] * lnRatio +
                BassXLiftNet.WihT[3][j] * respFeat +
                BassXLiftNet.WihT[4][j] * logF +
                BassXLiftNet.WihT[6][j] * hpConst
        }
        reset()
    }

    private fun design() {
        val q = 0.70710678118654752
        val fB = (freq / 3.0).coerceIn(20.0, 40.0)
        for (c in channels) {
            c.lp.design(false, freq, fs)
            c.hp.design(true, freq, fs)
            BassXFilterDesign.second(c.hpB, true, fB, fs, q)
            when (hpMode) {
                0 -> {
                    BassXFilterDesign.second(c.hpG1, true, 16.0, fs, q)
                    BassXFilterDesign.second(c.hpG2, true, 16.0, fs, q)
                }
                1 -> {
                    BassXFilterDesign.second(c.hpG1, true, freq, fs, q)
                    BassXFilterDesign.second(c.hpG2, true, 16.0, fs, q)
                }
                else -> {
                    BassXFilterDesign.second(c.hpG1, true, 0.8 * freq, fs, q)
                    BassXFilterDesign.second(c.hpG2, true, 0.8 * freq, fs, q)
                }
            }
            BassXFilterDesign.copyKeepState(c.zG1, c.hpG1)
            BassXFilterDesign.copyKeepState(c.zG2, c.hpG2)
        }
        kOut = BassXLiftNet.KOut[freq.toInt() - 32]
        logF = ln(freq / 80.0).toFloat()
        step48 = 48000.0 / fs
    }

    private fun feat(v: Double): Float = (abs(asinh(v / FEATURE_SCALE)) / FEATURE_DIV).toFloat()

    override fun process(block: AudioBlock, volume: Double) {
        val samples = block.samples
        var index = 0
        while (index < block.sampleCount) {
            processPair(samples, index)
            index += 2
        }
    }

    private fun processPair(samples: DoubleArray, index: Int) {
        val c0 = channels[0]; val c1 = channels[1]
        val x0 = samples[index] * inputGain
        val x1 = samples[index + 1] * inputGain
        val lo0 = c0.lp.run(x0); val hi0 = c0.hp.run(x0)
        val lo1 = c1.lp.run(x1); val hi1 = c1.hp.run(x1)
        // the monitors and a silent Harmonics fader do not need the generated part
        if (monitor == RackBassXMonitor.ORIGINAL_BASS) {
            samples[index] = lo0.coerceIn(-CLIP_LEVEL, CLIP_LEVEL)
            samples[index + 1] = lo1.coerceIn(-CLIP_LEVEL, CLIP_LEVEL)
            return
        }
        if (monitor == RackBassXMonitor.AUDIO && harmonicsGain == 0.0) {
            samples[index] = (hi0 + originalGain * lo0).coerceIn(-CLIP_LEVEL, CLIP_LEVEL)
            samples[index + 1] = (hi1 + originalGain * lo1).coerceIn(-CLIP_LEVEL, CLIP_LEVEL)
            return
        }

        // the level control listens after HP_G: z = K(F) HP_G(u), with its own filter state
        val z0 = kOut * c0.zG2.run(c0.zG1.run(lo0))
        val z1 = kOut * c1.zG2.run(c1.zG1.run(lo1))
        val f0 = c0.fCur; val f1 = c1.fCur
        f0[0] = feat(x0); f0[1] = feat(lo0); f0[5] = feat(z0)
        f1[0] = feat(x1); f1[1] = feat(lo1); f1[5] = feat(z1)
        val tPrev = c0.tNow
        c0.tNow += step48
        c1.tNow = c0.tNow
        val macro = macroTicks
        if (macro == 1) {
            var tick = floor(tPrev) + 1.0
            while (tick <= c0.tNow) {
                val w = ((tick - tPrev) / step48).toFloat()
                for (m in 0 until BassXLiftNet.VARYING_INPUTS.size) {
                    val k = BassXLiftNet.VARYING_INPUTS[m]
                    c0.netIn[k] = c0.fPrev[k] + w * (f0[k] - c0.fPrev[k])
                    c1.netIn[k] = c1.fPrev[k] + w * (f1[k] - c1.fPrev[k])
                }
                c0.net.stepPair(c1.net, c0.netIn, c1.netIn, constGi)
                tick += 1.0
            }
        } else {
            val half = macro / 2
            var tick = (floor((tPrev - half) / macro) + 1.0) * macro + half
            while (tick <= c0.tNow) {
                val w = ((tick - tPrev) / step48).toFloat()
                for (m in 0 until BassXLiftNet.VARYING_INPUTS.size) {
                    val k = BassXLiftNet.VARYING_INPUTS[m]
                    c0.netIn[k] = c0.fPrev[k] + w * (f0[k] - c0.fPrev[k])
                    c1.netIn[k] = c1.fPrev[k] + w * (f1[k] - c1.fPrev[k])
                }
                c0.net.stepPair(c1.net, c0.netIn, c1.netIn, constGi, macro)
                tick += macro
            }
        }
        if (c0.tNow > 1.0e6) {
            val drop = floor(c0.tNow)
            c0.tNow -= drop; c1.tNow -= drop
        }
        for (m in 0 until BassXLiftNet.VARYING_INPUTS.size) {
            val k = BassXLiftNet.VARYING_INPUTS[m]
            c0.fPrev[k] = f0[k]; c1.fPrev[k] = f1[k]
        }
        val g0 = if (fixedGain >= 0.0) fixedGain else c0.net.gain()
        val g1 = if (fixedGain >= 0.0) fixedGain else c1.net.gain()

        // the Decay feedback: y = g u (1 + a HP_B(y) of the previous sample), held within +-1
        val y0 = (g0 * lo0 * (1.0 + a * c0.vPrev)).coerceIn(-CLIP_LEVEL, CLIP_LEVEL)
        c0.vPrev = c0.hpB.run(y0)
        val gen0 = -kOut * c0.hpG2.run(c0.hpG1.run(y0))
        val y1 = (g1 * lo1 * (1.0 + a * c1.vPrev)).coerceIn(-CLIP_LEVEL, CLIP_LEVEL)
        c1.vPrev = c1.hpB.run(y1)
        val gen1 = -kOut * c1.hpG2.run(c1.hpG1.run(y1))

        val outA = when (monitor) {
            RackBassXMonitor.HARMONICS -> gen0
            RackBassXMonitor.ORIGINAL_BASS -> lo0
            RackBassXMonitor.AUDIO -> hi0 + originalGain * lo0 + harmonicsGain * gen0
        }
        val outB = when (monitor) {
            RackBassXMonitor.HARMONICS -> gen1
            RackBassXMonitor.ORIGINAL_BASS -> lo1
            RackBassXMonitor.AUDIO -> hi1 + originalGain * lo1 + harmonicsGain * gen1
        }
        samples[index] = outA.coerceIn(-CLIP_LEVEL, CLIP_LEVEL)
        samples[index + 1] = outB.coerceIn(-CLIP_LEVEL, CLIP_LEVEL)
    }

    override fun reset() {
        channels.forEach { it.reset() }
    }

    override fun copyStateFrom(previous: AdvancedRackKernel) {
        if (previous !is BassXLiftKernel || previous.settings != settings || previous.rate != rate) return
        channels[0].copyStateFrom(previous.channels[0])
        channels[1].copyStateFrom(previous.channels[1])
    }

    /** Tests only: copy of each channel's GRU hidden state (48 floats). */
    internal fun gruHiddenState(): Array<FloatArray> = Array(channels.size) { channels[it].net.hiddenState() }

    private companion object {
        const val MACRO_TICKS = 4
        const val HARMONICS_CAP_DB = 10.958
        const val FEATURE_SCALE = 1.0e-3
        const val FEATURE_DIV = 8.0
        const val CLIP_LEVEL = 1.0
    }
}

private fun Double.pow(exponent: Double): Double = Math.pow(this, exponent)
