package com.aurora.music.ui.screens.settings

import com.aurora.music.localization.appString
import com.aurora.music.R

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import com.aurora.music.ui.theme.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import com.aurora.music.data.*
import com.aurora.music.data.ir.ImpulseLibraryEntry
import com.aurora.music.playback.engine.RackNodeMeter
import com.aurora.music.playback.engine.EqResponseCalculator

@Composable
internal fun RackAdvancedControls(node: ProcessingRackNode, onEdit: ((ProcessingRackNode) -> ProcessingRackNode) -> Unit,
    meter: RackNodeMeter? = null, sampleRate: Int? = null) {
    when (node.kind) {
        RackNodeKind.UTILITY -> {
            val u = node.utility ?: RackUtility()
            fun edit(next: RackUtility) = onEdit { it.copy(utility = next) }
            SettingsGroup {
                SettingsSwitchRow(title = appString(R.string.text_dc_blocker_d73679), checked = u.dcBlock, onCheckedChange = { edit(u.copy(dcBlock = it)) })
                SettingsSwitchRow(title = appString(R.string.text_mono_bass_b1ddea), checked = u.monoBassHz > 0, onCheckedChange = { edit(u.copy(monoBassHz = if (it) 120.0 else 0.0)) })
                if (u.monoBassHz > 0) AdvancedSlider(appString(R.string.text_mono_bass_cutoff_605472), u.monoBassHz, 20.0..500.0, appString(R.string.text_hz_97aaf5)) { edit(u.copy(monoBassHz = it)) }
                AdvancedSlider(appString(R.string.text_left_left_6c2130), u.ll, -2.0..2.0, "×") { edit(u.copy(ll = it)) }
                AdvancedSlider(appString(R.string.text_right_left_0aa851), u.lr, -2.0..2.0, "×") { edit(u.copy(lr = it)) }
                AdvancedSlider(appString(R.string.text_left_right_03b2d1), u.rl, -2.0..2.0, "×") { edit(u.copy(rl = it)) }
                AdvancedSlider(appString(R.string.text_right_right_ebb708), u.rr, -2.0..2.0, "×") { edit(u.copy(rr = it)) }
                Row(Modifier.padding(horizontal = 12.dp)) {
                    TextButton(onClick = { edit(u.copy(ll = -u.ll, lr = -u.lr)) }) { Text(appString(R.string.text_invert_left_2baeba)) }
                    TextButton(onClick = { edit(u.copy(rl = -u.rl, rr = -u.rr)) }) { Text(appString(R.string.text_invert_right_b4bd7d)) }
                }
            }
        }
        RackNodeKind.ALIGNMENT_DELAY -> {
            val u = node.utility ?: RackUtility()
            SettingsGroup {
                AdvancedSlider(appString(R.string.text_alignment_delay_56ff3c), u.delayMs, 0.0..100.0, "ms") { value -> onEdit { it.copy(utility = u.copy(delayMs = value)) } }
                Text(appString(R.string.text_other_branches_align_automatically_at_each_mix_e6de43), Modifier.padding(20.dp), style = MaterialTheme.typography.bodySmall)
            }
        }
        RackNodeKind.DYNAMIC_EQ -> {
            val d = node.dynamic ?: RackDynamicEq()
            fun edit(next: RackDynamicEq) = onEdit { it.copy(dynamic = next) }
            SettingsGroup {
                DynamicGainMeter(meter?.changeDb, appString(R.string.text_filter_change_93d9b2))
                if (meter != null) DynamicResponse(node, meter.changeDb, sampleRate ?: 48000)
                AdvancedSlider(appString(R.string.text_filter_frequency_9f283c), d.frequencyHz, 20.0..20000.0, appString(R.string.text_hz_97aaf5)) { edit(d.copy(frequencyHz = it)) }
                AdvancedSlider(appString(R.string.text_filter_q_9280eb), d.q, .1..12.0, "") { edit(d.copy(q = it)) }
                AdvancedSlider(appString(R.string.text_detector_frequency_7df85c), d.detectorHz, 20.0..20000.0, appString(R.string.text_hz_97aaf5)) { edit(d.copy(detectorHz = it)) }
                AdvancedSlider(appString(R.string.text_detector_q_480b14), d.detectorQ, .1..12.0, "") { edit(d.copy(detectorQ = it)) }
                SettingsSwitchRow(title = appString(R.string.text_boost_below_threshold_b552a1), checked = d.upward, onCheckedChange = { edit(d.copy(upward = it)) })
                DynamicsControls(d.dynamics, true) { edit(d.copy(dynamics = it)) }
            }
        }
        RackNodeKind.MULTIBAND -> {
            val m = node.multiband ?: RackMultiband()
            var selected by remember(node.id) { mutableIntStateOf(0) }
            fun edit(next: RackMultiband) = onEdit { it.copy(multiband = next) }
            SettingsGroup {
                AdvancedSlider(appString(R.string.text_low_crossover_cbf2b7), m.lowHz, 40.0..minOf(2000.0, m.highHz / 2), appString(R.string.text_hz_97aaf5)) { edit(m.copy(lowHz = it)) }
                AdvancedSlider(appString(R.string.text_high_crossover_ade7d1), m.highHz, maxOf(400.0, m.lowHz * 2)..16000.0, appString(R.string.text_hz_97aaf5)) { edit(m.copy(highHz = it)) }
                SegmentedRow(appString(R.string.text_band_895f49), listOf(appString(R.string.text_low_a12494), appString(R.string.text_mid_9a6af7), appString(R.string.text_high_b1a595)), selected) { selected = it }
                DynamicGainMeter(meter?.bandChangesDb?.getOrNull(selected), appString(R.string.text_band_reduction_f99df5))
                DynamicsControls(m.bands[selected], false) { value -> edit(m.copy(bands = m.bands.mapIndexed { i, band -> if (i == selected) value else band })) }
            }
        }
        RackNodeKind.LOUDNESS -> {
            val l = node.loudness ?: RackLoudness()
            fun edit(next: RackLoudness) = onEdit { it.copy(loudness = next) }
            SettingsGroup {
                DynamicGainMeter(meter?.changeDb, appString(R.string.text_current_bass_compensation_15bc46))
                AdvancedSlider(appString(R.string.text_reference_volume_38aeb3), l.referenceVolume * 100, 5.0..100.0, "%") { edit(l.copy(referenceVolume = it / 100)) }
                AdvancedSlider(appString(R.string.text_bass_limit_956ae9), l.bassCapDb, 0.0..12.0, appString(R.string.text_db_e44622)) { edit(l.copy(bassCapDb = it)) }
                AdvancedSlider(appString(R.string.text_treble_limit_abf8ab), l.trebleCapDb, 0.0..6.0, appString(R.string.text_db_e44622)) { edit(l.copy(trebleCapDb = it)) }
                AdvancedSlider(appString(R.string.text_strength_24d3e4), l.strength * 100, 0.0..100.0, "%") { edit(l.copy(strength = it / 100)) }
                Text(appString(R.string.text_relative_to_media_volume_this_is_not_an_spl_estimate_8959bd), Modifier.padding(20.dp), style = MaterialTheme.typography.bodySmall)
            }
        }
        RackNodeKind.DYNAMICS -> {
            val d = node.dynamics ?: RackDynamicsEffect()
            fun edit(value: RackDynamicsEffect) = onEdit { it.copy(dynamics = value) }
            SettingsGroup {
                RackModePicker(appString(R.string.text_effect_720b5d), listOf(appString(R.string.text_expander_c3d792), appString(R.string.text_gate_5701b5), appString(R.string.text_de_esser_1fe14b)), d.mode.ordinal) { edit(d.copy(mode = RackDynamicsMode.entries[it])) }
                DynamicGainMeter(meter?.changeDb, appString(R.string.text_gain_reduction_692931))
                if (d.mode == RackDynamicsMode.DEESSER) AdvancedSlider(appString(R.string.text_sibilance_cutoff_6da1b4), d.frequencyHz, 1000.0..16000.0, appString(R.string.text_hz_97aaf5)) { edit(d.copy(frequencyHz = it)) }
                if (d.mode == RackDynamicsMode.GATE) AdvancedSlider(appString(R.string.text_hold_3bd328), d.holdMs, 0.0..500.0, "ms") { edit(d.copy(holdMs = it)) }
                DynamicsControls(d.dynamics, true, gate = d.mode == RackDynamicsMode.GATE) { edit(d.copy(dynamics = it)) }
            }
        }
        RackNodeKind.TONE -> {
            val t = node.tone ?: RackTone()
            fun edit(value: RackTone) = onEdit { it.copy(tone = value) }
            SettingsGroup {
                RackModePicker(appString(R.string.text_color_1d0c83), listOf(appString(R.string.text_exciter_298dd8), appString(R.string.text_tape_c51c55), appString(R.string.text_tube_8315d0), appString(R.string.text_bass_99cb7d)), t.mode.ordinal) { index ->
                    val mode = RackToneMode.entries[index]
                    edit(t.copy(mode = mode, frequencyHz = if (mode == RackToneMode.BASS) 100.0 else 3000.0))
                }
                if (t.mode == RackToneMode.BASS) AdvancedSlider(appString(R.string.text_bass_boost_c946c9), t.driveDb * .5, 0.0..12.0, appString(R.string.text_db_e44622)) { edit(t.copy(driveDb = it * 2)) }
                else AdvancedSlider(appString(R.string.text_drive_a02bb4), t.driveDb, 0.0..24.0, appString(R.string.text_db_e44622)) { edit(t.copy(driveDb = it)) }
                AdvancedSlider(appString(R.string.text_amount_43dc85), t.amount * 100, 0.0..100.0, "%") { edit(t.copy(amount = it / 100)) }
                if (t.mode in listOf(RackToneMode.BASS, RackToneMode.EXCITER)) AdvancedSlider(appString(R.string.text_cutoff_118de3), t.frequencyHz,
                    if (t.mode == RackToneMode.BASS) 30.0..300.0 else 1000.0..16000.0, appString(R.string.text_hz_97aaf5)) { edit(t.copy(frequencyHz = it)) }
                if (t.mode != RackToneMode.BASS) Text(appString(R.string.text_2u00d7_oversampling_tape_and_tube_are_tone_effects_7297b7), Modifier.padding(20.dp), style = MaterialTheme.typography.bodySmall)
            }
        }
        RackNodeKind.SPACE -> {
            val s = node.space ?: RackSpace()
            fun edit(value: RackSpace) = onEdit { it.copy(space = value) }
            SettingsGroup {
                RackModePicker(appString(R.string.text_effect_720b5d), listOf(appString(R.string.text_stereo_delay_d3073c), appString(R.string.text_ping_pong_delay_3982a4), appString(R.string.text_reverb_052ba8)), s.mode.ordinal) { edit(s.copy(mode = RackSpaceMode.entries[it])) }
                AdvancedSlider(if (s.mode == RackSpaceMode.REVERB) appString(R.string.text_pre_delay_966730) else appString(R.string.text_delay_b4c200), s.timeMs, 1.0..750.0, "ms") { edit(s.copy(timeMs = it)) }
                if (s.mode == RackSpaceMode.REVERB) AdvancedSlider(appString(R.string.text_decay_423840), s.decaySeconds, .1..4.0, "s") { edit(s.copy(decaySeconds = it)) }
                else AdvancedSlider(appString(R.string.text_feedback_c8d767), s.feedback * 100, 0.0..65.0, "%") { edit(s.copy(feedback = it / 100)) }
                AdvancedSlider(appString(R.string.text_damping_cutoff_5e7aff), s.dampingHz, 200.0..16000.0, appString(R.string.text_hz_97aaf5)) { edit(s.copy(dampingHz = it)) }
                Text(appString(R.string.text_use_the_stage_mix_to_blend_with_the_original_audio_ff5a7b), Modifier.padding(20.dp), style = MaterialTheme.typography.bodySmall)
            }
        }
        RackNodeKind.MODULATION -> {
            val m = node.modulation ?: RackModulation()
            fun edit(value: RackModulation) = onEdit { it.copy(modulation = value) }
            SettingsGroup {
                RackModePicker(appString(R.string.text_effect_720b5d), listOf(appString(R.string.text_chorus_6973e1), appString(R.string.text_flanger_dc4066), appString(R.string.text_phaser_1a55bd), appString(R.string.text_tremolo_cd439d), appString(R.string.text_vibrato_e4de40)), m.mode.ordinal) { edit(m.copy(mode = RackModulationMode.entries[it])) }
                AdvancedSlider(appString(R.string.text_rate_3a9c73), m.rateHz, .05..10.0, appString(R.string.text_hz_97aaf5)) { edit(m.copy(rateHz = it)) }
                AdvancedSlider(appString(R.string.text_depth_df0e29), m.depth * 100, 0.0..100.0, "%") { edit(m.copy(depth = it / 100)) }
                AdvancedSlider(appString(R.string.text_stereo_phase_05d1da), m.stereoPhase, 0.0..180.0, "\u00b0") { edit(m.copy(stereoPhase = it)) }
                if (m.mode in listOf(RackModulationMode.CHORUS, RackModulationMode.FLANGER, RackModulationMode.PHASER))
                    AdvancedSlider(appString(R.string.text_feedback_c8d767), m.feedback * 100, -65.0..65.0, "%") { edit(m.copy(feedback = it / 100)) }
            }
        }
        RackNodeKind.EXCITER -> {
            val e = node.exciter ?: RackExciter()
            fun edit(next: RackExciter) = onEdit { it.copy(exciter = next) }
            var advanced by remember(node.id) { mutableStateOf(false) }
            val led = ExciterLedState.entries.getOrElse((meter?.bandChangesDb?.firstOrNull() ?: 0.0).toInt()) { ExciterLedState.IDLE }
            val ledColor = when (led) {
                ExciterLedState.IDLE -> Color(0xFF9E9E9E)
                ExciterLedState.ACTIVE -> Color(0xFFFFC107)
                ExciterLedState.CLIPPING -> Color(0xFFF44336)
            }
            val presetIndex = RackExciterPresets.presets.indexOfFirst { it.settings == e } + 1
            SettingsGroup {
                SettingsSwitchRow(title = "Bypass", checked = node.bypass, onCheckedChange = { bypass -> onEdit { it.copy(bypass = bypass) } })
                RackModePicker("Preset", listOf("Custom") + RackExciterPresets.presets.map { it.name }, presetIndex) { index ->
                    if (index > 0) edit(RackExciterPresets.presets[index - 1].settings)
                }
                Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(14.dp).background(ledColor, CircleShape))
                    Text("Harmonics LED: ${led.name}", Modifier.padding(start = 10.dp), style = MaterialTheme.typography.labelMedium)
                }
                Text("64-bit double precision · Weiss-style coherent additive exciter (DRY is never attenuated)",
                    Modifier.padding(horizontal = 20.dp, vertical = 6.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            SettingsGroup {
                SegmentedRow("Mode", listOf("Soft", "Hard", "Poly 3", "Poly 5"), e.mode.ordinal) { edit(e.copy(mode = RackExciterMode.entries[it])) }
                AdvancedSlider("Harmonics", e.harmonics * 100, 0.0..100.0, "%") { edit(e.copy(harmonics = it / 100)) }
                AdvancedSlider("Exciter Amount", e.amount * 100, 0.0..100.0, "%") { edit(e.copy(amount = it / 100)) }
                AdvancedSlider("Width", e.width * 100, 0.0..200.0, "%") { edit(e.copy(width = it / 100)) }
                SettingsSwitchRow(title = "Mastering (suppress fundamental)", checked = e.mastering, onCheckedChange = { edit(e.copy(mastering = it)) })
                SettingsSwitchRow(title = "Adaptive", checked = e.adaptive, onCheckedChange = { edit(e.copy(adaptive = it)) })
                SettingsSwitchRow(title = "2nd Harmonic", checked = e.secondEnabled, onCheckedChange = { edit(e.copy(secondEnabled = it)) })
                SettingsSwitchRow(title = "Subtle", checked = e.subtle, onCheckedChange = { edit(e.copy(subtle = it)) })
                SettingsSwitchRow(title = "Monitor (WET only)", checked = e.monitor, onCheckedChange = { edit(e.copy(monitor = it)) })
            }
            SettingsGroup {
                Text("Pre / Post Bands", Modifier.padding(start = 20.dp, top = 10.dp), style = MaterialTheme.typography.titleSmall)
                val latest by rememberUpdatedState(e)
                val applyEdit by rememberUpdatedState(onEdit)
                var activeHandle by remember(node.id) { mutableIntStateOf(-1) }
                Canvas(Modifier.fillMaxWidth().height(130.dp).padding(horizontal = 20.dp, vertical = 8.dp).pointerInput(node.id) {
                    fun frequencyAt(x: Float): Double = 20.0 * Math.pow(1000.0, (x / size.width.toFloat()).toDouble().coerceIn(0.0, 1.0))
                    detectDragGestures(
                        onDragStart = { offset ->
                            val frequency = frequencyAt(offset.x)
                            val s = latest
                            val values = doubleArrayOf(s.preHighPassHz, s.preLowPassHz, s.postHighPassHz, s.postLowPassHz)
                            var best = 0
                            var distance = kotlin.math.abs(values[0] - frequency)
                            for (index in 1..3) {
                                val d = kotlin.math.abs(values[index] - frequency)
                                if (d < distance) { distance = d; best = index }
                            }
                            activeHandle = best
                        },
                        onDrag = { change, _ ->
                            change.consume()
                            val index = activeHandle
                            if (index in 0..3) {
                                val frequency = frequencyAt(change.position.x)
                                applyEdit { node -> node.copy(exciter = editExciterBand(node.exciter ?: RackExciter(), index, frequency)) }
                            }
                        },
                        onDragEnd = { activeHandle = -1 },
                        onDragCancel = { activeHandle = -1 },
                    )
                }) {
                    val grid = MaterialTheme.colorScheme.outlineVariant
                    val primary = MaterialTheme.colorScheme.primary
                    val tertiary = MaterialTheme.colorScheme.tertiary
                    fun xOf(hz: Double): Float = (kotlin.math.ln(hz.coerceIn(20.0, 20000.0) / 20.0) / kotlin.math.ln(1000.0)).toFloat().coerceIn(0f, 1f) * size.width
                    for (hz in listOf(20.0, 100.0, 1000.0, 10000.0, 20000.0)) {
                        val x = xOf(hz)
                        drawLine(grid, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
                    }
                    val preLeft = xOf(e.preHighPassHz)
                    val preRight = xOf(e.preLowPassHz)
                    val postLeft = xOf(e.postHighPassHz)
                    val postRight = xOf(e.postLowPassHz)
                    drawRect(primary.copy(alpha = .28f), Offset(preLeft, size.height * .16f), Size((preRight - preLeft).coerceAtLeast(1f), size.height * .26f))
                    drawRect(tertiary.copy(alpha = .28f), Offset(postLeft, size.height * .58f), Size((postRight - postLeft).coerceAtLeast(1f), size.height * .26f))
                    drawLine(primary, Offset(preLeft, size.height * .10f), Offset(preLeft, size.height * .48f), 2.dp.toPx())
                    drawLine(primary, Offset(preRight, size.height * .10f), Offset(preRight, size.height * .48f), 2.dp.toPx())
                    drawLine(tertiary, Offset(postLeft, size.height * .52f), Offset(postLeft, size.height * .90f), 2.dp.toPx())
                    drawLine(tertiary, Offset(postRight, size.height * .52f), Offset(postRight, size.height * .90f), 2.dp.toPx())
                    for (hz in listOf(e.preHighPassHz, e.preLowPassHz)) drawCircle(primary, 6.dp.toPx(), Offset(xOf(hz), size.height * .29f))
                    for (hz in listOf(e.postHighPassHz, e.postLowPassHz)) drawCircle(tertiary, 6.dp.toPx(), Offset(xOf(hz), size.height * .71f))
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ExciterFrequencyField("Pre HP Hz", e.preHighPassHz, Modifier.weight(1f)) { hz -> edit(editExciterBand(e, 0, hz)) }
                    ExciterFrequencyField("Pre LP Hz", e.preLowPassHz, Modifier.weight(1f)) { hz -> edit(editExciterBand(e, 1, hz)) }
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ExciterFrequencyField("Post HP Hz", e.postHighPassHz, Modifier.weight(1f)) { hz -> edit(editExciterBand(e, 2, hz)) }
                    ExciterFrequencyField("Post LP Hz", e.postLowPassHz, Modifier.weight(1f)) { hz -> edit(editExciterBand(e, 3, hz)) }
                }
                Text("Drag the handles or type exact frequencies. Pre filters what is excited; Post filters which harmonics pass.",
                    Modifier.padding(horizontal = 20.dp, vertical = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            SettingsGroup {
                SettingsNavRow(Icons.Filled.Settings, "Advanced", if (advanced) "Hide slope, phase, stereo and harmonic level" else "Filter slope, Linear Phase, M/S, ganged, 2nd level, Subtle Gain") { advanced = !advanced }
                if (advanced) {
                    SegmentedRow("Filter Slope", listOf("Gentle (12 dB/oct)", "Steep (24 dB/oct)"), e.slope.ordinal) { edit(e.copy(slope = RackExciterSlope.entries[it])) }
                    SettingsSwitchRow(title = "Linear Phase", checked = e.phase == RackExciterPhase.LINEAR, onCheckedChange = { edit(e.copy(phase = if (it) RackExciterPhase.LINEAR else RackExciterPhase.MINIMUM)) })
                    SegmentedRow("Stereo Mode", listOf("L/R", "M/S"), e.stereoMode.ordinal) { edit(e.copy(stereoMode = RackExciterStereo.entries[it])) }
                    SettingsSwitchRow(title = "Ganged", checked = e.ganged, onCheckedChange = { edit(e.copy(ganged = it)) })
                    if (!e.ganged) SegmentedRow("Channel", listOf("Ch 1", "Ch 2"), e.channel.ordinal) { edit(e.copy(channel = RackExciterChannel.entries[it])) }
                    if (e.secondEnabled) AdvancedSlider("2nd Harmonic Level", e.secondLevel * 100, 0.0..100.0, "%") { edit(e.copy(secondLevel = it / 100)) }
                    if (e.subtle) SegmentedRow("Subtle Gain", listOf("-12 dB", "-24 dB"), if (e.subtleGainDb == -24.0) 1 else 0) { edit(e.copy(subtleGainDb = if (it == 0) -12.0 else -24.0)) }
                }
            }
        }
        RackNodeKind.BASS_XLIFT -> {
            val b = node.bassX ?: RackBassXLift()
            fun edit(next: RackBassXLift) = onEdit { it.copy(bassX = next) }
            fun rounded(value: Double, step: Double) = kotlin.math.round(value / step) * step
            val presetIndex = RackBassXPresets.presets.indexOfFirst { it.settings == b.copy(inputDb = 0.0) } + 1
            val clip = (meter?.peak ?: 0.0) >= 0.999999
            SettingsGroup {
                SettingsSwitchRow(title = "Bypass", checked = node.bypass, onCheckedChange = { bypass -> onEdit { it.copy(bypass = bypass) } })
                RackModePicker("Preset", listOf("Custom") + RackBassXPresets.presets.map { it.name }, presetIndex) { index ->
                    if (index > 0) edit(RackBassXPresets.presets[index - 1].applyTo(b))
                }
                Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(14.dp).background(if (clip) Color(0xFFF44336) else Color(0xFF9E9E9E), CircleShape))
                    Text(if (clip) "Output clipping" else "Output level OK", Modifier.padding(start = 10.dp), style = MaterialTheme.typography.labelMedium)
                }
                Text("64-bit double precision · Flatwater BassX Lift style psychoacoustic bass enhancer (MaxxBass-style harmonics below Frequency)",
                    Modifier.padding(horizontal = 20.dp, vertical = 6.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            SettingsGroup {
                SegmentedRow("Monitor", listOf("Audio", "Harmonics", "Original Bass"), b.monitor.ordinal) { edit(b.copy(monitor = RackBassXMonitor.entries[it])) }
                AdvancedSlider("Frequency", b.frequencyHz, 32.0..256.0, "Hz") { edit(b.copy(frequencyHz = rounded(it, 1.0).coerceIn(32.0, 256.0))) }
                AdvancedSlider("Ratio", b.ratio, 1.0..4.0, ":1") { edit(b.copy(ratio = rounded(it, 0.01).coerceIn(1.0, 4.0))) }
                AdvancedSlider("Response", b.responseMs, 10.0..30.0, "ms") { edit(b.copy(responseMs = rounded(it, 0.1).coerceIn(10.0, 30.0))) }
                AdvancedSlider("Decay", b.decayDb, -24.0..-9.0, "dB") { edit(b.copy(decayDb = rounded(it, 0.1).coerceIn(-24.0, -9.0))) }
                SegmentedRow("High Pass", listOf("6 dB/oct", "12 dB/oct", "24 dB/oct"), b.highPass.ordinal) { edit(b.copy(highPass = RackBassXHighPass.entries[it])) }
            }
            SettingsGroup {
                Text("Mix", Modifier.padding(start = 20.dp, top = 10.dp), style = MaterialTheme.typography.titleSmall)
                AdvancedSlider("Input", b.inputDb, -100.0..0.0, "dB") { edit(b.copy(inputDb = rounded(it, 0.1).coerceIn(-100.0, 0.0))) }
                AdvancedSlider("Original Bass", b.originalBassDb, -100.0..12.0, "dB") { edit(b.copy(originalBassDb = rounded(it, 0.1).coerceIn(-100.0, 12.0))) }
                AdvancedSlider("Harmonics", b.harmonicsDb, -100.0..12.0, "dB") { edit(b.copy(harmonicsDb = rounded(it, 0.1).coerceIn(-100.0, 12.0))) }
                if (b.monitor == RackBassXMonitor.AUDIO && b.harmonicsDb <= -99.0) Text("Harmonics is at -100 dB, so no bass is generated and Frequency, Ratio, Response, Decay and High Pass do nothing. Raise the Harmonics fader to make bass.",
                    Modifier.padding(horizontal = 20.dp, vertical = 6.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                BassXBandGraph(b, Modifier.fillMaxWidth().height(140.dp).padding(horizontal = 20.dp, vertical = 8.dp))
                Text("Original bass (blue) and generated harmonics (orange). Below Frequency the bass gets harmonics for small speakers; above it the signal passes unaltered.",
                    Modifier.padding(horizontal = 20.dp, vertical = 6.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        RackNodeKind.SATURATION -> SettingsGroup {
            SegmentedRow(appString(R.string.text_oversampling_75358a), listOf(appString(R.string.text_off_e3de5a), "2×", "4×", "8×"), listOf(1, 2, 4, 8).indexOf(node.oversampling ?: 1)) { value ->
                onEdit { it.copy(oversampling = listOf(1, 2, 4, 8)[value]) }
            }
        }
        else -> Unit
    }
}

private fun editExciterBand(settings: RackExciter, handle: Int, hz: Double): RackExciter {
    val frequency = hz.coerceIn(20.0, 20000.0)
    return when (handle) {
        0 -> settings.copy(preHighPassHz = frequency.coerceAtMost(settings.preLowPassHz - 1.0).coerceAtLeast(20.0))
        1 -> settings.copy(preLowPassHz = frequency.coerceAtLeast(settings.preHighPassHz + 1.0).coerceAtMost(20000.0))
        2 -> settings.copy(postHighPassHz = frequency.coerceAtMost(settings.postLowPassHz - 1.0).coerceAtLeast(20.0))
        else -> settings.copy(postLowPassHz = frequency.coerceAtLeast(settings.postHighPassHz + 1.0).coerceAtMost(20000.0))
    }
}

@Composable
private fun ExciterFrequencyField(label: String, value: Double, modifier: Modifier = Modifier, onValue: (Double) -> Unit) {
    var text by remember(value) { mutableStateOf(kotlin.math.round(value).toInt().toString()) }
    OutlinedTextField(text, { input ->
        val filtered = input.filter { it.isDigit() || it == '.' }.take(8)
        text = filtered
        val parsed = filtered.toDoubleOrNull()
        if (parsed != null && parsed in 20.0..20000.0) onValue(parsed)
    }, label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) }, singleLine = true,
        modifier = modifier, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
}

@Composable
private fun BassXBandGraph(settings: RackBassXLift, modifier: Modifier = Modifier) {
    val blue = Color(0xFF2196F3)
    val orange = Color(0xFFFF9800)
    val grid = MaterialTheme.colorScheme.outlineVariant
    Canvas(modifier) {
        val width = size.width
        val height = size.height
        fun yOf(db: Double): Float = (height * ((12.0 - db) / 36.0)).toFloat().coerceIn(0f, height)
        for (db in listOf(12.0, 0.0, -12.0, -24.0)) drawLine(grid, Offset(0f, yOf(db)), Offset(width, yOf(db)), 1.dp.toPx())
        for (hz in listOf(32.0, 64.0, 128.0, 256.0)) {
            val x = (kotlin.math.ln(hz / 16.0) / kotlin.math.ln(32.0)).toFloat() * width
            drawLine(grid, Offset(x, 0f), Offset(x, height), 1.dp.toPx())
        }
        val f = settings.frequencyHz.coerceIn(32.0, 256.0)
        val dec = settings.decayDb
        val fu = f * kotlin.math.exp(1.72 + 0.031 * (dec + 15.0))
        fun buildCurve(sample: (Double) -> Double?): Path? {
            var path: Path? = null
            var x = 0f
            while (x <= width) {
                val hz = 16.0 * Math.pow(2.0, 5.0 * x / width)
                val db = sample(hz)
                if (db != null) {
                    val p = path ?: Path().also { path = it; it.moveTo(x, yOf(db)) }
                    p.lineTo(x, yOf(db))
                }
                x += 2f
            }
            return path
        }
        buildCurve { hz -> if (settings.originalBassDb <= -99.0) null else
            settings.originalBassDb - 10.0 * kotlin.math.log10(1.0 + Math.pow(hz / f, 6.0)) }?.let { drawPath(it, blue, style = Stroke(2.dp.toPx())) }
        buildCurve { hz ->
            if (settings.harmonicsDb <= -99.0) null else {
                var db = settings.harmonicsDb
                db -= when (settings.highPass) {
                    RackBassXHighPass.SIX -> 10.0 * kotlin.math.log10(1.0 + Math.pow(20.0 / hz, 4.0))
                    RackBassXHighPass.TWELVE -> 10.0 * kotlin.math.log10(1.0 + Math.pow(f / hz, 4.0))
                    RackBassXHighPass.TWENTY_FOUR -> 10.0 * kotlin.math.log10(1.0 + Math.pow(f / hz, 6.0))
                }
                db - 10.0 * kotlin.math.log10(1.0 + Math.pow(hz / fu, 4.7))
            }
        }?.let { drawPath(it, orange, style = Stroke(2.dp.toPx())) }
    }
}

@Composable
private fun DynamicGainMeter(change: Double?, title: String) {
    Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
        Text(if (change == null) appString(R.string.text_no_active_audio_3c1032, (title)) else appString(R.string.text_1f_db_22efd4, (title)).format(change), style = MaterialTheme.typography.labelMedium)
        if (change != null) LinearProgressIndicator(progress = { (kotlin.math.abs(change) / 24).toFloat().coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
    }
}

@Composable
private fun DynamicResponse(node: ProcessingRackNode, gain: Double, rate: Int) {
    val settings = node.dynamic ?: RackDynamicEq()
    val values = remember(settings.frequencyHz, settings.q, gain, rate, node.wet, node.bypass) {
        EqResponseCalculator.calculateNode(node.copy(kind = RackNodeKind.EQ,
            audio = AudioPrefs(dspParametric = listOf(ParamBand(settings.frequencyHz.toFloat(), gain.toFloat(), settings.q.toFloat())))), rate, 128).magnitudeDb
    }
    val color = MaterialTheme.colorScheme.primary
    val grid = MaterialTheme.colorScheme.outlineVariant
    Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
        Canvas(Modifier.fillMaxWidth().height(100.dp)) {
            val center = size.height * .5f
            drawLine(grid, Offset(0f, center), Offset(size.width, center))
            val path = Path()
            values.forEachIndexed { index, value ->
                val x = index.toFloat() / values.lastIndex * size.width
                val y = center - value.coerceIn(-24.0, 24.0).toFloat() / 24 * center
                if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, color, style = Stroke(2.dp.toPx()))
        }
        Text(appString(R.string.text_20_hz_hz_24_db_filter_only_e3a70a, (minOf(20000, rate / 2))), style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun DynamicsControls(d: RackDynamics, detectorSolo: Boolean, gate: Boolean = false, onChange: (RackDynamics) -> Unit) {
    SegmentedRow(appString(R.string.text_detector_8e9b36), listOf(appString(R.string.text_peak_c83dbb), "RMS"), d.detector.ordinal) { onChange(d.copy(detector = RackDetector.entries[it])) }
    AdvancedSlider(appString(R.string.text_threshold_c51f7b), d.thresholdDb, -80.0..0.0, "dBFS") { onChange(d.copy(thresholdDb = it)) }
    if (!gate) AdvancedSlider(appString(R.string.text_ratio_794f65), d.ratio, 1.0..20.0, ":1") { onChange(d.copy(ratio = it)) }
    AdvancedSlider(appString(R.string.text_attack_1b81f2), d.attackMs, .1..200.0, "ms") { onChange(d.copy(attackMs = it)) }
    AdvancedSlider(appString(R.string.text_release_d41f56), d.releaseMs, 5.0..3000.0, "ms") { onChange(d.copy(releaseMs = it)) }
    if (!gate) AdvancedSlider(appString(R.string.text_knee_116ee8), d.kneeDb, 0.0..24.0, appString(R.string.text_db_e44622)) { onChange(d.copy(kneeDb = it)) }
    if (!gate) AdvancedSlider(appString(R.string.text_maximum_change_cd4bd5), d.rangeDb, 0.0..24.0, appString(R.string.text_db_e44622)) { onChange(d.copy(rangeDb = it)) }
    AdvancedSlider(appString(R.string.text_makeup_21c25b), d.makeupDb, -24.0..12.0, appString(R.string.text_db_e44622)) { onChange(d.copy(makeupDb = it)) }
    SettingsSwitchRow(title = if (detectorSolo) appString(R.string.text_listen_to_detector_ea443f) else appString(R.string.text_solo_band_3fb8b7), checked = d.solo, onCheckedChange = { onChange(d.copy(solo = it)) })
    SettingsSwitchRow(title = appString(R.string.text_mute_0f0973), checked = d.mute, onCheckedChange = { onChange(d.copy(mute = it)) })
    Text(appString(R.string.text_stereo_linked_6e3759), Modifier.padding(horizontal = 20.dp, vertical = 8.dp), style = MaterialTheme.typography.labelSmall)
}

@Composable
private fun RackModePicker(title: String, labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box(Modifier.padding(horizontal = 12.dp)) {
        TextButton(onClick = { expanded = true }) { Text("$title: ${labels[selected]}", maxLines = 1, overflow = TextOverflow.Ellipsis) }
        DropdownMenu(expanded, { expanded = false }) {
            labels.forEachIndexed { index, label -> DropdownMenuItem(text = { Text(label) }, onClick = { expanded = false; onSelect(index) }) }
        }
    }
}

@Composable
private fun AdvancedSlider(title: String, value: Double, range: ClosedFloatingPointRange<Double>, suffix: String, onChange: (Double) -> Unit) =
    SettingsSliderRow(title, "%.1f %s".format(value, suffix), value.toFloat().coerceIn(range.start.toFloat(), range.endInclusive.toFloat()),
        range.start.toFloat()..range.endInclusive.toFloat()) { onChange(it.toDouble()) }

@Composable
internal fun RackRoutingDialog(title: String, available: List<ProcessingRackNode>, initial: List<RackInput>?, onDismiss: () -> Unit,
    onSave: (List<RackInput>?) -> Unit) {
    val serial = remember { listOf(RackInput(available.lastOrNull()?.id ?: RackInput.INPUT)) }
    var inputs by remember { mutableStateOf(initial ?: serial) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(containerColor = com.aurora.music.ui.theme.solidColors().surfaceContainerHigh, onDismissRequest = onDismiss, title = { AudioDialogTitle(title) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            inputs.forEachIndexed { index, edge ->
                var sourceMenu by remember(index) { mutableStateOf(false) }
                var channelMenu by remember(index) { mutableStateOf(false) }
                fun edit(value: RackInput) { inputs = inputs.mapIndexed { i, old -> if (i == index) value else old } }
                Row {
                    Box(Modifier.weight(1f)) {
                        TextButton(onClick = { sourceMenu = true }) { Text(available.firstOrNull { it.id == edge.source }?.name ?: appString(R.string.text_input_b568d4), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        DropdownMenu(sourceMenu, { sourceMenu = false }) {
                            DropdownMenuItem({ Text(appString(R.string.text_input_b568d4)) }, onClick = { edit(edge.copy(source = RackInput.INPUT)); sourceMenu = false })
                            available.forEach { source -> DropdownMenuItem({ Text(source.name) }, onClick = { edit(edge.copy(source = source.id)); sourceMenu = false }) }
                        }
                    }
                    Box {
                        TextButton(onClick = { channelMenu = true }) { Text(edge.channel.label()) }
                        DropdownMenu(channelMenu, { channelMenu = false }) {
                            RackChannel.entries.forEach { channel -> DropdownMenuItem({ Text(channel.label()) }, onClick = { edit(edge.copy(channel = channel)); channelMenu = false }) }
                        }
                    }
                }
                AdvancedSlider(appString(R.string.text_input_gain_39981c, (index + 1)), edge.gainDb, -60.0..12.0, appString(R.string.text_db_e44622)) { edit(edge.copy(gainDb = it)) }
                if (inputs.size > 1) TextButton(onClick = { inputs = inputs.filterIndexed { i, _ -> i != index } }) { Text(appString(R.string.text_remove_input_d3f475)) }
            }
            if (inputs.size < 4) TextButton(onClick = { inputs = inputs + RackInput() }) { Text(appString(R.string.text_add_input_2a21ea)) }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        }
    }, confirmButton = { TextButton(onClick = {
        if (inputs.map { it.source to it.channel }.distinct().size != inputs.size) error = appString(R.string.text_choose_distinct_inputs_00550b)
        // saving what serial routing does anyway must not pin the stages of today
        else onSave(inputs.takeUnless { initial == null && it == serial })
    }) { Text(appString(R.string.text_save_efc007)) } }, dismissButton = {
        Row { TextButton(onClick = { onSave(null) }) { Text(appString(R.string.text_serial_83f8c3)) }; TextButton(onClick = onDismiss) { Text(appString(R.string.text_cancel_77dfd2)) } }
    })
}

private fun RackChannel.label() = when (this) {
    RackChannel.STEREO -> appString(R.string.text_stereo_f4f390); RackChannel.LEFT -> appString(R.string.text_left_8ae1c3); RackChannel.RIGHT -> appString(R.string.text_right_954daa)
    RackChannel.MID -> appString(R.string.text_mid_9a6af7); RackChannel.SIDE -> appString(R.string.text_side_265283); RackChannel.ENCODE_MS -> appString(R.string.text_encode_m_s_3c88d0); RackChannel.DECODE_MS -> appString(R.string.text_decode_m_s_0898c4)
}

@Composable
internal fun RackImpulsePicker(node: ProcessingRackNode, library: List<ImpulseLibraryEntry>, onEdit: ((ProcessingRackNode) -> ProcessingRackNode) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Box(Modifier.padding(horizontal = 12.dp)) {
        TextButton(onClick = { menu = true }) { Text(library.firstOrNull { it.id == node.impulseId }?.name ?: if (node.impulseId == null) appString(R.string.text_use_standard_impulse_289fd1) else appString(R.string.text_missing_impulse_7f47dc), maxLines = 1, overflow = TextOverflow.Ellipsis) }
        DropdownMenu(menu, { menu = false }) {
            DropdownMenuItem({ Text(appString(R.string.text_use_standard_impulse_289fd1)) }, onClick = { onEdit { it.copy(impulseId = null) }; menu = false })
            library.forEach { entry -> DropdownMenuItem({ Text(entry.name + if (entry.prepared != null) appString(R.string.text_prepared_19d34e) else appString(R.string.text_source_ddb023)) }, onClick = { onEdit { it.copy(impulseId = entry.id) }; menu = false }) }
        }
    }
}
