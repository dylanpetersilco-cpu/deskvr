package com.deskvr.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.deskvr.core.config.CameraLens
import com.deskvr.core.config.DeskVrSettings
import com.deskvr.core.config.HandCompute
import com.deskvr.core.config.HandLook
import com.deskvr.core.config.PcConnection
import com.deskvr.core.config.PcVideoMode
import com.deskvr.core.config.StartMode
import com.deskvr.core.dex.Dex
import com.deskvr.core.dex.DexDesktopSize
import com.deskvr.core.dex.DexSetup
import com.deskvr.core.dex.DexSetupState
import com.deskvr.dex.DexBridge
import com.deskvr.core.screens.AspectPreset
import com.deskvr.core.screens.ResizeMode
import com.deskvr.net.FoundPc
import com.deskvr.core.net.CertPin
import com.deskvr.net.PcApi
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SettingsScreen(
    repo: SettingsRepository,
    deviceModel: String,
    /** Start the headset view, on the Windows PC (the main mode) or in phone-only DeX mode. */
    onStartVr: (StartMode) -> Unit,
    onCalibrate: () -> Unit,
    onOpenDebug: () -> Unit,
    onOpenGallery: () -> Unit,
    onSelfTest: () -> Unit,
    onPair: () -> Unit,
) {
    var s by remember { mutableStateOf<DeskVrSettings?>(null) }
    val scope = rememberCoroutineScope()
    // Our own saves still on their way, and the last one: their echo must not overwrite what is being typed.
    val pendingSaves = remember { java.util.concurrent.atomic.AtomicInteger(0) }
    val lastSaved = remember { arrayOfNulls<DeskVrSettings>(1) }
    // Follows every change made elsewhere. This screen stays alive behind the headset view, and used to keep
    // the settings it read once: the next Start or slider then put back everything changed inside VR (lens
    // shape, environment, the PC's learned key...).
    LaunchedEffect(Unit) {
        repo.settings.collect { if (pendingSaves.get() == 0 && it != lastSaved[0]) { s = it; lastSaved[0] = null } }
    }
    val cur = s ?: run {
        VoidBackground { Text("Loading…", Modifier.padding(24.dp)) }
        return
    }
    fun update(n: DeskVrSettings) {
        s = n
        lastSaved[0] = n.clamped()
        pendingSaves.incrementAndGet()
        scope.launch { try { repo.save(n) } finally { pendingSaves.decrementAndGet() } }
    }
    val g = cur.gestures

    VoidBackground {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text("DeskVR", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text("Phone: $deviceModel", style = MaterialTheme.typography.bodySmall)
            // The choice before starting: the laptop/PC (the computer, streamed in) or Samsung DeX mode
            // (phone alone: Android apps on a desktop in the headset). The last one used is highlighted.
            Text("Start with:", style = MaterialTheme.typography.titleMedium)
            val pcFirst = cur.startMode == StartMode.PC
            val startPc = { scope.launch { val n = cur.copy(startMode = StartMode.PC); update(n); repo.save(n); onStartVr(StartMode.PC) }; Unit }
            val startDex = { scope.launch { val n = cur.copy(startMode = StartMode.DEX); update(n); repo.save(n); onStartVr(StartMode.DEX) }; Unit }
            if (pcFirst) Button(onClick = startPc, modifier = Modifier.fillMaxWidth().height(64.dp), shape = CircleShape) {
                Text("My laptop / PC", style = MaterialTheme.typography.titleLarge)
            } else OutlinedButton(onClick = startPc, modifier = Modifier.fillMaxWidth().height(64.dp), shape = CircleShape) {
                Text("My laptop / PC", style = MaterialTheme.typography.titleLarge)
            }
            if (!pcFirst) Button(onClick = startDex, modifier = Modifier.fillMaxWidth().height(64.dp), shape = CircleShape) {
                Text("Samsung DeX mode (phone only)", style = MaterialTheme.typography.titleLarge)
            } else OutlinedButton(onClick = startDex, modifier = Modifier.fillMaxWidth().height(64.dp), shape = CircleShape) {
                Text("Samsung DeX mode (phone only)", style = MaterialTheme.typography.titleLarge)
            }
            Text("Laptop / PC: your Windows screens in the headset. DeX mode: no PC needed; your phone's Android apps on a desktop in the headset.",
                style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = onSelfTest, modifier = Modifier.fillMaxWidth(), shape = CircleShape) { Text("Check my setup") }
            Text("Put the phone in the headset after tapping Start. Recenter: hold an open palm toward the camera for 1.5 s, or press volume-down.",
                style = MaterialTheme.typography.bodySmall)

            GlassSection("Lenses and display") {
                // (No "buttons up / down" choice any more: the phone's gravity sensor picks the upright landscape.)
                SliderRow("View size (how much of each lens the picture fills)", cur.viewSize * 100f, 50f..100f, "%.0f%%") {
                    update(cur.copy(viewSize = it / 100f))
                }
                SliderRow("IPD (eye distance)", cur.ipdMm, 50f..80f, "%.1f mm") { update(cur.copy(ipdMm = it)) }
                SliderRow("Field of view per eye", cur.fovDeg, 60f..120f, "%.0f°") { update(cur.copy(fovDeg = it)) }
                SliderRow("Lens distortion k1", cur.k1, -0.5f..1.5f, "%.3f") { update(cur.copy(k1 = it)) }
                SliderRow("Lens distortion k2", cur.k2, -0.5f..1.5f, "%.3f") { update(cur.copy(k2 = it)) }
                SliderRow("Render scale (above 1 = sharper, auto-lowered if the phone slows or heats up)", cur.renderScale, 0.6f..2.0f, "%.2f") { update(cur.copy(renderScale = it)) }
                SwitchRow("Sharp camera view (1920 x 1440 instead of 1280 x 960)", cur.passthroughHighRes) { update(cur.copy(passthroughHighRes = it)) }
                ChoiceRow("Refresh rate", listOf("120 Hz" to 120, "60 Hz" to 60), cur.refreshHz) { update(cur.copy(refreshHz = it)) }
            }
            GlassSection("Passthrough camera") {
                SwitchRow("Show camera passthrough (otherwise dark void)", cur.passthroughEnabled) { update(cur.copy(passthroughEnabled = it)) }
                SliderRow("Zoom", cur.passthroughZoom, 0.5f..3f, "%.2fx") { update(cur.copy(passthroughZoom = it)) }
                // Normally not needed: the camera follows the "buttons" choice above. Only for an odd case.
                ChoiceRow("Turn the camera picture (only if it still looks turned)", listOf("0°" to 0, "90°" to 90, "180°" to 180, "270°" to 270), cur.cameraTurnDeg) {
                    update(cur.copy(cameraTurnDeg = it))
                }
                SwitchRow("Mirror the camera picture (left-right)", cur.cameraMirror) { update(cur.copy(cameraMirror = it)) }
                SliderRow("Offset X", cur.passthroughOffsetX, -0.5f..0.5f, "%.2f") { update(cur.copy(passthroughOffsetX = it)) }
                SliderRow("Offset Y", cur.passthroughOffsetY, -0.5f..0.5f, "%.2f") { update(cur.copy(passthroughOffsetY = it)) }
                SliderRow("Opacity", cur.passthroughOpacity, 0f..1f, "%.2f") { update(cur.copy(passthroughOpacity = it)) }
                ChoiceRow("Camera", listOf("Main wide" to CameraLens.MAIN_WIDE, "Ultrawide" to CameraLens.ULTRAWIDE), cur.cameraLens) {
                    update(cur.copy(cameraLens = it))
                }
                // ARCore then owns the camera: passthrough and hands use its picture, and it always uses the main camera.
                SwitchRow("Position tracking (lean and move, uses ARCore; main camera only)", cur.positionTracking) {
                    update(cur.copy(positionTracking = it))
                }
                // Environments (dock > Environment): a double-tap on the goggles fades your real room in and out.
                SwitchRow("Double-tap the goggles to see your room (in an environment)", cur.doubleTapRoom) {
                    update(cur.copy(doubleTapRoom = it))
                }
                // Your room, rebuilt (RR1): a neon outline of your real desk, walls and chair inside the places.
                SwitchRow("Show my real room as a glowing outline in places (needs position tracking)", cur.roomOutline) {
                    update(cur.copy(roomOutline = it))
                }
            }
            GlassSection("Two-finger scroll") {
                // Index and middle finger held together, pointed at any screen, then moved (DECISIONS 129).
                SwitchRow("Scroll with two fingers held together (index + middle)", cur.twoFingerScroll) {
                    update(cur.copy(twoFingerScroll = it))
                }
                SwitchRow("Reverse direction (off: fingers up scrolls the page down)", cur.twoFingerScrollReversed) {
                    update(cur.copy(twoFingerScrollReversed = it))
                }
            }
            GlassSection("Jarvis and scenes") {
                // The voice assistant: say "Jarvis, ..." (offline listening on the phone; only with a Gemini key are its spoken replies sent to Google to be voiced).
                SwitchRow("Jarvis voice assistant (say \"Jarvis, ...\")", cur.jarvisEnabled) {
                    update(cur.copy(jarvisEnabled = it))
                }
                SwitchRow("Jarvis answers out loud", cur.jarvisSpeaks) {
                    update(cur.copy(jarvisSpeaks = it))
                }
                GeminiVoiceRows(cur) { update(it) }
                SwitchRow("Swipe an open palm sideways to change scene", cur.sceneSwipe) {
                    update(cur.copy(sceneSwipe = it))
                }
                // Dictate on PC screens with Wispr Flow (your own copy, on the PC). Off: Jarvis types what you say.
                SwitchRow("Dictate with Wispr Flow on the PC", cur.wisprFlow) {
                    update(cur.copy(wisprFlow = it))
                }
                if (cur.wisprFlow) TextRow("Wispr Flow hands-free shortcut", cur.wisprHotkey) { update(cur.copy(wisprHotkey = it)) }
            }
            GlassSection("Screens") {
                SliderRow("Default size (diagonal)", cur.defaultDiagonalIn, 5f..55f, "%.0f in") { update(cur.copy(defaultDiagonalIn = it)) }
                ChoiceRow("Default aspect", AspectPreset.entries.filter { it.ratio != null }.map { it.label to it }, cur.defaultAspect) {
                    update(cur.copy(defaultAspect = it))
                }
                SliderRow("Default distance", cur.defaultDistanceM, 0.5f..4f, "%.2f m") { update(cur.copy(defaultDistanceM = it)) }
                ChoiceRow("When resizing", listOf("Reflow (more content)" to ResizeMode.REFLOW, "Zoom" to ResizeMode.ZOOM), cur.resizeMode) {
                    update(cur.copy(resizeMode = it))
                }
            }
            GlassSection("Samsung DeX mode (phone only)") {
                DexSetupCard(cur) { update(it) }
            }
            GlassSection("Windows PC") {
                Button(onClick = onPair, shape = CircleShape, modifier = Modifier.fillMaxWidth()) { Text("Pair with PC (scan QR code)") }
                Text("Or find it on Wi-Fi and type the 6-digit code it shows:", style = MaterialTheme.typography.bodyMedium)
                PcSetup(cur, deviceModel) { update(it) }
            }
            GlassSection("Hands") {
                Text("Make a fist over a window to grab it. Pinch to click, scroll and type. No pointer needed.",
                    style = MaterialTheme.typography.bodySmall)
                SwitchRow("Hand tracking (off = keyboard and mouse only)", cur.handTrackingEnabled) { update(cur.copy(handTrackingEnabled = it)) }
                if (!cur.handTrackingEnabled) {
                    Text("Keyboard-and-mouse mode: use the PC's own keyboard and mouse on every screen. Look at a screen to " +
                        "make it the active one. PC shortcuts (hold Ctrl + Alt + Shift): arrows move the screen you look at, " +
                        "Page Up/Down bring it nearer/further, + and - resize it, Enter selects what you look at, " +
                        "R recentres, M opens the menu, H turns hand tracking back on, G shows or hides the ghost hands.",
                        style = MaterialTheme.typography.bodySmall)
                    SwitchRow("Mouse pointer jumps to the screen you look at", cur.mouseFollowsGaze) { update(cur.copy(mouseFollowsGaze = it)) }
                }
                SwitchRow("Show my hands (off = hands still work, nothing is drawn)", cur.handLook != HandLook.OFF) {
                    update(cur.copy(handLook = if (it) HandLook.ANIMATED else HandLook.OFF))
                }
                if (cur.handLook != HandLook.OFF) ChoiceRow("Hand look", listOf("Animated" to HandLook.ANIMATED, "Ghost" to HandLook.GHOST, "Real" to HandLook.REAL, "Skeleton" to HandLook.VIRTUAL, "Both" to HandLook.BOTH), cur.handLook) {
                    update(cur.copy(handLook = it))
                }
                if (cur.handLook == HandLook.GHOST || cur.handLook == HandLook.REAL || cur.handLook == HandLook.BOTH) {
                    Text("In a virtual place these show as the animated hand, so none of your real room appears there.",
                        style = MaterialTheme.typography.bodySmall)
                }
                if (cur.handLook == HandLook.GHOST) {
                    SliderRow("Ghost hand fill (0 = outline only)", cur.ghostHandOpacity, 0f..0.8f, "%.2f") { update(cur.copy(ghostHandOpacity = it)) }
                }
                ChoiceRow("Hand tracking runs on", listOf("PC" to HandCompute.PC, "Phone" to HandCompute.PHONE), cur.handCompute) {
                    update(cur.copy(handCompute = it))
                }
                SwitchRow("Phone's hand model on the graphics chip (off = main processor, cooler while drawing)", cur.handModelGpu) {
                    update(cur.copy(handModelGpu = it))
                }
                SliderRow("Grab sensitivity (higher = a looser fist grabs)", g.fistCurlBelow, 0.45f..0.80f, "%.2f") {
                    update(cur.copy(gestures = g.copy(fistCurlBelow = it, fistReleaseAbove = it + 0.25f)))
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
                SliderRow("Pinch close below", g.pinchCloseRatio, 0.1f..0.7f, "%.2f") { update(cur.copy(gestures = g.copy(pinchCloseRatio = it))) }
                SliderRow("Pinch open above", g.pinchOpenRatio, 0.3f..1.4f, "%.2f") { update(cur.copy(gestures = g.copy(pinchOpenRatio = it))) }
                SliderRow("Finger extended ratio", g.fingerExtendRatio, 1.0f..1.4f, "%.2f") { update(cur.copy(gestures = g.copy(fingerExtendRatio = it))) }
                SliderRow("Thumb extended (x palm width)", g.thumbExtendPalmRatio, 0.3f..1.0f, "%.2f") { update(cur.copy(gestures = g.copy(thumbExtendPalmRatio = it))) }
                SliderRow("Web pose hold", g.webPoseHoldMs.toFloat(), 100f..800f, "%.0f ms") { update(cur.copy(gestures = g.copy(webPoseHoldMs = it.toLong()))) }
                SliderRow("Web pose drop", g.webPoseDropMs.toFloat(), 50f..500f, "%.0f ms") { update(cur.copy(gestures = g.copy(webPoseDropMs = it.toLong()))) }
                SliderRow("Web pose re-arm", g.webPoseRearmMs.toFloat(), 100f..1500f, "%.0f ms") { update(cur.copy(gestures = g.copy(webPoseRearmMs = it.toLong()))) }
                SliderRow("Hand smoothing when still (lower = steadier)", g.oneEuroMinCutoff, 0.2f..3f, "%.2f Hz") { update(cur.copy(gestures = g.copy(oneEuroMinCutoff = it))) }
                SliderRow("Hand follow speed when moving (higher = less lag)", g.oneEuroBeta, 0f..10f, "%.1f") { update(cur.copy(gestures = g.copy(oneEuroBeta = it))) }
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
                OutlinedButton(shape = CircleShape, onClick = { update(DeskVrSettings().copy(pcHost = cur.pcHost, pcPort = cur.pcPort, pcToken = cur.pcToken, pcConnection = cur.pcConnection,
                    // Pairing and set-up are not preferences: without these the phone had to be paired and set up again.
                    pcControlPort = cur.pcControlPort, pcCertPin = cur.pcCertPin, firstRunDone = cur.firstRunDone, startMode = cur.startMode)) }) {
                    Text("Reset to defaults")
                }
            }
            Text("Privacy: camera pictures stay between your phone and your own PC (hand tracking runs on the PC over an encrypted link; choose Phone under Hands to keep them on the phone). " +
                "Nothing is saved unless you record. With a Gemini key, the lines Jarvis speaks are sent to Google to be voiced. No analytics.",
                style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(40.dp))
        }
    }
}

@Composable
private fun SliderRow(label: String, value: Float, range: ClosedFloatingPointRange<Float>, fmt: String, onChange: (Float) -> Unit) {
    Column {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Text(String.format(Locale.US, fmt, value), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold,
                color = GlassCompose.textAccent)
        }
        // A dim track instead of the bright white one, so the label and value stand out.
        Slider(value = value.coerceIn(range.start, range.endInclusive), onValueChange = onChange, valueRange = range,
            colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = GlassCompose.accent,
                inactiveTrackColor = Color.White.copy(alpha = 0.18f), activeTickColor = Color.Transparent,
                inactiveTickColor = Color.Transparent))
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

/**
 * Jarvis's Gemini voice (18 Dec): paste a Gemini API key (from Google AI Studio) and pick a voice. The key is
 * saved apart from the other settings (GeminiKey) so it never shows up in the debug report.
 */
@Composable
private fun GeminiVoiceRows(cur: DeskVrSettings, update: (DeskVrSettings) -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var saved by remember { mutableStateOf(com.deskvr.jarvis.GeminiKey.get(ctx)) }
    var typed by remember { mutableStateOf("") }
    SwitchRow("Gemini voice for Jarvis (needs a Gemini API key and internet; phone voice otherwise)", cur.jarvisGeminiVoice) {
        update(cur.copy(jarvisGeminiVoice = it))
    }
    if (!cur.jarvisGeminiVoice) return
    Text(if (saved.isEmpty()) "No Gemini API key saved: Jarvis uses the phone's voice."
        else "Gemini API key saved (${com.deskvr.jarvis.GeminiKey.masked(saved)}).", style = MaterialTheme.typography.bodyMedium)
    OutlinedTextField(
        value = typed,
        onValueChange = { typed = it },
        label = { Text(if (saved.isEmpty()) "Paste your Gemini API key" else "Paste a new key to replace it") },
        singleLine = true,
        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        modifier = Modifier.fillMaxWidth(),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(enabled = typed.trim().length >= 20, onClick = {
            com.deskvr.jarvis.GeminiKey.set(ctx, typed); saved = typed.trim(); typed = ""
        }) { Text("Save key") }
        if (saved.isNotEmpty()) OutlinedButton(onClick = { com.deskvr.jarvis.GeminiKey.set(ctx, ""); saved = "" }) { Text("Remove key") }
    }
    // Try it right here, before VR: says a line in the Gemini voice, or tells you exactly why it can't.
    var testResult by remember { mutableStateOf("") }
    val tester = remember {
        com.deskvr.jarvis.GeminiVoice(ctx, onSpeaking = {}, onResult = { problem ->
            testResult = if (problem == null) "Working: that was the Gemini voice." else "Not working: $problem."
        })
    }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { tester.release() } }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedButton(onClick = {
            testResult = "Asking Google..."
            tester.model = cur.jarvisGeminiModel; tester.voice = cur.jarvisVoiceName
            tester.say("Hello. This is Jarvis, speaking with my Gemini voice.") { }
        }) { Text("Test the voice") }
        if (testResult.isNotEmpty()) Text(testResult, style = MaterialTheme.typography.bodyMedium)
    }
    ChoiceRow("Jarvis's Gemini voice", com.deskvr.core.jarvis.GeminiTts.VOICES.map { (n, d) -> "$n ($d)" to n }, cur.jarvisVoiceName) {
        update(cur.copy(jarvisVoiceName = it))
    }
    TextRow("Gemini speech model", cur.jarvisGeminiModel) { update(cur.copy(jarvisGeminiModel = it)) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> ChoiceRow(label: String, options: List<Pair<String, T>>, selected: T, onSelect: (T) -> Unit) {
    Column {
        Text(label, style = MaterialTheme.typography.bodyLarge)
        // Wraps onto a second line instead of running off the screen when there are many options.
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { (name, v) ->
                FilterChip(selected = v == selected, onClick = { onSelect(v) },
                    label = { Text(name, style = MaterialTheme.typography.bodyLarge) },
                    colors = FilterChipDefaults.filterChipColors(labelColor = GlassCompose.textPrimary))
            }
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

/**
 * Connect to the Windows PC in plain steps: choose Wi-Fi or USB cable, find the PC (Wi-Fi),
 * type the 6-digit code the PC companion shows, test. Advanced fields stay available below.
 */
@Composable
private fun PcSetup(cur: DeskVrSettings, deviceModel: String, update: (DeskVrSettings) -> Unit) {
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf("") }
    var found by remember { mutableStateOf<List<FoundPc>>(emptyList()) }
    var code by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var showAdvanced by remember { mutableStateOf(false) }
    // Pairing by code here starts a new trust: the PC's key is learned on this connection (trust on first use).
    var learnedPin by remember { mutableStateOf("") }
    val api = remember(cur.pcConnection, cur.pcHost, cur.pcPort, cur.pcToken, cur.pcCertPin) {
        PcApi({ cur.pcEffectiveHost }, { cur.pcPort }, { cur.pcToken }, { cur.pcCertPin }) { learnedPin = it }
    }

    ChoiceRow("Connection", listOf("USB-C cable" to PcConnection.USB, "Wi-Fi" to PcConnection.WIFI), cur.pcConnection) {
        update(cur.copy(pcConnection = it)); message = ""
    }
    if (cur.pcConnection == PcConnection.USB) {
        Text("USB: turn on USB debugging on the phone (Settings > Developer options), plug it into the PC, " +
            "and allow the PC when the phone asks. The PC companion forwards the connection by itself. " +
            "The cable carries data, not video, so it works with any USB-C cable that transfers data.",
            style = MaterialTheme.typography.bodySmall)
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(enabled = !busy, shape = CircleShape, onClick = {
                busy = true; message = "Looking for your PC on this Wi-Fi…"
                scope.launch {
                    val list = try { withContext(Dispatchers.IO) { PcApi.discover() } } catch (e: Exception) { emptyList() }
                    found = list; busy = false
                    message = when {
                        list.isEmpty() -> "No PC answered. Is the PC companion running, and are both on the same Wi-Fi? You can type the address below."
                        list.size == 1 -> { update(cur.copy(pcHost = list[0].address, pcPort = list[0].port)); "Found ${list[0].name} at ${list[0].address}." }
                        else -> "Found ${list.size} PCs. Tap one."
                    }
                }
            }) { Text("Find my PC") }
            Text(if (cur.pcHost.isBlank()) "No PC chosen" else "PC: ${cur.pcHost}", style = MaterialTheme.typography.bodySmall)
        }
        if (found.size > 1) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            found.forEach { pc -> FilterChip(selected = pc.address == cur.pcHost, onClick = { update(cur.copy(pcHost = pc.address, pcPort = pc.port)) }, label = { Text(pc.name) }) }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(value = code, onValueChange = { code = it.filter(Char::isDigit).take(6) }, label = { Text("Pairing code from the PC") },
            singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
        Button(enabled = !busy && code.length == 6, shape = CircleShape, onClick = {
            busy = true; message = "Pairing…"
            scope.launch {
                message = try {
                    val fresh = PcApi({ cur.pcEffectiveHost }, { cur.pcPort }, { "" })
                    val token = withContext(Dispatchers.IO) { fresh.pair(code, deviceModel) }
                    val pin = fresh.learnedPin
                    update(cur.copy(pcToken = token, pcCertPin = pin)); code = ""
                    "Paired over an encrypted link. Security check code ${CertPin.checkCode(pin)}: the PC window shows " +
                        "the same one. Open PC displays from the dock in VR."
                } catch (e: Exception) { PcApi.explain(e) }
                busy = false
            }
        }) { Text("Pair") }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedButton(enabled = !busy, shape = CircleShape, onClick = {
            busy = true; message = "Testing…"
            scope.launch {
                message = try {
                    val info = withContext(Dispatchers.IO) { api.fetchInfo() }
                    val virt = info.monitors.count { it.virtual }
                    "Connected: ${info.monitors.size} display(s)" + (if (virt > 0) ", $virt virtual" else "") +
                        (if (info.video) ", H.264 video" else ", MJPEG only (update the PC companion)") +
                        (if (info.controlEnabled) ", mouse/keyboard on." else ", mouse/keyboard off (allow_control in the PC's config.json).")
                } catch (e: Exception) { PcApi.explain(e) }
                busy = false
            }
        }) { Text("Test connection") }
        OutlinedButton(shape = CircleShape, onClick = { showAdvanced = !showAdvanced }) { Text(if (showAdvanced) "Hide advanced" else "Advanced") }
    }
    if (message.isNotEmpty()) Text(message, style = MaterialTheme.typography.bodySmall)
    ChoiceRow("Video", listOf("Auto" to PcVideoMode.AUTO, "H.264" to PcVideoMode.H264, "MJPEG" to PcVideoMode.MJPEG), cur.pcVideo) {
        update(cur.copy(pcVideo = it))
    }
    SliderRow("PC screen frame rate", cur.pcFps.toFloat(), 15f..60f, "%.0f fps") { update(cur.copy(pcFps = it.toInt())) }
    SliderRow("Bitrate per screen (0 = automatic)", cur.pcBitrateKbps / 1000f, 0f..40f, "%.0f Mbit/s") {
        update(cur.copy(pcBitrateKbps = if (it < 1f) 0 else (it * 1000).toInt()))
    }
    if (showAdvanced) {
        if (cur.pcConnection == PcConnection.WIFI) TextRow("PC address (e.g. 192.168.1.20)", cur.pcHost) { update(cur.copy(pcHost = it)) }
        TextRow("Port", cur.pcPort.toString(), number = true) { v -> v.toIntOrNull()?.let { update(cur.copy(pcPort = it)) } }
        TextRow("Token (instead of a pairing code)", cur.pcToken) { update(cur.copy(pcToken = it, pcCertPin = "")) }
        val pin = cur.pcCertPin.ifEmpty { learnedPin }
        Text(if (pin.isEmpty()) "PC security key: learned on the next connection"
            else "PC security check code: ${CertPin.checkCode(pin)} (compare with the PC window)",
            style = MaterialTheme.typography.bodySmall)
    }
}


/**
 * DeX mode's one-time setup, step by step: Shizuku (free, open source) gives DeskVR's helper the
 * rights to make phone displays and open apps on them. Re-checked every 2 s while shown, so the next
 * step appears as soon as the person comes back from Shizuku.
 */
@Composable
private fun DexSetupCard(cur: DeskVrSettings, update: (DeskVrSettings) -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var state by remember { mutableStateOf(DexSetupState.NOT_INSTALLED) }
    var note by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        while (true) {
            state = withContext(Dispatchers.IO) { DexBridge.setupState(ctx) }
            kotlinx.coroutines.delay(2000)
        }
    }
    fun open(uri: String) = try {
        ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(uri)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)); true
    } catch (_: Exception) { false }
    Text(if (state == DexSetupState.READY) "Status: ready" else "Status: setup needed (one time; Shizuku is started again after each phone restart)",
        style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
    for (line in DexSetup.steps(state)) Text(line, style = MaterialTheme.typography.bodyMedium)
    when (state) {
        DexSetupState.NOT_INSTALLED, DexSetupState.TOO_OLD -> Button(onClick = {
            // Play Store if there is one, else Shizuku's own GitHub releases page.
            if (!open(Dex.SHIZUKU_STORE)) open(Dex.SHIZUKU_PAGE)
        }, shape = CircleShape, modifier = Modifier.fillMaxWidth()) { Text("Get Shizuku") }
        DexSetupState.NOT_RUNNING, DexSetupState.DENIED -> Button(onClick = {
            val launch = ctx.packageManager.getLaunchIntentForPackage(Dex.SHIZUKU_PACKAGE)
            if (launch != null) ctx.startActivity(launch.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) else note = "Shizuku isn't installed."
        }, shape = CircleShape, modifier = Modifier.fillMaxWidth()) { Text("Open Shizuku") }
        DexSetupState.NEEDS_PERMISSION -> Button(onClick = {
            DexBridge.requestPermission { ok -> note = if (ok) "Allowed. DeX mode is ready." else "Not allowed. Tap Allow DeskVR again and choose Allow." }
        }, shape = CircleShape, modifier = Modifier.fillMaxWidth()) { Text("Allow DeskVR") }
        DexSetupState.READY -> Unit
    }
    if (note.isNotEmpty()) Text(note, style = MaterialTheme.typography.bodySmall)
    if (state != DexSetupState.READY) Text(DexSetup.WEB_ONLY_NOTE, style = MaterialTheme.typography.bodySmall)
    ChoiceRow("Desktop", DexDesktopSize.entries.map { it.label to it }, cur.dexDesktop) { update(cur.copy(dexDesktop = it)) }
    Text("Open apps from the Apps button (menu or dock). Pinch = tap, pinch and hold = long press, pinch and drag = scroll. " +
        "Each app can also get its own floating window (up to 3, plus the desktop). Leaving VR closes the apps on these screens.",
        style = MaterialTheme.typography.bodySmall)
}
