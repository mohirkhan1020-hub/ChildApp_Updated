package com.example.childapp.activities

import android.Manifest
import android.annotation.SuppressLint
import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.view.GestureDetector
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.ExperimentalMaterialApi
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ClosedCaption
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.ThumbDown
import androidx.compose.material.icons.rounded.ThumbUp
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.ZoomOutMap
import androidx.compose.material.pullrefresh.PullRefreshIndicator
import androidx.compose.material.pullrefresh.pullRefresh
import androidx.compose.material.pullrefresh.rememberPullRefreshState
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.example.childapp.R
import com.example.childapp.services.AppBlockService
import com.example.childapp.services.FirebaseCommandService
import com.example.childapp.utils.AppInfoHelper
import com.example.childapp.utils.FirebaseHelper
import com.example.childapp.utils.PrefsHelper
import com.example.childapp.workers.ReportUploadWorker
import com.example.childapp.workers.TimeLimitWorker
import com.example.childapp.youtube.*
import kotlinx.coroutines.delay
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.linkhandler.SearchQueryHandler
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs

class YouTubePlayerActivity : ComponentActivity() {

    private val executor = Executors.newFixedThreadPool(4)
    private var playerViewRef: PlayerView? = null

    private lateinit var prefsHelper: PrefsHelper
    private lateinit var firebaseHelper: FirebaseHelper
    private var lastBlockScreenTime = 0L

    private var selectedTab by mutableIntStateOf(0)
    private var selectedCategory by mutableStateOf("For You")
    private var homeRefreshCount by mutableIntStateOf(0)
    private var searchQuery by mutableStateOf("")
    private var searchSuggestions by mutableStateOf<List<String>>(emptyList())
    private var showSuggestions by mutableStateOf(false)

    private var homeVideos by mutableStateOf<List<VideoItemUi>>(emptyList())
    private var homeHandler: SearchQueryHandler? = null
    private var homeNextPage by mutableStateOf<Page?>(null)
    private var isRefreshingHome by mutableStateOf(false)
    private var isLoadingMoreHome by mutableStateOf(false)

    private var searchVideos by mutableStateOf<List<VideoItemUi>>(emptyList())
    private var searchHandler: SearchQueryHandler? = null
    private var searchNextPage by mutableStateOf<Page?>(null)
    private var isLoadingMoreSearch by mutableStateOf(false)

    private var historyVideos by mutableStateOf<List<VideoItemUi>>(emptyList())
    private var isLoadingFeed by mutableStateOf(false)
    private var feedError by mutableStateOf<String?>(null)

    private var isPlayerVisible by mutableStateOf(false)
    private var hasActiveMedia by mutableStateOf(false)
    private var isPlayingNow by mutableStateOf(false)
    private var isLoadingStream by mutableStateOf(false)

    private var activeVideoId by mutableStateOf<String?>(null)
    private var activeVideoUrl by mutableStateOf<String?>(null)
    private var activeTitle by mutableStateOf("WevloTube")
    private var activeChannel by mutableStateOf("")
    private var activeAvatarUrl by mutableStateOf<String?>(null)
    private var activeThumbnailUrl by mutableStateOf<String?>(null)
    private var activeViewsText by mutableStateOf("")
    private var activeDescription by mutableStateOf("")
    private var activeDurationSec by mutableLongStateOf(0L)
    private var activeVotesText by mutableStateOf<String?>(null)
    private var activeDislikesText by mutableStateOf<String?>(null)
    private var sponsorCount by mutableIntStateOf(0)
    private var relatedVideos by mutableStateOf<List<VideoItemUi>>(emptyList())

    private var availableQualities by mutableStateOf<List<VideoQualityOption>>(emptyList())
    private var currentQualityLabel by mutableStateOf("Auto")
    private var activeAudioOnlyUrl by mutableStateOf<String?>(null)
    private var isAudioOnlyMode by mutableStateOf(false)
    private var lastVideoOption by mutableStateOf<VideoQualityOption?>(null)
    private var failedQualityLabels = mutableSetOf<String>()

    private var currentSpeed by mutableFloatStateOf(1.0f)
    private var playbackProgress by mutableFloatStateOf(0f)
    private var isFullscreen by mutableStateOf(false)
    private var isPipMode by mutableStateOf(false)
    private var isTouchLocked by mutableStateOf(false)
    private var isLooping by mutableStateOf(false)
    private var isZoomed by mutableStateOf(false)
    private var autoPlayNext by mutableStateOf(true)
    private var bgPlayEnabled by mutableStateOf(true)
    private var showDescription by mutableStateOf(false)

    private var sleepRemainingSec by mutableStateOf<Int?>(null)

    private var availableSubtitles by mutableStateOf<List<SubtitleOption>>(emptyList())
    private var currentSubtitleLabel by mutableStateOf("Off")
    private var activeCues by mutableStateOf<List<SubtitleCue>>(emptyList())
    private var currentSubtitleText by mutableStateOf("")

    private var bestHdVideoUrl by mutableStateOf<String?>(null)
    private var bestHdLabel by mutableStateOf("1080p")
    private var bestMuxedUrl by mutableStateOf<String?>(null)
    private var bestAudioM4aUrl by mutableStateOf<String?>(null)
    private var downloadStatusText by mutableStateOf<String?>(null)
    private var downloadProgress by mutableFloatStateOf(0f)

    private var showQualityDialog by mutableStateOf(false)
    private var showSpeedDialog by mutableStateOf(false)
    private var showSubtitleDialog by mutableStateOf(false)
    private var showDownloadDialog by mutableStateOf(false)
    private var showSleepTimerDialog by mutableStateOf(false)
    private var showParentPinDialog by mutableStateOf(false)

    private var gestureText by mutableStateOf<String?>(null)
    private var gestureProgress by mutableStateOf<Float?>(null)
    private var gestureType by mutableStateOf("seek")
    private var gestureTriggerTime by mutableLongStateOf(0L)

    @Volatile
    private var sponsorSegments: List<SponsorSegment> = emptyList()
    private var lastSkippedEndMs: Long = -1L
    private var brightnessRatio = 0.5f
    private var volumeRatio = 0.5f

    private val categories = listOf("For You", "Music", "Bangla", "Gaming", "Tech", "News", "Sports")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        prefsHelper = PrefsHelper(this)
        firebaseHelper = FirebaseHelper(this)

        if (!prefsHelper.isDeviceLinked()) {
            startActivity(Intent(this, ChildAuthActivity::class.java))
            finish()
            return
        }

        window.statusBarColor = 0xFF0B0B0F.toInt()
        window.navigationBarColor = 0xFF0B0B0F.toInt()

        FirebaseCommandService.startService(this)
        TimeLimitWorker.schedule(this)
        ReportUploadWorker.schedule(this)
        firebaseHelper.ensureSignedIn { ok ->
            if (ok && !isFinishing && !isDestroyed) {
                firebaseHelper.updateLastSeen(prefsHelper.getDeviceId())
            }
        }

