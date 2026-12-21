package fr.botcsoundmaster

import android.content.ComponentName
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
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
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

private fun transitionKey(moment: SoundMoment) = "${moment.key}_transition"
private fun ambienceKey(moment: SoundMoment) = "${moment.key}_ambience"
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

    BackHandler(enabled = showSoundbox) {
        showSoundbox = false
    }
    var activeMoment by remember { mutableStateOf<SoundMoment?>(null) }
    var isPlaying by remember { mutableStateOf(value = false) }
    var timerDeadlineElapsed by remember { mutableStateOf<Long?>(null) }
    var timerRemainingMillis by remember { mutableStateOf<Long?>(null) }

    LaunchedEffect(timerDeadlineElapsed) {
        val deadline = timerDeadlineElapsed ?: return@LaunchedEffect
        while (true) {
            val remaining = (deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
            timerRemainingMillis = remaining
            if (remaining == 0L) {
                timerDeadlineElapsed = null
                break
            }
            delay(250.milliseconds)
        }
    }

    var isAmbienceActive by remember { mutableStateOf(value = false) }
    var isTransitionActive by remember { mutableStateOf(value = false) }
    var momentVolumes by remember {
        mutableStateOf(SoundMoment.entries.associate { it.key to library.volumeFor(it.key) })
    }
    LaunchedEffect(library.volumes) {
        momentVolumes = SoundMoment.entries.associate { it.key to library.volumeFor(it.key) }
    }
    var nextAmbience by remember { mutableStateOf<Pair<SoundMoment, String>?>(null) }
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
        importKey = null
        pendingSoundboxName = null
        if (uri != null) {
            scope.launch {
                val path = runCatching {
                    withContext(Dispatchers.IO) {
                        copyIntoLibrary(context.contentResolver, context.filesDir, uri)
                    }
                }.getOrElse {
                    return@launch
                }
                if (key == COUNTDOWN_SOUND_KEY) {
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
        pendingSoundboxName = null
        importKey = key
        importAudio.launch(arrayOf("audio/*"))
    }

    fun requestSoundboxImport(name: String) {
        importKey = null
        pendingSoundboxName = name
        importAudio.launch(arrayOf("audio/*"))
    }

    fun playMoment(moment: SoundMoment) {
        if (activeMoment == moment && (player.isPlaying || awaitingAmbienceReady)) return

        val transition = library.files[transitionKey(moment)].orEmpty().randomOrNull()
        val ambience = library.files[ambienceKey(moment)].orEmpty().randomOrNull()
        if (transition == null || ambience == null) return

        activeMoment = moment
        nextAmbience = null
        awaitingAmbienceReady = false
        isAmbienceActive = false
        isTransitionActive = false

        fun beginTransition() {
            player.stop()
            player.repeatMode = Player.REPEAT_MODE_OFF
            isTransitionActive = true
            player.volume = 1f
            nextAmbience = moment to ambience
            player.setMediaItem(mediaItem(transition, "Transition · ${moment.label}"))
            player.prepare()
            player.play()
        }
        if (player.isPlaying) {
            fadeTo(0f, onFinished = ::beginTransition)
        } else {
            beginTransition()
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
                    directory = File(context.filesDir, "audio-library").absolutePath,
                    onBack = { showLibrary = false },
                    onImport = ::requestImport,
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
                    volumes = momentVolumes,
                    activeMoment = activeMoment,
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
private fun HomeScreen(
    files: Map<String, List<String>>,
    volumes: Map<String, Float>,
    activeMoment: SoundMoment?,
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
            .coerceAtMost(((maxHeight - verticalMargin - 46.dp - ringCenter) * 2f).coerceAtLeast(0.dp))
        val ringTop = (ringCenter - ringSize / 2f).coerceAtLeast(verticalMargin)
        val titleBottom = verticalMargin + 44.dp
        val timerTop = (((titleBottom + ringTop) * 0.5f) - 30.dp)
            .coerceAtLeast(titleBottom + 6.dp)

        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .offset(y = verticalMargin),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                "BOTC",
                color = Gold,
                fontSize = 12.sp,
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
        }

        Text(
            text = timerDisplay ?: "--:--",
            modifier = Modifier
                .align(Alignment.TopCenter)
                .offset(y = timerTop)
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .clickable(onClick = ::openTimerDialog),
            color = if (timerDisplay == null) Muted else Gold,
            fontSize = 50.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 2.sp,
            textAlign = TextAlign.Center,
            maxLines = 1,
        )

        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .offset(y = ringTop)
                .size(ringSize)
                .drawBehind {
                    drawCircle(color = Gold.copy(alpha = 0.22f), style = Stroke(width = 1.dp.toPx()))
                },
        ) {
            val controlSize = ringSize / 3f
            SoundboxHomeButton(
                controlSize = controlSize,
                modifier = Modifier.align(Alignment.TopCenter),
                onClick = onOpenSoundbox,
            )
            SoundMoment.entries.forEach { moment ->
                val ready = files.containsKey(transitionKey(moment)) && files.containsKey(ambienceKey(moment))
                val selected = activeMoment == moment
                val position = when (moment) {
                    SoundMoment.DAY -> Modifier.align(Alignment.CenterEnd)
                    SoundMoment.EVENING -> Modifier.align(Alignment.BottomCenter)
                    SoundMoment.NIGHT -> Modifier.align(Alignment.CenterStart)
                }
                MomentControl(
                    moment = moment,
                    configured = ready,
                    selected = selected,
                    playing = selected && isPlaying,
                    volume = volumes[moment.key] ?: DEFAULT_MUSIC_VOLUME,
                    controlSize = controlSize,
                    modifier = position,
                    onClick = { onMomentClick(moment) },
                    onLongClick = onMomentLongPress,
                    onVolumeChange = { onVolumeChange(moment, it) },
                    onVolumeChangeFinished = { onVolumeChangeFinished(moment) },
                )
            }
            IconButton(
                onClick = onTogglePlayback,
                modifier = Modifier.align(Alignment.Center).size(52.dp),
            ) {
                Icon(
                    imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = if (isPlaying) "Mettre en pause" else "Reprendre la lecture",
                    tint = Gold,
                    modifier = Modifier.size(30.dp),
                )
            }
        }

        IconButton(
            onClick = onCountdownClick,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .offset(y = ringTop + ringSize + 2.dp)
                .size(44.dp),
        ) {
            StopwatchGlyph(Modifier.size(24.dp))
        }
    }

    if (showTimerDialog) {
        val listState = rememberLazyListState(initialFirstVisibleItemIndex = selectedTimerMinutes - 1)
        Dialog(onDismissRequest = { showTimerDialog = false }) {
            Surface(
                color = Panel,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth(0.72f),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text("MINUTEUR", color = Gold, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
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
                                fontSize = 20.sp,
                                fontWeight = if (minutes == selectedTimerMinutes) FontWeight.Bold else FontWeight.Normal,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                    TextButton(onClick = {
                        onStartTimer(selectedTimerMinutes.toLong())
                        showTimerDialog = false
                    }) {
                        Text("Démarrer", color = Gold, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun StopwatchGlyph(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val stroke = size.minDimension * 0.075f
        val center = Offset(size.width * 0.5f, size.height * 0.57f)
        drawCircle(
            color = Gold,
            radius = size.minDimension * 0.34f,
            center = center,
            style = Stroke(width = stroke),
        )
        drawLine(
            color = Gold,
            start = Offset(size.width * 0.5f, size.height * 0.23f),
            end = Offset(size.width * 0.5f, size.height * 0.09f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = Gold,
            start = Offset(size.width * 0.39f, size.height * 0.09f),
            end = Offset(size.width * 0.61f, size.height * 0.09f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = Gold,
            start = center,
            end = Offset(size.width * 0.5f, size.height * 0.34f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = Gold,
            start = center,
            end = Offset(size.width * 0.68f, size.height * 0.64f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}

@Composable
private fun SoundboxHomeButton(
    controlSize: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val buttonSize = (controlSize - 24.dp).coerceAtLeast(64.dp)
    Box(modifier = modifier.size(controlSize), contentAlignment = Alignment.Center) {
        Card(
            onClick = onClick,
            modifier = Modifier.size(buttonSize),
            shape = CircleShape,
            colors = CardDefaults.cardColors(containerColor = Panel),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        ) {
            Column(
                modifier = Modifier.fillMaxSize().padding(buttonSize * 0.08f),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(Icons.Default.GraphicEq, contentDescription = null, tint = Gold, modifier = Modifier.size(buttonSize * 0.31f))
                Spacer(Modifier.height(3.dp))
                Text("SOUNDBOX", color = Parchment, fontSize = 8.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.2.sp, textAlign = TextAlign.Center, maxLines = 1)
            }
        }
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
private fun MomentControl(
    moment: SoundMoment,
    configured: Boolean,
    selected: Boolean,
    playing: Boolean,
    volume: Float,
    controlSize: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onVolumeChange: (Float) -> Unit,
    onVolumeChangeFinished: () -> Unit,
) {
    val background = when {
        selected && playing -> Gold
        selected -> Oxblood
        else -> Panel
    }
    val foreground = if (selected && playing) Ink else if (configured) Parchment else Muted
    val buttonSize = (controlSize - 24.dp).coerceAtLeast(64.dp)
    Box(
        modifier = modifier.size(controlSize),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(buttonSize)
                .clip(CircleShape)
                .background(background)
                .combinedClickable(
                    onClick = onClick,
                    onLongClick = onLongClick,
                    onLongClickLabel = "Ouvrir le gestionnaire audio",
                )
                .pointerInput(buttonSize) {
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
                },
        ) {
            Canvas(Modifier.matchParentSize().clip(CircleShape)) {
                val level = volume.coerceIn(0f, 1f)
                val surfaceY = size.height * (1f - level)
                val waveAmplitude = size.height * 0.018f
                val waveLength = size.width * 0.72f
                val wave = Path().apply {
                    moveTo(0f, size.height)
                    lineTo(0f, surfaceY)
                    var x = 0f
                    while (x <= size.width) {
                        val y = surfaceY + sin((x / waveLength) * (2f * Math.PI)).toFloat() * waveAmplitude
                        lineTo(x, y)
                        x += 3f
                    }
                    lineTo(size.width, size.height)
                    close()
                }
                drawPath(
                    path = wave,
                    color = if (selected && playing) Parchment.copy(alpha = 0.68f) else Gold.copy(alpha = 0.78f),
                )
            }
            Column(
                modifier = Modifier.fillMaxSize().padding(buttonSize * 0.08f),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(moment.icon, contentDescription = null, tint = if (configured && !selected) Gold else foreground, modifier = Modifier.size(buttonSize * 0.31f))
                Spacer(Modifier.height(3.dp))
                Text(moment.label, color = foreground, fontSize = 8.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.2.sp, textAlign = TextAlign.Center, maxLines = 1)
            }
        }
    }
}

@Composable
private fun AudioLibraryScreen(
    files: Map<String, List<String>>,
    countdownSoundPath: String?,
    directory: String,
    onBack: () -> Unit,
    onImport: (String) -> Unit,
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
            label = "DÉCOMPTE · 10 SECONDES",
            paths = listOfNotNull(countdownSoundPath),
            onChoose = { onImport(COUNTDOWN_SOUND_KEY) },
            onRemove = { path -> onRemove(COUNTDOWN_SOUND_KEY, path) },
        )

        SoundMoment.entries.forEach { moment ->
            Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(moment.icon, contentDescription = null, tint = Gold)
                        Spacer(Modifier.width(10.dp))
                        Text(moment.label.lowercase().replaceFirstChar(Char::uppercase), color = Parchment, fontWeight = FontWeight.Bold)
                    }
                    AudioFileRow(
                        label = "TRANSITIONS · courtes",
                        paths = files[transitionKey(moment)].orEmpty(),
                        onChoose = { onImport(transitionKey(moment)) },
                        onRemove = { path -> onRemove(transitionKey(moment), path) },
                    )
                    HorizontalDivider(color = Muted.copy(alpha = 0.16f))
                    AudioFileRow(
                        label = "AMBIANCES · longues",
                        paths = files[ambienceKey(moment)].orEmpty(),
                        onChoose = { onImport(ambienceKey(moment)) },
                        onRemove = { path -> onRemove(ambienceKey(moment), path) },
                    )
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
