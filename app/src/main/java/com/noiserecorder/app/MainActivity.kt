package com.noiserecorder.app

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.noiserecorder.app.audio.AmbientMonitor
import com.noiserecorder.app.export.AudioExporter
import com.noiserecorder.app.model.ExportedVideoMeta
import com.noiserecorder.app.model.RecordingMeta
import com.noiserecorder.app.model.RecordingState
import com.noiserecorder.app.service.RecordingService
import com.noiserecorder.app.ui.components.HelpDiagnosticsSheet
import com.noiserecorder.app.ui.components.PermissionRationaleDialog
import com.noiserecorder.app.ui.screens.LibraryScreen
import com.noiserecorder.app.ui.screens.PlaybackScreen
import com.noiserecorder.app.ui.screens.RecordScreen
import com.noiserecorder.app.ui.screens.VideoLibraryScreen
import com.noiserecorder.app.ui.screens.VideoPlayerScreen
import com.noiserecorder.app.ui.theme.AppTheme
import com.noiserecorder.app.ui.theme.NoiseRecorderTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class AppTab {
    RECORD,
    LIBRARY,
    VIDEOS,
    PLAYBACK,
    VIDEO_PLAYER
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as NoiseRecorderApp
        setContent {
            var darkTheme by remember { mutableStateOf(app.prefs.darkThemeEnabled) }
            NoiseRecorderTheme(darkTheme = darkTheme) {
                NoiseRecorderRoot(
                    app = app,
                    darkTheme = darkTheme,
                    onDarkThemeChange = { enabled ->
                        darkTheme = enabled
                        app.prefs.darkThemeEnabled = enabled
                    }
                )
            }
        }
    }
}

