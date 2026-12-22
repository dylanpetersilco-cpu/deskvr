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
import com.deskvr.core.config.DeskVrSettings
import com.deskvr.core.config.PcConnection
import com.deskvr.core.os.SettingItem
import com.deskvr.core.os.SettingsCatalog
import com.deskvr.core.os.SettingsSection
import com.deskvr.core.dex.Dex
import com.deskvr.core.dex.DexSetup
import com.deskvr.core.dex.DexSetupState
import com.deskvr.dex.DexBridge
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
    /** Start the headset view. */
    onStartVr: () -> Unit,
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

    VoidBackground {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text("DeskVR", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text("Phone: $deviceModel", style = MaterialTheme.typography.bodySmall)
            Button(onClick = { scope.launch { repo.save(cur); onStartVr() } }, modifier = Modifier.fillMaxWidth().height(64.dp), shape = CircleShape) {
                Text("Start", style = MaterialTheme.typography.titleLarge)
            }
            Text("Your phone's apps, your PC's screens and programs, and the web, all in one place. In VR, make the Spider-Man pose " +
                "(thumb, index and little finger out) to open Home. The PC is optional: without it, its programs are greyed out.",
                style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = onSelfTest, modifier = Modifier.fillMaxWidth(), shape = CircleShape) { Text("Check my setup") }
            Text("Put the phone in the headset after tapping Start. Recenter: hold an open palm toward the camera for 1.5 s, or press volume-down.",
                style = MaterialTheme.typography.bodySmall)

            // Every setting comes from the one list Home > Settings in VR uses too (core SettingsCatalog, OS7); here
            // stands what needs the phone itself: pairing, Shizuku, the Gemini key, calibration.
            for (section in SettingsSection.entries) GlassSection(section.label) {
                val rows = SettingsCatalog.rows(section, cur)
                when (section) {
                    SettingsSection.PC -> {
                        Button(onClick = onPair, shape = CircleShape, modifier = Modifier.fillMaxWidth()) { Text("Pair with PC (scan QR code)") }
                        for (item in rows) SettingRow(item, cur) { update(it) }
                        Text("Or find it on Wi-Fi and type the 6-digit code it shows:", style = MaterialTheme.typography.bodyMedium)
                        PcSetup(cur, deviceModel) { update(it) }
                    }
                    SettingsSection.PHONE_APPS -> DexSetupCard()
                    SettingsSection.HANDS -> {
                        Text("Make a fist over a window to grab it. Pinch to click, scroll and type. No pointer needed.",
                            style = MaterialTheme.typography.bodySmall)
                        if (!cur.handTrackingEnabled) Text("Keyboard-and-mouse mode: use the PC's own keyboard and mouse on every screen. Look at a screen to " +
                            "make it the active one. PC shortcuts (hold Ctrl + Alt + Shift): arrows move the screen you look at, " +
                            "Page Up/Down bring it nearer/further, + and - resize it, Enter selects what you look at, " +
                            "R recentres, M opens Home, H turns hand tracking back on, G shows or hides the ghost hands.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    else -> Unit
                }
                if (section != SettingsSection.PC) for (item in rows) SettingRow(item, cur) { update(it) }
                when (section) {
                    SettingsSection.JARVIS -> if (cur.jarvisGeminiVoice) GeminiKeyRows(cur)
                    SettingsSection.HANDS -> OutlinedButton(onClick = { scope.launch { repo.save(cur); onCalibrate() } }, shape = CircleShape, modifier = Modifier.fillMaxWidth()) {
                        Text(if (cur.reachCalibrated) "Calibrate reach again (15 s, in the headset)" else "Calibrate reach (15 s, in the headset)")
                    }
                    else -> Unit
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = onOpenDebug, shape = CircleShape) { Text("Debug view") }
                OutlinedButton(onClick = onOpenGallery, shape = CircleShape) { Text("UI gallery") }
                // Pairing and set-up are not preferences: they stay.
                OutlinedButton(shape = CircleShape, onClick = { update(SettingsCatalog.reset(cur)) }) {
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

/** One row of the shared settings list. */
@Composable
private fun SettingRow(item: SettingItem, cur: DeskVrSettings, update: (DeskVrSettings) -> Unit) {
    when (item) {
        is SettingItem.Slider -> SliderRow(item.label, item.get(cur), item.min..item.max, item.format) { update(item.set(cur, it)) }
        is SettingItem.Switch -> SwitchRow(item.label, item.get(cur)) { update(item.set(cur, it)) }
        is SettingItem.Choice -> ChoiceRow(item.label, item.options.mapIndexed { i, o -> o to i }, item.get(cur)) { update(item.set(cur, it)) }
        is SettingItem.Text -> TextRow(item.label, item.get(cur), item.number) { update(item.set(cur, it)) }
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
 * Jarvis's Gemini voice (18 Dec): paste a Gemini API key (from Google AI Studio) and try the voice. The key is
 * saved apart from the other settings (GeminiKey) so it never shows up in the debug report.
 */
@Composable
private fun GeminiKeyRows(cur: DeskVrSettings) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var saved by remember { mutableStateOf(com.deskvr.jarvis.GeminiKey.get(ctx)) }
    var typed by remember { mutableStateOf("") }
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
    if (showAdvanced) {
        TextRow("Token (instead of a pairing code)", cur.pcToken) { update(cur.copy(pcToken = it, pcCertPin = "")) }
        val pin = cur.pcCertPin.ifEmpty { learnedPin }
        Text(if (pin.isEmpty()) "PC security key: learned on the next connection"
            else "PC security check code: ${CertPin.checkCode(pin)} (compare with the PC window)",
            style = MaterialTheme.typography.bodySmall)
    }
}


/**
 * The phone apps' one-time setup, step by step: Shizuku (free, open source) gives DeskVR's helper the
 * rights to make phone displays and open apps on them. Re-checked every 2 s while shown, so the next
 * step appears as soon as the person comes back from Shizuku.
 */
@Composable
private fun DexSetupCard() {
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
            DexBridge.requestPermission { ok -> note = if (ok) "Allowed. Your phone's apps are ready." else "Not allowed. Tap Allow DeskVR again and choose Allow." }
        }, shape = CircleShape, modifier = Modifier.fillMaxWidth()) { Text("Allow DeskVR") }
        DexSetupState.READY -> Unit
    }
    if (note.isNotEmpty()) Text(note, style = MaterialTheme.typography.bodySmall)
    if (state != DexSetupState.READY) Text(DexSetup.WEB_ONLY_NOTE, style = MaterialTheme.typography.bodySmall)
    Text("Open any of your apps from Home. Pinch = tap, pinch and hold = long press, pinch and drag = scroll. " +
        "Each app gets its own floating window (up to 4 at once). Leaving VR closes the apps on these screens.",
        style = MaterialTheme.typography.bodySmall)
}
