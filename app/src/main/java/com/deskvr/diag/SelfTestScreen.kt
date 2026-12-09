package com.deskvr.diag

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.deskvr.core.diag.CheckResult
import com.deskvr.core.diag.CheckStatus
import com.deskvr.core.diag.DebugReport
import com.deskvr.settings.GlassSection
import com.deskvr.settings.SettingsRepository
import com.deskvr.settings.VoidBackground
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun colorOf(s: CheckStatus) = when (s) {
    CheckStatus.PASS -> Color(0xFF5CD68A); CheckStatus.WARN -> Color(0xFFFFC45C)
    CheckStatus.FAIL -> Color(0xFFFF6B6B); CheckStatus.INFO -> Color(0xFF8AB8FF)
}

/** "Check my setup": runs [SelfTest] and offers the debug report. */
@Composable
fun SelfTestScreen(repo: SettingsRepository, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var results by remember { mutableStateOf<List<CheckResult>?>(null) }
    var run by remember { mutableIntStateOf(0) }
    LaunchedEffect(run) {
        results = null
        val s = repo.settings.first()
        results = withContext(Dispatchers.IO) { SelfTest.run(ctx.applicationContext, s) }
    }
    fun report(then: (String) -> Unit) = scope.launch {
        val s = repo.settings.first()
        val text = withContext(Dispatchers.IO) { DebugReportWriter.build(ctx.applicationContext, s, results ?: emptyList()) }
        then(text)
    }
    VoidBackground {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Check my setup", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            val r = results
            Text(if (r == null) "Checking…" else DebugReport.summary(r), style = MaterialTheme.typography.titleMedium)
            if (r != null) GlassSection("Results") {
                for (c in r) {
                    Row(verticalAlignment = Alignment.Top, modifier = Modifier.padding(vertical = 4.dp)) {
                        Spacer(Modifier.size(14.dp).background(colorOf(c.status), CircleShape))
                        Column(Modifier.padding(start = 12.dp)) {
                            Text("${c.title}: ${c.status.name.lowercase().replaceFirstChar { it.uppercase() }}", fontWeight = FontWeight.SemiBold)
                            Text(c.detail, style = MaterialTheme.typography.bodySmall)
                            c.fix?.let { Text("What to do: $it", style = MaterialTheme.typography.bodySmall, color = colorOf(c.status)) }
                        }
                    }
                }
            }
            Button(onClick = { report { DebugReportWriter.copyToClipboard(ctx, it); Toast.makeText(ctx, "Debug report copied. Paste it into your message.", Toast.LENGTH_LONG).show() } },
                enabled = r != null, modifier = Modifier.fillMaxWidth().height(56.dp), shape = CircleShape) { Text("Copy debug report") }
            OutlinedButton(onClick = {
                report { text ->
                    val where = try { DebugReportWriter.saveToDownloads(ctx, text) } catch (e: Exception) { "not saved: ${e.message}" }
                    Toast.makeText(ctx, "Saved: $where", Toast.LENGTH_LONG).show()
                }
            }, enabled = r != null, modifier = Modifier.fillMaxWidth(), shape = CircleShape) { Text("Save report to Downloads") }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = { run++ }, shape = CircleShape) { Text("Run again") }
                OutlinedButton(onClick = onBack, shape = CircleShape) { Text("Back") }
            }
            Text("The report contains your settings (the PC token is hidden), the check results and DeskVR's own recent log. It is never sent anywhere by DeskVR.",
                style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** Shown on the next start after a crash. */
@Composable
fun CrashScreen(crash: String, repo: SettingsRepository, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    VoidBackground {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Sorry, DeskVR closed unexpectedly", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text("Your screens and settings are saved. If it keeps happening, copy the debug report and paste it into a message, so the problem can be fixed.")
            Button(onClick = {
                scope.launch {
                    val s = repo.settings.first()
                    val text = withContext(Dispatchers.IO) { DebugReportWriter.build(ctx.applicationContext, s, emptyList()) }
                    DebugReportWriter.copyToClipboard(ctx, text)
                    try { DebugReportWriter.saveToDownloads(ctx, text) } catch (_: Exception) {}
                    Toast.makeText(ctx, "Copied, and saved to My Files > Downloads", Toast.LENGTH_LONG).show()
                }
            }, modifier = Modifier.fillMaxWidth().height(56.dp), shape = CircleShape) { Text("Copy debug report") }
            OutlinedButton(onClick = { CrashHandler.clear(ctx); onDone() }, modifier = Modifier.fillMaxWidth(), shape = CircleShape) { Text("Continue") }
            GlassSection("Details") { Text(crash.take(3000), style = MaterialTheme.typography.bodySmall) }
        }
    }
}
