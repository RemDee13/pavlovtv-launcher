package io.github.remdee13.pavlovtv.update

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.pm.PackageInfoCompat
import io.github.remdee13.pavlovtv.BuildConfig
import io.github.remdee13.pavlovtv.data.Http
import io.github.remdee13.pavlovtv.data.str
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** A version published on GitHub Releases. */
data class Release(
    val version: String,
    val notes: String,
    val apkUrl: String,
    val size: Long,
    /** SHA-256 of the APK as GitHub reports it, hex, when it does. */
    val sha256: String?,
)

enum class UpdatePhase { IDLE, CHECKING, UP_TO_DATE, AVAILABLE, DOWNLOADING, INSTALLING, NEEDS_PERMISSION, FAILED }

enum class UpdateError { NETWORK, BAD_FILE, SIGNATURE, INSTALL }

data class UpdateState(
    val phase: UpdatePhase = UpdatePhase.IDLE,
    /** The newer version, once one is known. */
    val release: Release? = null,
    /** 0..1 while downloading. */
    val progress: Float = 0f,
    val error: UpdateError? = null,
)

/**
 * Updates from GitHub Releases, for everyone who sideloaded PavlovTV.
 *
 * Checks the latest release at most twice a day, downloads the APK only when the user presses
 * Update, makes sure it is a newer PavlovTV signed with the same key, and hands it to Android's
 * package installer. Android asks to confirm; on Android 12 and newer, once PavlovTV has
 * installed an update itself, later ones go in without the prompt.
 */
class UpdateRepository(private val context: Context, private val http: Http, private val scope: CoroutineScope) {
    private val prefs = context.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private val dir = File(context.cacheDir, "update")
    private val _state = MutableStateFlow(UpdateState())
    val state: StateFlow<UpdateState> = _state
    private var job: Job? = null

    /** Debug builds have another package name and key: GitHub's APK can never replace them. */
    val supported: Boolean = !BuildConfig.DEBUG

    init {
        scope.launch(Dispatchers.IO) {
            // Whatever is left here was installed already or abandoned.
            dir.listFiles()?.forEach { it.delete() }
            // A release found earlier keeps its button even before the next check.
            val saved = saved()
            if (supported && saved != null && isNewer(saved.version, BuildConfig.VERSION_NAME)) {
                _state.value = UpdateState(UpdatePhase.AVAILABLE, saved)
            } else {
                prefs.edit().remove(KEY_RELEASE).apply()
            }
        }
    }

    /** Asks GitHub if the last check is old enough and the user left automatic checks on. */
    fun checkIfDue(enabled: Boolean) {
        if (!supported || !enabled) return
        if (System.currentTimeMillis() - prefs.getLong(KEY_LAST_CHECK, 0) < CHECK_EVERY_MS) return
        check(manual = false)
    }

    /** [manual]: the user pressed the button, so show progress and errors. */
    fun check(manual: Boolean = true) {
        if (!supported || busy()) return
        val before = _state.value
        if (manual) _state.value = UpdateState(UpdatePhase.CHECKING)
        job = scope.launch {
            val release = try {
                latest()
            } catch (e: Exception) {
                // Offline or rate-limited: try again in an hour, not at every return to home.
                prefs.edit().putLong(KEY_LAST_CHECK, System.currentTimeMillis() - CHECK_EVERY_MS + RETRY_MS).apply()
                settle(if (manual) UpdateState(UpdatePhase.FAILED, before.release, error = UpdateError.NETWORK) else before)
                return@launch
            }
            prefs.edit().putLong(KEY_LAST_CHECK, System.currentTimeMillis()).apply()
            if (release != null && isNewer(release.version, BuildConfig.VERSION_NAME)) {
                save(release)
                settle(UpdateState(UpdatePhase.AVAILABLE, release))
            } else {
                prefs.edit().remove(KEY_RELEASE).apply()
                settle(UpdateState(if (manual) UpdatePhase.UP_TO_DATE else UpdatePhase.IDLE))
            }
        }
    }

    /** A check that ends while the update downloads or installs must not reset it. */
    private fun settle(state: UpdateState) {
        val phase = _state.value.phase
        if (phase != UpdatePhase.DOWNLOADING && phase != UpdatePhase.INSTALLING) _state.value = state
    }

    /** Android lets PavlovTV install APKs ("Unknown sources" is on for it). */
    fun canInstall(): Boolean = runCatching { context.packageManager.canRequestPackageInstalls() }.getOrDefault(false)

