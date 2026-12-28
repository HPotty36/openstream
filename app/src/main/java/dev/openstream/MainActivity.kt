package dev.openstream

import android.annotation.SuppressLint
import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.IntentCompat
import dev.openstream.captions.EXTRA_SUBTITLE_JOB_KEY
import dev.openstream.captions.ModelDialog
import dev.openstream.captions.isMetered
import dev.openstream.subtitles.Stage
import dev.openstream.subtitles.keyOf
import java.io.File
import kotlinx.coroutines.channels.ReceiveChannel
import android.util.Rational
import androidx.lifecycle.lifecycleScope
import dev.openstream.download.SavedFile
import dev.openstream.settings.LeaveMode
import dev.openstream.watch.LocalScreen
import kotlinx.coroutines.flow.combine
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Subscriptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material.icons.outlined.VideoLibrary
import dev.openstream.channel.ChannelScreen
import dev.openstream.feed.FeedScreen
import dev.openstream.watch.toItem
import dev.openstream.library.ItemList
import dev.openstream.library.LibraryScreen
import kotlinx.coroutines.launch
import dev.openstream.platform.Channel
import dev.openstream.platform.StreamItem
import dev.openstream.search.SearchScreen
import dev.openstream.search.SearchState
import dev.openstream.settings.SettingsScreen
import dev.openstream.ui.AppTheme
import dev.openstream.ui.windowLayout
import dev.openstream.watch.WatchScreen

private val PLAYER_KEYS = setOf(
    KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_K, KeyEvent.KEYCODE_F,
    KeyEvent.KEYCODE_J, KeyEvent.KEYCODE_L, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
)

private fun startDownload(app: App, item: dev.openstream.platform.StreamItem, option: dev.openstream.platform.DownloadOption) {
    val platform = app.platform(item.platform) ?: app.youtube
    val renewal = dev.openstream.watch.StreamRenewal(fetch = {
        kotlinx.coroutines.runBlocking {
            platform.downloads(item.id).flatMap { listOfNotNull(it.videoUrl, it.audioUrl, it.fileUrl) }
        }
    })
    app.downloads.start(item, option, renewal, fresh = { platform.downloads(item.id) })
    android.widget.Toast.makeText(app, "다운로드를 시작했습니다.", android.widget.Toast.LENGTH_SHORT).show()
}

/** What a long press on a video in any list can do. */
private fun itemActions(app: App) = dev.openstream.ui.ItemActions(
    isLater = { app.library.contains(ItemList.LATER, it) },
    // On the app's own scope: the menu that asked is gone before the list is written.
    setLater = { item, save ->
        app.scope.launch { if (save) app.library.put(ItemList.LATER, listOf(item)) else app.library.remove(ItemList.LATER, item) }
        android.widget.Toast.makeText(app, if (save) "나중에 볼 동영상에 저장했습니다." else "나중에 볼 동영상에서 삭제했습니다.", android.widget.Toast.LENGTH_SHORT).show()
    },
    downloadOptions = { (app.platform(it.platform) ?: app.youtube).downloads(it.id) },
    download = { item, option -> startDownload(app, item, option) },
)

