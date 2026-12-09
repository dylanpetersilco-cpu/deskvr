package com.deskvr.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.deskvr.core.config.CameraLens
import com.deskvr.core.config.DeskVrSettings
import com.deskvr.core.config.HandLook
import com.deskvr.core.screens.AspectPreset
import com.deskvr.core.screens.ResizeMode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
fun SettingsScreen(
    repo: SettingsRepository,
    deviceModel: String,
    onStartVr: () -> Unit,
    onCalibrate: () -> Unit,
    onOpenDebug: () -> Unit,
    onOpenGallery: () -> Unit,
    onSelfTest: () -> Unit,
    onPair: () -> Unit,
) {
    var s by remember { mutableStateOf<DeskVrSettings?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { s = repo.settings.first() }
    val cur = s ?: run {
        VoidBackground { Text("Loading…", Modifier.padding(24.dp)) }
        return
    }
    fun update(n: DeskVrSettings) { s = n; scope.launch { repo.save(n) } }
    val g = cur.gestures

    VoidBackground {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text("DeskVR", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text("Phone: $deviceModel", style = MaterialTheme.typography.bodySmall)
            Button(onClick = { scope.launch { repo.save(cur); onStartVr() } }, modifier = Modifier.fillMaxWidth().height(64.dp), shape = CircleShape) {
                Text("Start VR", style = MaterialTheme.typography.titleLarge)
            }
            OutlinedButton(onClick = onSelfTest, modifier = Modifier.fillMaxWidth(), shape = CircleShape) { Text("Check my setup") }
            Text("Put the phone in the headset after tapping Start. Recenter: hold an open palm toward the camera for 1.5 s, or press volume-down.",
                style = MaterialTheme.typography.bodySmall)

            GlassSection("Lenses and display") {
                SliderRow("IPD (eye distance)", cur.ipdMm, 50f..80f, "%.1f mm") { update(cur.copy(ipdMm = it)) }
                SliderRow("Field of view per eye", cur.fovDeg, 60f..120f, "%.0f°") { update(cur.copy(fovDeg = it)) }
                SliderRow("Lens distortion k1", cur.k1, -0.5f..1.5f, "%.3f") { update(cur.copy(k1 = it)) }
                SliderRow("Lens distortion k2", cur.k2, -0.5f..1.5f, "%.3f") { update(cur.copy(k2 = it)) }
                SliderRow("Render scale", cur.renderScale, 0.6f..1.0f, "%.2f") { update(cur.copy(renderScale = it)) }
                ChoiceRow("Refresh rate", listOf("120 Hz" to 120, "60 Hz" to 60), cur.refreshHz) { update(cur.copy(refreshHz = it)) }
            }
            GlassSection("Passthrough camera") {
                SwitchRow("Show camera passthrough (otherwise dark void)", cur.passthroughEnabled) { update(cur.copy(passthroughEnabled = it)) }
                SliderRow("Zoom", cur.passthroughZoom, 0.5f..3f, "%.2fx") { update(cur.copy(passthroughZoom = it)) }
                SliderRow("Offset X", cur.passthroughOffsetX, -0.5f..0.5f, "%.2f") { update(cur.copy(passthroughOffsetX = it)) }
                SliderRow("Offset Y", cur.passthroughOffsetY, -0.5f..0.5f, "%.2f") { update(cur.copy(passthroughOffsetY = it)) }
                SliderRow("Opacity", cur.passthroughOpacity, 0f..1f, "%.2f") { update(cur.copy(passthroughOpacity = it)) }
                ChoiceRow("Camera", listOf("Main wide" to CameraLens.MAIN_WIDE, "Ultrawide" to CameraLens.ULTRAWIDE), cur.cameraLens) {
                    update(cur.copy(cameraLens = it))
                }
            }
            GlassSection("Screens") {
                SliderRow("Default size (diagonal)", cur.defaultDiagonalIn, 10f..57f, "%.0f in") { update(cur.copy(defaultDiagonalIn = it)) }
                ChoiceRow("Default aspect", AspectPreset.entries.filter { it.ratio != null }.map { it.label to it }, cur.defaultAspect) {
                    update(cur.copy(defaultAspect = it))
                }
                SliderRow("Default distance", cur.defaultDistanceM, 0.5f..4f, "%.2f m") { update(cur.copy(defaultDistanceM = it)) }
                ChoiceRow("When resizing", listOf("Reflow (more content)" to ResizeMode.REFLOW, "Zoom" to ResizeMode.ZOOM), cur.resizeMode) {
                    update(cur.copy(resizeMode = it))
                }
            }
            GlassSection("PC companion") {
                Button(onClick = onPair, shape = CircleShape, modifier = Modifier.fillMaxWidth()) { Text("Pair with PC (scan QR code)") }
                Text("Or type what DeskVR-PC shows:", style = MaterialTheme.typography.bodyMedium)
                TextRow("PC address (e.g. 192.168.1.20)", cur.pcHost) { update(cur.copy(pcHost = it)) }
                TextRow("Port", cur.pcPort.toString(), number = true) { v -> v.toIntOrNull()?.let { update(cur.copy(pcPort = it)) } }
                TextRow("Pairing code", cur.pcToken) { update(cur.copy(pcToken = it)) }
            }
            GlassSection("Hands") {
                Text("Make a fist over a window to grab it. Pinch to click, scroll and type. No pointer needed.",
                    style = MaterialTheme.typography.bodySmall)
                ChoiceRow("Hand look", listOf("Real hands" to HandLook.REAL, "Virtual hands" to HandLook.VIRTUAL, "Both" to HandLook.BOTH, "Off" to HandLook.OFF), cur.handLook) {
                    update(cur.copy(handLook = it))
                }
                SliderRow("Grab sensitivity (higher = a looser fist grabs)", g.fistCurlBelow, 0.8f..1.25f, "%.2f") {
                    update(cur.copy(gestures = g.copy(fistCurlBelow = it, fistReleaseAbove = it + 0.3f)))
                }
                SliderRow("Pinch sensitivity (higher = fingers can be further apart)", g.pinchCloseRatio, 0.15f..0.4f, "%.2f") {
                    update(cur.copy(gestures = g.copy(pinchCloseRatio = it, pinchOpenRatio = maxOf(g.pinchOpenRatio, it + 0.12f))))
                }
                SliderRow("Click time limit", g.clickMaxMs.toFloat(), 150f..600f, "%.0f ms") {
                    update(cur.copy(gestures = g.copy(clickMaxMs = it.toLong(), longPressMs = maxOf(g.longPressMs, it.toLong() + 150))))
                }
                SwitchRow("Glow and lift windows when your hand is over them", cur.hoverGlow) { update(cur.copy(hoverGlow = it)) }
                SwitchRow("Vibrate on grab, release and clicks", cur.haptics) { update(cur.copy(haptics = it)) }
                SliderRow("Real-hand edge softness", cur.handMaskSoftness, 0f..1f, "%.2f") { update(cur.copy(handMaskSoftness = it)) }
                SliderRow("Real-hand outline size", cur.handMaskSize, 0.6f..1.6f, "%.2fx") { update(cur.copy(handMaskSize = it)) }
                SliderRow("Reach: hand at your chest", g.reachNearM * 100f, 12f..45f, "%.0f cm") { update(cur.copy(gestures = g.copy(reachNearM = it / 100f))) }
                SliderRow("Reach: arm stretched", g.reachFarM * 100f, 30f..90f, "%.0f cm") { update(cur.copy(gestures = g.copy(reachFarM = it / 100f))) }
                SliderRow("Depth smoothing (lower = steadier push/pull)", g.depthMinCutoff, 0.1f..3f, "%.2f Hz") { update(cur.copy(gestures = g.copy(depthMinCutoff = it))) }
                SliderRow("Held-window smoothing", g.grabSmoothing, 0f..1f, "%.2f") { update(cur.copy(gestures = g.copy(grabSmoothing = it))) }
                OutlinedButton(onClick = { scope.launch { repo.save(cur); onCalibrate() } }, shape = CircleShape, modifier = Modifier.fillMaxWidth()) {
                    Text(if (cur.reachCalibrated) "Calibrate reach again (15 s, in the headset)" else "Calibrate reach (15 s, in the headset)")
                }
                SwitchRow("Advanced: show pointer (debug dot where touches land)", cur.debugShowPointer) { update(cur.copy(debugShowPointer = it)) }
            }
            GlassSection("Hand tracking (advanced)") {
                SliderRow("Hand tracking rate", cur.handTrackingFps.toFloat(), 10f..60f, "%.0f fps") { update(cur.copy(handTrackingFps = it.toInt())) }
                SliderRow("Pinch open above", g.pinchOpenRatio, 0.2f..0.7f, "%.2f") { update(cur.copy(gestures = g.copy(pinchOpenRatio = it))) }
                SliderRow("Finger extended ratio", g.fingerExtendRatio, 1.0f..1.4f, "%.2f") { update(cur.copy(gestures = g.copy(fingerExtendRatio = it))) }
                SliderRow("Thumb extended (x palm width)", g.thumbExtendPalmRatio, 0.3f..1.0f, "%.2f") { update(cur.copy(gestures = g.copy(thumbExtendPalmRatio = it))) }
                SliderRow("Web pose hold", g.webPoseHoldMs.toFloat(), 100f..800f, "%.0f ms") { update(cur.copy(gestures = g.copy(webPoseHoldMs = it.toLong()))) }
                SliderRow("Web pose drop", g.webPoseDropMs.toFloat(), 50f..500f, "%.0f ms") { update(cur.copy(gestures = g.copy(webPoseDropMs = it.toLong()))) }
                SliderRow("Web pose re-arm", g.webPoseRearmMs.toFloat(), 100f..1500f, "%.0f ms") { update(cur.copy(gestures = g.copy(webPoseRearmMs = it.toLong()))) }
                SliderRow("Smoothing (min cutoff)", g.oneEuroMinCutoff, 0.2f..5f, "%.2f Hz") { update(cur.copy(gestures = g.copy(oneEuroMinCutoff = it))) }
                SliderRow("Smoothing (speed beta)", g.oneEuroBeta, 0f..0.2f, "%.3f") { update(cur.copy(gestures = g.copy(oneEuroBeta = it))) }
                SliderRow("Your palm width", g.palmWidthMeters * 100f, 6f..11f, "%.1f cm") { update(cur.copy(gestures = g.copy(palmWidthMeters = it / 100f))) }
                SliderRow("Camera position offset (sideways)", cur.cameraOffsetX, -0.08f..0.08f, "%.3f m") { update(cur.copy(cameraOffsetX = it)) }
                SliderRow("Camera position offset (up)", cur.cameraOffsetY, -0.08f..0.08f, "%.3f m") { update(cur.copy(cameraOffsetY = it)) }
            }
            GlassSection("Comfort and accessibility") {
                SliderRow("UI size", cur.uiScale * 100f, 80f..140f, "%.0f%%") { update(cur.copy(uiScale = it / 100f)) }
                SwitchRow("Reduce motion (fades instead of zooms and bounces)", cur.reduceMotion) { update(cur.copy(reduceMotion = it)) }
                SwitchRow("High contrast (more solid panels, outlines, brighter text)", cur.highContrast) { update(cur.copy(highContrast = it)) }
                SwitchRow("Frosted glass blur (turns off by itself in low-power mode)", cur.glassBlur) { update(cur.copy(glassBlur = it)) }
                SliderRow("UI sound volume", cur.uiSoundVolume * 100f, 0f..100f, "%.0f%%") { update(cur.copy(uiSoundVolume = it / 100f)) }
            }
            GlassSection("Performance") {
                SwitchRow("Performance HUD", cur.perfHud) { update(cur.copy(perfHud = it)) }
                SwitchRow("Low-power mode (15 fps hands, 0.7 render scale, 60 Hz, lower content resolution)", cur.lowPowerMode) {
                    update(cur.copy(lowPowerMode = it))
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = onOpenDebug, shape = CircleShape) { Text("Debug view") }
                OutlinedButton(onClick = onOpenGallery, shape = CircleShape) { Text("UI gallery") }
                OutlinedButton(shape = CircleShape, onClick = { update(DeskVrSettings().copy(pcHost = cur.pcHost, pcPort = cur.pcPort, pcToken = cur.pcToken)) }) {
                    Text("Reset to defaults")
                }
            }
            Text("Privacy: camera frames are processed on the phone only. Nothing is saved or sent. No analytics.",
                style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(40.dp))
        }
    }
}

@Composable
private fun SliderRow(label: String, value: Float, range: ClosedFloatingPointRange<Float>, fmt: String, onChange: (Float) -> Unit) {
    Column {
        Text("$label: ${String.format(Locale.US, fmt, value)}", style = MaterialTheme.typography.bodyMedium)
        Slider(value = value.coerceIn(range.start, range.endInclusive), onValueChange = onChange, valueRange = range)
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.width(8.dp))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun <T> ChoiceRow(label: String, options: List<Pair<String, T>>, selected: T, onSelect: (T) -> Unit) {
    Column {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { (name, v) -> FilterChip(selected = v == selected, onClick = { onSelect(v) }, label = { Text(name) }) }
        }
    }
}

@Composable
private fun TextRow(label: String, value: String, number: Boolean = false, onChange: (String) -> Unit) {
    var text by remember(value) { mutableStateOf(value) }
    OutlinedTextField(
        value = text,
        onValueChange = { text = it; onChange(it) },
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = if (number) KeyboardOptions(keyboardType = KeyboardType.Number) else KeyboardOptions.Default,
        modifier = Modifier.fillMaxWidth(),
    )
}
