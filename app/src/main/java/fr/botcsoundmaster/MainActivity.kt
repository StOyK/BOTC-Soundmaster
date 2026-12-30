package fr.botcsoundmaster

import android.content.ComponentName
import android.graphics.BitmapFactory
import android.content.ContentResolver
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import kotlin.math.sin
import kotlin.random.Random
import kotlin.time.Duration.Companion.milliseconds

private val Ink = Color(0xFF10131C)
private val Panel = Color(0xFF202638)
private val Gold = Color(0xFFC9A45C)
private val Parchment = Color(0xFFE9DFC8)
private val Muted = Color(0xFFAEB6C7)
private val Oxblood = Color(0xFF702D35)

private enum class SoundMoment(val key: String, val label: String, val icon: ImageVector) {
    DAY("day", "JOURNÉE", Icons.Default.LightMode),
    EVENING("evening", "SOIR", Icons.Default.Brightness3),
    NIGHT("night", "NUIT", Icons.Default.NightsStay),
}

private fun transitionKey(moment: SoundMoment) = when (moment) {
    SoundMoment.DAY -> DAY_WAKE_KEY
    SoundMoment.EVENING -> ""
    SoundMoment.NIGHT -> NIGHT_TRANSITION_KEY
}
private fun ambienceKey(moment: SoundMoment) = moment.key
private fun mediaItem(path: String, title: String): MediaItem = MediaItem.Builder()
    .setUri(if (path.startsWith("asset:///")) Uri.parse(path) else Uri.fromFile(File(path)))
    .setMediaMetadata(MediaMetadata.Builder().setTitle(title).setArtist("BOTC Soundmaster").build())
    .build()

class MainActivity : ComponentActivity() {
    private val soundStore by lazy { SoundStore(applicationContext) }
    private var controllerFuture: ListenableFuture<MediaController>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val future = MediaController.Builder(this, token).buildAsync()
        controllerFuture = future
        future.addListener({
            if (isFinishing || isDestroyed) return@addListener
            runCatching { future.get() }.getOrNull() ?: return@addListener
            val servicePlayer = PlaybackService.activePlayer ?: return@addListener
            setContent { SoundmasterApp(soundStore, servicePlayer) }
        }, MoreExecutors.directExecutor())
    }

    override fun onDestroy() {
        controllerFuture?.let(MediaController::releaseFuture)
        controllerFuture = null
        super.onDestroy()
    }
}