class MainActivity : ComponentActivity() {
    /** Videos handed to the app from outside (another app, the subtitles notification), waiting to be opened. */
    private val opened = kotlinx.coroutines.channels.Channel<SavedFile>(capacity = 4)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as App
        if (savedInstanceState == null) {
            app.scope.launch { app.updater.checkIfDue(System.currentTimeMillis()) }
            open(intent)
        }
        setContent {
            val mode by app.settings.themeMode.collectAsState()
            AppTheme(mode) {
                val actions = androidx.compose.runtime.remember { itemActions(app) }
                androidx.compose.runtime.CompositionLocalProvider(
                    dev.openstream.translate.LocalAutoTranslate provides app.autoTranslate,
                    dev.openstream.ui.LocalItemActions provides actions,
                ) {
                    Root(app, opened)
                }
            }
        }
        // From Android 12 the system itself shrinks the app into the small window when it is left,
        // if told beforehand that it may; so the permission follows the playing state.
        if (packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            lifecycleScope.launch {
                combine(app.playing, app.settings.leaveMode) { playing, mode -> playing && mode == LeaveMode.PIP }
                    .collect { runCatching { setPictureInPictureParams(pipParams(it)) } }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        open(intent)
    }

    /** A video opened with or shared to the app, or the one a subtitles notification is about. */
    private fun open(intent: Intent?) {
        intent ?: return
        val app = application as App
        val jobKey = intent.getStringExtra(EXTRA_SUBTITLE_JOB_KEY)
        val video = jobKey?.let { key ->
            app.subtitleJobs.jobs.value.values.firstOrNull { keyOf(it.uri) == key }
                ?.let { SavedFile(Uri.parse(it.uri), it.title, 0, null, false) }
        } ?: when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            else -> null
        }?.takeUnless(::isPrivateFileUri)?.let { uri ->
            // Kept when the sending app allows it, so the video can still be read when its subtitles are made.
            runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            savedFileOf(this, uri)
        }
        if (video != null) opened.trySend(video)
    }

    private fun isPrivateFileUri(uri: Uri): Boolean {
        if (!uri.scheme.equals("file", ignoreCase = true)) return false
        val path = uri.path ?: return true
        val target = runCatching { File(path).canonicalPath }.getOrNull() ?: return true
        val roots = listOfNotNull(dataDir, filesDir, cacheDir, codeCacheDir, noBackupFilesDir)
            .mapNotNull { runCatching { it.canonicalPath }.getOrNull() }
        return roots.any { root -> target == root || target.startsWith("$root/") }
    }

    private fun pipParams(auto: Boolean): PictureInPictureParams =
        PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).apply {
            if (Build.VERSION.SDK_INT >= 31) {
                setAutoEnterEnabled(auto)
                setSeamlessResizeEnabled(true)
            }
        }.build()

    // Before Android 12 the app has to shrink itself at the moment it is left.
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        val app = application as App
        if (Build.VERSION.SDK_INT < 31 &&
            packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE) &&
            app.playing.value &&
            app.settings.leaveMode.value == LeaveMode.PIP
        ) {
            runCatching { enterPictureInPictureMode(pipParams(false)) }
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        (application as App).inPip.value = isInPictureInPictureMode
    }

    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val app = application as App
        val plain = !event.isCtrlPressed && !event.isAltPressed && !event.isMetaPressed
        if (app.watching && plain && event.keyCode in PLAYER_KEYS) {
            if (event.action == KeyEvent.ACTION_DOWN) app.playerKeys.tryEmit(event.keyCode)
            return true
        }
        return super.dispatchKeyEvent(event)
    }
}

private enum class Tab(val label: String, val icon: ImageVector) {
    FEED("구독", Icons.Outlined.Subscriptions),
    SEARCH("검색", Icons.Outlined.Search),
    LIBRARY("보관함", Icons.Outlined.VideoLibrary),
    SETTINGS("설정", Icons.Outlined.Settings),
}

/** A video from elsewhere on the phone, as the player and the subtitles queue take it. */
private fun savedFileOf(context: Context, uri: Uri): SavedFile {
    var name: String? = null
    var size = 0L
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
            if (it.moveToFirst()) {
                name = it.getString(0)
                size = if (it.isNull(1)) 0 else it.getLong(1)
            }
        }
    }
    val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull().orEmpty()
    val title = name?.substringBeforeLast('.')?.ifBlank { null } ?: uri.lastPathSegment ?: "영상"
    return SavedFile(uri, title, size, null, audioOnly = mime.startsWith("audio"))
}

private sealed interface Screen {
    data class OfChannel(val channel: Channel) : Screen
    /**
     * [startMs]: a link's start time, which wins over where the video was left.
     * [queue]: the playlist it is played from, which goes on to its next video.
     */
    data class Watch(val item: StreamItem, val startMs: Long? = null, val queue: dev.openstream.watch.PlaylistQueue? = null) : Screen
    data class OfPlaylist(val playlist: dev.openstream.platform.Playlist) : Screen
    data class Local(val file: SavedFile) : Screen
    data object Subscriptions : Screen
    data object RefreshFailures : Screen
    data object Glossary : Screen
}

