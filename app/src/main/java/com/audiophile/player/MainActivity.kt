package com.audiophile.player

import android.Manifest
import android.content.pm.PackageManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.audiophile.player.audio.decoder.PcmStreamPlayer
import com.audiophile.player.audio.decoder.StreamTelemetry
import com.audiophile.player.audio.usb.DacInfo
import com.audiophile.player.audio.usb.UsbDacManager
import com.audiophile.player.library.AudioTrackItem
import com.audiophile.player.library.MusicFolder
import com.audiophile.player.library.MusicLibrary
import com.audiophile.player.service.AudioPlaybackService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val WalkmanObsidian = Color(0xFF0B0D10)
private val WalkmanChassis = Color(0xFF14181F)
private val WalkmanPanel = Color(0xFF1C222B)
private val WalkmanGold = Color(0xFFE5A93C)
private val WalkmanEmerald = Color(0xFF19D89F)
private val WalkmanMuted = Color(0xFF8C96A6)

class MainActivity : ComponentActivity() {

    private lateinit var dacManager: UsbDacManager
    private lateinit var audioManager: AudioManager
    private var deviceCallback: AudioDeviceCallback? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        dacManager = UsbDacManager(this)
        audioManager = getSystemService(AudioManager::class.java)

        setContent {
            AudiophileApp(
                dacManager = dacManager,
                audioManager = audioManager,
                registerCallback = { cb ->
                    deviceCallback = cb
                    audioManager.registerAudioDeviceCallback(cb, null)
                }
            )
        }
    }

    override fun onDestroy() {
        deviceCallback?.let { audioManager.unregisterAudioDeviceCallback(it) }
        super.onDestroy()
    }
}