@Composable
private fun NoiseRecorderRoot(
    app: NoiseRecorderApp,
    darkTheme: Boolean,
    onDarkThemeChange: (Boolean) -> Unit
) {
    val c = AppTheme.colors
    val context = LocalContext.current
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    SideEffect {
        val window = (view.context as? Activity)?.window
        if (window != null) {
            window.statusBarColor = c.background.toArgb()
            window.navigationBarColor = c.card.toArgb()
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !darkTheme
            controller.isAppearanceLightNavigationBars = !darkTheme
        }
    }

    val snapshot by app.liveSnapshot.collectAsState()
    val libraryRevision by app.libraryRevision.collectAsState()
    val videoLibraryRevision by app.videoLibraryRevision.collectAsState()
    val recoveredCount by app.recoveredCount.collectAsState()

    var currentTab by remember { mutableStateOf(AppTab.RECORD) }
    var audioSourcePref by remember { mutableStateOf(app.prefs.audioSourcePreference) }
    var calibrationOffset by remember { mutableStateOf(app.prefs.calibrationOffsetDb) }
    var curveWindowSeconds by remember { mutableStateOf(app.prefs.curveWindowSeconds) }
    var noiseReductionEnabled by remember { mutableStateOf(app.prefs.noiseReductionEnabled) }
    var recordings by remember { mutableStateOf<List<RecordingMeta>>(emptyList()) }
    var exportedVideos by remember { mutableStateOf<List<ExportedVideoMeta>>(emptyList()) }
    var selectedRecording by remember { mutableStateOf<RecordingMeta?>(null) }
    var selectedVideo by remember { mutableStateOf<ExportedVideoMeta?>(null) }
    var initialSeekMs by remember { mutableStateOf<Long?>(null) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var showPermDialog by remember { mutableStateOf(false) }
    var availableBytes by remember { mutableStateOf(app.repository.getAvailableBytes()) }
    var totalUsedBytes by remember { mutableStateOf(app.repository.getTotalRecordingsBytes()) }
    var lastHandledCompletedId by remember { mutableStateOf<String?>(null) }
    var isAppResumed by remember { mutableStateOf(true) }

    val requiredPermissions = remember {
        buildList {
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.toTypedArray()
    }

    fun checkMicGranted(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    var hasMicPermission by remember { mutableStateOf(checkMicGranted()) }

    fun missingAnyRequiredPermission(): Boolean {
        return requiredPermissions.any { perm ->
            ContextCompat.checkSelfPermission(context, perm) != PackageManager.PERMISSION_GRANTED
        }
    }

    // Foreground-only ambient sound monitor (no file writes, releases mic before recording/background)
    val ambientMonitor = remember {
        AmbientMonitor(
            captureEngine = app.captureEngine,
            onReading = { reading ->
                app.updateLiveSnapshot {
                    if (it.state == RecordingState.IDLE) {
                        it.copy(
                            ambientMonitoring = true,
                            ambientHasReading = true,
                            ambientStartEpochMs = reading.startEpochMs,
                            ambientNowEpochMs = reading.nowEpochMs,
                            ambientDbfs = reading.dbfs,
                            ambientAvgDbfs = reading.avgDbfs,
                            ambientMaxDbfs = reading.maxDbfs,
                            ambientRollingPoints = reading.rollingPoints,
                            ambientMicBusy = false,
                            diagnostics = reading.diagnostics ?: it.diagnostics
                        )
                    } else {
                        it
                    }
                }
            },
            onMicBusyChanged = { busy ->
                app.updateLiveSnapshot { it.copy(ambientMicBusy = busy) }
            }
        )
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    isAppResumed = true
                    hasMicPermission = checkMicGranted()
                }
                Lifecycle.Event.ON_PAUSE -> {
                    isAppResumed = false
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            ambientMonitor.stop()
        }
    }

    // Automatically run foreground ambient monitoring when on RECORD tab & idle
    LaunchedEffect(isAppResumed, currentTab, snapshot.state, hasMicPermission, audioSourcePref) {
        val shouldMonitor = isAppResumed &&
            currentTab == AppTab.RECORD &&
            snapshot.state == RecordingState.IDLE &&
            hasMicPermission

        if (shouldMonitor) {
            // Restart cleanly if user switched audio source preference
            withContext(Dispatchers.IO) {
                ambientMonitor.stop()
                ambientMonitor.start(audioSourcePref)
            }
        } else {
            withContext(Dispatchers.IO) {
                ambientMonitor.stop()
            }
            app.updateLiveSnapshot {
                it.copy(ambientMonitoring = false, ambientMicBusy = false)
            }
        }
    }

    var startAfterPermission by remember { mutableStateOf(false) }
    val permLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val micOk = grants[Manifest.permission.RECORD_AUDIO] == true || checkMicGranted()
        hasMicPermission = micOk
        if (micOk && startAfterPermission) {
            startAfterPermission = false
            scope.launch {
                withContext(Dispatchers.IO) { ambientMonitor.stop() }
                RecordingService.startRecording(context)
            }
        } else if (!micOk) {
            startAfterPermission = false
            scope.launch {
                snackbarHostState.showSnackbar("需要麦克风权限才能监测或录音")
            }
        }
    }

    LaunchedEffect(Unit) {
        if (!app.prefs.onboardingShown && missingAnyRequiredPermission()) {
            app.prefs.onboardingShown = true
            showPermDialog = true
        }
    }

    LaunchedEffect(libraryRevision, videoLibraryRevision, currentTab) {
        val loaded = withContext(Dispatchers.IO) {
            app.repository.listRecordings()
        }
        val loadedVideos = withContext(Dispatchers.IO) {
            app.videoRepository.listVideos()
        }
        recordings = loaded
        exportedVideos = loadedVideos
        availableBytes = withContext(Dispatchers.IO) { app.repository.getAvailableBytes() }
        totalUsedBytes = withContext(Dispatchers.IO) {
            app.repository.getTotalRecordingsBytes() + app.videoRepository.getTotalVideosBytes()
        }

        selectedRecording?.let { sel ->
            selectedRecording = loaded.firstOrNull { it.id == sel.id }
        }
        selectedVideo?.let { sel ->
            selectedVideo = loadedVideos.firstOrNull { it.id == sel.id }
        }
    }

    LaunchedEffect(recoveredCount) {
        if (recoveredCount > 0) {
            snackbarHostState.showSnackbar("已从异常中断中自动恢复 $recoveredCount 条录音")
            app.consumeRecoveredNotice()
        }
    }

    LaunchedEffect(snapshot.lastCompletedRecordingId) {
        val completedId = snapshot.lastCompletedRecordingId ?: return@LaunchedEffect
        if (completedId == lastHandledCompletedId) return@LaunchedEffect
        lastHandledCompletedId = completedId
        val loaded = withContext(Dispatchers.IO) {
            app.repository.loadMeta(completedId)
        }
        if (loaded != null) {
            selectedRecording = loaded
            initialSeekMs = null
            currentTab = AppTab.PLAYBACK
        }
    }

    BackHandler(enabled = currentTab == AppTab.PLAYBACK || currentTab == AppTab.VIDEO_PLAYER) {
        currentTab = if (currentTab == AppTab.VIDEO_PLAYER) AppTab.VIDEOS else AppTab.LIBRARY
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .background(c.background)
            .windowInsetsPadding(WindowInsets.statusBars)
            .windowInsetsPadding(WindowInsets.navigationBars),
        containerColor = c.background,
        snackbarHost = {
            SnackbarHost(hostState = snackbarHostState) { data ->
                Snackbar(
                    snackbarData = data,
                    containerColor = c.card,
                    contentColor = c.textPrimary
                )
            }
        },
        topBar = {
            TopBar(
                currentTab = currentTab,
                darkTheme = darkTheme,
                detailTitle = when (currentTab) {
                    AppTab.PLAYBACK -> selectedRecording?.displayName
                    AppTab.VIDEO_PLAYER -> selectedVideo?.displayName
                    else -> null
                },
                onBack = {
                    currentTab = if (currentTab == AppTab.VIDEO_PLAYER) AppTab.VIDEOS else AppTab.LIBRARY
                },
                onToggleTheme = { onDarkThemeChange(!darkTheme) },
                onSettingsClick = {
                    availableBytes = app.repository.getAvailableBytes()
                    totalUsedBytes = app.repository.getTotalRecordingsBytes() + app.videoRepository.getTotalVideosBytes()
                    showSettingsSheet = true
                }
            )
        },
        bottomBar = {
            if (currentTab != AppTab.PLAYBACK && currentTab != AppTab.VIDEO_PLAYER) {
                BottomNavBar(
                    currentTab = currentTab,
                    libraryCount = recordings.size,
                    videoCount = exportedVideos.size,
                    onSelectTab = { currentTab = it }
                )
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (currentTab) {
                AppTab.RECORD -> {
                    RecordScreen(
                        snapshot = snapshot,
                        calibrationOffset = calibrationOffset,
                        curveWindowSeconds = curveWindowSeconds,
                        hasMicPermission = hasMicPermission,
                        onCurveWindowChange = { sec ->
                            curveWindowSeconds = sec
                            app.prefs.curveWindowSeconds = sec
                        },
                        onRequestPermission = { permLauncher.launch(requiredPermissions) },
                        onStartRecording = {
                            if (checkMicGranted()) {
                                scope.launch {
                                    // Guarantee AmbientMonitor releases AudioRecord BEFORE service opens it
                                    withContext(Dispatchers.IO) { ambientMonitor.stop() }
                                    RecordingService.startRecording(context)
                                }
                            } else {
                                startAfterPermission = true
                                permLauncher.launch(requiredPermissions)
                            }
                        },
                        onStopRecording = {
                            RecordingService.sendCommand(context, RecordingService.ACTION_STOP)
                        },
                        onResumeRecording = {
                            RecordingService.sendCommand(context, RecordingService.ACTION_RESUME)
                        },
                        onResetPeak = {
                            if (snapshot.activeRecordingId != null) {
                                RecordingService.sendCommand(context, RecordingService.ACTION_RESET_PEAK)
                            } else {
                                app.updateLiveSnapshot {
                                    it.copy(
                                        sessionPeakDbfs = com.noiserecorder.app.audio.AudioMath.MIN_DBFS,
                                        recordingAvgDbfs = com.noiserecorder.app.audio.AudioMath.MIN_DBFS
                                    )
                                }
                            }
                        },
                        onResetAmbientSession = {
                            val now = System.currentTimeMillis()
                            ambientMonitor.resetSession()
                            app.updateLiveSnapshot {
                                it.copy(
                                    ambientStartEpochMs = now,
                                    ambientNowEpochMs = now,
                                    ambientAvgDbfs = com.noiserecorder.app.audio.AudioMath.MIN_DBFS,
                                    ambientMaxDbfs = com.noiserecorder.app.audio.AudioMath.MIN_DBFS,
                                    ambientRollingPoints = emptyList()
                                )
                            }
                        },
                        onThresholdChange = { newThr ->
                            app.prefs.thresholdDbfs = newThr
                            app.updateLiveSnapshot { it.copy(thresholdDbfs = newThr) }
                            RecordingService.sendCommand(context, RecordingService.ACTION_UPDATE_THRESHOLD) {
                                putExtra(RecordingService.EXTRA_THRESHOLD_DBFS, newThr)
                            }
                        },
                        onMonitorEnabledChange = { enabled ->
                            val headphone = app.captureEngine.isHeadphoneConnected()
                            app.updateLiveSnapshot {
                                it.copy(
                                    monitorEnabled = enabled,
                                    speakerWarningVisible = enabled && !headphone
                                )
                            }
                            RecordingService.sendCommand(context, RecordingService.ACTION_UPDATE_MONITOR) {
                                putExtra(RecordingService.EXTRA_MONITOR_ENABLED, enabled)
                            }
                        },
                        onMonitorGainChange = { gain ->
                            app.prefs.monitorGain = gain
                            app.updateLiveSnapshot { it.copy(monitorGain = gain) }
                            RecordingService.sendCommand(context, RecordingService.ACTION_UPDATE_MONITOR) {
                                putExtra(RecordingService.EXTRA_MONITOR_GAIN, gain)
                            }
                        },
                        onClearEvents = {
                            RecordingService.sendCommand(context, RecordingService.ACTION_CLEAR_EVENTS)
                        },
                        onEventClick = { ev ->
                            val targetRecId = snapshot.lastCompletedRecordingId
                            if (snapshot.activeRecordingId == null && targetRecId != null) {
                                val meta = recordings.firstOrNull { it.id == targetRecId }
                                if (meta != null) {
                                    selectedRecording = meta
                                    initialSeekMs = (ev.offsetMs - 400L).coerceAtLeast(0L)
                                    currentTab = AppTab.PLAYBACK
                                }
                            }
                        }
                    )
                }

                AppTab.LIBRARY -> {
                    LibraryScreen(
                        recordings = recordings,
                        calibrationOffset = calibrationOffset,
                        availableBytes = availableBytes,
                        onOpenRecording = { rec ->
                            selectedRecording = rec
                            initialSeekMs = null
                            currentTab = AppTab.PLAYBACK
                        },
                        onRenameRecording = { rec, newName ->
                            scope.launch(Dispatchers.IO) {
                                app.repository.renameRecording(rec.id, newName)
                                app.notifyLibraryChanged()
                            }
                        },
                        onDeleteRecording = { rec ->
                            scope.launch(Dispatchers.IO) {
                                app.repository.deleteRecording(rec.id)
                                app.notifyLibraryChanged()
                            }
                        },
                        onShareRecording = { rec ->
                            scope.launch {
                                runCatching {
                                    withContext(Dispatchers.IO) {
                                        AudioExporter.exportWav(
                                            context = context,
                                            recordingDir = app.repository.getRecordingDir(rec.id),
                                            meta = rec,
                                            gain = 1f,
                                            isRawExport = true
                                        )
                                    }
                                }.onSuccess { exportRes ->
                                    exportRes.filePath?.let { p ->
                                        AudioExporter.shareFile(
                                            context,
                                            java.io.File(p),
                                            "audio/wav",
                                            "分享 ${rec.displayName}"
                                        )
                                    }
                                }.onFailure { err ->
                                    snackbarHostState.showSnackbar("分享导出失败：${err.localizedMessage ?: "未知错误"}")
                                }
                            }
                        },
                        onGoToRecord = { currentTab = AppTab.RECORD }
                    )
                }

                AppTab.VIDEOS -> {
                    VideoLibraryScreen(
                        videos = exportedVideos,
                        videoRepository = app.videoRepository,
                        availableBytes = availableBytes,
                        onOpenVideo = { vid ->
                            selectedVideo = vid
                            currentTab = AppTab.VIDEO_PLAYER
                        },
                        onEditVideoInfo = { vid, newTitle, newNote ->
                            scope.launch(Dispatchers.IO) {
                                app.videoRepository.updateTitleAndNote(vid.id, newTitle, newNote)
                                app.notifyVideoLibraryChanged()
                            }
                        },
                        onDeleteVideo = { vid, deleteGalleryToo ->
                            scope.launch {
                                val galleryDeleted = withContext(Dispatchers.IO) {
                                    app.videoRepository.deleteVideo(vid.id)
                                    if (deleteGalleryToo) {
                                        AudioExporter.deleteMediaStoreUri(context, vid.mediaStoreUri)
                                    } else false
                                }
                                app.notifyVideoLibraryChanged()
                                val msg = if (deleteGalleryToo && galleryDeleted) {
                                    "已删除视频及相册副本"
                                } else {
                                    "已从视频库删除"
                                }
                                snackbarHostState.showSnackbar(msg)
                            }
                        },
                        onShareVideo = { vid ->
                            val file = app.videoRepository.getVideoFile(vid)
                            if (file.exists()) {
                                AudioExporter.shareFile(context, file, "video/mp4", "分享 ${vid.displayName}")
                            } else {
                                scope.launch { snackbarHostState.showSnackbar("视频文件不存在") }
                            }
                        },
                        onResaveToGallery = { vid ->
                            scope.launch {
                                val file = app.videoRepository.getVideoFile(vid)
                                val saved = withContext(Dispatchers.IO) {
                                    if (file.exists()) {
                                        AudioExporter.saveVideoToGallery(context, file, vid.fileName)
                                    } else null
                                }
                                if (saved != null) {
                                    withContext(Dispatchers.IO) {
                                        app.videoRepository.updateMediaStoreUri(vid.id, saved.toString())
                                    }
                                    app.notifyVideoLibraryChanged()
                                    snackbarHostState.showSnackbar("已重新保存到相册 Movies/NoiseRecorder")
                                } else {
                                    snackbarHostState.showSnackbar("保存相册失败")
                                }
                            }
                        },
                        onGoToLibrary = { currentTab = AppTab.LIBRARY }
                    )
                }

                AppTab.PLAYBACK -> {
                    val rec = selectedRecording
                    if (rec == null) {
                        currentTab = AppTab.LIBRARY
                    } else {
                        PlaybackScreen(
                            meta = rec,
                            initialSeekMs = initialSeekMs,
                            repository = app.repository,
                            videoRepository = app.videoRepository,
                            calibrationOffset = calibrationOffset,
                            darkTheme = darkTheme,
                            initialGain = app.prefs.playbackGain,
                            initialNoiseReduction = noiseReductionEnabled,
                            onGainPersisted = { app.prefs.playbackGain = it },
                            onNoiseReductionPersisted = { enabled ->
                                noiseReductionEnabled = enabled
                                app.prefs.noiseReductionEnabled = enabled
                            },
                            onVideoCreated = { app.notifyVideoLibraryChanged() },
                            onOpenVideo = { vidId ->
                                scope.launch {
                                    val loadedVid = withContext(Dispatchers.IO) {
                                        app.videoRepository.loadMeta(vidId)
                                    }
                                    if (loadedVid != null) {
                                        selectedVideo = loadedVid
                                        currentTab = AppTab.VIDEO_PLAYER
                                    } else {
                                        currentTab = AppTab.VIDEOS
                                    }
                                }
                            }
                        )
                    }
                }

                AppTab.VIDEO_PLAYER -> {
                    val vid = selectedVideo
                    if (vid == null) {
                        currentTab = AppTab.VIDEOS
                    } else {
                        val sourceRec = recordings.firstOrNull { it.id == vid.sourceRecordingId }
                        VideoPlayerScreen(
                            meta = vid,
                            videoRepository = app.videoRepository,
                            hasSourceRecording = sourceRec != null,
                            onUpdateInfo = { newTitle, newNote ->
                                scope.launch {
                                    val updated = withContext(Dispatchers.IO) {
                                        app.videoRepository.updateTitleAndNote(vid.id, newTitle, newNote)
                                    }
                                    if (updated != null) selectedVideo = updated
                                    app.notifyVideoLibraryChanged()
                                    snackbarHostState.showSnackbar("已保存视频信息")
                                }
                            },
                            onVideoTrimmed = { trimmed ->
                                app.notifyVideoLibraryChanged()
                                selectedVideo = trimmed
                                scope.launch {
                                    snackbarHostState.showSnackbar("已另存为新视频：${trimmed.displayName}")
                                }
                            },
                            onOpenSourceRecording = {
                                if (sourceRec != null) {
                                    selectedRecording = sourceRec
                                    initialSeekMs = null
                                    currentTab = AppTab.PLAYBACK
                                }
                            },
                            onDeleteVideo = { deleteGalleryToo ->
                                scope.launch {
                                    withContext(Dispatchers.IO) {
                                        app.videoRepository.deleteVideo(vid.id)
                                        if (deleteGalleryToo) {
                                            AudioExporter.deleteMediaStoreUri(context, vid.mediaStoreUri)
                                        }
                                    }
                                    selectedVideo = null
                                    app.notifyVideoLibraryChanged()
                                    currentTab = AppTab.VIDEOS
                                    snackbarHostState.showSnackbar("已删除视频")
                                }
                            },
                            onMessage = { msg ->
                                scope.launch { snackbarHostState.showSnackbar(msg) }
                            }
                        )
                    }
                }
            }
        }
    }

    if (showSettingsSheet) {
        HelpDiagnosticsSheet(
            darkThemeEnabled = darkTheme,
            audioSourcePreference = audioSourcePref,
            calibrationOffset = calibrationOffset,
            diagnostics = snapshot.diagnostics,
            availableBytes = availableBytes,
            totalRecordingsBytes = totalUsedBytes,
            onDarkThemeChange = onDarkThemeChange,
            onAudioSourceChange = { pref ->
                audioSourcePref = pref
                app.prefs.audioSourcePreference = pref
                if (snapshot.activeRecordingId == null) {
                    app.updateLiveSnapshot {
                        it.copy(diagnostics = app.captureEngine.probeDiagnosticsOnly(pref))
                    }
                }
            },
            onCalibrationChange = { offset ->
                calibrationOffset = offset
                app.prefs.calibrationOffsetDb = offset
            },
            onDismiss = { showSettingsSheet = false }
        )
    }

    if (showPermDialog) {
        PermissionRationaleDialog(
            onConfirm = {
                showPermDialog = false
                permLauncher.launch(requiredPermissions)
            },
            onDismiss = { showPermDialog = false }
        )
    }
}

@Composable
private fun TopBar(
    currentTab: AppTab,
    darkTheme: Boolean,
    detailTitle: String?,
    onBack: () -> Unit,
    onToggleTheme: () -> Unit,
    onSettingsClick: () -> Unit
) {
    val c = AppTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f)
        ) {
            if (currentTab == AppTab.PLAYBACK || currentTab == AppTab.VIDEO_PLAYER) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(c.card)
                        .border(1.dp, c.cardBorder, CircleShape)
                        .clickable { onBack() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "返回",
                        tint = c.textPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
            }
            Text(
                text = when (currentTab) {
                    AppTab.RECORD -> "噪音录制"
                    AppTab.LIBRARY -> "录音库"
                    AppTab.VIDEOS -> "视频库"
                    AppTab.PLAYBACK -> detailTitle ?: "回放与编辑"
                    AppTab.VIDEO_PLAYER -> detailTitle ?: "视频预览与编辑"
                },
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold,
                color = c.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(c.card)
                    .border(1.dp, c.cardBorder, CircleShape)
                    .clickable { onToggleTheme() },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (darkTheme) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
                    contentDescription = if (darkTheme) "切换到浅色模式" else "切换到深色模式",
                    tint = c.textSecondary,
                    modifier = Modifier.size(18.dp)
                )
            }

            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(c.card)
                    .border(1.dp, c.cardBorder, CircleShape)
                    .clickable { onSettingsClick() },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Settings,
                    contentDescription = "设置与说明",
                    tint = c.textSecondary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun BottomNavBar(
    currentTab: AppTab,
    libraryCount: Int,
    videoCount: Int,
    onSelectTab: (AppTab) -> Unit
) {
    val c = AppTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(c.card)
            .border(1.dp, c.cardBorder)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceEvenly
    ) {
        NavItem(
            selected = currentTab == AppTab.RECORD,
            icon = Icons.Rounded.Mic,
            label = "录音",
            onClick = { onSelectTab(AppTab.RECORD) },
            modifier = Modifier.weight(1f)
        )
        NavItem(
            selected = currentTab == AppTab.LIBRARY,
            icon = Icons.Rounded.FolderOpen,
            label = if (libraryCount > 0) "录音库 ($libraryCount)" else "录音库",
            onClick = { onSelectTab(AppTab.LIBRARY) },
            modifier = Modifier.weight(1f)
        )
        NavItem(
            selected = currentTab == AppTab.VIDEOS,
            icon = Icons.Rounded.VideoLibrary,
            label = if (videoCount > 0) "视频 ($videoCount)" else "视频",
            onClick = { onSelectTab(AppTab.VIDEOS) },
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun NavItem(
    selected: Boolean,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = AppTheme.colors
    val fg = if (selected) c.mintBright else c.textMuted
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable { onClick() }
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Icon(imageVector = icon, contentDescription = label, tint = fg, modifier = Modifier.size(22.dp))
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = fg
        )
    }
}