    /**
     * Downloads and installs the found release. Returns false when Android does not let
     * PavlovTV install apps yet: open [openPermissionScreen], the update goes on after it.
     */
    fun install(): Boolean {
        val release = _state.value.release ?: return true
        if (busy()) return true
        // Android's confirmation screen is up, or the system is still installing.
        if (_state.value.phase == UpdatePhase.INSTALLING && sessionOpen()) return true
        if (!canInstall()) {
            _state.value = UpdateState(UpdatePhase.NEEDS_PERMISSION, release)
            return false
        }
        // Set before launching, so a second press can't start a second download.
        _state.value = UpdateState(UpdatePhase.DOWNLOADING, release)
        job = scope.launch {
            val file = try {
                download(release)
            } catch (e: Exception) {
                fail(release, UpdateError.NETWORK)
                return@launch
            }
            val problem = withContext(Dispatchers.IO) { runCatching { verify(file, release) }.getOrDefault(UpdateError.BAD_FILE) }
            if (problem != null) {
                file.delete()
                fail(release, problem)
                return@launch
            }
            _state.value = UpdateState(UpdatePhase.INSTALLING, release, 1f)
            try {
                withContext(Dispatchers.IO) { commit(file) }
            } catch (e: Exception) {
                fail(release, UpdateError.INSTALL)
            }
        }
        return true
    }

    /** Back from the "Unknown sources" screen: carry on if the user allowed it. */
    fun onResume() {
        if (_state.value.phase == UpdatePhase.NEEDS_PERMISSION && canInstall()) install()
    }

    /** The per-app "Unknown sources" switch, or the security page on TVs without it. */
    fun openPermissionScreen(activity: Activity) {
        val perApp = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
        listOf(perApp, Intent(Settings.ACTION_SECURITY_SETTINGS), Intent(Settings.ACTION_SETTINGS)).firstOrNull { intent ->
            runCatching { activity.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
        }
    }

    /** From [InstallReceiver]. A successful update restarts the app, so success rarely arrives here. */
    internal fun onInstallResult(success: Boolean, aborted: Boolean = false) {
        val release = _state.value.release
        _state.value = when {
            success -> UpdateState(UpdatePhase.IDLE)
            aborted -> UpdateState(UpdatePhase.AVAILABLE, release)
            else -> UpdateState(UpdatePhase.FAILED, release, error = UpdateError.INSTALL)
        }
    }

    private fun busy() = _state.value.phase == UpdatePhase.CHECKING || _state.value.phase == UpdatePhase.DOWNLOADING

    @Volatile
    private var sessionId = -1

    private fun sessionOpen(): Boolean =
        sessionId >= 0 && runCatching { context.packageManager.packageInstaller.getSessionInfo(sessionId) }.getOrNull() != null

    private fun fail(release: Release, error: UpdateError) {
        _state.value = UpdateState(UpdatePhase.FAILED, release, error = error)
    }

    private suspend fun latest(): Release? {
        // /latest skips drafts and pre-releases.
        val json = http.getJson(LATEST_URL).jsonObject
        if (json["draft"]?.jsonPrimitive?.boolean == true || json["prerelease"]?.jsonPrimitive?.boolean == true) return null
        val tag = json.str("tag_name") ?: return null
        val asset = json["assets"]?.jsonArray?.map { it.jsonObject }?.firstOrNull { it.str("name") == APK_NAME } ?: return null
        return Release(
            version = tag.removePrefix("v"),
            notes = cleanNotes(json.str("body")),
            apkUrl = asset.str("browser_download_url") ?: return null,
            size = asset["size"]?.jsonPrimitive?.long ?: 0L,
            sha256 = asset.str("digest")?.takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")?.lowercase(),
        )
    }

    private suspend fun download(release: Release): File = withContext(Dispatchers.IO) {
        dir.mkdirs()
        dir.listFiles()?.forEach { it.delete() }
        val file = File(dir, "PavlovTV-${release.version}.apk")
        // No HTTP cache: a 2 MB APK would push weather and news out of its 12 MB.
        val client = http.client.newBuilder().cache(null).build()
        client.newCall(Request.Builder().url(release.apkUrl).build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val body = response.body ?: throw IOException("Empty body")
            val total = body.contentLength().takeIf { it > 0 } ?: release.size
            if (total > MAX_APK_BYTES) throw IOException("Too large")
            body.byteStream().use { input ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var done = 0L
                    var shown = 0f
                    while (true) {
                        ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        done += n
                        if (done > MAX_APK_BYTES) throw IOException("Too large")
                        if (total > 0) {
                            val progress = (done.toFloat() / total).coerceAtMost(1f)
                            if (progress - shown >= 0.02f) {
                                shown = progress
                                _state.value = _state.value.copy(progress = progress)
                            }
                        }
                    }
                }
            }
        }
        file
    }

