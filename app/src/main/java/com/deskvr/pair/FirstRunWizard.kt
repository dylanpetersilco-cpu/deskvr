package com.deskvr.pair

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.LifecycleOwner
import com.deskvr.settings.GlassSection
import com.deskvr.settings.SettingsRepository
import com.deskvr.settings.VoidBackground
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * First start, at most 5 screens: welcome + safety, permissions, pair with PC, headset and hands,
 * ready. Every screen can be skipped; the answers are kept in settings, which survive app updates
 * (same signing key, same DataStore file).
 */
@Composable
fun FirstRunWizard(
    repo: SettingsRepository,
    lifecycleOwner: LifecycleOwner,
    onStartVr: () -> Unit,
    onCalibrate: () -> Unit,
    onFinish: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var step by remember { mutableIntStateOf(0) }
    val perms = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { step = 2 }

    fun finish(then: () -> Unit) {
        scope.launch {
            repo.save(repo.settings.first().copy(firstRunDone = true))
            then()
        }
    }

    if (step == 2) {
        // Step 3 of 5: pair with the PC (or skip and do it later in Settings).
        PairScreen(repo, lifecycleOwner, title = "Step 3 of 5: connect your PC", notNowLabel = "Skip for now") { step = 3 }
        return
    }

    VoidBackground {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            when (step) {
                0 -> {
                    StepHeader(1, "Welcome to DeskVR")
                    Body("DeskVR puts big screens around you: your PC's monitors and apps, and web pages. You see your real room and your hands through the phone camera.")
                    GlassSection("Before you start") {
                        Body("• Sit down in a clear space. Take the headset off if you feel unwell.")
                        Body("• Use it on your home Wi-Fi only. Your PC screen is shared with this phone.")
                        Body("• The phone gets warm in a headset. DeskVR slows down to protect it.")
                    }
                    Next("Next") { step = 1 }
                }
                1 -> {
                    StepHeader(2, "Camera and microphone")
                    Body("The camera shows your room and finds your hands. The microphone is for voice typing, Jarvis (it listens on the phone itself) and the sound of your recordings.")
                    Body("Android may also ask about nearby devices or your local network: that lets the phone find your PC on Wi-Fi. Allow it.")
                    Next("Allow") { perms.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO) + com.deskvr.net.LocalNetwork.needed(ctx)) }
                    Skip { step = 2 }
                }
                3 -> {
                    StepHeader(4, "Headset and hands")
                    GlassSection("Put the phone in the headset") {
                        Body("Screen facing you, centred, camera not covered. Look straight ahead and press volume down to re-centre any time.")
                    }
                    GlassSection("Your hands are the controller") {
                        Body("• Pinch thumb and finger on a screen = tap. Hold the pinch = right click / long press.")
                        Body("• Pinch and move = scroll or drag.")
                        Body("• Make a fist on a window = grab it and move it. Pull or push to change distance.")
                        Body("• Fist on a corner = resize. Two fists = make it bigger or smaller.")
                        Body("• Open palm facing you = menu.")
                    }
                    Next("Next") { step = 4 }
                }
                else -> {
                    StepHeader(5, "Ready")
                    Body("Calibrating your reach takes 20 seconds and makes grabbing feel right. You can do it later in Settings > Hands.")
                    Next("Calibrate my hands") { finish(onCalibrate) }
                    OutlinedButton(onClick = { finish(onStartVr) }, shape = CircleShape, modifier = Modifier.fillMaxWidth()) { Text("Start VR") }
                    OutlinedButton(onClick = { finish(onFinish) }, shape = CircleShape, modifier = Modifier.fillMaxWidth()) { Text("Go to Settings") }
                }
            }
        }
    }
}

@Composable
private fun StepHeader(n: Int, title: String) {
    Column(Modifier.padding(top = 8.dp)) {
        Text("Step $n of 5", style = MaterialTheme.typography.labelLarge)
        Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun Body(text: String) = Text(text, style = MaterialTheme.typography.bodyLarge)

@Composable
private fun Next(label: String, onClick: () -> Unit) {
    Spacer(Modifier.height(4.dp))
    Button(onClick = onClick, shape = CircleShape, modifier = Modifier.fillMaxWidth()) { Text(label) }
}

@Composable
private fun Skip(onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        OutlinedButton(onClick = onClick, shape = CircleShape) { Text("Skip") }
    }
}