@Composable
private fun AudiophileApp(
    dacManager: UsbDacManager,
    audioManager: AudioManager,
    registerCallback: (AudioDeviceCallback) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var dacs by remember { mutableStateOf(dacManager.scan()) }
    var selectedDacId by remember { mutableStateOf(dacs.firstOrNull()?.id) }

    var folders by remember { mutableStateOf<List<MusicFolder>>(emptyList()) }
    var selectedFolder by remember { mutableStateOf<MusicFolder?>(null) }
    var isScanningLibrary by remember { mutableStateOf(false) }

    var currentQueue by remember { mutableStateOf<List<AudioTrackItem>>(emptyList()) }
    var currentIndex by remember { mutableIntStateOf(-1) }
    var isPlaying by remember { mutableStateOf(false) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var peakLevel by remember { mutableFloatStateOf(0f) }
    var telemetry by remember { mutableStateOf(StreamTelemetry()) }

    val activeDac = remember(dacs, selectedDacId) {
        dacs.firstOrNull { it.id == selectedDacId } ?: dacs.firstOrNull()
    }

    val currentTrack = remember(currentQueue, currentIndex) {
        currentQueue.getOrNull(currentIndex)
    }

    lateinit var player: PcmStreamPlayer

    fun playTrackAt(queue: List<AudioTrackItem>, index: Int) {
        val track = queue.getOrNull(index) ?: return
        currentQueue = queue
        currentIndex = index
        positionMs = 0L
        durationMs = track.durationMs
        player.playUri(track.uri, activeDac?.deviceInfo)
        AudioPlaybackService.updateNotification(
            context = context,
            title = track.title,
            subtitle = "${track.artist} • ${activeDac?.name ?: "Phone Output"}",
            isPlaying = true
        )
    }

    player = remember {
        PcmStreamPlayer(
            context = context,
            onProgress = { pos, dur, peak ->
                positionMs = pos
                if (dur > 0) durationMs = dur
                peakLevel = peak
            },
            onTelemetry = { info ->
                telemetry = info
            },
            onStateChanged = { playing ->
                isPlaying = playing
                val tr = currentQueue.getOrNull(currentIndex)
                if (tr != null) {
                    AudioPlaybackService.updateNotification(
                        context = context,
                        title = tr.title,
                        subtitle = "${tr.artist} • ${telemetry.outputSampleRate / 1000.0}kHz/${telemetry.outputBitDepth}bit",
                        isPlaying = playing
                    )
                }
            },
            onCompleted = {
                val nextIdx = currentIndex + 1
                if (nextIdx < currentQueue.size) {
                    playTrackAt(currentQueue, nextIdx)
                } else {
                    isPlaying = false
                    peakLevel = 0f
                }
            }
        )
    }

    DisposableEffect(Unit) {
        onDispose {
            player.stop()
            AudioPlaybackService.stopService(context)
        }
    }

    LaunchedEffect(activeDac) {
        player.setOutputDevice(activeDac?.deviceInfo)
    }

    fun loadMusicLibrary() {
        scope.launch {
            isScanningLibrary = true
            val scanned = withContext(Dispatchers.IO) {
                MusicLibrary.scanLibrary(context)
            }
            folders = scanned
            isScanningLibrary = false
        }
    }

    val requiredPermissions = remember {
        buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.READ_MEDIA_AUDIO)
                add(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                add(Manifest.permission.READ_EXTERNAL_STORAGE)
            }
        }.toTypedArray()
    }

    var hasAudioPermission by remember {
        val readPerm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, readPerm) == PackageManager.PERMISSION_GRANTED
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        val readPerm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
        hasAudioPermission = result[readPerm] == true
        if (hasAudioPermission) {
            loadMusicLibrary()
        }
    }

    LaunchedEffect(Unit) {
        registerCallback(object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
                val updated = dacManager.scan()
                dacs = updated
                if (selectedDacId == null || updated.none { it.id == selectedDacId }) {
                    selectedDacId = updated.firstOrNull()?.id
                }
            }

            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
                val updated = dacManager.scan()
                dacs = updated
                if (updated.none { it.id == selectedDacId }) {
                    selectedDacId = updated.firstOrNull()?.id
                }
            }
        })

        if (hasAudioPermission) {
            loadMusicLibrary()
        } else {
            permissionLauncher.launch(requiredPermissions)
        }
    }

    BackHandler(enabled = selectedFolder != null) {
        selectedFolder = null
    }

    MaterialTheme(
        colorScheme = darkColorScheme(
            background = WalkmanObsidian,
            surface = WalkmanChassis,
            primary = WalkmanGold,
            secondary = WalkmanEmerald
        )
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = WalkmanObsidian
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                // Header Bar
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text(
                            text = "AUDIOPHILE",
                            color = WalkmanGold,
                            fontWeight = FontWeight.Bold,
                            fontSize = 20.sp,
                            letterSpacing = 2.sp,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = "DIRECT USB DAC AUDIO ENGINE",
                            color = WalkmanMuted,
                            fontSize = 11.sp,
                            letterSpacing = 1.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalIconButton(
                            onClick = {
                                dacs = dacManager.scan()
                                if (selectedDacId == null) selectedDacId = dacs.firstOrNull()?.id
                            },
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = WalkmanPanel,
                                contentColor = WalkmanEmerald
                            )
                        ) {
                            Icon(Icons.Rounded.Usb, contentDescription = "Scan USB DAC")
                        }

                        FilledTonalIconButton(
                            onClick = {
                                if (hasAudioPermission) loadMusicLibrary()
                                else permissionLauncher.launch(requiredPermissions)
                            },
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = WalkmanPanel,
                                contentColor = WalkmanGold
                            )
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "Rescan Library")
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))

                // USB DAC Hardware Telemetry Card
                DacStatusBanner(
                    dacs = dacs,
                    activeDac = activeDac,
                    telemetry = telemetry,
                    onSelectDac = { selectedDacId = it.id }
                )

                Spacer(Modifier.height(12.dp))

                // Library Section (Folders -> Tracks)
                Box(modifier = Modifier.weight(1f)) {
                    if (!hasAudioPermission) {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = WalkmanChassis),
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Column(
                                modifier = Modifier.padding(20.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    "Izin Akses Audio Diperlukan",
                                    color = Color.White,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    "Berikan izin membaca file audio (FLAC, WAV, MP3) agar pemutar dapat memindai folder musik Anda.",
                                    color = WalkmanMuted,
                                    fontSize = 13.sp
                                )
                                Spacer(Modifier.height(14.dp))
                                Button(
                                    onClick = { permissionLauncher.launch(requiredPermissions) },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = WalkmanGold,
                                        contentColor = WalkmanObsidian
                                    )
                                ) {
                                    Text("IZINKAN AKSES AUDIO", fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    } else if (isScanningLibrary) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = WalkmanGold)
                        }
                    } else if (folders.isEmpty()) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                                "Tidak ada file audio ditemukan di penyimpanan.",
                                color = WalkmanMuted,
                                fontSize = 13.sp
                            )
                        }
                    } else if (selectedFolder == null) {
                        Column {
                            Text(
                                "MUSIC FOLDERS (${folders.size - 1})",
                                color = WalkmanGold,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.2.sp,
                                fontFamily = FontFamily.Monospace
                            )
                            Spacer(Modifier.height(8.dp))
                            LazyColumn(
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                contentPadding = PaddingValues(bottom = 8.dp)
                            ) {
                                items(folders, key = { it.path }) { folder ->
                                    FolderRow(
                                        folder = folder,
                                        onClick = { selectedFolder = folder }
                                    )
                                }
                            }
                        }
                    } else {
                        val activeFolder = selectedFolder!!
                        Column {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { selectedFolder = null }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Rounded.ArrowBack,
                                    contentDescription = "Back",
                                    tint = WalkmanGold,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "${activeFolder.name} (${activeFolder.tracks.size})",
                                    color = WalkmanGold,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            LazyColumn(
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                contentPadding = PaddingValues(bottom = 8.dp)
                            ) {
                                items(
                                    items = activeFolder.tracks,
                                    key = { it.id }
                                ) { track ->
                                    val isCurrent = track.id == currentTrack?.id
                                    TrackRow(
                                        track = track,
                                        isCurrent = isCurrent,
                                        isPlaying = isCurrent && isPlaying,
                                        onClick = {
                                            val idx = activeFolder.tracks.indexOf(track)
                                            playTrackAt(activeFolder.tracks, idx)
                                        }
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))

                // Now Playing Deck
                NowPlayingConsole(
                    track = currentTrack,
                    isPlaying = isPlaying,
                    positionMs = positionMs,
                    durationMs = durationMs,
                    peakLevel = peakLevel,
                    telemetry = telemetry,
                    onSeek = { player.seekTo(it) },
                    onPrev = {
                        if (currentQueue.isNotEmpty()) {
                            val prev = if (currentIndex - 1 < 0) currentQueue.lastIndex else currentIndex - 1
                            playTrackAt(currentQueue, prev)
                        }
                    },
                    onPlayPause = {
                        if (currentTrack != null) {
                            player.togglePlayPause()
                        } else {
                            val defaultQueue = folders.firstOrNull()?.tracks.orEmpty()
                            if (defaultQueue.isNotEmpty()) playTrackAt(defaultQueue, 0)
                        }
                    },
                    onNext = {
                        if (currentQueue.isNotEmpty()) {
                            val next = (currentIndex + 1) % currentQueue.size
                            playTrackAt(currentQueue, next)
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun DacStatusBanner(
    dacs: List<DacInfo>,
    activeDac: DacInfo?,
    telemetry: StreamTelemetry,
    onSelectDac: (DacInfo) -> Unit
) {
    val badgeColor = when {
        telemetry.isBitPerfect -> WalkmanEmerald
        activeDac != null -> WalkmanGold
        else -> WalkmanMuted
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = WalkmanChassis),
        border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.45f))
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(badgeColor)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (activeDac != null) activeDac.name else "INTERNAL AUDIO OUTPUT",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = badgeColor.copy(alpha = 0.16f)
                ) {
                    Text(
                        text = when {
                            telemetry.isBitPerfect -> "BIT-PERFECT"
                            activeDac != null -> "USB DIRECT"
                            else -> "INTERNAL"
                        },
                        color = badgeColor,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            Spacer(Modifier.height(6.dp))

            if (activeDac != null) {
                Text(
                    text = "HW: ${activeDac.formattedEncodings()} • Rates: ${activeDac.formattedRates()}",
                    color = WalkmanMuted,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
            } else {
                Text(
                    text = "Colokkan USB DAC / Dongle untuk rute audio eksklusif",
                    color = WalkmanMuted,
                    fontSize = 11.sp
                )
            }

            if (dacs.size > 1) {
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    dacs.forEach { dac ->
                        FilterChip(
                            selected = dac.id == activeDac?.id,
                            onClick = { onSelectDac(dac) },
                            label = { Text(dac.name, fontSize = 11.sp) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FolderRow(
    folder: MusicFolder,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = WalkmanChassis
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = if (folder.path == "ALL") Icons.Rounded.LibraryMusic else Icons.Rounded.Folder,
                contentDescription = null,
                tint = if (folder.path == "ALL") WalkmanEmerald else WalkmanGold,
                modifier = Modifier.size(24.dp)
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = folder.name,
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${folder.tracks.size} tracks",
                    color = WalkmanMuted,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = WalkmanMuted
            )
        }
    }
}

@Composable
private fun TrackRow(
    track: AudioTrackItem,
    isCurrent: Boolean,
    isPlaying: Boolean,
    onClick: () -> Unit
) {
    val highlight = if (isCurrent) WalkmanGold else Color.White
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = if (isCurrent) WalkmanPanel else WalkmanChassis,
        border = if (isCurrent) BorderStroke(1.dp, WalkmanGold.copy(alpha = 0.5f)) else null
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(WalkmanObsidian),
                contentAlignment = Alignment.Center
            ) {
                if (isPlaying) {
                    Icon(
                        Icons.Rounded.GraphicEq,
                        contentDescription = null,
                        tint = WalkmanEmerald,
                        modifier = Modifier.size(20.dp)
                    )
                } else {
                    Text(
                        text = track.extension.take(4),
                        color = if (track.extension == "FLAC" || track.extension == "WAV") WalkmanEmerald else WalkmanMuted,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }

            Spacer(Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = track.title,
                    color = highlight,
                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${track.artist} • ${formatTime(track.durationMs)}",
                    color = WalkmanMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun NowPlayingConsole(
    track: AudioTrackItem?,
    isPlaying: Boolean,
    positionMs: Long,
    durationMs: Long,
    peakLevel: Float,
    telemetry: StreamTelemetry,
    onSeek: (Long) -> Unit,
    onPrev: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit
) {
    val animatedPeak by animateFloatAsState(
        targetValue = if (isPlaying) peakLevel else 0f,
        animationSpec = tween(durationMillis = 90),
        label = "vuMeter"
    )

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = WalkmanChassis),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f))
    ) {
        Column(
            modifier = Modifier
                .background(
                    Brush.verticalGradient(
                        listOf(WalkmanPanel, WalkmanChassis)
                    )
                )
                .padding(16.dp)
        ) {
            // Signal Chain Readout
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val srcHz = String.format("%.1f", telemetry.sourceSampleRate / 1000.0)
                val outHz = String.format("%.1f", telemetry.outputSampleRate / 1000.0)
                Text(
                    text = "SRC ${srcHz}kHz/${telemetry.sourceBitDepth}b → DAC ${outHz}kHz/${telemetry.outputBitDepth}b",
                    color = WalkmanEmerald,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    text = "${telemetry.sourceBitrateKbps} kbps",
                    color = WalkmanGold,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
            }

            Spacer(Modifier.height(6.dp))

            // Real-time Signal Level Bar
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .clip(CircleShape)
                    .background(WalkmanObsidian)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(animatedPeak)
                        .fillMaxHeight()
                        .background(
                            Brush.horizontalGradient(
                                listOf(WalkmanEmerald, WalkmanGold)
                            )
                        )
                )
            }

            Spacer(Modifier.height(10.dp))

            Text(
                text = track?.title ?: "Pilih lagu untuk mulai memutar",
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = track?.let { "${it.artist} — ${it.album}" } ?: "USB DAC Ready",
                color = WalkmanMuted,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(Modifier.height(6.dp))

            val safeDuration = durationMs.coerceAtLeast(1L)
            Slider(
                value = (positionMs.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f),
                onValueChange = { fraction ->
                    onSeek((fraction * safeDuration).toLong())
                },
                colors = SliderDefaults.colors(
                    thumbColor = WalkmanGold,
                    activeTrackColor = WalkmanGold,
                    inactiveTrackColor = WalkmanObsidian
                ),
                modifier = Modifier.height(24.dp)
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = formatTime(positionMs),
                    color = WalkmanMuted,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    text = formatTime(durationMs),
                    color = WalkmanMuted,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
            }

            Spacer(Modifier.height(6.dp))

            // Transport Controls
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onPrev, modifier = Modifier.size(48.dp)) {
                    Icon(
                        Icons.Rounded.SkipPrevious,
                        contentDescription = "Previous",
                        tint = Color.White,
                        modifier = Modifier.size(30.dp)
                    )
                }

                Spacer(Modifier.width(20.dp))

                Surface(
                    onClick = onPlayPause,
                    shape = CircleShape,
                    color = WalkmanGold,
                    modifier = Modifier.size(56.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = "Play/Pause",
                            tint = WalkmanObsidian,
                            modifier = Modifier.size(32.dp)
                        )
                    }
                }

                Spacer(Modifier.width(20.dp))

                IconButton(onClick = onNext, modifier = Modifier.size(48.dp)) {
                    Icon(
                        Icons.Rounded.SkipNext,
                        contentDescription = "Next",
                        tint = Color.White,
                        modifier = Modifier.size(30.dp)
                    )
                }
            }
        }
    }
}

private fun formatTime(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val min = totalSec / 60L
    val sec = totalSec % 60L
    return String.format("%02d:%02d", min, sec)
}
