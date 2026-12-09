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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.deskvr.core.net.PairingCode
import com.deskvr.net.PcApi
import com.deskvr.settings.GlassSection
import com.deskvr.settings.SettingsRepository
import com.deskvr.settings.VoidBackground
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors

/**
 * "Pair with PC": scan the QR code shown by DeskVR-PC (or pick a PC found on the Wi-Fi and type
 * the code). Saves address, port and pairing code, then checks the connection.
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

    fun save(host: String, port: Int, token: String, name: String) {
        scope.launch {
            val cur = repo.settings.first()
            val next = cur.copy(pcHost = host, pcPort = port, pcToken = token)
            repo.save(next)
            status = "Checking ${name.ifBlank { host }}…"
            val msg = withContext(Dispatchers.IO) {
                try {
                    val info = PcApi({ host }, { port }, { token }).fetchInfo()
                    paired = true
                    "Paired with ${name.ifBlank { host }}: ${info.monitors.size} monitor(s)" +
                        (if (info.windows.isNotEmpty()) " and ${info.windows.size} window(s)" else "") + "."
                } catch (e: Exception) {
                    "Saved, but the PC didn't answer: ${e.message}. Is DeskVR running on the PC, and are both on the same Wi-Fi?"
                }
            }
            status = msg
        }
    }

    LaunchedEffect(Unit) { if (!hasCam) askCam.launch(Manifest.permission.CAMERA) }
    DisposableEffect(Unit) {
        val d = PcDiscovery(ctx) { pc -> scope.launch { if (found.none { it.host == pc.host && it.port == pc.port }) found += pc } }
        d.start()
        onDispose { d.stop() }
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
                    val p = PairingCode.parse(text)
                    if (p == null) { status = "That QR code isn't from DeskVR-PC."; false }
                    else { save(p.host, p.port, p.token, p.name); true }
                }
            } else if (!hasCam) {
                OutlinedButton(onClick = { askCam.launch(Manifest.permission.CAMERA) }, shape = CircleShape) { Text("Allow the camera to scan") }
            }
            GlassSection("PCs found on this Wi-Fi") {
                if (found.isEmpty()) Text("Looking… (DeskVR must be running on the PC)", style = MaterialTheme.typography.bodyMedium)
                for (pc in found) {
                    OutlinedButton(onClick = { chosen = pc }, shape = CircleShape, modifier = Modifier.fillMaxWidth()) {
                        Text("${pc.name}  (${pc.host})")
                    }
                }
                chosen?.let { pc ->
                    Text("Type the pairing code shown under the QR code on ${pc.name}:", style = MaterialTheme.typography.bodyMedium)
                    OutlinedTextField(value = code, onValueChange = { code = it.trim() }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Button(onClick = { if (code.isNotBlank()) save(pc.host, pc.port, code, pc.name) }, shape = CircleShape) { Text("Pair") }
                }
            }
            Spacer(Modifier.height(4.dp))
            Button(onClick = onDone, shape = CircleShape, modifier = Modifier.fillMaxWidth()) { Text(if (paired) "Done" else notNowLabel) }
        }
    }
}

/** Camera preview that reports QR text; [onText] returns true to stop scanning. */
@Composable
private fun QrPreview(owner: LifecycleOwner, modifier: Modifier, onText: (String) -> Boolean) {
    val ctx = LocalContext.current
    val executor = remember { Executors.newSingleThreadExecutor() }
    val view = remember { PreviewView(ctx) }
    DisposableEffect(Unit) {
        val providerFuture = ProcessCameraProvider.getInstance(ctx)
        var provider: ProcessCameraProvider? = null
        providerFuture.addListener({
            val p = providerFuture.get()
            provider = p
            val preview = Preview.Builder().build().also { it.setSurfaceProvider(view.surfaceProvider) }
            val analyzer = QrAnalyzer { text ->
                ContextCompat.getMainExecutor(ctx).execute { if (onText(text)) p.unbindAll() }
            }
            val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
                .also { it.setAnalyzer(executor, analyzer) }
            try {
                p.unbindAll()
                p.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
            } catch (_: Exception) { }
        }, ContextCompat.getMainExecutor(ctx))
        onDispose { provider?.unbindAll(); executor.shutdown() }
    }
    AndroidView(factory = { view }, modifier = modifier)
}