        YouTubeBackend.init()
        val player = BgPlaybackService.ensurePlayer(applicationContext)
        isPlayingNow = player.isPlaying
        if (player.currentMediaItem != null) {
            hasActiveMedia = true
            activeTitle = BgPlaybackService.currentTitle
            activeChannel = BgPlaybackService.currentChannel
            activeThumbnailUrl = BgPlaybackService.currentThumbnailUrl
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 101)
            }
        }

        val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        volumeRatio = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / maxVol

        addOnPictureInPictureModeChangedListener { info ->
            isPipMode = info.isInPictureInPictureMode
            playerViewRef?.useController = !info.isInPictureInPictureMode && !isTouchLocked
        }

        BgPlaybackService.onIsPlayingChanged = { playing ->
            runOnUiThread {
                isPlayingNow = playing
                if (!playing) persistCurrentPlaybackPosition()
            }
        }

        BgPlaybackService.onNextFromNotification = {
            runOnUiThread {
                relatedVideos.firstOrNull()?.let { playVideoItem(it) }
            }
        }

        BgPlaybackService.onCloseFromNotification = {
            runOnUiThread {
                persistCurrentPlaybackPosition()
                isPlayerVisible = false
                hasActiveMedia = false
            }
        }

        BgPlaybackService.onPlaybackEnded = {
            runOnUiThread {
                markActiveVideoFinished()
                if (autoPlayNext && !isLooping && relatedVideos.isNotEmpty()) {
                    val next = relatedVideos.first()
                    Toast.makeText(this, "Up Next: ${next.title}", Toast.LENGTH_SHORT).show()
                    playVideoItem(next)
                }
            }
        }

        historyVideos = WatchHistoryStore.load(this)
        loadHomeFeed(selectedCategory, isPullRefresh = false)
        handleIncomingIntent(intent)

        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = AccentRed,
                    background = BgDark,
                    surface = SurfaceDark,
                    onBackground = Color.White,
                    onSurface = Color.White
                )
            ) {
                WevloTubeApp(player)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        checkParentalRestrictions(BgPlaybackService.player)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        val text = when (intent.action) {
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
            Intent.ACTION_VIEW -> intent.dataString
            else -> null
        } ?: return

        val urlMatch = Regex("https?://\\S+").find(text)?.value ?: text
        val videoId = YouTubeBackend.extractYouTubeVideoId(urlMatch)
        if (videoId != null) {
            playYouTubeById(videoId, "Loading Video...", "", null, null, urlMatch)
        }
    }

    @Composable
    private fun WevloTubeApp(player: ExoPlayer) {
        DisposableEffect(player) {
            val fallbackListener = object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) {
                    if (!isAudioOnlyMode && hasActiveMedia) {
                        tryFallbackStream(player.currentPosition)
                    }
                }

                override fun onTracksChanged(tracks: Tracks) {
                    if (!isAudioOnlyMode && hasActiveMedia && player.playbackState == Player.STATE_READY) {
                        val hasVideoGroup = tracks.groups.any { it.type == C.TRACK_TYPE_VIDEO }
                        val hasSelectedVideo = tracks.groups.any { it.type == C.TRACK_TYPE_VIDEO && it.isSelected }
                        if (hasVideoGroup && !hasSelectedVideo) {
                            tryFallbackStream(player.currentPosition)
                        }
                    }
                }
            }
            player.addListener(fallbackListener)
            onDispose { player.removeListener(fallbackListener) }
        }

        LaunchedEffect(activeVideoId, currentQualityLabel, isAudioOnlyMode, isPlayingNow, isPlayerVisible) {
            if (!hasActiveMedia || isAudioOnlyMode || !isPlayingNow || !isPlayerVisible) return@LaunchedEffect
            delay(3500)
            val p = BgPlaybackService.player ?: return@LaunchedEffect
            if (p.isPlaying && p.videoSize.width == 0 && !isAudioOnlyMode && isPlayerVisible) {
                tryFallbackStream(p.currentPosition)
            }
        }

        LaunchedEffect(searchQuery) {
            val q = searchQuery.trim()
            if (q.length < 2) {
                searchSuggestions = emptyList()
                return@LaunchedEffect
            }
            delay(280)
            executor.execute {
                val sugs = YouTubeBackend.fetchSearchSuggestions(q)
                runOnUiThread {
                    if (searchQuery.trim() == q) {
                        searchSuggestions = sugs
                    }
                }
            }
        }

        LaunchedEffect(activeVideoId, activeCues, hasActiveMedia) {
            var tickCount = 0
            while (true) {
                if (hasActiveMedia) {
                    val pos = player.currentPosition.coerceAtLeast(0L)
                    val dur = player.duration.takeIf { it > 0 && it != C.TIME_UNSET } ?: (activeDurationSec * 1000L)
                    if (dur > 0) {
                        playbackProgress = (pos.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                    }

                    if (player.isPlaying) {
                        for (seg in sponsorSegments) {
                            if (pos in seg.startMs until (seg.endMs - 400) && lastSkippedEndMs != seg.endMs) {
                                lastSkippedEndMs = seg.endMs
                                player.seekTo(seg.endMs)
                                showGesture("Skipped ${seg.category}", null, "seek")
                                break
                            }
                        }

                        if (tickCount % 4 == 0) {
                            checkParentalRestrictions(player)
                            if (YouTubeBackend.isShortVideo(activeVideoUrl, activeDurationSec)
                                && !prefsHelper.isPinBypassActive(packageName)
                            ) {
                                val today = AppInfoHelper.getTodayDateKey()
                                prefsHelper.addTodayReelsSeconds(today, 1L)
                                val quota = prefsHelper.getReelsQuotaMin()
                                if (quota <= 0 || prefsHelper.getTodayReelsSeconds(today) >= quota * 60L) {
                                    player.pause()
                                    launchBlockScreen(AppBlockService.REASON_REELS_QUOTA_EXCEEDED)
                                }
                            }
                        }

                        if (tickCount % 20 == 0) {
                            persistCurrentPlaybackPosition()
                        }
                    }

                    if (activeCues.isNotEmpty()) {
                        val cue = activeCues.firstOrNull { pos in it.startMs..it.endMs }
                        currentSubtitleText = cue?.text ?: ""
                    } else if (currentSubtitleText.isNotEmpty()) {
                        currentSubtitleText = ""
                    }
                } else if (tickCount % 16 == 0) {
                    checkParentalRestrictions(player)
                }
                tickCount++
                delay(250)
            }
        }

        LaunchedEffect(sleepRemainingSec) {
            val rem = sleepRemainingSec ?: return@LaunchedEffect
            if (rem <= 0) {
                player.pause()
                sleepRemainingSec = null
                Toast.makeText(this@YouTubePlayerActivity, "Sleep Timer: Playback Paused", Toast.LENGTH_LONG).show()
                return@LaunchedEffect
            }
            delay(1000)
            sleepRemainingSec = rem - 1
        }

        LaunchedEffect(gestureTriggerTime) {
            if (gestureText != null) {
                delay(950)
                if (System.currentTimeMillis() - gestureTriggerTime >= 900) {
                    gestureText = null
                    gestureProgress = null
                }
            }
        }

        BackHandler {
            when {
                isTouchLocked -> showGesture("Locked — Tap Unlock", null, "seek")
                isFullscreen -> toggleFullscreen(false)
                isPlayerVisible -> isPlayerVisible = false
                showSuggestions -> showSuggestions = false
                selectedTab != 0 -> selectedTab = 0
                else -> finish()
            }
        }

        if (isPipMode || isFullscreen) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
            ) {
                NativeVideoPlayerBox(player, Modifier.fillMaxSize())
            }
        } else {
            Scaffold(
                containerColor = BgDark,
                topBar = {
                    if (!isPlayerVisible) TopBrandBar()
                },
                bottomBar = {
                    if (!isPlayerVisible) {
                        NavigationBar(containerColor = SurfaceDark) {
                            NavigationBarItem(
                                selected = selectedTab == 0,
                                onClick = { selectedTab = 0 },
                                icon = { Icon(Icons.Rounded.Home, contentDescription = "Home") },
                                label = { Text("Home") },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = AccentRed,
                                    selectedTextColor = AccentRed,
                                    indicatorColor = Color(0xFF2B161E)
                                )
                            )
                            NavigationBarItem(
                                selected = selectedTab == 1,
                                onClick = { selectedTab = 1 },
                                icon = { Icon(Icons.Rounded.Search, contentDescription = "Search") },
                                label = { Text("Search") },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = AccentRed,
                                    selectedTextColor = AccentRed,
                                    indicatorColor = Color(0xFF2B161E)
                                )
                            )
                            NavigationBarItem(
                                selected = selectedTab == 2,
                                onClick = { selectedTab = 2 },
                                icon = { Icon(Icons.Rounded.History, contentDescription = "History") },
                                label = { Text("History") },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = AccentRed,
                                    selectedTextColor = AccentRed,
                                    indicatorColor = Color(0xFF2B161E)
                                )
                            )
                        }
                    }
                }
            ) { paddingValues ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues)
                ) {
                    if (isPlayerVisible) {
                        PlayerDetailsScreen(player)
                    } else {
                        when (selectedTab) {
                            0 -> HomeFeedScreen()
                            1 -> SearchFeedScreen()
                            else -> HistoryFeedScreen()
                        }
                    }

                    if (!isPlayerVisible && hasActiveMedia) {
                        ProMiniPlayerBar(
                            title = activeTitle,
                            channel = activeChannel,
                            thumbnailUrl = activeThumbnailUrl,
                            isPlaying = isPlayingNow,
                            isAudioOnly = isAudioOnlyMode,
                            progressFraction = playbackProgress,
                            hasNext = relatedVideos.isNotEmpty(),
                            onExpand = { isPlayerVisible = true },
                            onTogglePlay = { if (player.isPlaying) player.pause() else player.play() },
                            onNext = {
                                relatedVideos.firstOrNull()?.let { playVideoItem(it) }
                            },
                            onClose = { closePlayer() },
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(horizontal = 8.dp, vertical = 8.dp)
                        )
                    }
                }
            }
        }

        if (showParentPinDialog) {
            ParentPinDialog(
                expectedPin = prefsHelper.getParentPin(),
                onUnlocked = {
                    showParentPinDialog = false
                    startActivity(
                        Intent(this@YouTubePlayerActivity, DashboardActivity::class.java).apply {
                            putExtra("from_parent_pin", true)
                        }
                    )
                },
                onDismiss = { showParentPinDialog = false }
            )
        }

        if (showQualityDialog) {
            QualityPickerDialog(
                qualities = availableQualities,
                currentQualityLabel = currentQualityLabel,
                isAudioOnlyMode = isAudioOnlyMode,
                hasAudioOnly = activeAudioOnlyUrl != null,
                onSelectQuality = { opt ->
                    val pos = player.currentPosition
                    isAudioOnlyMode = false
                    startOptionInPlayer(opt, pos)
                    showQualityDialog = false
                },
                onSelectAudioOnly = {
                    switchToAudioOnly(player.currentPosition)
                    showQualityDialog = false
                },
                onDismiss = { showQualityDialog = false }
            )
        }

        if (showSpeedDialog) {
            SpeedPickerDialog(
                currentSpeed = currentSpeed,
                onSelectSpeed = { sp ->
                    currentSpeed = sp
                    player.setPlaybackSpeed(sp)
                    showSpeedDialog = false
                },
                onDismiss = { showSpeedDialog = false }
            )
        }

        if (showSubtitleDialog) {
            SubtitlePickerDialog(
                subtitles = availableSubtitles,
                currentSubtitleLabel = currentSubtitleLabel,
                onDisable = {
                    currentSubtitleLabel = "Off"
                    activeCues = emptyList()
                    currentSubtitleText = ""
                    showSubtitleDialog = false
                },
                onSelect = { sub ->
                    currentSubtitleLabel = sub.label
                    executor.execute {
                        val parsed = YouTubeBackend.fetchAndParseVtt(sub.url)
                        runOnUiThread { activeCues = parsed }
                    }
                    showSubtitleDialog = false
                },
                onDismiss = { showSubtitleDialog = false }
            )
        }

        if (showSleepTimerDialog) {
            SleepTimerDialog(
                remainingMinutes = sleepRemainingSec?.let { (it + 59) / 60 },
                onSetMinutes = { mins ->
                    sleepRemainingSec = mins?.times(60)
                    showSleepTimerDialog = false
                    val msg = if (mins == null) "Sleep Timer Off" else "Sleep Timer: $mins minutes"
                    Toast.makeText(this@YouTubePlayerActivity, msg, Toast.LENGTH_SHORT).show()
                },
                onDismiss = { showSleepTimerDialog = false }
            )
        }

        if (showDownloadDialog) {
            DownloadPickerDialog(
                bestHdVideoUrl = bestHdVideoUrl,
                bestHdLabel = bestHdLabel,
                bestMuxedUrl = bestMuxedUrl,
                bestAudioM4aUrl = bestAudioM4aUrl,
                onDownloadHd = {
                    showDownloadDialog = false
                    val vUrl = bestHdVideoUrl ?: return@DownloadPickerDialog
                    val aUrl = bestAudioM4aUrl ?: return@DownloadPickerDialog
                    executor.execute {
                        YouTubeBackend.downloadAndMuxHdMp4(
                            context = applicationContext,
                            videoUrl = vUrl,
                            audioUrl = aUrl,
                            title = activeTitle,
                            onProgress = { msg, pct ->
                                runOnUiThread {
                                    downloadStatusText = msg
                                    downloadProgress = pct
                                }
                            },
                            onDone = { fileName ->
                                runOnUiThread {
                                    Toast.makeText(this@YouTubePlayerActivity, "Saved HD: Downloads/$fileName", Toast.LENGTH_LONG).show()
                                }
                            },
                            onError = { err ->
                                runOnUiThread {
                                    Toast.makeText(this@YouTubePlayerActivity, "HD Error: $err", Toast.LENGTH_LONG).show()
                                }
                            }
                        )
                    }
                },
                onDownloadMuxed = {
                    showDownloadDialog = false
                    val url = bestMuxedUrl ?: return@DownloadPickerDialog
                    try {
                        val name = YouTubeBackend.startSystemDownload(this@YouTubePlayerActivity, url, activeTitle, "mp4")
                        Toast.makeText(this@YouTubePlayerActivity, "Downloading Downloads/$name", Toast.LENGTH_LONG).show()
                    } catch (e: Exception) {
                        Toast.makeText(this@YouTubePlayerActivity, "Error: ${e.localizedMessage}", Toast.LENGTH_SHORT).show()
                    }
                },
                onDownloadAudio = {
                    showDownloadDialog = false
                    val url = bestAudioM4aUrl ?: return@DownloadPickerDialog
                    try {
                        val name = YouTubeBackend.startSystemDownload(this@YouTubePlayerActivity, url, activeTitle, "m4a")
                        Toast.makeText(this@YouTubePlayerActivity, "Downloading Downloads/$name", Toast.LENGTH_LONG).show()
                    } catch (e: Exception) {
                        Toast.makeText(this@YouTubePlayerActivity, "Error: ${e.localizedMessage}", Toast.LENGTH_SHORT).show()
                    }
                },
                onDismiss = { showDownloadDialog = false }
            )
        }
    }

    @Composable
    private fun TopBrandBar() {
        Surface(color = SurfaceDark, shadowElevation = 4.dp) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(AccentRed),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
                }
                Spacer(Modifier.width(10.dp))
                Text("WevloTube", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = Color.White)
                Spacer(Modifier.width(8.dp))
                Surface(
                    color = Color(0xFF162E21),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, Color(0xFF22543D))
                ) {
                    Text(
                        "SAFE",
                        color = AccentGreen,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                    )
                }
                Spacer(Modifier.weight(1f))
                if (selectedTab == 0) {
                    IconButton(onClick = {
                        homeRefreshCount++
                        loadHomeFeed(selectedCategory, isPullRefresh = true)
                    }) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Refresh Feed", tint = Color.White)
                    }
                }
                IconButton(onClick = { selectedTab = 1 }) {
                    Icon(Icons.Rounded.Search, contentDescription = "Search", tint = Color.White)
                }
                IconButton(onClick = { showParentPinDialog = true }) {
                    Icon(Icons.Rounded.AdminPanelSettings, contentDescription = "Parent Dashboard", tint = TextSecondary)
                }
            }
        }
    }
    @OptIn(ExperimentalMaterialApi::class)
    @Composable
    private fun HomeFeedScreen() {
        val pullRefreshState = rememberPullRefreshState(
            refreshing = isRefreshingHome,
            onRefresh = {
                homeRefreshCount++
                loadHomeFeed(selectedCategory, isPullRefresh = true)
            }
        )

        Column(modifier = Modifier.fillMaxSize()) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(categories) { cat ->
                    val selected = cat == selectedCategory
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = if (selected) AccentRed else CardDark,
                        border = BorderStroke(1.dp, if (selected) AccentRed else ChipBorder),
                        modifier = Modifier.clickable {
                            if (selectedCategory == cat) {
                                homeRefreshCount++
                                loadHomeFeed(cat, isPullRefresh = true)
                            } else {
                                selectedCategory = cat
                                homeRefreshCount++
                                loadHomeFeed(cat, isPullRefresh = false)
                            }
                        }
                    ) {
                        Text(
                            text = cat,
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pullRefresh(pullRefreshState)
            ) {
                VideoListBody(
                    videos = homeVideos,
                    isLoading = isLoadingFeed && !isRefreshingHome,
                    isLoadingMore = isLoadingMoreHome,
                    hasMore = homeNextPage != null,
                    error = feedError,
                    emptyText = "লোড হচ্ছে...",
                    onLoadMore = { loadMoreHomeFeed() },
                    onRetry = { loadHomeFeed(selectedCategory, isPullRefresh = false) }
                )

                PullRefreshIndicator(
                    refreshing = isRefreshingHome,
                    state = pullRefreshState,
                    backgroundColor = CardDark,
                    contentColor = AccentRed,
                    modifier = Modifier.align(Alignment.TopCenter)
                )
            }
        }
    }

    @Composable
    private fun SearchFeedScreen() {
        val keyboardController = LocalSoftwareKeyboardController.current
        Column(modifier = Modifier.fillMaxSize()) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = {
                    searchQuery = it
                    showSuggestions = it.isNotBlank()
                },
                placeholder = { Text("Search YouTube (Ad-Free)...", color = TextSecondary) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = {
                    keyboardController?.hide()
                    showSuggestions = false
                    if (searchQuery.isNotBlank()) performSearch(searchQuery.trim())
                }),
                trailingIcon = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = {
                                searchQuery = ""
                                searchSuggestions = emptyList()
                                showSuggestions = false
                            }) {
                                Icon(Icons.Rounded.Close, contentDescription = "Clear", tint = TextSecondary)
                            }
                        }
                        IconButton(onClick = {
                            keyboardController?.hide()
                            showSuggestions = false
                            if (searchQuery.isNotBlank()) performSearch(searchQuery.trim())
                        }) {
                            Icon(Icons.Rounded.Search, contentDescription = "Search", tint = AccentRed)
                        }
                    }
                },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = AccentRed,
                    unfocusedBorderColor = ChipBorder,
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White,
                    focusedContainerColor = CardDark,
                    unfocusedContainerColor = CardDark
                ),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            )

            if (showSuggestions && searchSuggestions.isNotEmpty()) {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(searchSuggestions) { sug ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    searchQuery = sug
                                    showSuggestions = false
                                    keyboardController?.hide()
                                    performSearch(sug)
                                }
                                .padding(horizontal = 18.dp, vertical = 13.dp)
                        ) {
                            Icon(Icons.Rounded.Search, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(12.dp))
                            Text(sug, color = Color.White, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        HorizontalDivider(color = Color(0xFF1E1E2A))
                    }
                }
            } else {
                VideoListBody(
                    videos = searchVideos,
                    isLoading = isLoadingFeed,
                    isLoadingMore = isLoadingMoreSearch,
                    hasMore = searchNextPage != null,
                    error = feedError,
                    emptyText = "উপরের বক্সে যেকোনো ভিডিও সার্চ করুন",
                    onLoadMore = { loadMoreSearchFeed() },
                    onRetry = { if (searchQuery.isNotBlank()) performSearch(searchQuery.trim()) }
                )
            }
        }
    }

    @Composable
    private fun HistoryFeedScreen() {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Watch History", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                if (historyVideos.isNotEmpty()) {
                    TextButton(onClick = {
                        historyVideos = emptyList()
                        WatchHistoryStore.clear(this@YouTubePlayerActivity)
                    }) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = null, tint = AccentRed)
                        Spacer(Modifier.width(4.dp))
                        Text("Clear", color = AccentRed)
                    }
                }
            }
            VideoListBody(
                videos = historyVideos,
                isLoading = false,
                isLoadingMore = false,
                hasMore = false,
                error = null,
                emptyText = "এখনো কোনো ভিডিও দেখা হয়নি",
                onLoadMore = null,
                onRetry = null
            )
        }
    }

    @Composable
    private fun VideoListBody(
        videos: List<VideoItemUi>,
        isLoading: Boolean,
        isLoadingMore: Boolean,
        hasMore: Boolean,
        error: String?,
        emptyText: String,
        onLoadMore: (() -> Unit)?,
        onRetry: (() -> Unit)?
    ) {
        val progressMap = historyVideos.associateBy({ it.id }, { it.lastPositionMs })
        val mergedVideos = videos.map { v ->
            val saved = progressMap[v.id] ?: v.lastPositionMs
            if (saved > 0L) v.copy(lastPositionMs = saved) else v
        }

        val listState = rememberLazyListState()
        val shouldLoadMore by remember(mergedVideos.size, hasMore, isLoadingMore) {
            derivedStateOf {
                if (!hasMore || isLoadingMore || mergedVideos.isEmpty()) return@derivedStateOf false
                val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                lastVisible >= mergedVideos.size - 3
            }
        }

        LaunchedEffect(shouldLoadMore) {
            if (shouldLoadMore) {
                onLoadMore?.invoke()
            }
        }

        when {
            isLoading && mergedVideos.isEmpty() -> ShimmerVideoList()
            error != null && mergedVideos.isEmpty() -> Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
                    Text(error, color = TextSecondary, textAlign = TextAlign.Center)
                    if (onRetry != null) {
                        Spacer(Modifier.height(12.dp))
                        Button(
                            onClick = onRetry,
                            colors = ButtonDefaults.buttonColors(containerColor = AccentRed)
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Retry")
                        }
                    }
                }
            }
            mergedVideos.isEmpty() -> Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(emptyText, color = TextSecondary)
            }
            else -> LazyColumn(
                state = listState,
                contentPadding = PaddingValues(bottom = if (hasActiveMedia) 92.dp else 20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                items(mergedVideos, key = { it.id }) { video ->
                    ProVideoCard(video) { playVideoItem(video) }
                }
                if (isLoadingMore) {
                    item(key = "load_more_footer") {
                        LoadMoreFooter()
                    }
                }
            }
        }
    }

    @Composable
    private fun PlayerDetailsScreen(player: ExoPlayer) {
        Column(modifier = Modifier.fillMaxSize()) {
            NativeVideoPlayerBox(
                player = player,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
            )

            if (downloadStatusText != null) {
                Surface(color = Color(0xFF1D263B), modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                        Text(downloadStatusText ?: "", color = AccentBlue, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(5.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(Color(0x33FFFFFF))
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .fillMaxWidth(downloadProgress.coerceIn(0f, 1f))
                                    .background(AccentBlue)
                            )
                        }
                    }
                }
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 24.dp)
            ) {
                item {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(activeTitle, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(6.dp))

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (!activeAvatarUrl.isNullOrBlank()) {
                                AsyncImage(
                                    model = activeAvatarUrl,
                                    contentDescription = activeChannel,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(32.dp)
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(CardDark)
                                )
                                Spacer(Modifier.width(8.dp))
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(activeChannel, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                if (activeViewsText.isNotBlank()) {
                                    Text(activeViewsText, color = TextSecondary, fontSize = 11.sp)
                                }
                            }
                            IconButton(onClick = { showDescription = !showDescription }) {
                                Icon(
                                    if (showDescription) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                                    contentDescription = "Description",
                                    tint = Color.White
                                )
                            }
                        }

                        Spacer(Modifier.height(8.dp))

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (activeVotesText != null) InfoBadgePill(Icons.Rounded.ThumbUp, activeVotesText!!, Color.White)
                            if (activeDislikesText != null) InfoBadgePill(Icons.Rounded.ThumbDown, activeDislikesText!!, Color.White)
                            InfoBadgePill(
                                Icons.Rounded.Shield,
                                if (sponsorCount > 0) "$sponsorCount skips" else "0% Ads",
                                AccentGreen
                            )
                        }

                        if (showDescription && activeDescription.isNotBlank()) {
                            Spacer(Modifier.height(10.dp))
                            Surface(color = CardDark, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                                Text(activeDescription, color = Color(0xFFD4D4E0), fontSize = 12.sp, modifier = Modifier.padding(12.dp))
                            }
                        }
                    }

                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        item {
                            ActionChip(
                                Icons.Rounded.HighQuality,
                                if (isAudioOnlyMode) "Audio" else currentQualityLabel,
                                true
                            ) { showQualityDialog = true }
                        }
                        if (activeAudioOnlyUrl != null) {
                            item {
                                ActionChip(
                                    Icons.Rounded.MusicNote,
                                    if (isAudioOnlyMode) "Video Mode" else "Audio Only",
                                    isAudioOnlyMode
                                ) {
                                    val pos = player.currentPosition
                                    if (isAudioOnlyMode) {
                                        lastVideoOption?.let { startOptionInPlayer(it, pos) }
                                    } else {
                                        switchToAudioOnly(pos)
                                    }
                                }
                            }
                        }
                        item { ActionChip(Icons.Rounded.Speed, "${currentSpeed}x", currentSpeed != 1.0f) { showSpeedDialog = true } }
                        item {
                            ActionChip(
                                Icons.Rounded.ClosedCaption,
                                if (currentSubtitleLabel == "Off") "CC" else currentSubtitleLabel,
                                currentSubtitleLabel != "Off"
                            ) { showSubtitleDialog = true }
                        }
                        item {
                            val timerLabel = sleepRemainingSec?.let { "${(it + 59) / 60}m" } ?: "Timer"
                            ActionChip(Icons.Rounded.Timer, timerLabel, sleepRemainingSec != null) {
                                showSleepTimerDialog = true
                            }
                        }
                        item {
                            ActionChip(Icons.Rounded.SkipNext, if (autoPlayNext) "AutoNext" else "No Next", autoPlayNext) {
                                autoPlayNext = !autoPlayNext
                            }
                        }
                        item {
                            ActionChip(Icons.Rounded.Repeat, if (isLooping) "Loop ON" else "Loop", isLooping) {
                                isLooping = !isLooping
                                player.repeatMode = if (isLooping) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
                            }
                        }
                        item {
                            ActionChip(Icons.Rounded.ZoomOutMap, if (isZoomed) "Zoom" else "Fit") {
                                isZoomed = !isZoomed
                                playerViewRef?.resizeMode = if (isZoomed) {
                                    AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                                } else {
                                    AspectRatioFrameLayout.RESIZE_MODE_FIT
                                }
                            }
                        }
                        item { ActionChip(Icons.Rounded.PictureInPictureAlt, "PiP") { enterPipMode() } }
                        item {
                            ActionChip(Icons.Rounded.Headphones, if (bgPlayEnabled) "BG ON" else "BG OFF", bgPlayEnabled) {
                                bgPlayEnabled = !bgPlayEnabled
                                if (!bgPlayEnabled) {
                                    stopService(Intent(this@YouTubePlayerActivity, BgPlaybackService::class.java))
                                } else if (player.isPlaying) {
                                    startBgPlaybackService()
                                }
                            }
                        }
                        item { ActionChip(Icons.Rounded.Download, "Download") { showDownloadDialog = true } }
                        item { ActionChip(Icons.Rounded.Share, "Share") { shareActiveVideo() } }
                        item { ActionChip(Icons.Rounded.Lock, "Lock") { setPlayerTouchLocked(true) } }
                        item { ActionChip(Icons.Rounded.KeyboardArrowDown, "Minimize") { isPlayerVisible = false } }
                        item { ActionChip(Icons.Rounded.Close, "Close") { closePlayer() } }
                    }

                    Spacer(Modifier.height(10.dp))
                    HorizontalDivider(color = ChipBorder)
                    Text(
                        text = "Up Next",
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                    )
                }

                items(relatedVideos, key = { "rel_${it.id}" }) { rel ->
                    ProVideoCard(rel) { playVideoItem(rel) }
                    Spacer(Modifier.height(14.dp))
                }
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility", "InflateParams")
    @androidx.annotation.OptIn(UnstableApi::class)
    @Composable
    private fun NativeVideoPlayerBox(player: ExoPlayer, modifier: Modifier) {
        val pvHolder = remember { arrayOfNulls<PlayerView>(1) }

        DisposableEffect(player) {
            onDispose {
                pvHolder[0]?.player = null
                if (playerViewRef === pvHolder[0]) {
                    playerViewRef = null
                }
                pvHolder[0] = null
            }
        }

        Box(modifier = modifier.background(Color.Black)) {
            AndroidView(
                factory = { ctx ->
                    val pv = LayoutInflater.from(ctx).inflate(R.layout.wevlo_player_view, null, false) as PlayerView
                    pv.apply {
                        keepScreenOn = true
                        resizeMode = if (isZoomed) AspectRatioFrameLayout.RESIZE_MODE_ZOOM else AspectRatioFrameLayout.RESIZE_MODE_FIT
                        controllerShowTimeoutMs = 2500
                        setKeepContentOnPlayerReset(true)
                        setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                        setShowNextButton(false)
                        setShowPreviousButton(false)
                        setFullscreenButtonClickListener { shouldEnter -> toggleFullscreen(shouldEnter) }
                        this.player = player
                        attachGestureDetector(this)
                        pvHolder[0] = this
                        playerViewRef = this
                    }
                },
                update = { pv ->
                    if (pv.player !== player) pv.player = player
                    pv.resizeMode = if (isZoomed) AspectRatioFrameLayout.RESIZE_MODE_ZOOM else AspectRatioFrameLayout.RESIZE_MODE_FIT
                    pv.useController = !isPipMode && !isTouchLocked
                    pvHolder[0] = pv
                    playerViewRef = pv
                },
                modifier = Modifier.fillMaxSize()
            )

            if (isAudioOnlyMode && !isPipMode) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xDD0B0B0F)),
                    contentAlignment = Alignment.Center
                ) {
                    if (!activeThumbnailUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = activeThumbnailUrl,
                            contentDescription = activeTitle,
                            contentScale = ContentScale.Crop,
                            alpha = 0.25f,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = AccentGreen, modifier = Modifier.size(38.dp))
                        Spacer(Modifier.height(6.dp))
                        Text("Audio-Only Mode (Data Saver)", color = AccentGreen, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }

            if (isLoadingStream) {
                CircularProgressIndicator(color = AccentRed, modifier = Modifier.align(Alignment.Center))
            }

            if (currentSubtitleText.isNotEmpty() && !isPipMode) {
                Surface(
                    color = Color(0xBF000000),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 24.dp, vertical = 22.dp)
                ) {
                    Text(
                        text = currentSubtitleText,
                        color = Color.White,
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }

            if (gestureText != null && !isPipMode) {
                GestureOverlayPill(
                    text = gestureText ?: "",
                    progress = gestureProgress,
                    type = gestureType,
                    modifier = Modifier.align(Alignment.Center)
                )
            }

            if (isTouchLocked && !isPipMode) {
                Surface(
                    color = AccentRed,
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(14.dp)
                        .clickable { setPlayerTouchLocked(false) }
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                        Icon(Icons.Rounded.LockOpen, contentDescription = "Unlock", tint = Color.White, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Unlock", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachGestureDetector(pv: PlayerView) {
        val gestureDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent): Boolean {
                val p = BgPlaybackService.player ?: return false
                if (e.x < pv.width / 2f) {
                    p.seekBack()
                    showGesture("-10s", null, "seek")
                } else {
                    p.seekForward()
                    showGesture("+10s", null, "seek")
                }
                return true
            }

            override fun onScroll(
                e1: MotionEvent?,
                e2: MotionEvent,
                distanceX: Float,
                distanceY: Float
            ): Boolean {
                if (e1 == null || abs(distanceY) < abs(distanceX)) return false
                val w = pv.width.toFloat().coerceAtLeast(1f)
                val h = pv.height.toFloat().coerceAtLeast(1f)
                val delta = distanceY / h

                if (e1.x < w / 2f) {
                    brightnessRatio = (brightnessRatio + delta).coerceIn(0.05f, 1.0f)
                    val lp = window.attributes
                    lp.screenBrightness = brightnessRatio
                    window.attributes = lp
                    showGesture("${(brightnessRatio * 100).toInt()}%", brightnessRatio, "brightness")
                } else {
                    val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
                    val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                    volumeRatio = (volumeRatio + delta).coerceIn(0.0f, 1.0f)
                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, (volumeRatio * maxVol).toInt(), 0)
                    showGesture("${(volumeRatio * 100).toInt()}%", volumeRatio, "volume")
                }
                return true
            }
        })

        pv.setOnTouchListener { _, event ->
            if (isTouchLocked) {
                if (event.action == MotionEvent.ACTION_UP) showGesture("Locked — Tap Unlock", null, "seek")
                return@setOnTouchListener true
            }
            gestureDetector.onTouchEvent(event)
            false
        }
    }

    private fun showGesture(msg: String, progress: Float?, type: String) {
        gestureText = msg
        gestureProgress = progress
        gestureType = type
        gestureTriggerTime = System.currentTimeMillis()
    }

    private fun setPlayerTouchLocked(locked: Boolean) {
        isTouchLocked = locked
        playerViewRef?.useController = !locked
        if (locked) {
            playerViewRef?.hideController()
            showGesture("Touch Locked", null, "seek")
        } else {
            playerViewRef?.showController()
            showGesture("Unlocked", null, "seek")
        }
    }

    private fun checkParentalRestrictions(player: ExoPlayer?): Boolean {
        if (!prefsHelper.isDeviceLinked() || prefsHelper.isPinBypassActive(packageName)) {
            return false
        }
        val reason = when {
            prefsHelper.isInstantBlockEnabled() -> AppBlockService.REASON_INSTANT_BLOCK
            isWithinAnySchedule() -> AppBlockService.REASON_SLEEP_SCHEDULE
            isDailyLimitExceeded() -> AppBlockService.REASON_DAILY_LIMIT
            else -> null
        }
        if (reason != null) {
            player?.pause()
            launchBlockScreen(reason)
            return true
        }
        return false
    }

    private fun launchBlockScreen(reason: String) {
        val now = System.currentTimeMillis()
        if (now - lastBlockScreenTime < 1800L) return
        lastBlockScreenTime = now
        val intent = Intent(this, BlockScreenActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(AppBlockService.EXTRA_BLOCKED_PACKAGE, packageName)
            putExtra(AppBlockService.EXTRA_BLOCK_REASON, reason)
        }
        startActivity(intent)
    }

    private fun isWithinAnySchedule(): Boolean {
        if (isNowWithinTimeRange(prefsHelper.getSleepStart(), prefsHelper.getSleepEnd())) return true
        val todayShort = SimpleDateFormat("EEE", Locale.US).format(Date()).uppercase(Locale.US)
        for (slot in prefsHelper.getMultiSchedules()) {
            val parts = slot.split("|")
            if (parts.size >= 2) {
                val days = if (parts.size >= 3) parts[2].uppercase(Locale.US) else "ALL"
                if (days.contains("ALL") || days.contains(todayShort)) {
                    if (isNowWithinTimeRange(parts[0], parts[1])) return true
                }
            }
        }
        return false
    }

    private fun isNowWithinTimeRange(startStr: String?, endStr: String?): Boolean {
        if (startStr.isNullOrBlank() || endStr.isNullOrBlank()) return false
        return try {
            val sdf = SimpleDateFormat("HH:mm", Locale.US)
            val startTime = sdf.parse(startStr) ?: return false
            val endTime = sdf.parse(endStr) ?: return false
            val cal = Calendar.getInstance()
            val nowStr = String.format(Locale.US, "%02d:%02d", cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE))
            val nowTime = sdf.parse(nowStr) ?: return false
            val s = startTime.time
            val e = endTime.time
            val n = nowTime.time
            if (s < e) n in s until e else if (s > e) n >= s || n < e else false
        } catch (_: Exception) {
            false
        }
    }

    private fun isDailyLimitExceeded(): Boolean {
        val baseLimit = prefsHelper.getDailyLimitMin()
        if (baseLimit <= 0) return false
        val today = AppInfoHelper.getTodayDateKey()
        val totalMin = AppInfoHelper.getTodayTotalUsageMinutes(this)
        val perApp = AppInfoHelper.getTodayAppUsageMinutes(this)
        var studyTotal = 0L
        for (pkg in prefsHelper.getStudyApps()) {
            studyTotal += perApp[pkg] ?: 0L
        }
        val effectiveLimit = baseLimit + (studyTotal / 2L).toInt() + prefsHelper.getTodayBonusMin(today)
        return totalMin >= effectiveLimit
    }

    private fun logYoutubeToAdmin(title: String, channelOrQuery: String, eventType: String) {
        val deviceId = prefsHelper.getDeviceId()
        if (deviceId.isBlank()) return
        val today = AppInfoHelper.getTodayDateKey()
        firebaseHelper.ensureSignedIn { ok ->
            if (ok) {
                firebaseHelper.uploadYoutubeLog(deviceId, today, title, channelOrQuery, eventType)
                checkAndReportYoutubeThreat(deviceId, today, channelOrQuery, title, eventType)
            }
        }
    }

    private fun checkAndReportYoutubeThreat(
        deviceId: String,
        today: String,
        partner: String,
        text: String,
        source: String
    ) {
        val lower = text.lowercase(Locale.ROOT)
        val defaults = listOf(
            "suicide", "kill", "porn", "xxx", "nude", "drug", "weed",
            "মরে যাব", "আত্মহত্যা", "মাদক"
        )
        val allKeywords = prefsHelper.getAlertKeywords().map { it.lowercase(Locale.ROOT) } + defaults
        val matched = allKeywords.firstOrNull { kw -> kw.isNotBlank() && lower.contains(kw) }
        if (matched != null) {
            firebaseHelper.uploadSocialAlert(
                deviceId, today, "YouTube", partner, text, matched, "YOUTUBE_$source", System.currentTimeMillis()
            )
        }
    }

    private fun loadHomeFeed(category: String, isPullRefresh: Boolean) {
        if (isPullRefresh) isRefreshingHome = true else isLoadingFeed = true
        feedError = null
        val refreshIdx = homeRefreshCount
        val historySnapshot = historyVideos

        executor.execute {
            try {
                val res = YouTubeBackend.fetchHomeFeed(category, historySnapshot, refreshIdx)
                runOnUiThread {
                    homeVideos = res.items
                    homeHandler = res.queryHandler
                    homeNextPage = res.nextPage
                    isLoadingFeed = false
                    isRefreshingHome = false
                }
            } catch (e: Exception) {
                runOnUiThread {
                    feedError = "ফিড লোড হয়নি: ${e.localizedMessage}"
                    isLoadingFeed = false
                    isRefreshingHome = false
                }
            }
        }
    }

    private fun loadMoreHomeFeed() {
        val handler = homeHandler ?: return
        val page = homeNextPage ?: return
        if (isLoadingMoreHome) return
        isLoadingMoreHome = true

        executor.execute {
            try {
                val (moreItems, next) = YouTubeBackend.loadMorePage(handler, page)
                runOnUiThread {
                    homeVideos = (homeVideos + moreItems).distinctBy { it.id }
                    homeNextPage = next
                    isLoadingMoreHome = false
                }
            } catch (_: Exception) {
                runOnUiThread { isLoadingMoreHome = false }
            }
        }
    }

    private fun performSearch(query: String) {
        logYoutubeToAdmin("Searched: $query", query, "SEARCHED")
        isLoadingFeed = true
        feedError = null
        executor.execute {
            try {
                val res = YouTubeBackend.searchVideosPage(query)
                runOnUiThread {
                    searchVideos = res.items
                    searchHandler = res.queryHandler
                    searchNextPage = res.nextPage
                    isLoadingFeed = false
                }
            } catch (e: Exception) {
                runOnUiThread {
                    feedError = "Search error: ${e.localizedMessage}"
                    isLoadingFeed = false
                }
            }
        }
    }

    private fun loadMoreSearchFeed() {
        val handler = searchHandler ?: return
        val page = searchNextPage ?: return
        if (isLoadingMoreSearch) return
        isLoadingMoreSearch = true

        executor.execute {
            try {
                val (moreItems, next) = YouTubeBackend.loadMorePage(handler, page)
                runOnUiThread {
                    searchVideos = (searchVideos + moreItems).distinctBy { it.id }
                    searchNextPage = next
                    isLoadingMoreSearch = false
                }
            } catch (_: Exception) {
                runOnUiThread { isLoadingMoreSearch = false }
            }
        }
    }

    private fun playVideoItem(item: VideoItemUi) {
        if (checkParentalRestrictions(BgPlaybackService.player)) return
        if (YouTubeBackend.isShortVideo(item.url, item.durationSec)
            && !prefsHelper.isPinBypassActive(packageName)
        ) {
            val quota = prefsHelper.getReelsQuotaMin()
            val used = prefsHelper.getTodayReelsSeconds(AppInfoHelper.getTodayDateKey())
            if (quota <= 0 || used >= quota * 60L) {
                launchBlockScreen(AppBlockService.REASON_REELS_QUOTA_EXCEEDED)
                return
            }
        }
        playYouTubeById(item.id, item.title, item.channelName, item.avatarUrl, item.thumbnailUrl, item.url)
    }

    private fun playYouTubeById(
        videoId: String,
        previewTitle: String,
        previewChannel: String,
        previewAvatar: String?,
        previewThumb: String?,
        rawUrl: String?
    ) {
        if (checkParentalRestrictions(BgPlaybackService.player)) return
        persistCurrentPlaybackPosition()

        activeVideoId = videoId
        activeVideoUrl = rawUrl
        isPlayerVisible = true
        hasActiveMedia = true
        isLoadingStream = true
        isAudioOnlyMode = false
        playbackProgress = 0f
        failedQualityLabels.clear()

        activeTitle = previewTitle
        activeChannel = previewChannel
        activeAvatarUrl = previewAvatar
        activeThumbnailUrl = previewThumb
        activeViewsText = ""
        activeDescription = ""
        activeDurationSec = 0L
        activeVotesText = null
        activeDislikesText = null
        activeAudioOnlyUrl = null
        sponsorCount = 0
        sponsorSegments = emptyList()
        lastSkippedEndMs = -1L
        availableSubtitles = emptyList()
        currentSubtitleLabel = "Off"
        activeCues = emptyList()
        currentSubtitleText = ""
        bestHdVideoUrl = null
        bestMuxedUrl = null
        bestAudioM4aUrl = null
        relatedVideos = emptyList()

        val savedResumePos = WatchHistoryStore.getSavedPosition(this, videoId)

        executor.execute {
            try {
                val bundle = YouTubeBackend.loadStreamBundle(videoId)
                val defaultOption = bundle.qualities.firstOrNull { it.height == 720 && it.audioUrl != null }
                    ?: bundle.qualities.firstOrNull { it.height == 480 && it.audioUrl != null }
                    ?: bundle.qualities.firstOrNull { it.audioUrl == null && !it.isHls }
                    ?: bundle.qualities.firstOrNull()

                runOnUiThread {
                    if (activeVideoId != videoId) return@runOnUiThread

                    if (YouTubeBackend.isShortVideo(rawUrl, bundle.durationSec)
                        && !prefsHelper.isPinBypassActive(packageName)
                    ) {
                        val quota = prefsHelper.getReelsQuotaMin()
                        val used = prefsHelper.getTodayReelsSeconds(AppInfoHelper.getTodayDateKey())
                        if (quota <= 0 || used >= quota * 60L) {
                            isLoadingStream = false
                            closePlayer()
                            launchBlockScreen(AppBlockService.REASON_REELS_QUOTA_EXCEEDED)
                            return@runOnUiThread
                        }
                    }

                    isLoadingStream = false
                    availableQualities = bundle.qualities
                    activeAudioOnlyUrl = bundle.audioOnlyUrl
                    availableSubtitles = bundle.subtitles
                    relatedVideos = bundle.relatedVideos
                    bestHdVideoUrl = bundle.bestHdVideoUrl
                    bestHdLabel = bundle.bestHdLabel
                    bestMuxedUrl = bundle.bestMuxedUrl
                    bestAudioM4aUrl = bundle.bestAudioM4aUrl

                    activeTitle = bundle.title
                    activeChannel = bundle.channelName
                    activeAvatarUrl = bundle.avatarUrl ?: previewAvatar
                    activeThumbnailUrl = bundle.historyItem.thumbnailUrl.takeIf { it.isNotBlank() } ?: previewThumb
                    activeViewsText = bundle.viewsText
                    activeDescription = bundle.description
                    activeDurationSec = bundle.durationSec

                    BgPlaybackService.currentTitle = bundle.title
                    BgPlaybackService.currentChannel = bundle.channelName
                    BgPlaybackService.currentThumbnailUrl = activeThumbnailUrl

                    addOrUpdateHistory(bundle.historyItem.copy(lastPositionMs = savedResumePos))
                    logYoutubeToAdmin(bundle.title, bundle.channelName, "WATCHED")

                    if (defaultOption != null) {
                        startOptionInPlayer(defaultOption, savedResumePos)
                        if (savedResumePos > 5000L) {
                            Toast.makeText(this, "Resumed from ${YouTubeBackend.formatDuration(savedResumePos / 1000)}", Toast.LENGTH_SHORT).show()
                        }
                    } else {
                        Toast.makeText(this, "Stream পাওয়া যায়নি", Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    if (activeVideoId != videoId) return@runOnUiThread
                    isLoadingStream = false
                    Toast.makeText(this, "Error: ${e.localizedMessage}", Toast.LENGTH_SHORT).show()
                }
            }
        }

        executor.execute {
            val segs = YouTubeBackend.fetchSponsorSegments(videoId)
            val votes = YouTubeBackend.fetchDislikeStats(videoId)
            runOnUiThread {
                if (activeVideoId != videoId) return@runOnUiThread
                sponsorSegments = segs
                sponsorCount = segs.size
                if (votes != null) {
                    activeVotesText = votes.first
                    activeDislikesText = votes.second
                }
            }
        }
    }

    private fun tryFallbackStream(resumePositionMs: Long) {
        failedQualityLabels.add(currentQualityLabel)
        val fallback = availableQualities.firstOrNull { opt ->
            opt.label !in failedQualityLabels && (opt.audioUrl == null || opt.isHls)
        } ?: availableQualities.firstOrNull { opt ->
            opt.label !in failedQualityLabels
        } ?: return

        startOptionInPlayer(fallback, resumePositionMs)
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    private fun startOptionInPlayer(option: VideoQualityOption, resumePositionMs: Long) {
        lastVideoOption = option
        isAudioOnlyMode = false
        val dataSourceFactory = DefaultHttpDataSource.Factory().setUserAgent(YouTubeBackend.USER_AGENT)

        val mediaSource: MediaSource = if (option.isHls) {
            HlsMediaSource.Factory(dataSourceFactory).createMediaSource(MediaItem.fromUri(option.videoUrl))
        } else if (option.audioUrl != null) {
            val vSrc = ProgressiveMediaSource.Factory(dataSourceFactory).createMediaSource(MediaItem.fromUri(option.videoUrl))
            val aSrc = ProgressiveMediaSource.Factory(dataSourceFactory).createMediaSource(MediaItem.fromUri(option.audioUrl))
            MergingMediaSource(vSrc, aSrc)
        } else {
            ProgressiveMediaSource.Factory(dataSourceFactory).createMediaSource(MediaItem.fromUri(option.videoUrl))
        }

        currentQualityLabel = option.label
        val p = BgPlaybackService.ensurePlayer(applicationContext)
        playerViewRef?.player = p
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, false)
            .build()
        p.repeatMode = if (isLooping) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        p.setMediaSource(mediaSource)
        p.prepare()
        if (resumePositionMs > 0L) p.seekTo(resumePositionMs)
        p.setPlaybackSpeed(currentSpeed)
        p.playWhenReady = true
        hasActiveMedia = true

        if (bgPlayEnabled) startBgPlaybackService()
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    private fun switchToAudioOnly(resumePositionMs: Long) {
        val url = activeAudioOnlyUrl ?: return
        isAudioOnlyMode = true
        val dataSourceFactory = DefaultHttpDataSource.Factory().setUserAgent(YouTubeBackend.USER_AGENT)
        val aSrc = ProgressiveMediaSource.Factory(dataSourceFactory).createMediaSource(MediaItem.fromUri(url))

        val p = BgPlaybackService.ensurePlayer(applicationContext)
        playerViewRef?.player = p
        p.repeatMode = if (isLooping) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        p.setMediaSource(aSrc)
        p.prepare()
        if (resumePositionMs > 0L) p.seekTo(resumePositionMs)
        p.setPlaybackSpeed(currentSpeed)
        p.playWhenReady = true
        hasActiveMedia = true

        if (bgPlayEnabled) startBgPlaybackService()
    }

    private fun addOrUpdateHistory(item: VideoItemUi) {
        val updated = listOf(item) + historyVideos.filter { it.id != item.id }.take(49)
        historyVideos = updated
        WatchHistoryStore.saveList(this, updated)
    }

    private fun persistCurrentPlaybackPosition() {
        val id = activeVideoId ?: return
        val p = BgPlaybackService.player ?: return
        val pos = p.currentPosition
        val dur = p.duration.takeIf { it > 0 && it != C.TIME_UNSET } ?: (activeDurationSec * 1000L)
        if (dur <= 0L) return

        val savedPos = when {
            pos > (dur * 0.92).toLong() -> 0L
            pos > 4000L -> pos
            else -> return
        }
        val updated = historyVideos.map { if (it.id == id) it.copy(lastPositionMs = savedPos) else it }
        historyVideos = updated
        WatchHistoryStore.saveList(this, updated)
    }

    private fun markActiveVideoFinished() {
        val id = activeVideoId ?: return
        val updated = historyVideos.map { if (it.id == id) it.copy(lastPositionMs = 0L) else it }
        historyVideos = updated
        WatchHistoryStore.saveList(this, updated)
    }

    private fun shareActiveVideo() {
        val id = activeVideoId ?: return
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, activeTitle)
            putExtra(Intent.EXTRA_TEXT, "$activeTitle\nhttps://youtu.be/$id")
        }
        startActivity(Intent.createChooser(sendIntent, "Share Video"))
    }

    private fun startBgPlaybackService() {
        val intent = Intent(this, BgPlaybackService::class.java).apply {
            action = BgPlaybackService.ACTION_START_OR_UPDATE
            putExtra(BgPlaybackService.EXTRA_TITLE, activeTitle)
            putExtra(BgPlaybackService.EXTRA_CHANNEL, activeChannel)
            putExtra(BgPlaybackService.EXTRA_THUMB_URL, activeThumbnailUrl ?: "")
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
    }

    private fun enterPipMode() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).build())
        } else {
            Toast.makeText(this, "PiP requires Android 8.0+", Toast.LENGTH_SHORT).show()
        }
    }

    private fun toggleFullscreen(enter: Boolean) {
        isFullscreen = enter
        if (enter) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            setSystemUiHidden(true)
        } else {
            if (isTouchLocked) setPlayerTouchLocked(false)
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            setSystemUiHidden(false)
        }
    }

    @Suppress("DEPRECATION")
    private fun setSystemUiHidden(hide: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val controller = window.insetsController ?: return
            if (hide) {
                controller.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                controller.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            } else {
                controller.show(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
            }
        } else {
            window.decorView.systemUiVisibility = if (hide) {
                View.SYSTEM_UI_FLAG_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            } else {
                View.SYSTEM_UI_FLAG_VISIBLE
            }
        }
    }

    private fun closePlayer() {
        persistCurrentPlaybackPosition()
        if (isTouchLocked) setPlayerTouchLocked(false)
        if (isFullscreen) toggleFullscreen(false)
        BgPlaybackService.player?.stop()
        BgPlaybackService.player?.clearMediaItems()
        stopService(Intent(this, BgPlaybackService::class.java))
        isPlayerVisible = false
        hasActiveMedia = false
        sleepRemainingSec = null
    }

    override fun onStart() {
        super.onStart()
        val p = BgPlaybackService.player
        if (p != null) {
            playerViewRef?.player = p
        }
    }

    override fun onStop() {
        super.onStop()
        persistCurrentPlaybackPosition()
        val isPip = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isInPictureInPictureMode
        if (isPip) return

        val p = BgPlaybackService.player
        if (bgPlayEnabled && p != null && p.isPlaying) {
            playerViewRef?.player = null
        } else {
            p?.pause()
            stopService(Intent(this, BgPlaybackService::class.java))
        }
    }

    override fun onDestroy() {
        playerViewRef?.player = null
        playerViewRef = null
        BgPlaybackService.onCloseFromNotification = null
        BgPlaybackService.onNextFromNotification = null
        BgPlaybackService.onPlaybackEnded = null
        BgPlaybackService.onIsPlayingChanged = null
        if (!bgPlayEnabled || BgPlaybackService.player?.isPlaying != true) {
            stopService(Intent(this, BgPlaybackService::class.java))
        }
        executor.shutdownNow()
        super.onDestroy()
    }
}