    /** Null when [file] is a newer PavlovTV signed with the key of the installed one. */
    private fun verify(file: File, release: Release): UpdateError? {
        if (release.sha256 != null && sha256(file) != release.sha256) return UpdateError.BAD_FILE
        val pm = context.packageManager
        @Suppress("DEPRECATION")
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val archive = pm.getPackageArchiveInfo(file.path, flags) ?: return UpdateError.BAD_FILE
        val installed = runCatching { pm.getPackageInfo(context.packageName, flags) }.getOrNull() ?: return UpdateError.INSTALL
        if (archive.packageName != context.packageName) return UpdateError.BAD_FILE
        if (PackageInfoCompat.getLongVersionCode(archive) <= PackageInfoCompat.getLongVersionCode(installed)) return UpdateError.BAD_FILE
        val theirs = signers(archive)
        // Android refuses a different key anyway; checking first gives a clear message instead of a failed install.
        if (theirs.isNotEmpty() && theirs != signers(installed)) return UpdateError.SIGNATURE
        return null
    }

    @Suppress("DEPRECATION")
    private fun signers(info: PackageInfo): Set<String> {
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo?.apkContentsSigners
        } else {
            info.signatures
        }
        return signatures.orEmpty().map { hex(MessageDigest.getInstance("SHA-256").digest(it.toByteArray())) }.toSet()
    }

    private fun commit(file: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(file.length())
            // Android 12+: no prompt once PavlovTV is the app that installed itself.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        sessionId = id
        try {
            installer.openSession(id).use { session ->
                session.openWrite("base.apk", 0, file.length()).use { output ->
                    file.inputStream().use { it.copyTo(output) }
                    session.fsync(output)
                }
                val intent = Intent(context, InstallReceiver::class.java).setPackage(context.packageName)
                val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
                val callback = PendingIntent.getBroadcast(context, id, intent, PendingIntent.FLAG_UPDATE_CURRENT or mutable)
                session.commit(callback.intentSender)
            }
        } catch (e: Exception) {
            runCatching { installer.abandonSession(id) }
            throw e
        }
    }

    private fun save(release: Release) {
        prefs.edit()
            .putString(KEY_RELEASE, listOf(release.version, release.apkUrl, release.size.toString(), release.sha256.orEmpty(), release.notes).joinToString(SEP))
            .apply()
    }

    private fun saved(): Release? {
        val parts = prefs.getString(KEY_RELEASE, null)?.split(SEP) ?: return null
        if (parts.size < 5) return null
        return Release(parts[0], parts.drop(4).joinToString(SEP), parts[1], parts[2].toLongOrNull() ?: 0L, parts[3].ifEmpty { null })
    }

    companion object {
        private const val LATEST_URL = "https://api.github.com/repos/RemDee13/pavlovtv-launcher/releases/latest"
        /** The release workflow always uploads the APK under this name. */
        private const val APK_NAME = "PavlovTV.apk"
        private const val CHECK_EVERY_MS = 12 * 60 * 60_000L
        private const val RETRY_MS = 60 * 60_000L
        private const val MAX_APK_BYTES = 50L * 1024 * 1024
        private const val KEY_LAST_CHECK = "last_check"
        private const val KEY_RELEASE = "release"
        private const val SEP = "\u001F"

        /** "0.10.0" is newer than "0.9.1"; a suffix such as "-debug" is ignored. */
        fun isNewer(candidate: String, current: String): Boolean {
            fun parts(v: String) = v.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
            val a = parts(candidate)
            val b = parts(current)
            for (i in 0 until maxOf(a.size, b.size)) {
                val x = a.getOrElse(i) { 0 }
                val y = b.getOrElse(i) { 0 }
                if (x != y) return x > y
            }
            return false
        }

        /** GitHub's generated notes, readable on a TV: no Markdown, no links, no changelog footer. */
        fun cleanNotes(body: String?): String = body.orEmpty().lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("**Full Changelog**") && !it.startsWith("<!--") }
            .map { line ->
                line.replace(Regex("^#+\\s*"), "")
                    .replace(Regex("^[*-]\\s+"), "• ")
                    .replace(Regex("\\s+by @\\S+ in https://\\S+$"), "")
                    .replace(Regex("\\*\\*(.+?)\\*\\*"), "$1")
            }
            .joinToString("\n")
            .take(700)

        private fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    digest.update(buffer, 0, n)
                }
            }
            return hex(digest.digest())
        }

        private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }
    }
}
