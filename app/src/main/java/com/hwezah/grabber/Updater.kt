package com.hwezah.grabber

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.IntentCompat
import com.hwezah.grabber.engine.Http
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.Request
import org.json.JSONObject
import java.io.File

/**
 * Updates from GitHub: the grabber-latest release says its versionCode; when it's newer than this build,
 * a bar offers it, and one tap downloads the APK and hands it to Android's installer.
 */
object Updater {
    sealed interface Status {
        data object None : Status
        data class Ready(val code: Int, val url: String, val size: Long) : Status
        data class Downloading(val pct: Int, val done: Long = 0, val total: Long = 0) : Status
        data object Installing : Status
        data object NeedsPermission : Status
        data class Failed(val message: String) : Status
        /** Fetched and waiting: Install opens Android's prompt. */
        data class Downloaded(val code: Int, val file: File) : Status
    }

    /** The app, so a found update can start downloading on its own. */
    @Volatile var app: Context? = null
    /** One line about the build, from its release notes ("What's new: …"). */
    var summary by mutableStateOf("")
    /** The newest build fetched, kept for Install and for Retry after a cancelled install. */
    @Volatile var fetched: Status.Downloaded? = null
    private val retries = HashMap<Int, Int>()

    private const val RELEASE = "https://api.github.com/repos/Hwezah/Grabber/releases/tags/grabber-latest"
    var status by mutableStateOf<Status>(Status.None)
    /**
     * When Android needs the viewer to confirm the install, the intent that opens its prompt. A background
     * [BroadcastReceiver] often can't start that Activity on Android 10+ (the prompt silently never showed and the bar
     * sat on "Installing…" forever), so it's handed to the foreground [UpdateBar], which launches it reliably and keeps
     * it so the viewer can re-open the prompt if they dismissed it.
     */
    var confirmIntent by mutableStateOf<android.content.Intent?>(null)
    var dismissed by mutableStateOf(false)
    private var lastCheck = 0L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Asks GitHub, at most once a minute unless [force]. */
    fun check(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastCheck < 60_000) return
        if (status is Status.Downloading || status is Status.Installing || status is Status.Downloaded) return
        lastCheck = now
        scope.launch {
            runCatching {
                val body = Http.client.newCall(Request.Builder().url(RELEASE).header("Accept", "application/vnd.github+json").build()).execute().use { it.body!!.string() }
                val json = JSONObject(body)
                val code = Regex("""versionCode (\d+)""").find(json.optString("body"))?.groupValues?.get(1)?.toInt() ?: return@runCatching
                if (code <= BuildConfig.VERSION_CODE) {
                    if (force) status = Status.Failed("You have the latest build ($code)")
                    return@runCatching
                }
                val assets = json.getJSONArray("assets")
                val byName = (0 until assets.length()).map { assets.getJSONObject(it) }.associateBy { it.getString("name") }
                val pick = Build.SUPPORTED_ABIS.firstNotNullOfOrNull { byName["Grabber-$it.apk"] } ?: byName["Grabber-universal.apk"] ?: return@runCatching
                summary = Regex("""^(?:Summary|What's new): (.+)$""", RegexOption.MULTILINE).find(json.optString("body"))?.groupValues?.get(1)
                    ?.trim()?.replace(Regex("""^(Phone|Core|CI)\s*:\s*""", RegexOption.IGNORE_CASE), "").orEmpty()
                fetched?.takeIf { it.code == code && it.file.exists() }?.let { status = it; dismissed = false; return@runCatching }
                val ready = Status.Ready(code, pick.getString("browser_download_url"), pick.optLong("size"))
                status = ready
                dismissed = false
                // Fetched in the background straight away; the bar says "Update ready" when it's done.
                app?.let { fetch(it, ready) }
            }.onFailure { if (force) status = Status.Failed(it.message ?: "Couldn't reach GitHub") }
        }
    }

    /** Install, Retry: installs what's fetched, or fetches it first. */
    fun update(context: Context) {
        val done = fetched?.takeIf { it.file.exists() }
        if (done != null) return installNow(context, done)
        (status as? Status.Ready ?: last)?.let { fetch(context, it) }
    }

    private fun installNow(context: Context, done: Status.Downloaded) {
        val app = context.applicationContext
        if (Build.VERSION.SDK_INT >= 26 && !app.packageManager.canRequestPackageInstalls()) {
            status = Status.NeedsPermission
            runCatching {
                context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + app.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            // Back to ready so the next tap goes ahead once allowed.
            scope.launch { kotlinx.coroutines.delay(800); status = done }
            return
        }
        status = Status.Installing
        scope.launch {
            runCatching { install(app, done.file) }.onFailure { status = Status.Failed("Couldn't install: ${it.message}") }
        }
    }

    private fun fetch(context: Context, ready: Status.Ready) {
        val app = context.applicationContext
        last = ready
        status = Status.Downloading(0)
        // In the download service: kept alive with the app in the background, like any download.
        runCatching {
            androidx.core.content.ContextCompat.startForegroundService(app, Intent(app, DownloadService::class.java).setAction(DownloadService.UPDATE))
        }.onFailure { status = Status.Failed("Couldn't start the update: ${it.message}") }
    }

    /** The update we're fetching, so Retry can carry on with it. */
    @Volatile var last: Status.Ready? = null
    private var segments = mutableListOf<com.hwezah.grabber.engine.Segment>()
    private var segmentsFor: String? = null

    /** Called by the download service: fetch the APK (resuming across failures); Install is then a tap away. */
    suspend fun fetchAndInstall(context: Context) {
        val ready = last ?: return
        try {
            val file = File(context.cacheDir, "update.apk")
            val info = Http.probe(ready.url)
            if (segmentsFor != info.finalUrl.substringBefore('?') + ready.code) {
                segments = mutableListOf()
                segmentsFor = info.finalUrl.substringBefore('?') + ready.code
                file.delete()
            }
            var tries = 0
            while (true) {
                try {
                    java.io.RandomAccessFile(file, "rw").channel.use { ch ->
                        val dl = com.hwezah.grabber.engine.HttpDownload(
                            url = info.finalUrl, headers = emptyMap(), size = info.size, resumable = info.resumable,
                            sink = com.hwezah.grabber.engine.ChannelSink(ch), segments = segments, connections = 8,
                            limiter = com.hwezah.grabber.engine.RateLimiter(),
                        )
                        kotlinx.coroutines.coroutineScope {
                            val ticker = launch {
                                while (true) {
                                    if (info.size > 0) dl.downloaded().let { d -> status = Status.Downloading((d * 100 / info.size).toInt(), d, info.size) }
                                    kotlinx.coroutines.delay(500)
                                }
                            }
                            try { dl.run() } finally { ticker.cancel() }
                        }
                    }
                    break
                } catch (e: java.io.IOException) {
                    if (++tries > 3) throw e
                    kotlinx.coroutines.delay(2000L * tries)
                }
            }
            segments = mutableListOf()
            segmentsFor = null
            // An error page instead of an APK (every APK is a zip, starting "PK").
            val head = ByteArray(2).also { b -> file.inputStream().use { it.read(b) } }
            if (head[0] != 'P'.code.toByte() || head[1] != 'K'.code.toByte()) { file.delete(); error("the file wasn't an app") }
            retries.remove(ready.code)
            Status.Downloaded(ready.code, file).let { fetched = it; status = it; dismissed = false }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            segments = mutableListOf()
            segmentsFor = null
            val msg = e.message.orEmpty()
            // Each push replaces the release's files, so for a minute or so the link answers 404.
            status = Status.Failed((if (e is java.io.FileNotFoundException || "404" in msg) "the build was still being published" else msg.ifBlank { "network" }).take(80))
            // Tries again by itself, up to 3 times a minute apart.
            val n = (retries[ready.code] ?: 0) + 1
            retries[ready.code] = n
            if (n <= 3) scope.launch {
                kotlinx.coroutines.delay(60_000L)
                if (status is Status.Failed) app?.let { update(it) }
            }
        }
    }

    private fun install(context: Context, apk: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("grabber.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            val pending = PendingIntent.getBroadcast(context, id, Intent(context, UpdateReceiver::class.java), flags)
            session.commit(pending.intentSender)
        }
    }
}

/** Android's answer from the installer: show its confirm screen, or say what went wrong. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                // Hand it to the foreground bar (which can reliably start the prompt), and also try here — a background
                // start is often blocked on Android 10+, which left the prompt never showing and "Installing…" stuck.
                Updater.confirmIntent = confirm
                confirm?.let { runCatching { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
            }
            PackageInstaller.STATUS_SUCCESS -> { Updater.confirmIntent = null; Updater.status = Updater.Status.None }
            else -> { Updater.confirmIntent = null; Updater.status = Updater.Status.Failed(intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "Install cancelled") }
        }
    }
}
