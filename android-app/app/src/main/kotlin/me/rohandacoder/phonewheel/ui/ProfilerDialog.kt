package me.rohandacoder.phonewheel.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.content.FileProvider
import kotlinx.coroutines.delay
import me.rohandacoder.phonewheel.profiler.ProfilerSession
import java.io.File
import java.util.Locale

private fun fmt(v: Double): String = String.format(Locale.US, "%.1f", v)

@Composable
private fun MetricRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(label, color = AppColors.TextSecondary, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Text(value, color = AppColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun ProfilerDialog(
    session: ProfilerSession,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    var snap by remember { mutableStateOf(session.snapshot()) }
    var status by remember { mutableStateOf("") }
    var lastFile by remember { mutableStateOf<File?>(null) }

    LaunchedEffect(session.isRecording) {
        while (session.isRecording) {
            snap = session.snapshot()
            delay(500)
        }
        snap = session.snapshot()
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            color = AppColors.Panel,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(0.92f).fillMaxHeight(0.85f),
        ) {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 14.dp),
            ) {
                Text("PROFILER", color = AppColors.Accent, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                Text(
                    if (snap.recording) "Recording… ${(snap.durationMs / 1000)}s" else "Idle",
                    color = AppColors.TextSecondary, fontSize = 12.sp,
                )
                Spacer(Modifier.height(10.dp))
                MetricRow("Frames", "${snap.frames} (${fmt(snap.fps)} fps)")
                MetricRow("Frame p50 / p95 / p99 ms", "${fmt(snap.p50)} / ${fmt(snap.p95)} / ${fmt(snap.p99)}")
                MetricRow("Jank >16.7ms / >33ms", "${snap.jank16} / ${snap.jank33}")
                MetricRow("Packets sent", "${snap.packets}")
                MetricRow("PONGs received", "${snap.pongs}")
                MetricRow("RTT avg / max / jitter ms", "${fmt(snap.rttAvg)} / ${fmt(snap.rttMax)} / ${fmt(snap.rttJitter)}")
                MetricRow("RTT spikes", "${snap.spikes}")
                Spacer(Modifier.height(8.dp))
                Text("NETWORK HISTORY", color = AppColors.Accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                if (snap.events.isEmpty()) {
                    Text("No events yet", color = AppColors.TextSecondary, fontSize = 12.sp)
                } else {
                    snap.events.forEach { e ->
                        Text("${e.tMs / 1000.0}s ${e.type} ${e.detail}".trim(), color = AppColors.TextSecondary, fontSize = 11.sp)
                    }
                }
                MetricRow("CPU %", fmt(snap.cpuPct))
                MetricRow("Heap / PSS KB", "${snap.heapKb} / ${snap.pssKb}")
                if (status.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(status, color = AppColors.Accent, fontSize = 12.sp)
                }
                Spacer(Modifier.height(14.dp))
                Row {
                    TextButton(
                        onClick = { if (snap.recording) onStop() else onStart(); snap = session.snapshot() },
                        modifier = Modifier.weight(1f),
                    ) { Text(if (snap.recording) "STOP" else "START", color = AppColors.Accent) }
                    TextButton(
                        onClick = {
                            try {
                                val dir = ctx.getExternalFilesDir(null) ?: ctx.filesDir
                                val f = session.exportJsonFile(dir)
                                lastFile = f
                                status = "Saved: ${f.name}"
                            } catch (e: Exception) {
                                status = "Export failed: ${e.message}"
                            }
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text("Export file", color = AppColors.TextPrimary) }
                    TextButton(onClick = onDismiss, modifier = Modifier.weight(1f)) {
                        Text("CLOSE", color = AppColors.TextPrimary)
                    }
                }
                Row {
                    TextButton(
                        onClick = {
                            val f = lastFile
                            if (f != null) {
                                val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", f)
                                val intent = Intent(Intent.ACTION_SEND).apply {
                                    type = "application/json"
                                    putExtra(Intent.EXTRA_STREAM, uri)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                ctx.startActivity(Intent.createChooser(intent, "Share profiler report"))
                            } else {
                                status = "Export a file first"
                            }
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text("Share", color = AppColors.TextPrimary) }
                    TextButton(
                        onClick = {
                            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("profiler-report", session.buildJson().toString(2)))
                            status = "JSON copied to clipboard"
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text("Copy JSON", color = AppColors.TextPrimary) }
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}
