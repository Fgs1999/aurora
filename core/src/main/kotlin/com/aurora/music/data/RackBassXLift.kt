package com.aurora.music.data

/** What the BassX Lift stage lets you hear. All three choices are pre-fader. */
enum class RackBassXMonitor(val label: String) { AUDIO("Audio"), HARMONICS("Harmonics"), ORIGINAL_BASS("Original Bass") }

/** High-pass slope on the generated harmonics: 6, 12 or 24 dB/oct. */
enum class RackBassXHighPass(val label: String, val octaves: Int) {
    SIX("6 dB/oct", 6), TWELVE("12 dB/oct", 12), TWENTY_FOUR("24 dB/oct", 24)
}

/**
 * Settings of the BassX Lift psychoacoustic bass enhancer (port of Flatwater BassX Lift).
 * All values are validated by [validate] before they are saved or compiled.
 */
data class RackBassXLift(
    val inputDb: Double = 0.0,
    val frequencyHz: Double = 80.0,
    val decayDb: Double = -15.0,
    val responseMs: Double = 20.0,
    val ratio: Double = 1.0,
    val monitor: RackBassXMonitor = RackBassXMonitor.AUDIO,
    val highPass: RackBassXHighPass = RackBassXHighPass.TWELVE,
    val originalBassDb: Double = 0.0,
    val harmonicsDb: Double = -100.0,
) {
    fun validate(): RackBassXLift {
        require(inputDb.isFinite() && inputDb in -100.0..0.0) { "Invalid bass enhancer input level." }
        require(frequencyHz.isFinite() && frequencyHz in 32.0..256.0) { "Invalid bass enhancer frequency." }
        require(decayDb.isFinite() && decayDb in -24.0..-9.0) { "Invalid bass enhancer decay." }
        require(responseMs.isFinite() && responseMs in 10.0..30.0) { "Invalid bass enhancer response." }
        require(ratio.isFinite() && ratio in 1.0..4.0) { "Invalid bass enhancer ratio." }
        require(originalBassDb.isFinite() && originalBassDb in -100.0..12.0) { "Invalid original bass level." }
        require(harmonicsDb.isFinite() && harmonicsDb in -100.0..12.0) { "Invalid harmonics level." }
        return this
    }

    fun summary(): String = buildString {
        append(kotlin.math.round(frequencyHz).toInt()).append(" Hz · ")
        append(java.lang.String.format(java.util.Locale.ROOT, "%.2f", ratio)).append(":1 · ")
        append("Decay ").append(decayDb.toInt()).append(" dB · ")
        append(highPass.label)
        if (monitor != RackBassXMonitor.AUDIO) append(" · ").append(monitor.label)
    }
}

data class RackBassXPreset(val name: String, val settings: RackBassXLift) {
    /** Factory presets leave Input untouched, as the reference does. */
    fun applyTo(current: RackBassXLift): RackBassXLift = settings.copy(inputDb = current.inputDb)
}

/** The 22 factory presets of Flatwater BassX Lift, with their names. */
object RackBassXPresets {
    private fun preset(name: String, freq: Double, decay: Double, response: Double, ratio: Double, highPass: RackBassXHighPass,
        originalBassDb: Double, harmonicsDb: Double) =
        RackBassXPreset(name, RackBassXLift(frequencyHz = freq, decayDb = decay, responseMs = response, ratio = ratio,
            highPass = highPass, originalBassDb = originalBassDb, harmonicsDb = harmonicsDb))

    val presets: List<RackBassXPreset> = listOf(
        preset("Default", 80.0, -15.0, 20.0, 1.0, RackBassXHighPass.TWELVE, 0.0, -100.0),
        preset("PA System", 80.0, -15.0, 20.0, 2.0, RackBassXHighPass.TWELVE, 0.0, -15.0),
        preset("Deepest Reach", 80.0, -15.0, 15.0, 1.5, RackBassXHighPass.SIX, 0.0, -10.0),
        preset("Subtle Lift", 85.0, -15.0, 15.0, 1.5, RackBassXHighPass.TWELVE, 0.0, -12.0),
        preset("Even Lift", 85.0, -10.0, 15.0, 1.8, RackBassXHighPass.TWELVE, 0.0, -8.0),
        preset("Full Lift", 75.0, -10.0, 10.0, 2.0, RackBassXHighPass.TWELVE, -4.0, 0.0),
        preset("Desktop Speakers", 120.0, -15.0, 15.0, 2.0, RackBassXHighPass.TWENTY_FOUR, -100.0, 0.0),
        preset("Laptop Speakers", 180.0, -15.0, 15.0, 2.0, RackBassXHighPass.TWENTY_FOUR, -100.0, 0.0),
        preset("Deep Sub Push", 70.0, -24.0, 15.0, 4.0, RackBassXHighPass.SIX, -100.0, -2.0),
        preset("Portable Radio", 70.0, -12.0, 20.0, 2.0, RackBassXHighPass.TWELVE, -100.0, -1.0),
        preset("Home Stereo Polish", 70.0, -24.0, 20.0, 1.0, RackBassXHighPass.SIX, -1.5, -6.0),
        preset("Cheap Speaker Polish", 80.0, -15.0, 20.0, 1.5, RackBassXHighPass.TWENTY_FOUR, -100.0, 0.0),
        preset("Bass Mix Weight", 70.0, -24.0, 15.0, 4.0, RackBassXHighPass.SIX, 0.0, -2.7),
        preset("Bass Focus 1", 92.0, -12.0, 20.0, 2.0, RackBassXHighPass.TWELVE, 0.0, -3.6),
        preset("Bass Focus 2", 67.0, -12.0, 20.0, 2.0, RackBassXHighPass.SIX, 0.0, 0.2),
        preset("Bass Focus 3", 98.0, -12.0, 20.0, 2.0, RackBassXHighPass.TWENTY_FOUR, 0.4, 0.2),
        preset("Vocal Warmth", 153.0, -12.0, 20.0, 2.0, RackBassXHighPass.TWENTY_FOUR, 0.0, 1.6),
        preset("Mix Low Repair", 79.0, -15.0, 20.0, 1.0, RackBassXHighPass.TWELVE, 0.0, -7.0),
        preset("Electric Bass Body", 83.0, -15.0, 20.3, 1.0, RackBassXHighPass.TWELVE, 0.0, -3.3),
        preset("Low Stack", 83.0, -15.0, 20.3, 1.0, RackBassXHighPass.TWELVE, 0.0, -3.3),
        preset("Electric Bass Lift", 64.0, -15.0, 20.0, 1.25, RackBassXHighPass.TWELVE, -1.0, 0.0),
        preset("Kick Harmonics", 90.0, -15.0, 20.0, 3.0, RackBassXHighPass.TWELVE, -17.9, -5.9),
    )
}
