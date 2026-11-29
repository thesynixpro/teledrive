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
import org.json.JSONArray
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
                UpdateState.Failed(describeFailure(t))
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
    /**
     * Opens the system installer for the downloaded APK.
     *
     * The FileProvider URI is required since Android 7: a `file://` extra makes the
     * installer throw FileUriExposedException.
     *
     * On Android 8+ the install silently fails unless the user has already allowed
     * this app to install unknown apps, and the failure looks like a bare "Can't
     * open file" with no explanation. The permission is therefore requested *before*
     * the installer is launched: [canInstallPackages] reports the current state and
     * the caller sends the user to the Settings page when it is still off.
     */
    fun install(apk: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apk)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, APK_MIME)
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
            )
        }
        context.startActivity(intent)
    }

    /**
     * Whether Android will let this app hand an APK to the installer.
     *
     * Always true below Android 8, where the permission does not exist. The
     * permission is granted per app in Settings, so it has to be re-read every time
     * rather than cached: the user can revoke it between updates.
     */
    fun canInstallPackages(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return true
        return context.packageManager.canRequestPackageInstalls()
    }

    /** True when the system ships the per-app install-permission screen. */
    fun hasInstallSettings(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        val direct = Intent(
            android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}")
        )
        return direct.resolveActivity(context.packageManager) != null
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
     * Reads the latest release.
     *
     * Two sources are tried in order because the GitHub API rate-limits
     * unauthenticated callers to 60 requests per hour *per IP*. A shared mobile
     * carrier NAT burns that in minutes, and the API then answers `403` for every
     * check — which is exactly the "GitHub returned 403" the Settings card used to
     * show with no way forward.
     *
     *  1. `releases/latest` — one small JSON document, and the only source that
     *     can see a release that is not marked `Latest`.
     *  2. `releases` — the full list. The same rate limit applies, but a `403`
     *     here falls through to the next step instead of failing the build.
     *  3. The `releases/latest` HTML page, redirected straight to the tag
     *     (`/releases/tag/v0.1.120`), which is *not* on the API rate limit at all.
     *     Tag plus the predictable asset name is enough to update.
     *
     * `versionCode` is parsed from the tag (`v0.1.123` -> 123) because that is what
     * CI puts in both the tag and the APK's version code.
     */
    private fun fetchLatestRelease(): UpdateInfo? {
        var lastError: Throwable? = null

        val fromApi = runCatching { apiLatestRelease() }
        fromApi.getOrNull()?.let { return it }
        fromApi.exceptionOrNull()?.let { lastError = it }

        if ((lastError as? RateLimitedException) != null) {
            // The API is closed to this IP for now; the HTML page still works.
            return latestFromWebPage()
        }

        val fromList = runCatching { apiReleaseList() }
        fromList.getOrNull()?.let { return it }
        fromList.exceptionOrNull()?.let { lastError = it }

        return runCatching { latestFromWebPage() }.getOrElse {
            throw lastError ?: it
        }
    }

    /** Thrown when GitHub says the caller is out of requests, not out of products. */
    private class RateLimitedException(val resetEpochSeconds: Long) :
        IllegalStateException("GitHub rate limit reached")

    private fun apiLatestRelease(): UpdateInfo? {
        val root = getJson(LATEST_RELEASE_URL) { body -> JSONObject(body) }
        return releaseFromJson(root)
    }

    private fun apiReleaseList(): UpdateInfo? {
        val array = getJson(RELEASE_LIST_URL) { body -> JSONArray(body) }
        // The API returns releases newest-first, so the first one with an APK wins.
        for (index in 0 until array.length()) {
            val release = array.optJSONObject(index) ?: continue
            if (release.optBoolean("draft", false)) continue
            val info = releaseFromJson(release)
            if (info != null) return info
        }
        return null
    }

    private fun releaseFromJson(root: JSONObject): UpdateInfo? {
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
    }

    /**
     * Performs one GitHub API GET and parses the body.
     *
     * A `403`/`429` is translated into [RateLimitedException] so the caller can
     * fall back to the HTML page instead of showing a bare status code.
     */
    private fun <T> getJson(url: String, parse: (String) -> T): T {
        val connection = openConnection(url)
        try {
            val code = connection.responseCode
            if (code == 403 || code == 429) {
                val reset = connection.getHeaderField("X-RateLimit-Reset")?.toLongOrNull() ?: 0L
                throw RateLimitedException(reset)
            }
            if (code !in 200..299) throw IllegalStateException("GitHub returned $code")
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            return parse(body)
        } finally {
            connection.disconnect()
        }
    }

    /**
     * Reads the newest tag from the public releases page.
     *
     * GitHub redirects `/releases/latest` to `/releases/tag/<tag>`, so the tag is
     * read from the final URL. The APK asset name is fixed by CI, which makes the
     * download URL predictable. Returns null when the redirect does not lead to a
     * tag, so an unexpected page shape is reported instead of guessed at.
     */
    private fun latestFromWebPage(): UpdateInfo? {
        val connection = openConnection(WEB_LATEST_RELEASE_URL)
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw IllegalStateException("GitHub returned $code")
            val finalUrl = connection.url.toString()
            val tag = finalUrl.substringAfter("/releases/tag/", "")
                .substringBefore('?')
                .trim()
            if (tag.isBlank() || tag == finalUrl) {
                throw IllegalStateException("Could not read the latest version from GitHub")
            }
            return UpdateInfo(
                tagName = tag,
                versionCode = versionCodeFromTag(tag),
                downloadUrl = "$WEB_RELEASES_URL/tag/$tag/$APK_ASSET",
                sizeBytes = 0L
            )
        } finally {
            connection.disconnect()
        }
    }

    private fun openConnection(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15_000
            readTimeout = 15_000
            instanceFollowRedirects = true
            setRequestProperty("Accept", acceptFor(url))
            setRequestProperty("User-Agent", "TeleDrive-Android")
        }

    private fun acceptFor(url: String): String =
        if (url.contains("api.github.com")) "application/vnd.github+json" else "text/html"

    private fun versionCodeFromTag(tag: String): Int =
        tag.substringAfterLast('.').toIntOrNull() ?: 0

    /**
     * Turns a transport failure into something the user can act on.
     *
     * A bare "GitHub returned 403" told the user nothing: the cause is a per-IP
     * request limit, and waiting is the fix. Everything unrecognised is passed
     * through unchanged so a genuine bug is never hidden behind a friendly string.
     */
    private fun describeFailure(t: Throwable): String = when {
        t is RateLimitedException -> "GitHub is temporarily limiting update checks from " +
            "this network. Try again in a few minutes, or open the release page " +
            "from Settings."
        t is java.net.UnknownHostException -> "No internet connection."
        t is java.net.SocketTimeoutException -> "GitHub did not answer in time. Try again."
        else -> t.message?.takeIf { it.isNotBlank() } ?: "Update check failed"
    }

    private companion object {
        const val LATEST_RELEASE_URL = "https://api.github.com/repos/thesynixpro/teledrive/releases/latest"
        const val RELEASE_LIST_URL = "https://api.github.com/repos/thesynixpro/teledrive/releases?per_page=10"
        const val WEB_LATEST_RELEASE_URL = "https://github.com/thesynixpro/teledrive/releases/latest"
        const val WEB_RELEASES_URL = "https://github.com/thesynixpro/teledrive/releases"
        const val APK_ASSET = "app-debug.apk"
        const val DOWNLOAD_NAME = "teledrive-update.apk"
        const val APK_MIME = "application/vnd.android.package-archive"
    }
}
