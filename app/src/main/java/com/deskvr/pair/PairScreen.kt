package com.deskvr.pair

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.deskvr.core.config.PcConnection
import com.deskvr.core.net.CertPin
import com.deskvr.core.net.PairingCode
import com.deskvr.net.FoundPc
import com.deskvr.net.PcApi
import com.deskvr.settings.GlassSection
import com.deskvr.settings.SettingsRepository
import com.deskvr.settings.VoidBackground
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors

/** The PC as seen through the USB cable (`adb reverse`). */
private const val USB_HOST = "127.0.0.1"

/**
 * "Pair with PC": scan the QR code shown by DeskVR-PC (or pick a PC found on the Wi-Fi and type
 * its 6-digit code). Trades the code for the PC's token with /pair, saves the connection, then checks it.
 */
@Composable
fun PairScreen(
    repo: SettingsRepository,
    lifecycleOwner: LifecycleOwner,
    title: String = "Pair with PC",
    notNowLabel: String = "Back",
    onDone: () -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var hasCam by remember { mutableStateOf(ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    val askCam = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { hasCam = it }
    var status by remember { mutableStateOf("Open DeskVR on your PC and point the phone at its QR code.") }
    var paired by remember { mutableStateOf(false) }
    val found = remember { mutableStateListOf<FoundPc>() }
    var chosen by remember { mutableStateOf<FoundPc?>(null) }
    var code by remember { mutableStateOf("") }
    /** A code is being tried: the camera keeps running, but the same code isn't sent again meanwhile. */
    var busy by remember { mutableStateOf(false) }

    /** Trades the 6-digit [code] for the PC's token (GET /pair), saves the connection, then checks it. */
    fun pair(host: String, port: Int, code: String, name: String, fingerprint: String = "") {
        if (busy || paired) return
        busy = true
        scope.launch {
            val label = name.ifBlank { host }
            status = "Pairing with $label…"
            val msg = withContext(Dispatchers.IO) {
                try {
                    // From the QR code the PC's certificate is pinned before the first byte; by typed code it is
                    // learned on this connection and shown as a check code to compare with the PC window.
                    val device = android.os.Build.MODEL ?: "headset"
                    fun tryPair(h: String): Pair<String, String> {
                        val api = PcApi({ h }, { port }, { "" }, { fingerprint })
                        return api.pair(code, device) to fingerprint.ifEmpty { api.learnedPin }
                    }
                    // USB cable first (the PC forwards 127.0.0.1 through adb): it works on school and office networks
                    // that stop devices reaching each other, and it is faster. Wi-Fi only if no cable answers.
                    // The QR fingerprint still pins the same PC either way.
                    // A typed code for a PC you picked on Wi-Fi goes to that PC first: with no QR fingerprint to
                    // check, whatever answered on the cable (another PC) would get the code and be trusted.
                    val wifiFirst = fingerprint.isEmpty() && host.isNotBlank() && host != USB_HOST
                    var usb = !wifiFirst
                    val (token, pin) = if (wifiFirst) {
                        try { tryPair(host) } catch (_: Exception) { tryPair(USB_HOST).also { usb = true } }
                    } else try { tryPair(USB_HOST) } catch (cable: Exception) {
                        if (host == USB_HOST || host.isBlank()) throw cable
                        try { tryPair(host).also { usb = false } } catch (wifi: Exception) { throw wifi }
                    }
                    val cur = repo.settings.first()
                    repo.save(cur.copy(pcHost = host, pcPort = port, pcToken = token, pcCertPin = pin,
                        pcConnection = if (usb) PcConnection.USB else PcConnection.WIFI))
                    val info = PcApi({ if (usb) USB_HOST else host }, { port }, { token }, { pin }).fetchInfo()
                    repo.save(repo.settings.first().copy(pcControlPort = info.controlPort))
                    paired = true
                    "Paired with $label over an encrypted link${if (usb) " on the USB cable" else ""}: ${info.monitors.size} display(s)" +
                        (if (info.windows.isNotEmpty()) " and ${info.windows.size} window(s)" else "") +
                        ". Security check code ${CertPin.checkCode(pin)}" +
                        (if (fingerprint.isNotEmpty()) " (verified from the QR code)." else ": the PC window should show the same.")
                } catch (e: Exception) {
                    "Couldn't pair with $label: ${PcApi.explain(e)}. Is DeskVR running on the PC? Plug the phone into the PC with " +
                        "a USB-C cable (USB debugging on, and allow this computer on the phone), then scan again. " +
                        "Wi-Fi is only tried when no cable answers."
                }
            }
            status = msg
            // Long enough to read the message and move the phone away before the code in view is tried again.
            if (!paired) delay(4000)
            busy = false
        }
    }

    var hasLan by remember { mutableStateOf(com.deskvr.net.LocalNetwork.granted(ctx)) }
    val askLan = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { hasLan = it }
    LaunchedEffect(hasCam) {
        if (!hasCam) askCam.launch(Manifest.permission.CAMERA)
        else if (!hasLan) askLan.launch(com.deskvr.net.LocalNetwork.PERMISSION)
    }
    // "Find my PC": a UDP broadcast every few seconds while this screen is open (no address needed).
    LaunchedEffect(hasLan) {
        // Android 17 blocks LAN broadcasts (EPERM) until the local network permission is granted.
        while (hasLan) {
            val list = try { withContext(Dispatchers.IO) { PcApi.discover() } } catch (_: Exception) { emptyList() }
            for (pc in list) if (found.none { it.address == pc.address && it.port == pc.port }) found += pc
            delay(4000)
        }
    }

    VoidBackground {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            Text(status, style = MaterialTheme.typography.bodyLarge)
            if (hasCam && !paired) {
                QrPreview(lifecycleOwner, Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(24.dp))) { text ->
                    // The camera stays on until pairing worked (then this preview goes away), so after a failed try the
                    // code can simply be scanned again.
                    if (!busy && !paired) {
                        val p = PairingCode.parse(text)
                        if (p == null) status = "That QR code isn't from DeskVR-PC."
                        else pair(p.host, p.port, p.code, p.name, p.fingerprint)
                    }
                }
            } else if (!hasCam) {
                OutlinedButton(onClick = { askCam.launch(Manifest.permission.CAMERA) }, shape = CircleShape) { Text("Allow the camera to scan") }
            }
            GlassSection("PCs found on this Wi-Fi") {
                if (!hasLan) Text("Allow \"nearby devices\" / local network for DeskVR to look for PCs on Wi-Fi. The USB cable and the QR code work without it.", style = MaterialTheme.typography.bodyMedium)
                else if (found.isEmpty()) Text("Looking… (DeskVR must be running on the PC)", style = MaterialTheme.typography.bodyMedium)
                for (pc in found) {
                    OutlinedButton(onClick = { chosen = pc }, shape = CircleShape, modifier = Modifier.fillMaxWidth()) {
                        Text("${pc.name}  (${pc.address})")
                    }
                }
                chosen?.let { pc ->
                    Text("Type the 6-digit code shown under the QR code on ${pc.name}:", style = MaterialTheme.typography.bodyMedium)
                    OutlinedTextField(value = code, onValueChange = { code = it.filter(Char::isDigit).take(6) }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
                    Button(enabled = code.length == 6 && !busy, onClick = { pair(pc.address, pc.port, code, pc.name) }, shape = CircleShape) { Text("Pair") }
                }
            }
            Spacer(Modifier.height(4.dp))
            Button(onClick = onDone, shape = CircleShape, modifier = Modifier.fillMaxWidth()) { Text(if (paired) "Done" else notNowLabel) }
        }
    }
}

/** Camera preview that reports QR text (main thread, again and again while a code is in view). */
@Composable
private fun QrPreview(owner: LifecycleOwner, modifier: Modifier, onText: (String) -> Unit) {
    val ctx = LocalContext.current
    val executor = remember { Executors.newSingleThreadExecutor() }
    val view = remember { PreviewView(ctx) }
    val latestOnText by rememberUpdatedState(onText)
    DisposableEffect(Unit) {
        var disposed = false
        val providerFuture = ProcessCameraProvider.getInstance(ctx)
        var provider: ProcessCameraProvider? = null
        providerFuture.addListener({
            if (disposed) return@addListener // the screen closed before the camera was ready: don't turn it on
            val p = providerFuture.get()
            provider = p
            val preview = Preview.Builder().build().also { it.setSurfaceProvider(view.surfaceProvider) }
            val analyzer = QrAnalyzer { text ->
                ContextCompat.getMainExecutor(ctx).execute { if (!disposed) latestOnText(text) }
            }
            val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
                .also { it.setAnalyzer(executor, analyzer) }
            try {
                p.unbindAll()
                p.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
            } catch (_: Exception) { }
        }, ContextCompat.getMainExecutor(ctx))
        onDispose { disposed = true; provider?.unbindAll(); executor.shutdown() }
    }
    AndroidView(factory = { view }, modifier = modifier)
}
