package com.aurora.music.data

/** Harmonic character of the Weiss-style exciter generator. */
enum class RackExciterMode { SOFT, HARD, POLY3, POLY5 }

/** Filter slope of the pre and post band filters: Gentle = 12 dB/oct, Steep = 24 dB/oct. */
enum class RackExciterSlope { GENTLE, STEEP }

/** Minimum Phase keeps zero sample latency; Linear Phase uses symmetric FIR filters and delays DRY. */
enum class RackExciterPhase { MINIMUM, LINEAR }

/** Stereo processing domain. */
enum class RackExciterStereo { LR, MS }

/** Channel selected when the exciter is not ganged. */
enum class RackExciterChannel { CH1, CH2 }

/** Lock-free state of the harmonics generator, published to the rack meter. */
enum class ExciterLedState { IDLE, ACTIVE, CLIPPING }

/**
 * Settings of the 64-bit double precision transparent harmonic exciter.
 * All values are validated by [validate] before they are saved or compiled.
 */
data class RackExciter(
    val amount: Double = 0.35,
    val harmonics: Double = 0.5,
    val mode: RackExciterMode = RackExciterMode.SOFT,
    val preHighPassHz: Double = 120.0,
    val preLowPassHz: Double = 12000.0,
    val postHighPassHz: Double = 600.0,
    val postLowPassHz: Double = 18000.0,
    val slope: RackExciterSlope = RackExciterSlope.GENTLE,
    val phase: RackExciterPhase = RackExciterPhase.MINIMUM,
    val mastering: Boolean = false,
    val adaptive: Boolean = true,
    val secondEnabled: Boolean = false,
    val secondLevel: Double = 0.35,
    val subtle: Boolean = false,
    val subtleGainDb: Double = -12.0,
    val stereoMode: RackExciterStereo = RackExciterStereo.LR,
    val ganged: Boolean = true,
    val channel: RackExciterChannel = RackExciterChannel.CH1,
    val width: Double = 1.0,
    val monitor: Boolean = false,
) {
    fun validate(): RackExciter {
        require(amount.isFinite() && amount in 0.0..1.0) { "Invalid exciter amount." }
        require(harmonics.isFinite() && harmonics in 0.0..1.0) { "Invalid harmonics." }
        require(preHighPassHz.isFinite() && preHighPassHz in 20.0..20000.0) { "Invalid pre high-pass frequency." }
        require(preLowPassHz.isFinite() && preLowPassHz in 20.0..20000.0) { "Invalid pre low-pass frequency." }
        require(preHighPassHz < preLowPassHz) { "Pre high-pass must be below pre low-pass." }
        require(postHighPassHz.isFinite() && postHighPassHz in 20.0..20000.0) { "Invalid post high-pass frequency." }
        require(postLowPassHz.isFinite() && postLowPassHz in 20.0..20000.0) { "Invalid post low-pass frequency." }
        require(postHighPassHz < postLowPassHz) { "Post high-pass must be below post low-pass." }
        require(secondLevel.isFinite() && secondLevel in 0.0..1.0) { "Invalid second harmonic level." }
        require(subtleGainDb == -12.0 || subtleGainDb == -24.0) { "Subtle gain must be -12 or -24 dB." }
        require(width.isFinite() && width in 0.0..2.0) { "Invalid exciter width." }
        return this
    }

    fun summary(): String {
        val modeName = when (mode) {
            RackExciterMode.SOFT -> "Soft"
            RackExciterMode.HARD -> "Hard"
            RackExciterMode.POLY3 -> "Poly 3"
            RackExciterMode.POLY5 -> "Poly 5"
        }
        val extra = buildString {
            if (secondEnabled) append(" + 2nd")
            if (mastering) append(" · Mastering")
            if (monitor) append(" · Monitor")
        }
        return "$modeName$extra · ${(amount * 100).toInt()}%"
    }
}

data class RackExciterPreset(val name: String, val settings: RackExciter)

/** Starting points for the four common uses of the exciter. */
object RackExciterPresets {
    val presets: List<RackExciterPreset> = listOf(
        RackExciterPreset("Air & Clarity (Mastering)", RackExciter(
            amount = 0.35, harmonics = 0.55, mode = RackExciterMode.POLY5,
            preHighPassHz = 2500.0, preLowPassHz = 16000.0,
            postHighPassHz = 3000.0, postLowPassHz = 20000.0,
            slope = RackExciterSlope.STEEP, phase = RackExciterPhase.MINIMUM,
            mastering = true, adaptive = true, secondEnabled = false,
            width = 1.2,
        )),
        RackExciterPreset("Vocal Presence", RackExciter(
            amount = 0.30, harmonics = 0.45, mode = RackExciterMode.POLY3,
            preHighPassHz = 800.0, preLowPassHz = 9000.0,
            postHighPassHz = 1200.0, postLowPassHz = 16000.0,
            slope = RackExciterSlope.GENTLE, phase = RackExciterPhase.MINIMUM,
            mastering = true, adaptive = true,
        )),
        RackExciterPreset("Warm 2nd", RackExciter(
            amount = 0.35, harmonics = 0.40, mode = RackExciterMode.SOFT,
            preHighPassHz = 80.0, preLowPassHz = 6000.0,
            postHighPassHz = 100.0, postLowPassHz = 8000.0,
            slope = RackExciterSlope.GENTLE, phase = RackExciterPhase.MINIMUM,
            mastering = false, adaptive = true, secondEnabled = true, secondLevel = 0.65,
        )),
        RackExciterPreset("Transient Bite", RackExciter(
            amount = 0.40, harmonics = 0.70, mode = RackExciterMode.HARD,
            preHighPassHz = 1500.0, preLowPassHz = 12000.0,
            postHighPassHz = 2000.0, postLowPassHz = 18000.0,
            slope = RackExciterSlope.GENTLE, phase = RackExciterPhase.MINIMUM,
            mastering = false, adaptive = false, width = 1.1,
        )),
    )
}
