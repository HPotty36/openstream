package dev.openstream

import android.app.Application
import android.net.Uri
import dev.openstream.captions.SubtitleFiles
import dev.openstream.captions.enqueueSubtitles
import dev.openstream.feed.FeedRefresher
import dev.openstream.library.Library
import dev.openstream.platform.PlatformId
import dev.openstream.platform.StreamingPlatform
import dev.openstream.platform.youtube.YouTubePlatform
import dev.openstream.settings.AppSettings
import dev.openstream.settings.SecretStore
import dev.openstream.subtitles.AudioExtractor
import dev.openstream.subtitles.GapFill
import dev.openstream.subtitles.JobStore
import dev.openstream.subtitles.ModelFiles
import dev.openstream.subtitles.Preroll
import dev.openstream.subtitles.KanariaEngine
import dev.openstream.subtitles.SileroSplitter
import dev.openstream.subtitles.Stage
import dev.openstream.subtitles.SubtitleJob
import dev.openstream.subtitles.SubtitlePipeline
import dev.openstream.translate.Translator
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

class App : Application(), coil3.SingletonImageLoader.Factory {
    /** Images as Coil loads them by default, plus GIFs and animated WebP (comment GIFs) that move. */
    override fun newImageLoader(context: coil3.PlatformContext): coil3.ImageLoader =
        coil3.ImageLoader.Builder(context).components {
            if (android.os.Build.VERSION.SDK_INT >= 28) add(coil3.gif.AnimatedImageDecoder.Factory())
            else add(coil3.gif.GifDecoder.Factory())
        }.build()