@Composable
private fun SoundmasterApp(store: SoundStore, player: ExoPlayer) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val library by store.library.collectAsState(initial = SoundLibrary())
    LaunchedEffect(store) { store.seedBundledSounds() }
    val scope = rememberCoroutineScope()
    var showLibrary by remember { mutableStateOf(value = false) }
    var showSoundbox by remember { mutableStateOf(value = false) }
    var importKey by remember { mutableStateOf<String?>(null) }
    var pendingSoundboxName by remember { mutableStateOf<String?>(null) }
    var pendingAmbienceTarget by remember { mutableStateOf<Pair<String, String>?>(null) }

    BackHandler(enabled = showSoundbox) {
        showSoundbox = false
    }
    var activeMoment by remember { mutableStateOf<SoundMoment?>(null) }
    var isPlaying by remember { mutableStateOf(value = false) }
    var timerDeadlineElapsed by remember { mutableStateOf<Long?>(null) }
    var timerRemainingMillis by remember { mutableStateOf<Long?>(null) }

    var isAmbienceActive by remember { mutableStateOf(value = false) }
    var isTransitionActive by remember { mutableStateOf(value = false) }
    var momentVolumes by remember {
        mutableStateOf(SoundMoment.entries.associate { it.key to library.volumeFor(it.key) })
    }
    LaunchedEffect(library.volumes) {
        momentVolumes = SoundMoment.entries.associate { it.key to library.volumeFor(it.key) }
    }
    var nextAmbience by remember { mutableStateOf<Pair<SoundMoment, String>?>(null) }
    var dayGatheringPath by remember { mutableStateOf<String?>(null) }
    var awaitingAmbienceReady by remember { mutableStateOf(value = false) }
    var fadeJob by remember { mutableStateOf<Job?>(null) }

    fun fadeTo(target: Float, durationMs: Long = 500L, onFinished: () -> Unit = {}) {
        fadeJob?.cancel()
        fadeJob = scope.launch {
            val initial = player.volume
            val steps = (durationMs / 25L).toInt().coerceAtLeast(1)
            repeat(steps) { index ->
                val progress = (index + 1).toFloat() / steps
                player.volume = initial + ((target - initial) * progress)
                delay(25.milliseconds)
            }
            onFinished()
        }
    }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    val pending = nextAmbience
                    if (pending != null) {
                        nextAmbience = null
                        awaitingAmbienceReady = true
                        activeMoment = pending.first
                        isAmbienceActive = false
                        isTransitionActive = false
                        player.volume = 0f
                        player.repeatMode = Player.REPEAT_MODE_ONE
                        player.setMediaItem(mediaItem(pending.second, "Ambiance · ${pending.first.label}"))
                        player.prepare()
                    }
                } else if (playbackState == Player.STATE_READY && awaitingAmbienceReady) {
                    awaitingAmbienceReady = false
                    val duration = player.duration
                    val randomStart = if (duration > 0L) Random.nextLong(duration) else 0L
                    player.seekTo(randomStart)
                    player.play()
                    isAmbienceActive = true
                    val selectedVolume = activeMoment?.let { momentVolumes[it.key] } ?: DEFAULT_MUSIC_VOLUME
                    fadeTo(selectedVolume, durationMs = 3_000L)
                }
            }

            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                nextAmbience = null
                awaitingAmbienceReady = false
                isAmbienceActive = false
                isTransitionActive = false
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }

    val importAudio = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val key = importKey
        val soundboxName = pendingSoundboxName
        val ambienceTarget = pendingAmbienceTarget
        importKey = null
        pendingSoundboxName = null
        pendingAmbienceTarget = null
        if (uri != null) {
            scope.launch {
                val path = runCatching {
                    withContext(Dispatchers.IO) {
                        copyIntoLibrary(context.contentResolver, context.filesDir, uri)
                    }
                }.getOrElse {
                    return@launch
                }
                if (ambienceTarget != null) {
                    store.addThemeAmbience(ambienceTarget.first, ambienceTarget.second, path)
                } else if (key == COUNTDOWN_SOUND_KEY) {
                    store.setCountdownSound(path)
                } else if (key != null) {
                    store.addFile(key, path)
                } else if (!soundboxName.isNullOrBlank()) {
                    store.addSoundboxSound(
                        SoundboxSound(UUID.randomUUID().toString(), soundboxName, path),
                    )
                }
            }
        }
    }

    fun requestImport(key: String) {
        pendingAmbienceTarget = null
        pendingSoundboxName = null
        importKey = key
        importAudio.launch(arrayOf("audio/*"))
    }

    fun requestAmbienceImport(themeId: String, momentKey: String) {
        importKey = null
        pendingSoundboxName = null
        pendingAmbienceTarget = themeId to momentKey
        importAudio.launch(arrayOf("audio/*"))
    }

    fun requestSoundboxImport(name: String) {
        pendingAmbienceTarget = null
        importKey = null
        pendingSoundboxName = name
        importAudio.launch(arrayOf("audio/*"))
    }

    fun startAmbienceSequence(moment: SoundMoment, shortSamplePath: String, ambiencePath: String, sampleTitle: String) {
        activeMoment = moment
        nextAmbience = null
        awaitingAmbienceReady = false
        isAmbienceActive = false
        isTransitionActive = false

        fun beginShortSample() {
            player.stop()
            player.repeatMode = Player.REPEAT_MODE_OFF
            isTransitionActive = true
            player.volume = 1f
            nextAmbience = moment to ambiencePath
            player.setMediaItem(mediaItem(shortSamplePath, sampleTitle))
            player.prepare()
            player.play()
        }

        if (player.isPlaying) fadeTo(0f, onFinished = ::beginShortSample)
        else beginShortSample()
    }

    fun playMoment(moment: SoundMoment) {
        if (activeMoment == moment && (player.isPlaying || awaitingAmbienceReady)) return
        val shortSample = library.files[transitionKey(moment)].orEmpty().randomOrNull() ?: return
        val ambience = library.themeAmbiences[library.selectedThemeId]
            ?.get(ambienceKey(moment))
            .orEmpty()
            .randomOrNull() ?: return
        startAmbienceSequence(
            moment,
            shortSample,
            ambience,
            if (moment == SoundMoment.NIGHT) "Coucher · Nuit" else "Transition · ${moment.label}",
        )
    }

    fun startDaySession() {
        val wakeSample = library.files[DAY_WAKE_KEY].orEmpty().randomOrNull() ?: return
        val gatheringSample = library.files[DAY_GATHERING_KEY].orEmpty().randomOrNull()
        val ambience = library.themeAmbiences[library.selectedThemeId]
            ?.get(SoundMoment.DAY.key)
            .orEmpty()
            .randomOrNull() ?: return
        dayGatheringPath = gatheringSample
        startAmbienceSequence(SoundMoment.DAY, wakeSample, ambience, "Réveil")
    }

    fun finishDaySession() {
        val gatheringSample = dayGatheringPath
        dayGatheringPath = null
        val shouldFadeOut = isAmbienceActive && player.isPlaying
        nextAmbience = null
        awaitingAmbienceReady = false
        isAmbienceActive = false
        isTransitionActive = false
        activeMoment = null

        fun playGatheringSample() {
            player.stop()
            player.repeatMode = Player.REPEAT_MODE_OFF
            player.volume = 1f
            if (gatheringSample != null) {
                player.setMediaItem(mediaItem(gatheringSample, "Rassemblement"))
                player.prepare()
                player.play()
            }
        }

        if (shouldFadeOut) fadeTo(0f, onFinished = ::playGatheringSample)
        else playGatheringSample()
    }

    LaunchedEffect(timerDeadlineElapsed) {
        val deadline = timerDeadlineElapsed ?: return@LaunchedEffect
        while (true) {
            val remaining = (deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
            timerRemainingMillis = remaining
            if (remaining == 0L) {
                timerRemainingMillis = null
                timerDeadlineElapsed = null
                finishDaySession()
                break
            }
            delay(250.milliseconds)
        }
    }

    MaterialTheme(
        colorScheme = darkColorScheme(primary = Gold, onPrimary = Ink, background = Ink, surface = Panel, onSurface = Parchment),
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = Ink) {
            when {
                showLibrary -> AudioLibraryScreen(
                    files = library.files,
                    countdownSoundPath = library.countdownSoundPath,
                    themeAmbiences = library.themeAmbiences,
                    selectedThemeId = library.selectedThemeId,
                    directory = File(context.filesDir, "audio-library").absolutePath,
                    onBack = { showLibrary = false },
                    onImport = ::requestImport,
                    onSelectTheme = { themeId -> scope.launch { store.setSelectedTheme(themeId) } },
                    onImportAmbience = ::requestAmbienceImport,
                    onRemoveAmbience = { themeId, momentKey, path ->
                        scope.launch {
                            store.removeThemeAmbience(themeId, momentKey, path)
                            if (!path.startsWith("asset:///")) withContext(Dispatchers.IO) { File(path).delete() }
                        }
                    },
                    onRemove = { key, path ->
                        scope.launch {
                            if (key == COUNTDOWN_SOUND_KEY) store.setCountdownSound(null)
                            else store.removeFile(key, path)
                            if (!path.startsWith("asset:///")) {
                                withContext(Dispatchers.IO) { File(path).delete() }
                            }
                        }
                    },
                )
                showSoundbox -> SoundboxScreen(
                    sounds = library.soundboxSounds.filterNot { it.iconKey == "countdown" },
                    onBackgroundTap = { showSoundbox = false },
                    onCreateSound = ::requestSoundboxImport,
                    onPlaySound = { sound ->
                        PlaybackService.toggleSoundEffect(sound.id, sound.path, sound.name, sound.volume)
                    },
                    onVolumeChange = PlaybackService::setSoundEffectVolume,
                    onVolumeChangeFinished = { id, volume ->
                        scope.launch { store.setSoundboxVolume(id, volume) }
                    },
                    onDeleteSound = { sound ->
                        scope.launch {
                            store.removeSoundboxSound(sound.id)
                            if (!sound.path.startsWith("asset:///")) {
                                withContext(Dispatchers.IO) { File(sound.path).delete() }
                            }
                        }
                    },
                )
                else -> HomeScreen(
                    files = library.files,
                    theme = SoundThemes.require(library.selectedThemeId),
                    themeAmbiences = library.themeAmbiences[library.selectedThemeId].orEmpty(),
                    countdownConfigured = library.countdownSoundPath != null,
                    onThemeSwipe = { direction ->
                        scope.launch { store.setSelectedTheme(SoundThemes.step(library.selectedThemeId, direction).id) }
                    },
                    volumes = momentVolumes,
                    isPlaying = isPlaying,
                    onMomentClick = ::playMoment,
                    onVolumeChange = { moment, volume ->
                        momentVolumes = momentVolumes + (moment.key to volume)
                        if (activeMoment == moment && isAmbienceActive) {
                            fadeJob?.cancel()
                            player.volume = volume
                        }
                    },
                    onVolumeChangeFinished = { moment ->
                        scope.launch {
                            store.setVolume(moment.key, momentVolumes[moment.key] ?: DEFAULT_MUSIC_VOLUME)
                        }
                    },
                    onMomentLongPress = { showLibrary = true },
                    onOpenSoundbox = { showSoundbox = true },
                    timerDisplay = timerRemainingMillis?.let(::formatTimer),
                    timerIsRunning = timerDeadlineElapsed != null,
                    timerRemainingMillis = timerRemainingMillis,
                    onStartTimer = { minutes ->
                        val duration = minutes * 60_000L
                        timerRemainingMillis = duration
                        timerDeadlineElapsed = SystemClock.elapsedRealtime() + duration
                        startDaySession()
                    },
                    onCountdownClick = {
                        library.countdownSoundPath?.let { path ->
                            PlaybackService.toggleSoundEffect(
                                COUNTDOWN_SOUND_KEY,
                                path,
                                "Décompte · 10 secondes",
                                1f,
                            )
                        }
                    },
                    onTogglePlayback = {
                        PlaybackService.stopSoundEffect()
                        if (player.isPlaying) {
                            player.pause()
                        } else if (player.mediaItemCount > 0) {
                            player.play()
                        }
                    },
                )
            }
        }
    }
}

