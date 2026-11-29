package com.aprax.teledrive.update

import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import com.aprax.teledrive.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** What the updater knows about the newest published build. */
data class UpdateInfo(
    val tagName: String,
    val versionCode: Int,
    val downloadUrl: String,
    val sizeBytes: Long
)

/** Stage of an in-app update. */
sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(val info: UpdateInfo) : UpdateState
    data object Downloading : UpdateState
    /** The APK is on disk and the system installer should now be shown. */
    data class ReadyToInstall(val apk: File) : UpdateState
    data class Failed(val message: String) : UpdateState
}

/**
 * Downloads the newest APK from the project's GitHub Releases and hands it to the
 * system installer.
 *
 * The installer replaces the running app in place, so the user keeps their session,
 * their indexed files and their stored credentials — no uninstall step. That only
 * works when the new APK is signed with the same key as the installed one, which is
 * why CI reuses a cached keystore (see `.github/workflows/build-apk.yml`).
 *
 * This is not a silent self-update: the user confirms the install in the normal
 * Android prompt, which is both what Play policy expects and what keeps the app
 * free of the REQUEST_INSTALL_PACKAGES install-in-background abuse.
 */
class ApkUpdater(private val context: Context) {

    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    private val apkFile: File get() = File(context.getExternalFilesDir(null) ?: context.filesDir, DOWNLOAD_NAME)

    /**
     * Looks for a release newer than this build.
     *
     * Failures are reported as [UpdateState.Failed] rather than thrown: an update
     * check must never get in the way of using the app.
     */
    fun checkForUpdate() {
        if (_state.value is UpdateState.Checking || _state.value is UpdateState.Downloading) return
        _state.value = UpdateState.Checking
        Thread {
            _state.value = try {
                val latest = fetchLatestRelease()
                if (latest == null) {
                    UpdateState.Failed("No published release found")
                } else if (latest.versionCode <= BuildConfig.VERSION_CODE) {
                    UpdateState.UpToDate
                } else {
                    UpdateState.Available(latest)
                }
            } catch (t: Throwable) {
                UpdateState.Failed(t.message ?: "Update check failed")
            }
        }.start()
    }

    /** Downloads the release APK in the background through DownloadManager. */
    fun download(info: UpdateInfo) {
        if (_state.value is UpdateState.Downloading) return
        _state.value = UpdateState.Downloading
        apkFile.delete()
        apkFile.parentFile?.mkdirs()

        val request = DownloadManager.Request(Uri.parse(info.downloadUrl))
            .setTitle("TeleDrive ${info.tagName}")
            .setDescription("Downloading app update")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
            .setDestinationInExternalFilesDir(context, null, DOWNLOAD_NAME)
            .setMimeType(APK_MIME)

        val manager = context.getSystemService(DownloadManager::class.java)
        val id = manager.enqueue(request)

        // DownloadManager reports completion through a broadcast; the receiver only
        // lives for this one download, so it removes itself.
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                val finishedId = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L)
                if (finishedId != id) return
                runCatching { context.unregisterReceiver(this) }
                val apk = apkFile
                _state.value = if (apk.isFile && apk.length() > 0) {
                    UpdateState.ReadyToInstall(apk)
                } else {
                    UpdateState.Failed("The update did not download correctly")
                }
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(receiver, IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE), Context.RECEIVER_NOT_EXPORTED)
        } else {
            context.registerReceiver(receiver, IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE))
        }
    }

    /**
     * Opens the system installer for the downloaded APK.
     *
     * The FileProvider URI is required since Android 7: a `file://` extra makes the
     * installer throw FileUriExposedException.
     */
    fun install(apk: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apk)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, APK_MIME)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    /**
     * Opens the system screen where the user allows installs from this app.
     *
     * Android 8+ gates unknown-source installs on a per-app permission the user
     * grants in Settings. Launching the installer without it shows a bare "can't
     * open file" with no hint about the cause, so the card offers this as a visible
     * fallback instead of leaving a failed install unexplained.
     *
     * Some OEM builds do not ship [android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES],
     * so the app's own details page is used as a fallback; without it, tapping the
     * button would throw and leave the user with no way forward.
     */
    fun openInstallSettings() {
        val direct = Intent(
            android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val fallback = Intent(
            android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val chosen = if (direct.resolveActivity(context.packageManager) != null) direct else fallback
        runCatching { context.startActivity(chosen) }
    }

    /** Dismisses a terminal state so the card returns to its default look. */
    fun reset() {
        _state.value = UpdateState.Idle
    }

    /**
     * Clears a download that never reported back.
     *
     * [download]'s receiver is the only thing that leaves [UpdateState.Downloading],
     * and it only fires on success. If DownloadManager fails (no space, HTTP error,
     * or the download is dropped) no broadcast ever arrives and the card is stuck
     * forever with no way to retry — so the UI offers an explicit cancel that
     * re-arms the state. The partial file is removed so the next attempt starts clean.
     */
    fun cancelDownload() {
        runCatching { apkFile.delete() }
        _state.value = UpdateState.Idle
    }

    // ------------------------------------------------------------------ network

    /**
     * Reads the latest release from the GitHub API.
     *
     * `versionCode` is parsed from the tag (`v0.1.123` -> 123) because that is what
     * CI puts in both the tag and the APK's version code.
     */
    private fun fetchLatestRelease(): UpdateInfo? {
        val connection = (URL(LATEST_RELEASE_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15_000
            readTimeout = 15_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "TeleDrive-Android")
        }
        try {
            if (connection.responseCode !in 200..299) {
                throw IllegalStateException("GitHub returned ${connection.responseCode}")
            }
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            val root = JSONObject(body)
            val tag = root.optString("tag_name")
            val assets = root.optJSONArray("assets") ?: return null
            for (index in 0 until assets.length()) {
                val asset = assets.optJSONObject(index) ?: continue
                if (!asset.optString("name").endsWith(".apk")) continue
                val url = asset.optString("browser_download_url").takeIf { it.isNotBlank() } ?: continue
                return UpdateInfo(
                    tagName = tag,
                    versionCode = versionCodeFromTag(tag),
                    downloadUrl = url,
                    sizeBytes = asset.optLong("size", 0L)
                )
            }
            return null
        } finally {
            connection.disconnect()
        }
    }

    private fun versionCodeFromTag(tag: String): Int =
        tag.substringAfterLast('.').toIntOrNull() ?: 0

    private companion object {
        const val LATEST_RELEASE_URL = "https://api.github.com/repos/thesynixpro/teledrive/releases/latest"
        const val DOWNLOAD_NAME = "teledrive-update.apk"
        const val APK_MIME = "application/vnd.android.package-archive"
    }
}