    /** For work that has to finish even when the screen that started it is gone. */
    val scope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + Dispatchers.Main.immediate +
            kotlinx.coroutines.CoroutineExceptionHandler { _, e -> android.util.Log.e("OpenStream", "Uncaught coroutine error", e) },
    )
    val secrets: SecretStore by lazy { SecretStore() }
    val settings: AppSettings by lazy { AppSettings(this, secrets) }
    val library: Library by lazy { Library(this) }

    val http: OkHttpClient by lazy { OkHttpClient.Builder().readTimeout(30, TimeUnit.SECONDS).build() }
    val youtube: StreamingPlatform by lazy { YouTubePlatform(http) }

    val chzzk: StreamingPlatform by lazy { dev.openstream.platform.chzzk.ChzzkPlatform(http) }

    val twitch: StreamingPlatform by lazy { dev.openstream.platform.twitch.TwitchPlatform(http) }

    val vk: StreamingPlatform by lazy { dev.openstream.platform.vk.VkPlatform(http) }

    /** In the order the search offers them. */
    val platforms: List<StreamingPlatform> by lazy { listOf(youtube, chzzk, twitch, vk) }

    /** Null for a platform this build does not know. */
    fun platform(id: PlatformId): StreamingPlatform? = platforms.firstOrNull { it.id == id }

    val downloads: dev.openstream.download.Downloads by lazy { dev.openstream.download.Downloads(this, http, scope, ::forgetSubtitles) }

    val subtitleJobs: JobStore by lazy { JobStore(File(filesDir, "subtitles")) }
    val models: ModelFiles by lazy { ModelFiles(File(filesDir, "models/kanaria-v1")) }
    val subtitleFiles: SubtitleFiles by lazy { SubtitleFiles(this, subtitleJobs) }

    // The key is looked up when the translation starts, not when the job does: a key saved while a long video is
    // being transcribed is then used for it. Without one the translator fails with the no-key message, which waits.
    val pipeline: SubtitlePipeline by lazy {
        SubtitlePipeline(
            store = subtitleJobs,
            cacheRoot = File(cacheDir, "subtitles"),
            models = models,
            extract = { uri, out, progress -> AudioExtractor(this).extract(Uri.parse(uri), out, progress) },
            engine = { hotwords -> KanariaEngine(models.dir, hotwords) },
            splitter = { GapFill(Preroll(SileroSplitter(models.file("silero_vad.onnx")))) },
            glossary = { library.glossary() },
            translate = translator::translateSubtitles,
            publish = subtitleFiles::publish,
            frames = { uri -> if (settings.subtitlesScreenText.value) dev.openstream.captions.VideoFrames(this, Uri.parse(uri)) else null },
            readPictures = translator::readScreen,
        )
    }

    /**
     * Puts a video in the subtitles queue; one that failed or waited for a key goes on from where it stopped. A video
     * the app may not be able to open later (shared from another app) has its audio taken out right away.
     */
    fun queueSubtitles(uri: Uri, title: String) {
        scope.launch(Dispatchers.IO) {
            val key = uri.toString()
            val job = subtitleJobs.get(key)?.copy(stage = Stage.QUEUED, progress = 0f, error = null)
                ?: SubtitleJob(key, title, createdAt = System.currentTimeMillis())
            subtitleJobs.put(job)
            val chargingOnly = settings.subtitlesChargingOnly.value
            if (!subtitleFiles.lastingAccess(uri)) {
                pipeline.extractNow(job)
            }
            enqueueSubtitles(this@App, chargingOnly)
        }
    }

    /**
     * Puts every finished job back in the queue to be translated again with the glossary as it is now. The transcript
     * is kept, so only the translation runs, and the published SRT is written over.
     */
    fun retranslateSubtitles() {
        scope.launch(Dispatchers.IO) {
            val count = subtitleJobs.requeue(Stage.DONE) { File(subtitleJobs.dir(it.uri), "ko.srt").delete() }
            if (count > 0) enqueueSubtitles(this@App, settings.subtitlesChargingOnly.value)
        }
    }

    /**
     * Makes a finished video's subtitles again from the sound up, as the app hears and times speech now. The
     * published SRT is written over when the new one is done.
     */
    fun remakeSubtitles(uri: Uri, title: String) {
        scope.launch(Dispatchers.IO) {
            val key = uri.toString()
            if (subtitleJobs.get(key)?.stage != Stage.DONE) return@launch
            listOf("transcript.json", "ko.srt").forEach { File(subtitleJobs.dir(key), it).delete() }
            val job = subtitleJobs.get(key)?.copy(stage = Stage.QUEUED, progress = 0f, error = null)
                ?: SubtitleJob(key, title, createdAt = System.currentTimeMillis())
            subtitleJobs.put(job)
            val chargingOnly = settings.subtitlesChargingOnly.value
            if (!subtitleFiles.lastingAccess(uri)) pipeline.extractNow(job)
            enqueueSubtitles(this@App, chargingOnly)
        }
    }

    /** Jobs that stopped for want of a (working) API key go on once one is saved. */
    private fun resumeWaitingSubtitles() {
        scope.launch(Dispatchers.IO) {
            if (subtitleJobs.requeue(Stage.WAITING_FOR_KEY) > 0) enqueueSubtitles(this@App, settings.subtitlesChargingOnly.value)
        }
    }

    /** A deleted video takes its subtitles with it. */
    private fun forgetSubtitles(uri: Uri) {
        val key = uri.toString()
        subtitleJobs.get(key)?.let(subtitleFiles::forget)
        subtitleJobs.remove(key)
    }

    val feed: FeedRefresher by lazy { FeedRefresher(library, ::platform, settings, scope) }

    val sponsorBlock: dev.openstream.sponsor.SponsorBlock by lazy { dev.openstream.sponsor.SponsorBlock(http) }

    val updater: dev.openstream.update.Updater by lazy {
        dev.openstream.update.Updater(
            installedVersion = BuildConfig.VERSION_NAME,
            // A debug build is a different app id; the release APK would install beside it, not over it.
            enabled = !BuildConfig.DEBUG,
            dir = java.io.File(cacheDir, "update"),
            install = { dev.openstream.update.installApk(this, it) },
            lastCheck = { settings.lastUpdateCheck },
            saveLastCheck = { settings.lastUpdateCheck = it },
            http = http,
        )
    }

    override fun onCreate() {
        super.onCreate()
        // The speech model before 0.8.0: 160 MB nothing reads any more, cleaned off the main thread.
        scope.launch(Dispatchers.IO) { File(filesDir, "models/reazonspeech-k2-v2").deleteRecursively() }
        // Keeps the background check registered across updates and restarts; it does nothing when the switch is off.
        if (settings.notifyUpdates.value) dev.openstream.notify.scheduleUpdates(this, true)
        // Only a key saved from now on counts; the one there at start has already had its chance.
        scope.launch { settings.apiKeyHint.drop(1).filterNotNull().collect { resumeWaitingSubtitles() } }
    }

    /** Key codes of player shortcuts, from the activity that sees the keys to the video that acts on them. */
    val playerKeys = MutableSharedFlow<Int>(extraBufferCapacity = 8)
    /** True while a video is the screen in front; only then do the shortcut keys belong to the player. */
    @Volatile var watching = false

    /** True while the video in front is playing; leaving the app then can shrink it into a small window. */
    val playing = kotlinx.coroutines.flow.MutableStateFlow(false)
    /** True while the app is shown as that small window; the screen then draws nothing but the video. */
    val inPip = kotlinx.coroutines.flow.MutableStateFlow(false)

    val autoTranslate: dev.openstream.translate.AutoTranslate by lazy { dev.openstream.translate.AutoTranslate(this, translator, scope) }

    // A batch of comments takes longer than a page load, so translation waits longer for its answer.
    val translator: Translator by lazy {
        Translator(http.newBuilder().readTimeout(90, TimeUnit.SECONDS).build(), settings::apiKeyBlocking)
    }
}
