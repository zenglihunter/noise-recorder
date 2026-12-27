package com.noiserecorder.app

import android.Manifest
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
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.QuestionMark
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.noiserecorder.app.export.AudioExporter
import com.noiserecorder.app.model.DbDisplayMode
import com.noiserecorder.app.model.RecordingMeta
import com.noiserecorder.app.service.RecordingService
import com.noiserecorder.app.ui.components.HelpDiagnosticsSheet
import com.noiserecorder.app.ui.components.PermissionRationaleDialog
import com.noiserecorder.app.ui.screens.LibraryScreen
import com.noiserecorder.app.ui.screens.PlaybackScreen
import com.noiserecorder.app.ui.screens.RecordScreen
import com.noiserecorder.app.ui.theme.AppColors
import com.noiserecorder.app.ui.theme.NoiseRecorderTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class AppTab {
    RECORD,
    LIBRARY,
    PLAYBACK
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as NoiseRecorderApp
        setContent {
            NoiseRecorderTheme {
                NoiseRecorderRoot(app = app)
            }
        }
    }
}

@Composable
private fun NoiseRecorderRoot(app: NoiseRecorderApp) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val snapshot by app.liveSnapshot.collectAsState()
    val libraryRevision by app.libraryRevision.collectAsState()
    val recoveredCount by app.recoveredCount.collectAsState()

    var currentTab by remember { mutableStateOf(AppTab.RECORD) }
    var dbMode by remember { mutableStateOf(app.prefs.dbDisplayMode) }
    var calibrationOffset by remember { mutableStateOf(app.prefs.calibrationOffsetDb) }
    var recordings by remember { mutableStateOf<List<RecordingMeta>>(emptyList()) }
    var selectedRecording by remember { mutableStateOf<RecordingMeta?>(null) }
    var initialSeekMs by remember { mutableStateOf<Long?>(null) }
    var showHelpSheet by remember { mutableStateOf(false) }
    var showPermDialog by remember { mutableStateOf(false) }
    var availableBytes by remember { mutableStateOf(app.repository.getAvailableBytes()) }
    var totalUsedBytes by remember { mutableStateOf(app.repository.getTotalRecordingsBytes()) }
    var lastHandledCompletedId by remember { mutableStateOf<String?>(null) }

    val requiredPermissions = remember {
        buildList {
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.toTypedArray()
    }

    fun hasRecordPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun missingAnyRequiredPermission(): Boolean {
        return requiredPermissions.any { perm ->
            ContextCompat.checkSelfPermission(context, perm) != PackageManager.PERMISSION_GRANTED
        }
    }

    var startAfterPermission by remember { mutableStateOf(false) }
    val permLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val micOk = grants[Manifest.permission.RECORD_AUDIO] == true || hasRecordPermission()
        if (micOk && startAfterPermission) {
            startAfterPermission = false
            RecordingService.startRecording(context)
        } else if (!micOk) {
            startAfterPermission = false
            scope.launch {
                snackbarHostState.showSnackbar("需要麦克风权限才能开始录音")
            }
        }
    }

    // First-launch permission rationale dialog
    LaunchedEffect(Unit) {
        if (!app.prefs.onboardingShown && missingAnyRequiredPermission()) {
            app.prefs.onboardingShown = true
            showPermDialog = true
        }
    }

    // Refresh library list whenever recordings change
    LaunchedEffect(libraryRevision, currentTab) {
        val loaded = withContext(Dispatchers.IO) {
            app.repository.listRecordings()
        }
        recordings = loaded
        availableBytes = withContext(Dispatchers.IO) { app.repository.getAvailableBytes() }
        totalUsedBytes = withContext(Dispatchers.IO) { app.repository.getTotalRecordingsBytes() }

        selectedRecording?.let { sel ->
            selectedRecording = loaded.firstOrNull { it.id == sel.id }
        }
    }

    // Notify user when startup crash recovery salvaged recordings
    LaunchedEffect(recoveredCount) {
        if (recoveredCount > 0) {
            snackbarHostState.showSnackbar("已从异常中断中自动恢复 $recoveredCount 条录音")
            app.consumeRecoveredNotice()
        }
    }

    // Auto-navigate to Playback / Edit page immediately after recording stops (req 4.7)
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

    BackHandler(enabled = currentTab == AppTab.PLAYBACK) {
        currentTab = AppTab.LIBRARY
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .background(AppColors.Background)
            .windowInsetsPadding(WindowInsets.statusBars)
            .windowInsetsPadding(WindowInsets.navigationBars),
        containerColor = AppColors.Background,
        snackbarHost = {
            SnackbarHost(hostState = snackbarHostState) { data ->
                Snackbar(
                    snackbarData = data,
                    containerColor = AppColors.SurfaceAlt,
                    contentColor = AppColors.TextPrimary
                )
            }
        },
        topBar = {
            TopBar(
                currentTab = currentTab,
                playbackTitle = selectedRecording?.displayName,
                onBack = { currentTab = AppTab.LIBRARY },
                onHelpClick = {
                    availableBytes = app.repository.getAvailableBytes()
                    totalUsedBytes = app.repository.getTotalRecordingsBytes()
                    showHelpSheet = true
                }
            )
        },
        bottomBar = {
            if (currentTab != AppTab.PLAYBACK) {
                BottomNavBar(
                    currentTab = currentTab,
                    libraryCount = recordings.size,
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
                        dbMode = dbMode,
                        calibrationOffset = calibrationOffset,
                        onToggleDbMode = {
                            val next = if (dbMode == DbDisplayMode.NEGATIVE_DBFS) {
                                DbDisplayMode.POSITIVE_ESTIMATED
                            } else {
                                DbDisplayMode.NEGATIVE_DBFS
                            }
                            dbMode = next
                            app.prefs.dbDisplayMode = next
                        },
                        onCalibrationChange = { offset ->
                            calibrationOffset = offset
                            app.prefs.calibrationOffsetDb = offset
                        },
                        onStartRecording = {
                            if (hasRecordPermission()) {
                                RecordingService.startRecording(context)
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
                            RecordingService.sendCommand(context, RecordingService.ACTION_RESET_PEAK)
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
                        dbMode = dbMode,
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

                AppTab.PLAYBACK -> {
                    val rec = selectedRecording
                    if (rec == null) {
                        currentTab = AppTab.LIBRARY
                    } else {
                        PlaybackScreen(
                            meta = rec,
                            initialSeekMs = initialSeekMs,
                            repository = app.repository,
                            dbMode = dbMode,
                            calibrationOffset = calibrationOffset,
                            initialGain = app.prefs.playbackGain,
                            onGainPersisted = { app.prefs.playbackGain = it }
                        )
                    }
                }
            }
        }
    }

    if (showHelpSheet) {
        HelpDiagnosticsSheet(
            diagnostics = snapshot.diagnostics,
            availableBytes = availableBytes,
            totalRecordingsBytes = totalUsedBytes,
            onDismiss = { showHelpSheet = false }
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
    playbackTitle: String?,
    onBack: () -> Unit,
    onHelpClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f)
        ) {
            if (currentTab == AppTab.PLAYBACK) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(AppColors.Card)
                        .border(1.dp, AppColors.CardBorder, CircleShape)
                        .clickable { onBack() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "返回",
                        tint = AppColors.TextPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
            }
            Text(
                text = when (currentTab) {
                    AppTab.RECORD -> "噪音取证"
                    AppTab.LIBRARY -> "录音库"
                    AppTab.PLAYBACK -> playbackTitle ?: "回放与编辑"
                },
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold,
                color = AppColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        // Top-right '?' Help & Diagnostics button
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(AppColors.Card)
                .border(1.dp, AppColors.CardBorder, CircleShape)
                .clickable { onHelpClick() },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.QuestionMark,
                contentDescription = "说明与诊断",
                tint = AppColors.TextSecondary,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun BottomNavBar(
    currentTab: AppTab,
    libraryCount: Int,
    onSelectTab: (AppTab) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(AppColors.Card)
            .border(1.dp, AppColors.CardBorder)
            .padding(horizontal = 24.dp, vertical = 8.dp),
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
    val fg = if (selected) AppColors.MintBright else AppColors.TextMuted
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable { onClick() }
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Icon(imageVector = icon, contentDescription = label, tint = fg, modifier = Modifier.size(22.dp))
        Text(text = label, fontSize = 11.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal, color = fg)
    }
}
