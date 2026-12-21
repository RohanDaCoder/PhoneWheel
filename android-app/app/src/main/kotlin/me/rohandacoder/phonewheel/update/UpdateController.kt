package me.rohandacoder.phonewheel.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import me.rohandacoder.phonewheel.net.UpdateClient
import me.rohandacoder.phonewheel.net.UpdateManifest
import java.io.File

/**
 * In-app GitHub-Releases update flow: check -> download (SHA-256 verified) ->
 * install. The Compose-visible fields are `mutableStateOf`, so the
 * SettingsDialog wiring recomposes as they change. Networking runs on a
 * plain background thread, exactly as before the extraction.
 */
class UpdateController(
    private val context: Context,
    private val currentVersion: String,
) {
    var statusText by mutableStateOf("Not checked yet")
        private set
    var actionLabel by mutableStateOf<String?>("Check")
        private set
    var progressPct by mutableStateOf<Int?>(null)
        private set

    private var pendingManifest: UpdateManifest? = null
    private var pendingApk: File? = null
    private var checkedThisRun = false
    private var busy = false

    /** Auto-check once per process (first composition). */
    fun checkOnce() {
        if (checkedThisRun) return
        checkedThisRun = true
        checkForUpdate()
    }

    fun onAction() {
        when {
            pendingApk != null -> install()
            pendingManifest != null -> download()
            else -> checkForUpdate()
        }
    }

    private fun checkForUpdate() {
        if (busy) return
        busy = true
        statusText = "Checking for updates…"
        actionLabel = null
        Thread {
            try {
                val m = UpdateClient.fetchManifest()
                if (UpdateClient.isNewer(m.version, currentVersion)) {
                    pendingManifest = m
                    statusText = "Version ${m.version} available (${m.apkSize / 1_000_000} MB)"
                    actionLabel = "Download"
                } else {
                    pendingManifest = null
                    statusText = "You're up to date ($currentVersion)"
                    actionLabel = "Check"
                }
            } catch (e: Exception) {
                statusText = "Couldn't check: ${e.message}"
                actionLabel = "Check"
            } finally {
                busy = false
            }
        }.start()
    }

    private fun download() {
        val m = pendingManifest ?: return
        if (busy) return
        busy = true
        val dest = File(context.cacheDir, "updates")
        statusText = "Downloading ${m.version}…"
        progressPct = 0
        actionLabel = null
        Thread {
            try {
                val f = UpdateClient.downloadApk(m, dest) { pct -> progressPct = pct }
                pendingApk = f
                statusText = "Downloaded ${m.version} — ready to install"
                actionLabel = "Install"
                progressPct = null
            } catch (e: Exception) {
                statusText = "Download failed: ${e.message}"
                actionLabel = "Download"
                progressPct = null
            } finally {
                busy = false
            }
        }.start()
    }

    private fun install() {
        val f = pendingApk ?: return
        if (!context.packageManager.canRequestPackageInstalls()) {
            statusText = "Allow installs for PhoneWheel in system settings, then tap Install again"
            try {
                context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")))
            } catch (ignored: Exception) { }
            return
        }
        try {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", f)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (e: Exception) {
            statusText = "Couldn't open installer: ${e.message}"
        }
    }
}