private fun formatTimer(remainingMillis: Long): String {
    val totalSeconds = remainingMillis.coerceAtLeast(0L) / 1_000L
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return "${minutes.toString().padStart(2, '0')}:${seconds.toString().padStart(2, '0')}"
}

@Composable
private fun ThemeCircleFrame(theme: SoundTheme, modifier: Modifier = Modifier) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val artwork = remember(theme.circleArtworkAsset) {
        runCatching {
            context.assets.open(theme.circleArtworkAsset).use { stream ->
                BitmapFactory.decodeStream(stream)?.asImageBitmap()
            }
        }.getOrNull()
    }
    if (artwork != null) {
        Image(
            bitmap = artwork,
            contentDescription = null,
            modifier = modifier,
            contentScale = ContentScale.Fit,
        )
    } else {
        Canvas(modifier) {
            drawCircle(color = Gold.copy(alpha = 0.22f), style = Stroke(width = 1.dp.toPx()))
        }
    }
}

@Composable
private fun HomeScreen(
    files: Map<String, List<String>>,
    theme: SoundTheme,
    themeAmbiences: Map<String, List<String>>,
    countdownConfigured: Boolean,
    onThemeSwipe: (Int) -> Unit,
    volumes: Map<String, Float>,
    isPlaying: Boolean,
    onMomentClick: (SoundMoment) -> Unit,
    onVolumeChange: (SoundMoment, Float) -> Unit,
    onVolumeChangeFinished: (SoundMoment) -> Unit,
    onMomentLongPress: () -> Unit,
    onOpenSoundbox: () -> Unit,
    onCountdownClick: () -> Unit,
    timerDisplay: String?,
    timerIsRunning: Boolean,
    timerRemainingMillis: Long?,
    onStartTimer: (Long) -> Unit,
    onTogglePlayback: () -> Unit,
) {
    var showTimerDialog by remember { mutableStateOf(false) }
    var selectedTimerMinutes by remember { mutableIntStateOf(5) }

    fun openTimerDialog() {
        selectedTimerMinutes = if (timerIsRunning && timerRemainingMillis != null) {
            ((timerRemainingMillis + 59_999L) / 60_000L).toInt().coerceIn(1, 20)
        } else {
            5
        }
        showTimerDialog = true
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val verticalMargin = maxHeight * 0.1f
        val usableHeight = (maxHeight - verticalMargin * 2f).coerceAtLeast(0.dp)
        val ringCenter = verticalMargin + usableHeight * (2f / 3f)
        val ringSize = (maxWidth - 40.dp)
            .coerceAtMost(360.dp)
            .coerceAtMost(usableHeight * 0.44f)
            .coerceAtMost(((maxHeight - verticalMargin - 68.dp - ringCenter) * 2f).coerceAtLeast(0.dp))
        val ringTop = (ringCenter - ringSize / 2f).coerceAtLeast(verticalMargin)
        val titleBottom = verticalMargin + 68.dp
        val timerTop = (((titleBottom + ringTop) * 0.5f) - 30.dp)
            .coerceAtLeast(titleBottom + 6.dp)

        var horizontalDrag by remember(theme.id) { mutableFloatStateOf(0f) }
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .offset(y = verticalMargin)
                .pointerInput(theme.id) {
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            when {
                                horizontalDrag < -48f -> onThemeSwipe(1)
                                horizontalDrag > 48f -> onThemeSwipe(-1)
                            }
                            horizontalDrag = 0f
                        },
                        onHorizontalDrag = { change, amount ->
                            horizontalDrag += amount
                            change.consume()
                        },
                    )
                },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                "BOTC",
                modifier = Modifier.offset(y = if (theme.id == "noir") 3.dp else 0.dp),
                color = Gold,
                fontFamily = theme.titleFont,
                fontSize = 12.sp * 1.2f,
                fontWeight = FontWeight.Bold,
                letterSpacing = 4.sp,
            )
            Text(
                "SOUNDMASTER",
                color = Parchment,
                fontSize = 22.sp,
                fontWeight = FontWeight.Black,
                letterSpacing = 2.sp,
            )
            Text(
                text = theme.displayName.uppercase(),
                modifier = Modifier.offset(y = if (theme.id == "noir") 3.dp else 0.dp),
                color = Gold.copy(alpha = 0.9f),
                fontFamily = theme.titleFont,
                fontSize = 14.sp * 1.2f,
                letterSpacing = 2.4.sp,
            )
        }

        timerDisplay?.let { display ->
            Text(
                text = display,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .offset(y = timerTop)
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .clickable(onClick = ::openTimerDialog),
                color = Gold,
                fontSize = 50.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 2.sp,
                textAlign = TextAlign.Center,
                maxLines = 1,
            )
        }

        val controlSize = ringSize / 3f
        val previousBubbleLayoutSize = ringSize * 0.87f
        val bubbleLayoutSize = controlSize + (previousBubbleLayoutSize - controlSize) * 0.9f

        ThemeCircleFrame(
            theme = theme,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .offset(y = ringTop - ringSize * 0.25f)
                .size(ringSize * 1.5f),
        )
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .offset(y = ringTop + (ringSize - bubbleLayoutSize) / 2f)
                .size(bubbleLayoutSize),
        ) {
            SoundboxHomeButton(
                controlSize = controlSize,
                modifier = Modifier.align(Alignment.TopCenter),
                onClick = onOpenSoundbox,
            )
            SoundMoment.entries.forEach { moment ->
                val ready = when (moment) {
                    SoundMoment.DAY -> files[DAY_WAKE_KEY].orEmpty().isNotEmpty() &&
                        files[DAY_GATHERING_KEY].orEmpty().isNotEmpty() &&
                        themeAmbiences[moment.key].orEmpty().isNotEmpty()
                    SoundMoment.EVENING -> countdownConfigured
                    SoundMoment.NIGHT -> files[NIGHT_TRANSITION_KEY].orEmpty().isNotEmpty() &&
                        themeAmbiences[moment.key].orEmpty().isNotEmpty()
                }
                val position = when (moment) {
                    SoundMoment.DAY -> Modifier.align(Alignment.CenterEnd)
                    SoundMoment.EVENING -> Modifier.align(Alignment.BottomCenter)
                    SoundMoment.NIGHT -> Modifier.align(Alignment.CenterStart)
                }
                MomentControl(
                    moment = moment,
                    configured = ready,
                    volume = if (moment == SoundMoment.EVENING) 1f
                        else volumes[moment.key] ?: DEFAULT_MUSIC_VOLUME,
                    controlSize = controlSize,
                    modifier = position,
                    volumeControlEnabled = moment != SoundMoment.EVENING,
                    onClick = {
                        when (moment) {
                            SoundMoment.DAY -> openTimerDialog()
                            SoundMoment.EVENING -> onCountdownClick()
                            SoundMoment.NIGHT -> onMomentClick(moment)
                        }
                    },
                    onLongClick = onMomentLongPress,
                    onVolumeChange = { onVolumeChange(moment, it) },
                    onVolumeChangeFinished = { onVolumeChangeFinished(moment) },
                )
            }
            IconButton(
                onClick = onTogglePlayback,
                modifier = Modifier.align(Alignment.Center).size(78.dp * 0.8f),
            ) {
                Icon(
                    imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = if (isPlaying) "Mettre en pause" else "Reprendre la lecture",
                    tint = Gold,
                    modifier = Modifier.size(45.dp * 0.8f),
                )
            }
        }

    }

    BackHandler(enabled = showTimerDialog) {
        showTimerDialog = false
    }

    if (showTimerDialog) {
        val listState = rememberLazyListState(initialFirstVisibleItemIndex = selectedTimerMinutes - 1)
        BoxWithConstraints(
            modifier = Modifier.fillMaxSize().background(Ink),
        ) {
            val edgeSpace = maxHeight * 0.1f
            Text(
                text = "MINUTEUR",
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .offset(y = edgeSpace + 18.dp),
                color = Parchment,
                fontSize = 22.sp,
                fontWeight = FontWeight.Black,
                letterSpacing = 2.sp,
            )
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .align(Alignment.Center)
                    .fillMaxWidth()
                    .heightIn(max = maxHeight * 0.58f)
                    .padding(horizontal = 36.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                contentPadding = PaddingValues(vertical = 12.dp),
            ) {
                items((1..20).toList()) { minutes ->
                    Text(
                        text = minutes.toString(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (minutes == selectedTimerMinutes) Gold.copy(alpha = 0.18f) else Color.Transparent)
                            .clickable { selectedTimerMinutes = minutes }
                            .padding(vertical = 10.dp),
                        color = if (minutes == selectedTimerMinutes) Gold else Parchment,
                        fontSize = 24.sp,
                        fontWeight = if (minutes == selectedTimerMinutes) FontWeight.Bold else FontWeight.Normal,
                        textAlign = TextAlign.Center,
                    )
                }
            }
            TextButton(
                onClick = {
                    onStartTimer(selectedTimerMinutes.toLong())
                    showTimerDialog = false
                },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = edgeSpace + 6.dp),
            ) {
                Text(
                    text = "DÉMARRER",
                    color = Gold,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 2.sp,
                )
            }
        }
    }
}