@Composable
private fun Root(app: App, opened: ReceiveChannel<SavedFile>) {
    val scope = rememberCoroutineScope()
    var tab by rememberSaveable { mutableStateOf(Tab.FEED) }
    val search = remember { SearchState(app.platforms, scope) }
    // Screens opened on top of the tabs, and the video being watched, which shrinks to a bar instead of closing.
    val nav = remember { Navigation<Screen> { it is Screen.Watch } }
    val stack = nav.stack
    BackHandler(nav.canGoBack) { nav.back() }
    androidx.compose.runtime.LaunchedEffect(opened) { for (file in opened) nav.open(Screen.Local(file)) }

    // Subtitles: one way in from the library and from the player.
    val jobs by app.subtitleJobs.jobs.collectAsState()
    val subtitlesContext = androidx.compose.ui.platform.LocalContext.current
    // What to go on with once the user agrees to the model download.
    var askModel by remember { mutableStateOf<(() -> Unit)?>(null) }
    val queueSubtitles: (SavedFile) -> Unit = { file ->
        app.queueSubtitles(file.uri, file.title)
        Toast.makeText(subtitlesContext, "대기열에 넣었습니다. 일본어 영상용입니다.", Toast.LENGTH_SHORT).show()
    }
    val onMakeSubtitles: (SavedFile) -> Unit = { file ->
        val stage = jobs[file.uri.toString()]?.stage
        when {
            "arm64-v8a" !in Build.SUPPORTED_ABIS ->
                Toast.makeText(subtitlesContext, "이 기기에서는 자막을 만들 수 없습니다.", Toast.LENGTH_SHORT).show()
            // A job under way or finished stays as it is; a failed one or one waiting for a key goes on.
            stage != null && stage != Stage.FAILED && stage != Stage.WAITING_FOR_KEY -> {}
            app.models.missing().isNotEmpty() -> askModel = { queueSubtitles(file) }
            else -> queueSubtitles(file)
        }
    }
    // Making subtitles again needs the model too, and after an update that changed it the phone does not have it.
    val onRemakeSubtitles: (SavedFile) -> Unit = { file ->
        val remake = {
            app.remakeSubtitles(file.uri, file.title)
            Toast.makeText(subtitlesContext, "대기열에 넣었습니다.", Toast.LENGTH_SHORT).show()
        }
        if (app.models.missing().isNotEmpty()) askModel = remake else remake()
    }
    askModel?.let { goOn ->
        ModelDialog(
            metered = isMetered(subtitlesContext),
            onDownload = { askModel = null; goOn() },
            onDismiss = { askModel = null },
        )
    }
    val openOther = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            // Kept, so the video can still be read when the queue gets to its subtitles.
            runCatching { subtitlesContext.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            nav.open(Screen.Local(savedFileOf(subtitlesContext, uri)))
        }
    }
    var savingForUri by rememberSaveable { mutableStateOf<String?>(null) }
    val saveToFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        val uriKey = savingForUri
        savingForUri = null
        val job = uriKey?.let { app.subtitleJobs.jobs.value[it] }
        if (tree != null && job != null) app.scope.launch {
            val saved = app.subtitleFiles.saveToFolder(job, tree)
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                Toast.makeText(subtitlesContext, if (saved) "영상 폴더에 자막을 저장했습니다." else "저장하지 못했습니다.", Toast.LENGTH_SHORT).show()
            }
        }
    }
    val video = nav.video as Screen.Watch?
    // A saved file plays over everything, and the video waits under it.
    val fileOnTop = stack.lastOrNull() is Screen.Local && !nav.expanded
    var watchPlaying by remember { mutableStateOf(false) }
    var localPlaying by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(video == null) { if (video == null) watchPlaying = false }
    androidx.compose.runtime.LaunchedEffect(fileOnTop) { if (!fileOnTop) localPlaying = false }
    // The shortcut keys go to the player on screen; the bar leaves them to a search field.
    SideEffect {
        app.watching = (video != null && nav.expanded) || fileOnTop
        app.playing.value = if (fileOnTop) localPlaying else (video != null && watchPlaying)
    }
    val pip by app.inPip.collectAsState()
    val leaveMode by app.settings.leaveMode.collectAsState()
    // Leaving the search field focused under a video would send the shortcut keys into it.
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    androidx.compose.runtime.LaunchedEffect(stack.size, nav.expanded) { if (stack.isNotEmpty() || nav.expanded) focus.clearFocus(force = true) }
    // The shrunk video sits in the bar's place: above the tabs, or at the bottom of a screen opened over them.
    val bar = video != null && !nav.expanded && !pip && !fileOnTop
    var barBounds by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    val barSlot: @Composable () -> Unit = {
        androidx.compose.foundation.layout.Spacer(
            Modifier.fillMaxWidth().height(MINI_PLAYER_HEIGHT)
                .onGloballyPositioned { barBounds = it.boundsInRoot() },
        )
    }

    // A link in a description, a comment or a channel's about: videos and channels of the three platforms
    // open here; a channel is looked up first so its page has a name. Anything else goes to the browser.
    val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
    val openInBrowser: (String) -> Unit = { url ->
        val normalized = if (url.startsWith("www.", ignoreCase = true)) "https://$url" else url
        val scheme = runCatching { java.net.URI(normalized).scheme?.lowercase() }.getOrNull()
        if (scheme == "http" || scheme == "https") runCatching { uriHandler.openUri(normalized) }
    }
    val context = androidx.compose.ui.platform.LocalContext.current
    // One channel lookup at a time, so a second tap while the first is on its way opens nothing twice.
    var openingChannel by remember { mutableStateOf(false) }
    val openLink: (String) -> Unit = { url ->
        when (val target = dev.openstream.watch.linkTarget(url)) {
            is dev.openstream.watch.LinkTarget.Video -> nav.open(Screen.Watch(target.toItem(), target.startMs))
            is dev.openstream.watch.LinkTarget.Channel -> if (!openingChannel) {
                openingChannel = true
                scope.launch {
                    // A slow answer gets a word, so the tap does not look ignored.
                    val notice = launch {
                        kotlinx.coroutines.delay(500)
                        android.widget.Toast.makeText(context, "채널을 불러오는 중입니다.", android.widget.Toast.LENGTH_SHORT).show()
                    }
                    try {
                        val channel = runCatching { app.platform(target.platform)?.channel(target.channelId) }.getOrNull()
                        if (channel != null) nav.open(Screen.OfChannel(channel)) else openInBrowser(url)
                    } finally {
                        notice.cancel()
                        openingChannel = false
                    }
                }
            }
            is dev.openstream.watch.LinkTarget.Web -> openInBrowser(target.url)
        }
    }

    val tabContent: @Composable (Modifier) -> Unit = { modifier ->
        when (tab) {
            Tab.FEED -> FeedScreen(
                app.library, app.feed,
                onItem = { nav.open(Screen.Watch(it)) },
                onChannel = { nav.open(Screen.OfChannel(it)) },
                onAllChannels = { nav.open(Screen.Subscriptions) },
                onFailures = { nav.open(Screen.RefreshFailures) },
                onSearch = { tab = Tab.SEARCH },
                modifier = modifier,
            )
            Tab.SEARCH -> SearchScreen(
                search,
                onChannel = { nav.open(Screen.OfChannel(it)) },
                onItem = { nav.open(Screen.Watch(it)) },
                modifier = modifier,
            )
            Tab.LIBRARY -> LibraryScreen(
                app.library, app.downloads,
                onChannel = { nav.open(Screen.OfChannel(it)) },
                onItem = { nav.open(Screen.Watch(it)) },
                onLocal = { nav.open(Screen.Local(it)) },
                onPlaylist = { nav.open(Screen.OfPlaylist(it)) },
                jobs = jobs,
                // Finished subtitles are in the video, so the button opens it.
                onSubtitles = { file ->
                    if (jobs[file.uri.toString()]?.stage == Stage.DONE) nav.open(Screen.Local(file)) else onMakeSubtitles(file)
                },
                onOpenOther = { openOther.launch(arrayOf("video/*", "audio/*")) },
                modifier = modifier,
            )
            Tab.SETTINGS -> SettingsScreen(
                app.settings, app.library, app.updater, app.scope,
                onImported = app.feed::refresh,
                models = app.models,
                onGlossary = { nav.open(Screen.Glossary) },
                modifier = modifier,
            )
        }
    }

    Surface(Modifier.fillMaxSize()) {
        val tablet = windowLayout().tablet
        // Over a screen, or beside the side tabs, the bar has the bottom to itself; above the bottom tabs it sits in them.
        val barBelow = bar && (stack.isNotEmpty() || tablet)
        Column(Modifier.fillMaxSize()) {
            Box(
                Modifier.weight(1f).fillMaxWidth()
                    .then(if (barBelow) Modifier.consumeWindowInsets(WindowInsets.navigationBars) else Modifier),
            ) {
                if (tablet) {
                    // Tablet, desktop window or external monitor: the tabs go to the side.
                    Row(Modifier.fillMaxSize()) {
                        NavigationRail {
                            Tab.entries.forEach {
                                NavigationRailItem(
                                    selected = tab == it,
                                    onClick = { tab = it },
                                    icon = { Icon(it.icon, contentDescription = null) },
                                    label = { Text(it.label) },
                                )
                            }
                        }
                        tabContent(Modifier.weight(1f).fillMaxHeight().statusBarsPadding())
                    }
                } else {
                    Scaffold(
                        bottomBar = {
                            Column {
                                if (bar && !barBelow) barSlot()
                                NavigationBar {
                                    Tab.entries.forEach {
                                        NavigationBarItem(
                                            selected = tab == it,
                                            onClick = { tab = it },
                                            icon = { Icon(it.icon, contentDescription = null) },
                                            label = { Text(it.label) },
                                        )
                                    }
                                }
                            }
                        },
                    ) { padding -> tabContent(Modifier.padding(padding).fillMaxSize()) }
                }
                stack.forEachIndexed { index, screen ->
                    key(index, screen) {
                        Surface(Modifier.fillMaxSize()) {
                            when (screen) {
                                is Screen.OfChannel -> ChannelScreen(
                                    app.platform(screen.channel.platform) ?: app.youtube, screen.channel, app.library, app.scope,
                                    onSubscribed = app.feed::add,
                                    onBack = { if (stack.lastOrNull() == screen) nav.back() },
                                    onItem = { nav.open(Screen.Watch(it)) },
                                    onLink = openLink,
                                    onPlaylist = { nav.open(Screen.OfPlaylist(it)) },
                                )
                                is Screen.OfPlaylist -> dev.openstream.playlist.PlaylistScreen(
                                    app.platform(screen.playlist.platform) ?: app.youtube, screen.playlist, app.library,
                                    onBack = { if (stack.lastOrNull() == screen) nav.back() },
                                    onChannel = { nav.open(Screen.OfChannel(it)) },
                                    onPlay = { queue -> nav.open(Screen.Watch(queue.current, queue = queue)) },
                                )
                                // The video is kept apart from the stack, below.
                                is Screen.Watch -> {}
                                Screen.Subscriptions -> dev.openstream.library.SubscriptionsScreen(
                                    app.library,
                                    onChannel = { nav.open(Screen.OfChannel(it)) },
                                    onBack = { if (stack.lastOrNull() == screen) nav.back() },
                                )
                                Screen.RefreshFailures -> dev.openstream.feed.RefreshFailuresScreen(
                                    app.feed,
                                    onChannel = { nav.open(Screen.OfChannel(it)) },
                                    onBack = { if (stack.lastOrNull() == screen) nav.back() },
                                )
                                Screen.Glossary -> dev.openstream.captions.GlossaryScreen(
                                    app.library,
                                    appScope = app.scope,
                                    doneCount = jobs.values.count { it.stage == Stage.DONE },
                                    onRetranslate = app::retranslateSubtitles,
                                    onBack = { if (stack.lastOrNull() == screen) nav.back() },
                                )
                                is Screen.Local -> LocalScreen(
                                    screen.file.uri, screen.file.title,
                                    job = jobs[screen.file.uri.toString()],
                                    subtitle = jobs[screen.file.uri.toString()]?.takeIf { it.stage == Stage.DONE }
                                        ?.let { File(app.subtitleJobs.dir(it.uri), "ko.srt") },
                                    onMakeSubtitles = { onMakeSubtitles(screen.file) },
                                    onRemakeSubtitles = { onRemakeSubtitles(screen.file) },
                                    // Subtitles of a video outside the app's folder are only in the app until saved beside it.
                                    onSaveToFolder = jobs[screen.file.uri.toString()]?.takeIf { it.stage == Stage.DONE && it.srtUri == null }
                                        ?.let { job -> { savingForUri = job.uri; saveToFolder.launch(null) } },
                                    active = index == stack.lastIndex && !nav.expanded,
                                    pip = pip,
                                    leaveMode = leaveMode,
                                    keys = app.playerKeys,
                                    onPlaying = { localPlaying = it },
                                )
                            }
                        }
                    }
                }
            }
            if (barBelow) Box(Modifier.navigationBarsPadding()) { barSlot() }
        }

        // The video stays in one place in the tree, so its player goes on while it moves between the whole
        // screen and the bar; only its size and position change.
        if (video != null) {
            val density = androidx.compose.ui.platform.LocalDensity.current
            val bounds = barBounds
            val full = (nav.expanded || pip) && !fileOnTop
            val placement = when {
                full -> Modifier.fillMaxSize()
                bar && bounds != null -> with(density) {
                    Modifier.offset { IntOffset(bounds.left.roundToInt(), bounds.top.roundToInt()) }
                        .size(bounds.width.toDp(), bounds.height.toDp())
                }
                // Under a saved file playing: kept, paused, out of sight.
                else -> Modifier.size(0.dp)
            }
            // A plain box: the Surface around everything would stretch the bar to the whole screen.
            Box(Modifier.fillMaxSize()) {
                key(video) {
                    Surface(placement, color = if (full) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.surfaceContainer) {
                        WatchScreen(
                            app.platform(video.item.platform) ?: app.youtube, video.item, app.settings, app.translator,
                            startAt = video.startMs,
                            queue = video.queue,
                            onPlaylistProgress = { playlist, progress ->
                                app.scope.launch { app.library.setPlaylistProgress(playlist, progress) }
                            },
                            active = !fileOnTop,
                            mini = !full,
                            onExpand = nav::expand,
                            onClose = nav::close,
                            pip = pip,
                            keys = app.playerKeys,
                            onPlaying = { watchPlaying = it },
                            library = app.library,
                            onProgress = { item, position ->
                                app.scope.launch { app.library.put(ItemList.HISTORY, listOf(item), position) }
                            },
                            onDownload = { item, option -> startDownload(app, item, option) },
                            skipSegments = { item ->
                                val videoId = dev.openstream.sponsor.youtubeVideoId(item.id)
                                    ?.takeIf { item.platform == dev.openstream.platform.PlatformId.YOUTUBE && app.settings.sponsorBlock.value }
                                if (videoId == null) emptyList() else app.sponsorBlock.segments(videoId)
                            },
                            onChannel = { nav.open(Screen.OfChannel(it)) },
                            onSubscribed = app.feed::add,
                            onLink = openLink,
                        )
                    }
                }
            }
        }
    }
}

/** The height of the bar a video shrinks to. */
private val MINI_PLAYER_HEIGHT = 64.dp