@Composable
private fun SoundboxHomeButton(
    controlSize: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val iconSize = ((controlSize - 24.dp).coerceAtLeast(64.dp)) * 0.62f
    Box(
        modifier = modifier
            .size(controlSize)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Default.GraphicEq,
            contentDescription = "Ouvrir Soundbox",
            tint = Gold,
            modifier = Modifier.size(iconSize),
        )
    }
}

@Composable
private fun SoundboxScreen(
    sounds: List<SoundboxSound>,
    onBackgroundTap: () -> Unit,
    onCreateSound: (String) -> Unit,
    onPlaySound: (SoundboxSound) -> Unit,
    onVolumeChange: (String, Float) -> Unit,
    onVolumeChangeFinished: (String, Float) -> Unit,
    onDeleteSound: (SoundboxSound) -> Unit,
) {
    var showCreateDialog by remember { mutableStateOf(false) }
    var newSoundName by remember { mutableStateOf("") }
    var soundToDelete by remember { mutableStateOf<SoundboxSound?>(null) }
    var soundVolumes by remember { mutableStateOf(sounds.associate { it.id to it.volume }) }
    val latestSoundVolumes by rememberUpdatedState(soundVolumes)

    LaunchedEffect(sounds) {
        soundVolumes = sounds.associate { it.id to it.volume }
    }

    fun updateSoundVolume(id: String, volume: Float) {
        soundVolumes = soundVolumes + (id to volume)
        onVolumeChange(id, volume)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onBackgroundTap,
            ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Spacer(Modifier.height(16.dp))
            Text("SOUNDBOX", color = Gold, fontSize = 22.sp, fontWeight = FontWeight.Black, letterSpacing = 2.sp)
            val tileCount = sounds.size + 1
            repeat((tileCount + 2) / 3) { rowIndex ->
                Row(modifier = Modifier.fillMaxWidth()) {
                    val rowStart = rowIndex * 3
                    val rowItemCount = (tileCount - rowStart).coerceIn(0, 3)
                    val sideSpacerWeight = (3 - rowItemCount) / 2f
                    if (sideSpacerWeight > 0f) Spacer(Modifier.weight(sideSpacerWeight))
                    repeat(rowItemCount) { columnIndex ->
                        val tileIndex = rowStart + columnIndex
                        Box(
                            modifier = Modifier.weight(1f).aspectRatio(1f),
                            contentAlignment = Alignment.Center,
                        ) {
                            when {
                                tileIndex < sounds.size -> {
                                    val sound = sounds[tileIndex]
                                    BoxWithConstraints {
                                        val buttonSize = (maxWidth * 0.8f).coerceAtLeast(64.dp)
                                        val volume = soundVolumes[sound.id] ?: sound.volume
                                        Box(
                                            modifier = Modifier
                                                .size(buttonSize)
                                                .clip(CircleShape)
                                                .background(Panel)
                                                .border(1.dp, Gold.copy(alpha = 0.5f), CircleShape)
                                                .combinedClickable(
                                                    onClick = { onPlaySound(sound.copy(volume = volume)) },
                                                    onLongClick = { soundToDelete = sound },
                                                    onLongClickLabel = "Supprimer ${sound.name}",
                                                )
                                                .pointerInput(sound.id, buttonSize) {
                                                    detectVerticalDragGestures(
                                                        onDragStart = { position ->
                                                            updateSoundVolume(
                                                                sound.id,
                                                                (1f - position.y / size.height).coerceIn(0f, 1f),
                                                            )
                                                        },
                                                        onDragEnd = {
                                                            onVolumeChangeFinished(
                                                                sound.id,
                                                                latestSoundVolumes[sound.id] ?: sound.volume,
                                                            )
                                                        },
                                                        onDragCancel = {
                                                            onVolumeChangeFinished(
                                                                sound.id,
                                                                latestSoundVolumes[sound.id] ?: sound.volume,
                                                            )
                                                        },
                                                        onVerticalDrag = { change, _ ->
                                                            change.consume()
                                                            updateSoundVolume(
                                                                sound.id,
                                                                (1f - change.position.y / size.height).coerceIn(0f, 1f),
                                                            )
                                                        },
                                                    )
                                                },
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Canvas(Modifier.matchParentSize().clip(CircleShape)) {
                                                val surfaceY = size.height * (1f - volume.coerceIn(0f, 1f))
                                                val wave = Path().apply {
                                                    moveTo(0f, size.height)
                                                    lineTo(0f, surfaceY)
                                                    var x = 0f
                                                    while (x <= size.width) {
                                                        val y = surfaceY + sin((x / (size.width * 0.72f)) * (2f * Math.PI)).toFloat() * size.height * 0.018f
                                                        lineTo(x, y)
                                                        x += 3f
                                                    }
                                                    lineTo(size.width, size.height)
                                                    close()
                                                }
                                                drawPath(wave, Gold.copy(alpha = 0.78f))
                                            }
                                            Column(
                                                horizontalAlignment = Alignment.CenterHorizontally,
                                                verticalArrangement = Arrangement.Center,
                                                modifier = Modifier.fillMaxWidth().padding(8.dp),
                                            ) {
                                                SoundboxIcon(
                                                    iconKey = sound.iconKey,
                                                    modifier = Modifier.size(buttonSize * 0.28f),
                                                )
                                                Spacer(Modifier.height(5.dp))
                                                Text(sound.name, color = Parchment, fontSize = 10.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 2)
                                            }
                                        }
                                    }
                                }
                                tileIndex == sounds.size -> {
                                    BoxWithConstraints {
                                        val buttonSize = (maxWidth * 0.8f).coerceAtLeast(64.dp)
                                        Card(
                                            onClick = { showCreateDialog = true },
                                            modifier = Modifier.size(buttonSize),
                                            shape = CircleShape,
                                            colors = CardDefaults.cardColors(containerColor = Panel),
                                            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                                        ) {
                                            Column(
                                                modifier = Modifier.fillMaxSize().padding(8.dp),
                                                horizontalAlignment = Alignment.CenterHorizontally,
                                                verticalArrangement = Arrangement.Center,
                                            ) {
                                                Icon(Icons.Default.Add, contentDescription = null, tint = Gold, modifier = Modifier.size(buttonSize * 0.32f))
                                                Spacer(Modifier.height(4.dp))
                                                Text("AJOUTER", color = Parchment, fontSize = 9.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (sideSpacerWeight > 0f) Spacer(Modifier.weight(sideSpacerWeight))
                }
            }
        }
    }

    if (showCreateDialog) {
        AlertDialog(
            onDismissRequest = {
                showCreateDialog = false
                newSoundName = ""
            },
            title = { Text("NOUVEAU SON", color = Gold, fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = newSoundName,
                    onValueChange = { newSoundName = it },
                    label = { Text("Nom du bouton") },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(
                    enabled = newSoundName.isNotBlank(),
                    onClick = {
                        val name = newSoundName.trim()
                        showCreateDialog = false
                        newSoundName = ""
                        onCreateSound(name)
                    },
                ) { Text("Choisir un fichier", color = Gold) }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showCreateDialog = false
                        newSoundName = ""
                    },
                ) { Text("Annuler", color = Muted) }
            },
            containerColor = Panel,
        )
    }

    soundToDelete?.let { sound ->
        AlertDialog(
            onDismissRequest = { soundToDelete = null },
            title = { Text("Supprimer ce bouton ?", color = Gold, fontWeight = FontWeight.Bold) },
            text = { Text("« ${sound.name} » sera retiré de la Soundbox.", color = Parchment) },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteSound(sound)
                        soundToDelete = null
                    },
                ) { Text("Supprimer", color = Gold) }
            },
            dismissButton = {
                TextButton(onClick = { soundToDelete = null }) { Text("Annuler", color = Muted) }
            },
            containerColor = Panel,
        )
    }
}

@Composable
private fun SoundboxIcon(iconKey: String, modifier: Modifier = Modifier) {
    if (iconKey == "countdown") {
        Box(modifier = modifier, contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                drawCircle(
                    color = Gold,
                    radius = size.minDimension * 0.45f,
                    style = Stroke(width = size.minDimension * 0.07f),
                )
            }
            Text("10", color = Gold, fontSize = 20.sp, fontWeight = FontWeight.Black)
        }
    } else {
        Canvas(modifier) {
            val width = size.width
            val height = size.height
            val stroke = size.minDimension * 0.065f
            fun point(x: Float, y: Float) = Offset(width * x, height * y)
            fun line(x1: Float, y1: Float, x2: Float, y2: Float) {
                drawLine(Gold, point(x1, y1), point(x2, y2), strokeWidth = stroke, cap = StrokeCap.Round)
            }

            when (iconKey) {
                "scream" -> {
                    drawCircle(Gold, radius = width * 0.29f, center = point(0.5f, 0.53f), style = Stroke(stroke))
                    drawCircle(Gold, radius = width * 0.025f, center = point(0.40f, 0.45f))
                    drawCircle(Gold, radius = width * 0.025f, center = point(0.60f, 0.45f))
                    drawOval(
                        color = Oxblood,
                        topLeft = point(0.44f, 0.55f),
                        size = androidx.compose.ui.geometry.Size(width * 0.12f, height * 0.18f),
                    )
                    drawOval(
                        color = Gold,
                        topLeft = point(0.44f, 0.55f),
                        size = androidx.compose.ui.geometry.Size(width * 0.12f, height * 0.18f),
                        style = Stroke(stroke),
                    )
                    line(0.12f, 0.35f, 0.20f, 0.41f)
                    line(0.10f, 0.55f, 0.18f, 0.55f)
                    line(0.88f, 0.35f, 0.80f, 0.41f)
                    line(0.90f, 0.55f, 0.82f, 0.55f)
                }
                "lightning" -> {
                    val bolt = Path().apply {
                        moveTo(width * 0.57f, height * 0.04f)
                        lineTo(width * 0.23f, height * 0.55f)
                        lineTo(width * 0.46f, height * 0.55f)
                        lineTo(width * 0.37f, height * 0.96f)
                        lineTo(width * 0.78f, height * 0.39f)
                        lineTo(width * 0.54f, height * 0.39f)
                        close()
                    }
                    drawPath(bolt, Gold)
                }
                "heartbeat" -> {
                    val heart = Path().apply {
                        moveTo(width * 0.5f, height * 0.84f)
                        cubicTo(width * 0.4f, height * 0.73f, width * 0.16f, height * 0.54f, width * 0.16f, height * 0.35f)
                        cubicTo(width * 0.16f, height * 0.13f, width * 0.40f, height * 0.13f, width * 0.5f, height * 0.33f)
                        cubicTo(width * 0.60f, height * 0.13f, width * 0.84f, height * 0.13f, width * 0.84f, height * 0.35f)
                        cubicTo(width * 0.84f, height * 0.54f, width * 0.60f, height * 0.73f, width * 0.5f, height * 0.84f)
                    }
                    drawPath(heart, Gold, style = Stroke(stroke, cap = StrokeCap.Round))
                    line(0.12f, 0.53f, 0.34f, 0.53f)
                    line(0.34f, 0.53f, 0.43f, 0.39f)
                    line(0.43f, 0.39f, 0.54f, 0.67f)
                    line(0.54f, 0.67f, 0.65f, 0.48f)
                    line(0.65f, 0.48f, 0.88f, 0.48f)
                }
                "applause" -> {
                    val leftHand = Path().apply {
                        moveTo(width * 0.16f, height * 0.67f)
                        lineTo(width * 0.35f, height * 0.48f)
                        lineTo(width * 0.49f, height * 0.62f)
                        lineTo(width * 0.40f, height * 0.73f)
                        lineTo(width * 0.27f, height * 0.82f)
                        close()
                    }
                    val rightHand = Path().apply {
                        moveTo(width * 0.84f, height * 0.67f)
                        lineTo(width * 0.65f, height * 0.48f)
                        lineTo(width * 0.51f, height * 0.62f)
                        lineTo(width * 0.60f, height * 0.73f)
                        lineTo(width * 0.73f, height * 0.82f)
                        close()
                    }
                    drawPath(leftHand, Gold, style = Stroke(stroke, cap = StrokeCap.Round))
                    drawPath(rightHand, Gold, style = Stroke(stroke, cap = StrokeCap.Round))
                    line(0.31f, 0.50f, 0.23f, 0.39f)
                    line(0.69f, 0.50f, 0.77f, 0.39f)
                    line(0.50f, 0.13f, 0.50f, 0.25f)
                    line(0.35f, 0.19f, 0.40f, 0.28f)
                    line(0.65f, 0.19f, 0.60f, 0.28f)
                }
                "demon_laugh" -> {
                    val horns = Path().apply {
                        moveTo(width * 0.30f, height * 0.38f)
                        lineTo(width * 0.16f, height * 0.12f)
                        lineTo(width * 0.43f, height * 0.25f)
                        moveTo(width * 0.70f, height * 0.38f)
                        lineTo(width * 0.84f, height * 0.12f)
                        lineTo(width * 0.57f, height * 0.25f)
                    }
                    drawPath(horns, Gold, style = Stroke(stroke, cap = StrokeCap.Round))
                    drawCircle(Gold, radius = width * 0.29f, center = point(0.5f, 0.57f), style = Stroke(stroke))
                    line(0.34f, 0.49f, 0.44f, 0.52f)
                    line(0.66f, 0.49f, 0.56f, 0.52f)
                    val grin = Path().apply {
                        moveTo(width * 0.32f, height * 0.62f)
                        cubicTo(width * 0.39f, height * 0.84f, width * 0.61f, height * 0.84f, width * 0.68f, height * 0.62f)
                        lineTo(width * 0.32f, height * 0.62f)
                    }
                    drawPath(grin, Oxblood)
                    drawPath(grin, Gold, style = Stroke(stroke, cap = StrokeCap.Round))
                    line(0.41f, 0.68f, 0.41f, 0.73f)
                    line(0.50f, 0.69f, 0.50f, 0.75f)
                    line(0.59f, 0.68f, 0.59f, 0.73f)
                }
                "toot" -> {
                    val horn = Path().apply {
                        moveTo(width * 0.16f, height * 0.40f)
                        lineTo(width * 0.69f, height * 0.25f)
                        lineTo(width * 0.69f, height * 0.75f)
                        lineTo(width * 0.16f, height * 0.60f)
                        close()
                    }
                    drawPath(horn, Gold, style = Stroke(stroke, cap = StrokeCap.Round))
                    line(0.28f, 0.43f, 0.28f, 0.57f)
                    line(0.73f, 0.36f, 0.82f, 0.31f)
                    line(0.75f, 0.50f, 0.88f, 0.50f)
                    line(0.73f, 0.64f, 0.82f, 0.69f)
                }
                "drum_roll" -> {
                    line(0.23f, 0.22f, 0.58f, 0.54f)
                    line(0.77f, 0.22f, 0.42f, 0.54f)
                    drawOval(
                        color = Gold,
                        topLeft = point(0.24f, 0.48f),
                        size = androidx.compose.ui.geometry.Size(width * 0.52f, height * 0.34f),
                        style = Stroke(stroke),
                    )
                    line(0.26f, 0.62f, 0.74f, 0.62f)
                    line(0.18f, 0.39f, 0.10f, 0.34f)
                    line(0.82f, 0.39f, 0.90f, 0.34f)
                }
                else -> {
                    drawCircle(Gold, radius = width * 0.30f, center = point(0.5f, 0.5f), style = Stroke(stroke))
                    line(0.25f, 0.5f, 0.75f, 0.5f)
                    line(0.5f, 0.25f, 0.5f, 0.75f)
                }
            }
        }
    }
}

@Composable
private fun LiquidFilledIcon(
    icon: ImageVector,
    volume: Float,
    size: androidx.compose.ui.unit.Dp,
    baseTint: Color,
    fillTint: Color,
) {
    val level = volume.coerceIn(0f, 1f)
    Icon(
        imageVector = icon,
        contentDescription = null,
        tint = baseTint,
        modifier = Modifier
            .size(size)
            .drawWithContent {
                drawContext.canvas.saveLayer(Rect(Offset.Zero, this.size), Paint())
                drawContent()
                if (level > 0f) {
                    val surfaceY = this.size.height * (1f - level)
                    val waveAmplitude = this.size.height * 0.025f
                    val waveLength = this.size.width * 0.72f
                    val wave = Path().apply {
                        moveTo(0f, this@drawWithContent.size.height)
                        lineTo(0f, surfaceY)
                        var x = 0f
                        while (x <= this@drawWithContent.size.width) {
                            val y = surfaceY +
                                sin((x / waveLength) * (2f * Math.PI)).toFloat() * waveAmplitude
                            lineTo(x, y)
                            x += 2f
                        }
                        lineTo(this@drawWithContent.size.width, this@drawWithContent.size.height)
                        close()
                    }
                    drawPath(wave, fillTint, blendMode = BlendMode.SrcIn)
                }
                drawContext.canvas.restore()
            },
    )
}

@Composable
private fun MomentControl(
    moment: SoundMoment,
    configured: Boolean,
    volume: Float,
    controlSize: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier,
    volumeControlEnabled: Boolean = true,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onVolumeChange: (Float) -> Unit,
    onVolumeChangeFinished: () -> Unit,
) {
    val iconSize = ((controlSize - 24.dp).coerceAtLeast(64.dp)) * 0.62f
    Box(
        modifier = modifier
            .size(controlSize)
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
                onLongClick = onLongClick,
                onClickLabel = "Lire ${moment.label.lowercase()}",
                onLongClickLabel = "Ouvrir le gestionnaire audio",
            )
            .then(
                if (volumeControlEnabled) {
                    Modifier.pointerInput(controlSize) {
                        detectVerticalDragGestures(
                            onDragStart = { position ->
                                onVolumeChange((1f - position.y / size.height).coerceIn(0f, 1f))
                            },
                            onDragEnd = onVolumeChangeFinished,
                            onDragCancel = onVolumeChangeFinished,
                            onVerticalDrag = { change, _ ->
                                change.consume()
                                onVolumeChange((1f - change.position.y / size.height).coerceIn(0f, 1f))
                            },
                        )
                    }
                } else {
                    Modifier
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        LiquidFilledIcon(
            icon = moment.icon,
            volume = volume,
            size = iconSize,
            baseTint = if (configured) Parchment else Muted,
            fillTint = Gold,
        )
    }
}

@Composable
private fun AudioLibraryScreen(
    files: Map<String, List<String>>,
    countdownSoundPath: String?,
    themeAmbiences: Map<String, Map<String, List<String>>>,
    selectedThemeId: String,
    directory: String,
    onBack: () -> Unit,
    onImport: (String) -> Unit,
    onSelectTheme: (String) -> Unit,
    onImportAmbience: (String, String) -> Unit,
    onRemoveAmbience: (String, String, String) -> Unit,
    onRemove: (String, String) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Retour", tint = Gold) }
            Column {
                Text("RÉPERTOIRE AUDIO", color = Gold, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
                Text("Sons de partie", color = Parchment, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            }
        }
        Text("Les fichiers sélectionnés sont copiés ici :", color = Muted, style = MaterialTheme.typography.bodySmall)
        Text(directory, color = Gold.copy(alpha = 0.8f), style = MaterialTheme.typography.labelSmall)

        AudioFileRow(
            label = "SOIR · CHRONOMÈTRE · 10 SECONDES",
            paths = listOfNotNull(countdownSoundPath),
            onChoose = { onImport(COUNTDOWN_SOUND_KEY) },
            onRemove = { path -> onRemove(COUNTDOWN_SOUND_KEY, path) },
        )

        Text("AMBIANCES DU THÈME", color = Gold, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SoundThemes.all.forEach { theme ->
                val selected = theme.id == selectedThemeId
                TextButton(
                    onClick = { onSelectTheme(theme.id) },
                    colors = ButtonDefaults.textButtonColors(contentColor = if (selected) Gold else Muted),
                ) {
                    Text(theme.displayName, fontFamily = theme.titleFont, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
                }
            }
        }

        listOf(SoundMoment.DAY, SoundMoment.NIGHT).forEach { moment ->
            Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(moment.icon, contentDescription = null, tint = Gold)
                        Spacer(Modifier.width(10.dp))
                        Text(moment.label.lowercase().replaceFirstChar(Char::uppercase), color = Parchment, fontWeight = FontWeight.Bold)
                    }
                    if (moment == SoundMoment.DAY) {
                        AudioFileRow(
                            label = "RÉVEIL · court · commun",
                            paths = files[DAY_WAKE_KEY].orEmpty(),
                            onChoose = { onImport(DAY_WAKE_KEY) },
                            onRemove = { path -> onRemove(DAY_WAKE_KEY, path) },
                        )
                        AudioFileRow(
                            label = "AMBIANCE · longue · ${SoundThemes.require(selectedThemeId).displayName}",
                            paths = themeAmbiences[selectedThemeId]?.get(SoundMoment.DAY.key).orEmpty(),
                            onChoose = { onImportAmbience(selectedThemeId, SoundMoment.DAY.key) },
                            onRemove = { path -> onRemoveAmbience(selectedThemeId, SoundMoment.DAY.key, path) },
                        )
                        AudioFileRow(
                            label = "RASSEMBLEMENT · court · commun",
                            paths = files[DAY_GATHERING_KEY].orEmpty(),
                            onChoose = { onImport(DAY_GATHERING_KEY) },
                            onRemove = { path -> onRemove(DAY_GATHERING_KEY, path) },
                        )
                    } else {
                        AudioFileRow(
                            label = "COUCHER · court · commun",
                            paths = files[NIGHT_TRANSITION_KEY].orEmpty(),
                            onChoose = { onImport(NIGHT_TRANSITION_KEY) },
                            onRemove = { path -> onRemove(NIGHT_TRANSITION_KEY, path) },
                        )
                        AudioFileRow(
                            label = "AMBIANCE · longue · ${SoundThemes.require(selectedThemeId).displayName}",
                            paths = themeAmbiences[selectedThemeId]?.get(SoundMoment.NIGHT.key).orEmpty(),
                            onChoose = { onImportAmbience(selectedThemeId, SoundMoment.NIGHT.key) },
                            onRemove = { path -> onRemoveAmbience(selectedThemeId, SoundMoment.NIGHT.key, path) },
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
    }
}

@Composable
private fun AudioFileRow(
    label: String,
    paths: List<String>,
    onChoose: () -> Unit,
    onRemove: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                label,
                modifier = Modifier.weight(1f),
                color = Muted,
                style = MaterialTheme.typography.labelSmall,
                letterSpacing = 0.6.sp,
            )
            TextButton(onClick = onChoose) {
                Icon(Icons.Default.Add, contentDescription = null, tint = Gold)
                Spacer(Modifier.width(6.dp))
                Text("Ajouter", color = Gold)
            }
        }
        if (paths.isEmpty()) {
            Text("Aucun fichier associé", color = Muted, style = MaterialTheme.typography.bodySmall)
        } else {
            paths.forEach { path ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        File(path).name,
                        modifier = Modifier.weight(1f),
                        color = Parchment,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                    )
                    IconButton(onClick = { onRemove(path) }) {
                        Icon(Icons.Default.DeleteOutline, contentDescription = "Retirer ce fichier", tint = Muted)
                    }
                }
            }
        }
    }
}

private fun copyIntoLibrary(resolver: ContentResolver, filesDir: File, uri: Uri): String {
    val displayName = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) cursor.getString(0) else null
    }.orEmpty()
    val extension = displayName.substringAfterLast('.', "audio").takeIf { it.length in 2..6 } ?: "audio"
    val directory = File(filesDir, "audio-library").apply { mkdirs() }
    val destination = File(directory, "${UUID.randomUUID()}.$extension")
    resolver.openInputStream(uri)?.use { input ->
        destination.outputStream().use { output -> input.copyTo(output) }
    } ?: error("Le fichier audio n’a pas pu être lu")
    return destination.absolutePath
}
