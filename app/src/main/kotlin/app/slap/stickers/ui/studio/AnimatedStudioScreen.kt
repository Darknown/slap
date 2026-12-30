package app.slap.stickers.ui.studio

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.pm.PackageManager
import android.net.Uri
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CropSquare
import androidx.compose.material.icons.rounded.FitScreen
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import app.slap.stickers.R
import app.slap.stickers.model.AnimatedSoundMode
import app.slap.stickers.model.AudioFxPreset
import app.slap.stickers.model.FrameFitMode
import app.slap.stickers.model.LoopMode
import app.slap.stickers.model.PlaybackSpeed
import app.slap.stickers.ui.components.CenterSnapState
import app.slap.stickers.ui.components.ChatCanvasSurface
import app.slap.stickers.ui.components.DiscardChangesDialog
import app.slap.stickers.ui.components.EmojiPickerSheet
import app.slap.stickers.ui.components.EmojiTagPill
import app.slap.stickers.ui.components.SlapSnackbarHost
import app.slap.stickers.ui.components.SoundStripControl
import app.slap.stickers.ui.components.TextCenterSnapGuides
import app.slap.stickers.ui.components.TextSnapHelper
import app.slap.stickers.ui.components.detectTextTransformGestures
import app.slap.stickers.ui.components.formatMs
import app.slap.stickers.ui.components.formatTimecode
import app.slap.stickers.ui.theme.SlapColors
import app.slap.stickers.ui.theme.SlapTabularStyle
import app.slap.stickers.ui.theme.SlapTypography
import app.slap.stickers.ui.theme.SpaceGroteskFamily
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

@Composable
fun AnimatedStudioScreen(
    packId: String,
    stickerId: String?,
    viewModel: AnimatedStudioViewModel,
    onBack: () -> Unit,
    onSaved: () -> Unit,
    initialMediaPath: String? = null
) {
    LaunchedEffect(packId, stickerId, initialMediaPath) {
        viewModel.initialize(packId, stickerId, initialMediaPath)
    }

    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val snackbarHostState = remember { SnackbarHostState() }
    var showEmojiSheet by remember { mutableStateOf(false) }
    var showDiscardDialog by remember { mutableStateOf(false) }
    var pendingAutoRecord by remember { mutableStateOf(false) }
    var mediaBoxSize by remember { mutableStateOf(IntSize.Zero) }
    var previewPlayheadMs by remember { mutableStateOf<Long?>(null) }
    var textSnapState by remember { mutableStateOf(CenterSnapState()) }

    val latestState by rememberUpdatedState(state)
    val snapThresholdPx = with(density) { TextSnapHelper.DEFAULT_SNAP_THRESHOLD_DP.dp.toPx() }

    fun exitStudio() {
        viewModel.cancelVoiceCountdown()
        viewModel.stopVoiceRecording()
        viewModel.stopSyncedPreview()
        viewModel.stopAudioPreview()
        onBack()
    }

    fun requestBack() {
        if (state.isSaving) return
        if (state.hasUnsavedChanges) {
            showDiscardDialog = true
        } else {
            exitStudio()
        }
    }

    BackHandler(enabled = state.hasUnsavedChanges && !state.isSaving) {
        showDiscardDialog = true
    }

    LaunchedEffect(state.statusMessage) {
        val msg = state.statusMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearStatusMessage()
        }
    }

    LaunchedEffect(state.voiceCountdownRemaining) {
        if (state.voiceCountdownRemaining != null) {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    LaunchedEffect(state.isRecording, state.recordingSyncedWithPreview) {
        if (state.isRecording && state.recordingSyncedWithPreview) {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        }
    }

    LaunchedEffect(state.isSyncedPreviewPlaying) {
        if (!state.isSyncedPreviewPlaying) {
            previewPlayheadMs = null
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                viewModel.cancelVoiceCountdown()
                viewModel.stopVoiceRecording()
                viewModel.stopSyncedPreview()
                viewModel.stopAudioPreview()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.cancelVoiceCountdown()
            viewModel.stopVoiceRecording()
            viewModel.stopSyncedPreview()
            viewModel.stopAudioPreview()
        }
    }

    val mediaPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            viewModel.loadMediaFromUri(uri)
        }
    }

    val audioPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importCustomAudio(uri)
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        val autoStart = pendingAutoRecord
        pendingAutoRecord = false
        if (granted) {
            if (autoStart) {
                viewModel.startVoiceRecording()
            } else {
                viewModel.showMessage("Microphone ready. Tap Record to start.")
            }
        } else {
            viewModel.showMessage("Microphone permission denied.")
        }
    }

    fun launchMediaPicker() {
        try {
            mediaPicker.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
            )
        } catch (_: ActivityNotFoundException) {
            viewModel.showMessage("No video/GIF picker available on this device.")
        }
    }

    fun launchAudioPicker() {
        try {
            audioPicker.launch(arrayOf("audio/*"))
        } catch (_: ActivityNotFoundException) {
            viewModel.showMessage("No audio file picker available on this device.")
        }
    }

    val isEditing = state.editingStickerId != null

    Scaffold(
        containerColor = SlapColors.Void,
        snackbarHost = { SlapSnackbarHost(snackbarHostState) },
        topBar = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 8.dp)
            ) {
                IconButton(onClick = ::requestBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Back",
                        tint = SlapColors.InkPrimary
                    )
                }
                Text(
                    text = if (isEditing) "Edit Sticker" else "Animated Studio",
                    style = SlapTypography.titleLarge,
                    color = SlapColors.InkPrimary,
                    modifier = Modifier.weight(1f)
                )

                IconButton(
                    onClick = ::launchMediaPicker,
                    enabled = !state.isSaving && !state.isCountdownActive && !state.isRecording
                ) {
                    Icon(
                        imageVector = Icons.Rounded.VideoLibrary,
                        contentDescription = "Import video or GIF",
                        tint = if (state.isSaving || state.isCountdownActive || state.isRecording) {
                            SlapColors.InkMuted
                        } else {
                            SlapColors.InkPrimary
                        }
                    )
                }

                Spacer(modifier = Modifier.width(4.dp))

                Button(
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        viewModel.saveAnimatedSticker(onSaved)
                    },
                    enabled = state.sourceFile != null && !state.isSaving && !state.isCountdownActive,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = SlapColors.AcidLime,
                        contentColor = SlapColors.AcidLimeInk,
                        disabledContainerColor = SlapColors.Deck,
                        disabledContentColor = SlapColors.InkMuted
                    ),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    modifier = Modifier
                        .padding(end = 8.dp)
                        .height(38.dp)
                ) {
                    if (state.isSaving) {
                        CircularProgressIndicator(
                            color = SlapColors.AcidLimeInk,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(16.dp)
                        )
                    } else {
                        Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(if (isEditing) "Update" else "Save", style = SlapTypography.labelLarge)
                    }
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .navigationBarsPadding()
                .imePadding()
        ) {
            // Square Preview Canvas with Emoji Tag Pill (TopStart) & Chat Background Toggle (TopEnd)
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
            ) {
                ChatCanvasSurface(
                    mode = state.canvasBackground,
                    onCycleMode = viewModel::cycleCanvasBackground,
                    topStartContent = {
                        EmojiTagPill(
                            emojis = state.emojis,
                            onClick = { showEmojiSheet = true }
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 336.dp)
                        .aspectRatio(1f)
                ) {
                    val srcFile = state.sourceFile
                    val clipCornerDp = if (mediaBoxSize.width > 0) {
                        with(density) { ((state.cornerRadiusPx / 512f) * mediaBoxSize.width).toDp() }
                    } else {
                        (state.cornerRadiusPx * 0.6f).dp
                    }

                    if (srcFile == null) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .fillMaxSize()
                                .clickable(onClick = ::launchMediaPicker)
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(
                                    imageVector = Icons.Rounded.VideoLibrary,
                                    contentDescription = null,
                                    tint = SlapColors.AcidLime,
                                    modifier = Modifier.size(40.dp)
                                )
                                Spacer(modifier = Modifier.height(10.dp))
                                Text(
                                    text = "Pick Video or GIF",
                                    style = SlapTypography.titleMedium,
                                    color = SlapColors.InkPrimary
                                )
                            }
                        }
                    } else {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(12.dp)
                                .onSizeChanged { mediaBoxSize = it }
                                .clip(RoundedCornerShape(clipCornerDp))
                        ) {
                            if (state.isGifSource) {
                                key(state.previewRestartToken) {
                                    AsyncImage(
                                        model = ImageRequest.Builder(context).data(srcFile).build(),
                                        contentDescription = "Animated sticker preview",
                                        contentScale = if (state.frameFitMode == FrameFitMode.SQUARE_CROP) {
                                            ContentScale.Crop
                                        } else {
                                            ContentScale.Fit
                                        },
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                            } else if (state.isSyncedPreviewPlaying || state.isCountdownActive) {
                                val usingMasteredAudioInPreview =
                                    state.soundMode == AnimatedSoundMode.ORIGINAL &&
                                        (state.audioFx != AudioFxPreset.NORMAL || state.loopMode != LoopMode.NORMAL) &&
                                        state.masteredOpusFile != null &&
                                        !state.isMasteringAudio
                                val initialPositionMs = if (state.loopMode == LoopMode.NORMAL) {
                                    (state.firstFrameMs - state.trimStartMs).coerceAtLeast(0L)
                                } else {
                                    0L
                                }
                                SyncedVideoPreview(
                                    file = srcFile,
                                    startMs = state.trimStartMs,
                                    endMs = state.trimEndMs,
                                    playbackSpeed = state.playbackSpeed,
                                    squareCrop = state.frameFitMode == FrameFitMode.SQUARE_CROP,
                                    muteOriginalAudio = state.isRecording ||
                                        state.isCountdownActive ||
                                        state.soundMode != AnimatedSoundMode.ORIGINAL ||
                                        usingMasteredAudioInPreview,
                                    playWhenReady = state.isSyncedPreviewPlaying && !state.isCountdownActive,
                                    initialPositionMs = initialPositionMs,
                                    restartToken = state.previewRestartToken,
                                    onPlaybackPositionMs = { posMs -> previewPlayheadMs = posMs },
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                val frameBmp = state.scrubPreviewFrame ?: state.filmstripFrames.firstOrNull()
                                if (frameBmp != null) {
                                    val frameImage = remember(frameBmp) { frameBmp.asImageBitmap() }
                                    Image(
                                        bitmap = frameImage,
                                        contentDescription = "First frame preview",
                                        contentScale = if (state.frameFitMode == FrameFitMode.SQUARE_CROP) {
                                            ContentScale.Crop
                                        } else {
                                            ContentScale.Fit
                                        },
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                            }

                            // Interactive Text Overlay layer on top of video/GIF with center snap-guides
                            state.overlayPreviewBitmap?.let { overlayBmp ->
                                val overlayImage = remember(overlayBmp) { overlayBmp.asImageBitmap() }
                                Image(
                                    bitmap = overlayImage,
                                    contentDescription = "Text overlay",
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .pointerInput(Unit) {
                                            var rawX = 0f
                                            var rawY = 0f
                                            var activeSnap = CenterSnapState()
                                            detectTextTransformGestures(
                                                onGestureStart = {
                                                    val s = latestState
                                                    val target = s.textOverlays.firstOrNull { it.id == s.selectedTextId }
                                                        ?: s.textOverlays.lastOrNull()
                                                    if (target != null) {
                                                        rawX = target.offsetXFraction
                                                        rawY = target.offsetYFraction
                                                    }
                                                    activeSnap = CenterSnapState()
                                                    textSnapState = activeSnap
                                                },
                                                onGestureEnd = {
                                                    activeSnap = CenterSnapState()
                                                    textSnapState = activeSnap
                                                },
                                                onGesture = { pan, zoom, rotation ->
                                                    val s = latestState
                                                    if (s.textOverlays.isEmpty()) return@detectTextTransformGestures
                                                    val w = size.width.coerceAtLeast(1).toFloat()
                                                    val h = size.height.coerceAtLeast(1).toFloat()
                                                    rawX = (rawX + pan.x / w).coerceIn(
                                                        TextSnapHelper.MIN_OFFSET_FRACTION,
                                                        TextSnapHelper.MAX_OFFSET_FRACTION
                                                    )
                                                    rawY = (rawY + pan.y / h).coerceIn(
                                                        TextSnapHelper.MIN_OFFSET_FRACTION,
                                                        TextSnapHelper.MAX_OFFSET_FRACTION
                                                    )
                                                    val threshold = TextSnapHelper.snapThresholdFraction(
                                                        canvasSizePx = minOf(w, h),
                                                        thresholdPx = snapThresholdPx
                                                    )
                                                    val snapped = TextSnapHelper.evaluateCenterSnap(
                                                        rawXFraction = rawX,
                                                        rawYFraction = rawY,
                                                        thresholdFraction = threshold,
                                                        previousState = activeSnap
                                                    )
                                                    activeSnap = snapped.snapState
                                                    textSnapState = activeSnap
                                                    if (snapped.enteredSnap) {
                                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    }
                                                    viewModel.setSelectedTextTransform(
                                                        offsetXFraction = snapped.offsetXFraction,
                                                        offsetYFraction = snapped.offsetYFraction,
                                                        zoomChange = zoom,
                                                        rotationDelta = rotation
                                                    )
                                                }
                                            )
                                        }
                                )
                                TextCenterSnapGuides(snapState = textSnapState)
                            }
                        }

                        // Live Synced Preview Play/Stop Button anchored bottom-start (hidden during countdown/recording)
                        if (!state.isCountdownActive && !state.isRecording) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .padding(10.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(
                                        if (state.isSyncedPreviewPlaying) SlapColors.AcidLime else SlapColors.Void.copy(alpha = 0.84f)
                                    )
                                    .border(1.dp, SlapColors.Hairline, RoundedCornerShape(10.dp))
                                    .clickable {
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        viewModel.toggleSyncedPreview()
                                    }
                                    .padding(horizontal = 12.dp, vertical = 7.dp)
                            ) {
                                Icon(
                                    imageVector = if (state.isSyncedPreviewPlaying) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                                    contentDescription = "Synced preview",
                                    tint = if (state.isSyncedPreviewPlaying) SlapColors.AcidLimeInk else SlapColors.AcidLime,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = if (state.isSyncedPreviewPlaying) "Stop" else "Preview",
                                    style = SlapTypography.labelLarge,
                                    color = if (state.isSyncedPreviewPlaying) SlapColors.AcidLimeInk else SlapColors.InkPrimary
                                )
                            }
                        }

                        // Subtle badge when Reverse or Boomerang is active
                        if (!state.isExistingAnimatedWebp && state.loopMode != LoopMode.NORMAL && !state.isCountdownActive) {
                            val badgeText = when (state.loopMode) {
                                LoopMode.REVERSE -> "Reverse on export"
                                LoopMode.BOOMERANG -> "Boomerang on export"
                                LoopMode.NORMAL -> ""
                            }
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(10.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(SlapColors.Void.copy(alpha = 0.84f))
                                    .border(1.dp, SlapColors.Hairline, RoundedCornerShape(8.dp))
                                    .padding(horizontal = 8.dp, vertical = 5.dp)
                            ) {
                                Text(
                                    text = badgeText,
                                    style = SlapTypography.labelSmall,
                                    color = SlapColors.AcidLime
                                )
                            }
                        }
                    }

                    // 3 -> 2 -> 1 Synced Voiceover Countdown Overlay
                    state.voiceCountdownRemaining?.let { beat ->
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .fillMaxSize()
                                .background(SlapColors.Void.copy(alpha = 0.78f))
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    text = beat.toString(),
                                    style = TextStyle(
                                        fontFamily = SpaceGroteskFamily,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 72.sp,
                                        lineHeight = 76.sp,
                                        fontFeatureSettings = "tnum"
                                    ),
                                    color = SlapColors.AcidLime
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = "Get ready · ${formatMs(state.voiceoverMaxDurationMs)}",
                                    style = SlapTabularStyle,
                                    color = SlapColors.InkMuted
                                )
                                Spacer(modifier = Modifier.height(18.dp))
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(SlapColors.Deck)
                                        .border(1.dp, SlapColors.Hairline, RoundedCornerShape(10.dp))
                                        .clickable {
                                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            viewModel.cancelVoiceCountdown()
                                        }
                                        .padding(horizontal = 18.dp, vertical = 8.dp)
                                ) {
                                    Text(
                                        text = "Cancel",
                                        style = SlapTypography.labelLarge,
                                        color = SlapColors.InkPrimary
                                    )
                                }
                            }
                        }
                    }

                    // Live encoding telemetry overlay
                    state.encodingStatus?.let { status ->
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .fillMaxSize()
                                .background(SlapColors.Void.copy(alpha = 0.78f))
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                CircularProgressIndicator(color = SlapColors.AcidLime, strokeWidth = 2.5.dp)
                                Spacer(modifier = Modifier.height(10.dp))
                                Text(status, style = SlapTabularStyle, color = SlapColors.InkPrimary)
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // 4-Tab Tool Selector Rail
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
            ) {
                AnimatedStudioTab.entries.forEach { tab ->
                    val selected = state.activeTab == tab
                    val showSoundDot = tab == AnimatedStudioTab.SOUND &&
                        (state.isRecording || state.isCountdownActive || state.hasAttachedSound)
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .weight(1f)
                            .height(36.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (selected) SlapColors.AcidLime else SlapColors.Deck)
                            .border(
                                1.dp,
                                if (selected) SlapColors.AcidLime else SlapColors.Hairline,
                                RoundedCornerShape(10.dp)
                            )
                            .clickable {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                viewModel.selectTab(tab)
                            }
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Text(
                                text = tab.label,
                                style = SlapTypography.labelLarge,
                                color = if (selected) SlapColors.AcidLimeInk else SlapColors.InkPrimary
                            )
                            if (showSoundDot) {
                                Spacer(modifier = Modifier.width(5.dp))
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(
                                            when {
                                                state.isRecording -> SlapColors.SignalRed
                                                selected -> SlapColors.AcidLimeInk
                                                else -> SlapColors.AcidLime
                                            }
                                        )
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            HorizontalDivider(color = SlapColors.Hairline, thickness = 1.dp)

            // Active Tool Control Panel
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                when (state.activeTab) {
                    AnimatedStudioTab.TRIM -> {
                        if (state.isExistingAnimatedWebp) {
                            ExistingAnimatedStickerBanner(onReplaceClip = ::launchMediaPicker)
                        } else {
                            AnimatedTrimPanel(
                                state = state,
                                playheadMs = previewPlayheadMs,
                                onTrimChanged = viewModel::updateTrimRange,
                                onFirstFrameChanged = viewModel::setFirstFrameMs,
                                onSpeedSelect = {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    viewModel.setPlaybackSpeed(it)
                                },
                                onLoopModeSelect = {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    viewModel.setLoopMode(it)
                                }
                            )
                        }
                    }

                    AnimatedStudioTab.FRAME -> {
                        if (state.isExistingAnimatedWebp) {
                            ExistingAnimatedStickerBanner(onReplaceClip = ::launchMediaPicker)
                        } else {
                            AnimatedFramePanel(
                                fitMode = state.frameFitMode,
                                cornerRadiusPx = state.cornerRadiusPx,
                                onFitModeSelect = {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    viewModel.setFrameFitMode(it)
                                },
                                onCornerRadiusChange = viewModel::setCornerRadiusPx
                            )
                        }
                    }

                    AnimatedStudioTab.TEXT -> {
                        if (state.isExistingAnimatedWebp) {
                            ExistingAnimatedStickerBanner(onReplaceClip = ::launchMediaPicker)
                        } else {
                            TextOverlayPanel(
                                currentOverlay = state.textOverlays.firstOrNull { it.id == state.selectedTextId }
                                    ?: state.textOverlays.lastOrNull(),
                                onApply = { text, style, fg, stroke ->
                                    viewModel.addOrUpdateTextOverlay(text, style, fg, stroke)
                                },
                                onRemove = viewModel::removeSelectedTextOverlay
                            )
                        }
                    }

                    AnimatedStudioTab.SOUND -> AnimatedSoundTrackPanel(
                        state = state,
                        onSelectMode = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            viewModel.selectSoundMode(it)
                        },
                        onSelectAudioFx = viewModel::selectAudioFx,
                        onTrimCustomAudio = viewModel::updateCustomAudioTrim,
                        onToggleAudioPreview = viewModel::toggleAudioPreview,
                        onImportAudio = ::launchAudioPicker,
                        onStartRecord = {
                            val granted = ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.RECORD_AUDIO
                            ) == PackageManager.PERMISSION_GRANTED
                            if (granted) {
                                viewModel.startVoiceRecording()
                            } else {
                                pendingAutoRecord = true
                                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        },
                        onStopRecord = viewModel::stopVoiceRecording,
                        onCancelCountdown = viewModel::cancelVoiceCountdown,
                        onClearCustomAudio = viewModel::clearCustomAudio
                    )
                }
            }
        }
    }

    if (showEmojiSheet) {
        EmojiPickerSheet(
            selectedEmojis = state.emojis,
            onEmojisChanged = viewModel::setEmojis,
            onDismiss = { showEmojiSheet = false }
        )
    }

    if (showDiscardDialog) {
        DiscardChangesDialog(
            onKeepEditing = { showDiscardDialog = false },
            onDiscard = {
                showDiscardDialog = false
                exitStudio()
            }
        )
    }
}

@Composable
private fun ExistingAnimatedStickerBanner(onReplaceClip: () -> Unit) {
    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(SlapColors.Deck)
            .border(1.dp, SlapColors.Hairline, RoundedCornerShape(12.dp))
            .padding(14.dp)
    ) {
        Text(
            text = "Update emojis or Sound directly, or replace the clip to re-trim and re-style video.",
            style = SlapTypography.bodyMedium,
            color = SlapColors.InkMuted
        )
        Button(
            onClick = onReplaceClip,
            colors = ButtonDefaults.buttonColors(
                containerColor = SlapColors.Void,
                contentColor = SlapColors.AcidLime
            ),
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(40.dp)
                .border(1.dp, SlapColors.Hairline, RoundedCornerShape(10.dp))
        ) {
            Icon(Icons.Rounded.VideoLibrary, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("Replace Clip", style = SlapTypography.labelLarge)
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun SyncedVideoPreview(
    file: File,
    startMs: Long,
    endMs: Long,
    playbackSpeed: PlaybackSpeed,
    squareCrop: Boolean,
    muteOriginalAudio: Boolean,
    playWhenReady: Boolean = true,
    initialPositionMs: Long = 0L,
    restartToken: Int = 0,
    onPlaybackPositionMs: (Long) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val safeStart = startMs.coerceAtLeast(0L)
    val safeEnd = endMs.coerceAtLeast(safeStart + 100L)
    val safeInitialPos = initialPositionMs.coerceIn(0L, (safeEnd - safeStart - 16L).coerceAtLeast(0L))
    val currentOnPosition by rememberUpdatedState(onPlaybackPositionMs)

    val player = remember(file.absolutePath, safeStart, safeEnd) {
        try {
            ExoPlayer.Builder(context).build().apply {
                val mediaItem = MediaItem.Builder()
                    .setUri(Uri.fromFile(file))
                    .setClippingConfiguration(
                        MediaItem.ClippingConfiguration.Builder()
                            .setStartPositionMs(safeStart)
                            .setEndPositionMs(safeEnd)
                            .build()
                    )
                    .build()
                setMediaItem(mediaItem)
                repeatMode = Player.REPEAT_MODE_ALL
                volume = if (muteOriginalAudio) 0f else 1f
                setPlaybackSpeed(playbackSpeed.factor.toFloat())
                seekTo(safeInitialPos)
                prepare()
                this.playWhenReady = playWhenReady
            }
        } catch (_: Throwable) {
            null
        }
    }

    if (player == null) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = modifier.background(SlapColors.Void)
        ) {
            Text("Video preview unavailable", style = SlapTypography.bodyMedium, color = SlapColors.InkMuted)
        }
        return
    }

    LaunchedEffect(player, muteOriginalAudio) {
        try {
            player.volume = if (muteOriginalAudio) 0f else 1f
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
        }
    }

    LaunchedEffect(player, playbackSpeed) {
        try {
            player.setPlaybackSpeed(playbackSpeed.factor.toFloat())
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
        }
    }

    LaunchedEffect(player, playWhenReady, restartToken, safeInitialPos) {
        try {
            if (playWhenReady) {
                player.seekTo(safeInitialPos)
                player.playWhenReady = true
                player.play()
            } else {
                player.playWhenReady = false
                player.pause()
                player.seekTo(safeInitialPos)
            }
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
        }
    }

    LaunchedEffect(player, playWhenReady, safeStart, safeEnd) {
        if (!playWhenReady) return@LaunchedEffect
        try {
            while (true) {
                val pos = (safeStart + player.currentPosition.coerceAtLeast(0L))
                    .coerceIn(safeStart, safeEnd)
                currentOnPosition(pos)
                delay(50L)
            }
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
        }
    }

    DisposableEffect(player) {
        onDispose {
            try {
                player.release()
            } catch (_: Throwable) {
            }
        }
    }

    AndroidView(
        factory = { ctx ->
            val inflated = LayoutInflater.from(ctx)
                .inflate(R.layout.view_slap_texture_player, FrameLayout(ctx), false) as PlayerView
            inflated.apply {
                useController = false
                resizeMode = if (squareCrop) {
                    AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                } else {
                    AspectRatioFrameLayout.RESIZE_MODE_FIT
                }
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                this.player = player
            }
        },
        update = { view ->
            view.player = player
            view.resizeMode = if (squareCrop) {
                AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            } else {
                AspectRatioFrameLayout.RESIZE_MODE_FIT
            }
        },
        modifier = modifier
    )
}

@Composable
private fun AnimatedTrimPanel(
    state: AnimatedStudioUiState,
    playheadMs: Long? = null,
    onTrimChanged: (Long, Long) -> Unit,
    onFirstFrameChanged: (Long) -> Unit,
    onSpeedSelect: (PlaybackSpeed) -> Unit,
    onLoopModeSelect: (LoopMode) -> Unit
) {
    val haptics = LocalHapticFeedback.current
    val safeDuration = state.sourceDurationMs.coerceAtLeast(100L)
    val minSpan = min(300L, safeDuration)
    val maxSourceSpan = state.maxSourceSpanMs.coerceAtLeast(minSpan)
    val clampedStart = state.trimStartMs.coerceIn(0L, (safeDuration - minSpan).coerceAtLeast(0L))
    val clampedEnd = state.trimEndMs.coerceIn(
        min(safeDuration, clampedStart + minSpan),
        min(safeDuration, clampedStart + maxSourceSpan).coerceAtLeast(min(safeDuration, clampedStart + minSpan))
    )
    val clampedFirst = state.firstFrameMs.coerceIn(clampedStart, clampedEnd)

    val startFrac = (clampedStart.toFloat() / safeDuration).coerceIn(0f, 1f)
    val endFrac = (clampedEnd.toFloat() / safeDuration).coerceIn(startFrac, 1f)
    val firstFrac = (clampedFirst.toFloat() / safeDuration).coerceIn(startFrac, endFrac)
    val playheadFrac = if (playheadMs != null && state.isSyncedPreviewPlaying) {
        (playheadMs.toFloat() / safeDuration).coerceIn(startFrac, endFrac)
    } else {
        null
    }

    // Keep live trim state readable inside pointerInput without restarting drags mid-gesture!
    val currentStart by rememberUpdatedState(clampedStart)
    val currentEnd by rememberUpdatedState(clampedEnd)
    val currentFirst by rememberUpdatedState(clampedFirst)
    val currentOnTrim by rememberUpdatedState(onTrimChanged)
    val currentOnFirstFrame by rememberUpdatedState(onFirstFrameChanged)

    // 1 = left trim handle, 2 = right trim handle, 3 = first-frame pin, 4 = center window pan
    var draggingTarget by remember { mutableIntStateOf(0) }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "${formatTimecode(clampedStart)} – ${formatTimecode(clampedEnd)}",
                style = SlapTabularStyle,
                color = SlapColors.InkPrimary
            )
            Text(
                text = "Out: ${formatMs(state.effectiveOutputDurationMs)} / 10.0s",
                style = SlapTabularStyle,
                color = SlapColors.AcidLime
            )
        }

        // Filmstrip + Loading Shimmer / GIF Tick Grid + Dual-Handle Trimmer + Playhead + Frame 1 Marker
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(62.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(SlapColors.Deck)
                .border(1.dp, SlapColors.Hairline, RoundedCornerShape(10.dp))
                .systemGestureExclusion()
        ) {
            if (state.filmstripFrames.isNotEmpty()) {
                Row(modifier = Modifier.fillMaxSize()) {
                    state.filmstripFrames.forEach { frame ->
                        val bmp = remember(frame) { frame.asImageBitmap() }
                        Image(
                            bitmap = bmp,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                        )
                    }
                }
            } else if (state.isLoadingFilmstrip) {
                val shimmerTransition = rememberInfiniteTransition(label = "filmstrip_shimmer")
                val shimmerAlpha by shimmerTransition.animateFloat(
                    initialValue = 0.35f,
                    targetValue = 0.8f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(durationMillis = 700),
                        repeatMode = RepeatMode.Reverse
                    ),
                    label = "filmstrip_shimmer_alpha"
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(1.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    repeat(8) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .alpha(shimmerAlpha)
                                .background(SlapColors.SurfaceElevated)
                        )
                    }
                }
            }

            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(safeDuration, maxSourceSpan) {
                        detectHorizontalDragGestures(
                            onDragStart = { offset ->
                                val w = size.width.coerceAtLeast(1).toFloat()
                                val leftPx = (currentStart.toFloat() / safeDuration) * w
                                val rightPx = (currentEnd.toFloat() / safeDuration) * w
                                val firstPx = (currentFirst.toFloat() / safeDuration) * w
                                val hitSlopPx = 18.dp.toPx()
                                val dLeft = abs(offset.x - leftPx)
                                val dRight = abs(offset.x - rightPx)
                                val dFirst = abs(offset.x - firstPx)
                                draggingTarget = when {
                                    dFirst <= hitSlopPx * 0.85f && dFirst < dLeft && dFirst < dRight -> 3
                                    dLeft <= hitSlopPx && dLeft <= dRight -> 1
                                    dRight <= hitSlopPx -> 2
                                    offset.x in leftPx..rightPx -> 4
                                    dLeft <= dRight -> 1
                                    else -> 2
                                }
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            },
                            onDragEnd = { draggingTarget = 0 },
                            onDragCancel = { draggingTarget = 0 },
                            onHorizontalDrag = { change, dragAmount ->
                                change.consume()
                                val w = size.width.coerceAtLeast(1).toFloat()
                                val deltaMs = ((dragAmount / w) * safeDuration).toLong()
                                if (deltaMs == 0L) return@detectHorizontalDragGestures
                                when (draggingTarget) {
                                    1 -> {
                                        val maxStart = (currentEnd - minSpan).coerceAtLeast(0L)
                                        val newStart = (currentStart + deltaMs).coerceIn(0L, maxStart)
                                        val minEnd = min(safeDuration, newStart + minSpan)
                                        val maxEnd = min(safeDuration, newStart + maxSourceSpan).coerceAtLeast(minEnd)
                                        val newEnd = currentEnd.coerceIn(minEnd, maxEnd)
                                        currentOnTrim(newStart, newEnd)
                                    }
                                    2 -> {
                                        val minEnd = min(safeDuration, currentStart + minSpan)
                                        val maxEnd = min(safeDuration, currentStart + maxSourceSpan).coerceAtLeast(minEnd)
                                        val newEnd = (currentEnd + deltaMs).coerceIn(minEnd, maxEnd)
                                        currentOnTrim(currentStart, newEnd)
                                    }
                                    3 -> {
                                        currentOnFirstFrame((currentFirst + deltaMs).coerceIn(currentStart, currentEnd))
                                    }
                                    4 -> {
                                        val span = (currentEnd - currentStart).coerceIn(minSpan, maxSourceSpan)
                                        val maxStart = (safeDuration - span).coerceAtLeast(0L)
                                        val newStart = (currentStart + deltaMs).coerceIn(0L, maxStart)
                                        currentOnTrim(newStart, (newStart + span).coerceAtMost(safeDuration))
                                    }
                                }
                            }
                        )
                    }
            ) {
                // Clean subtle tick grid when rendering GIF or when filmstrip thumbnails are unavailable
                if (state.filmstripFrames.isEmpty() && !state.isLoadingFilmstrip) {
                    val tickCount = 16
                    val tickStroke = 1.dp.toPx()
                    for (i in 1 until tickCount) {
                        val x = (size.width * i) / tickCount.toFloat()
                        val isMajor = i % 4 == 0
                        val tickH = if (isMajor) size.height * 0.42f else size.height * 0.22f
                        val topY = (size.height - tickH) / 2f
                        drawLine(
                            color = if (isMajor) SlapColors.BorderSubtle else SlapColors.Hairline,
                            start = Offset(x, topY),
                            end = Offset(x, topY + tickH),
                            strokeWidth = tickStroke
                        )
                    }
                }

                val leftX = startFrac * size.width
                val rightX = endFrac * size.width
                val firstX = firstFrac * size.width

                drawRect(
                    color = SlapColors.Void.copy(alpha = 0.72f),
                    topLeft = Offset.Zero,
                    size = Size(leftX, size.height)
                )
                drawRect(
                    color = SlapColors.Void.copy(alpha = 0.72f),
                    topLeft = Offset(rightX, 0f),
                    size = Size((size.width - rightX).coerceAtLeast(0f), size.height)
                )

                drawRoundRect(
                    color = SlapColors.AcidLime,
                    topLeft = Offset(leftX, 1.dp.toPx()),
                    size = Size((rightX - leftX).coerceAtLeast(4f), size.height - 2.dp.toPx()),
                    cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx()),
                    style = Stroke(width = 2.dp.toPx())
                )

                val handleW = 10.dp.toPx()
                val leftHandleX = (leftX - handleW / 2f).coerceIn(0f, size.width - handleW)
                val rightHandleX = (rightX - handleW / 2f).coerceIn(0f, size.width - handleW)
                drawRoundRect(
                    color = SlapColors.AcidLime,
                    topLeft = Offset(leftHandleX, 0f),
                    size = Size(handleW, size.height),
                    cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                )
                drawRoundRect(
                    color = SlapColors.AcidLime,
                    topLeft = Offset(rightHandleX, 0f),
                    size = Size(handleW, size.height),
                    cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                )

                // Tactile grip ticks on left/right trim handles
                val gripStroke = 1.5.dp.toPx()
                val gripHalfH = 7.dp.toPx()
                val midY = size.height / 2f
                drawLine(
                    color = SlapColors.AcidLimeInk,
                    start = Offset(leftHandleX + handleW / 2f, midY - gripHalfH),
                    end = Offset(leftHandleX + handleW / 2f, midY + gripHalfH),
                    strokeWidth = gripStroke
                )
                drawLine(
                    color = SlapColors.AcidLimeInk,
                    start = Offset(rightHandleX + handleW / 2f, midY - gripHalfH),
                    end = Offset(rightHandleX + handleW / 2f, midY + gripHalfH),
                    strokeWidth = gripStroke
                )

                // Frame 1 pin (white line + top diamond)
                drawLine(
                    color = SlapColors.InkPrimary,
                    start = Offset(firstX, 0f),
                    end = Offset(firstX, size.height),
                    strokeWidth = 2.dp.toPx()
                )
                val d = 6.dp.toPx()
                val diamond = Path().apply {
                    moveTo(firstX, 0f)
                    lineTo(firstX + d, d)
                    lineTo(firstX, d * 2f)
                    lineTo(firstX - d, d)
                    close()
                }
                drawPath(diamond, color = SlapColors.InkPrimary)

                // Live playback playhead indicator (#CCFF00 vertical line + bottom dot cap)
                playheadFrac?.let { frac ->
                    val playX = (frac * size.width).coerceIn(0f, size.width)
                    val dotR = 3.5.dp.toPx()
                    drawLine(
                        color = SlapColors.AcidLime,
                        start = Offset(playX, 2.dp.toPx()),
                        end = Offset(playX, size.height - dotR),
                        strokeWidth = 2.dp.toPx()
                    )
                    drawCircle(
                        color = SlapColors.AcidLime,
                        radius = dotR,
                        center = Offset(playX, size.height - dotR)
                    )
                }
            }
        }

        // First Frame Fine Scrub Slider — range ALWAYS has endInclusive > start
        val sliderStart = clampedStart.toFloat()
        val sliderEnd = max(sliderStart + 100f, clampedEnd.toFloat())
        val sliderValue = clampedFirst.toFloat().coerceIn(sliderStart, sliderEnd)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(
                imageVector = Icons.Rounded.Flag,
                contentDescription = null,
                tint = SlapColors.AcidLime,
                modifier = Modifier.size(15.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "Frame 1",
                style = SlapTypography.labelMedium,
                color = SlapColors.InkMuted,
                modifier = Modifier.width(54.dp)
            )
            Slider(
                value = sliderValue,
                onValueChange = { onFirstFrameChanged(it.toLong()) },
                valueRange = sliderStart..sliderEnd,
                colors = SliderDefaults.colors(
                    thumbColor = SlapColors.InkPrimary,
                    activeTrackColor = SlapColors.InkPrimary,
                    inactiveTrackColor = SlapColors.Hairline
                ),
                modifier = Modifier
                    .weight(1f)
                    .height(30.dp)
                    .systemGestureExclusion()
            )
            Text(
                text = formatTimecode(clampedFirst),
                style = SlapTabularStyle,
                color = SlapColors.InkPrimary,
                modifier = Modifier.width(44.dp)
            )
        }

        // Speed Pills: 0.5x / 1x / 1.5x / 2x
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "Speed",
                style = SlapTypography.labelMedium,
                color = SlapColors.InkMuted,
                modifier = Modifier.width(46.dp)
            )
            PlaybackSpeed.entries.forEach { speed ->
                val selected = state.playbackSpeed == speed
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .weight(1f)
                        .height(32.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (selected) SlapColors.AcidLime.copy(alpha = 0.16f) else SlapColors.Deck)
                        .border(
                            width = if (selected) 1.5.dp else 1.dp,
                            color = if (selected) SlapColors.AcidLime else SlapColors.Hairline,
                            shape = RoundedCornerShape(8.dp)
                        )
                        .clickable { onSpeedSelect(speed) }
                ) {
                    Text(
                        text = speed.label,
                        style = SlapTabularStyle,
                        color = if (selected) SlapColors.AcidLime else SlapColors.InkPrimary,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }

        // Loop Mode Pills: Loop / Reverse / Boomerang
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "Loop",
                style = SlapTypography.labelMedium,
                color = SlapColors.InkMuted,
                modifier = Modifier.width(46.dp)
            )
            LoopMode.entries.forEach { mode ->
                val selected = state.loopMode == mode
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .weight(1f)
                        .height(32.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (selected) SlapColors.AcidLime.copy(alpha = 0.16f) else SlapColors.Deck)
                        .border(
                            width = if (selected) 1.5.dp else 1.dp,
                            color = if (selected) SlapColors.AcidLime else SlapColors.Hairline,
                            shape = RoundedCornerShape(8.dp)
                        )
                        .clickable { onLoopModeSelect(mode) }
                        .padding(horizontal = 4.dp)
                ) {
                    Text(
                        text = mode.label,
                        style = SlapTypography.labelSmall,
                        color = if (selected) SlapColors.AcidLime else SlapColors.InkPrimary,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun AnimatedFramePanel(
    fitMode: FrameFitMode,
    cornerRadiusPx: Int,
    onFitModeSelect: (FrameFitMode) -> Unit,
    onCornerRadiusChange: (Int) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            FrameModeTile(
                label = "Square Crop",
                icon = Icons.Rounded.CropSquare,
                selected = fitMode == FrameFitMode.SQUARE_CROP,
                onClick = { onFitModeSelect(FrameFitMode.SQUARE_CROP) },
                modifier = Modifier.weight(1f)
            )
            FrameModeTile(
                label = "Fit Transparent",
                icon = Icons.Rounded.FitScreen,
                selected = fitMode == FrameFitMode.FIT_TRANSPARENT,
                onClick = { onFitModeSelect(FrameFitMode.FIT_TRANSPARENT) },
                modifier = Modifier.weight(1f)
            )
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "Corners",
                style = SlapTypography.labelMedium,
                color = SlapColors.InkMuted,
                modifier = Modifier.width(58.dp)
            )
            Slider(
                value = cornerRadiusPx.toFloat(),
                onValueChange = { onCornerRadiusChange(it.roundToInt()) },
                valueRange = 0f..128f,
                colors = SliderDefaults.colors(
                    thumbColor = SlapColors.AcidLime,
                    activeTrackColor = SlapColors.AcidLime,
                    inactiveTrackColor = SlapColors.Hairline
                ),
                modifier = Modifier
                    .weight(1f)
                    .systemGestureExclusion()
            )
            Text(
                text = "${cornerRadiusPx}px",
                style = SlapTabularStyle,
                color = SlapColors.InkPrimary,
                modifier = Modifier.width(44.dp)
            )
        }
    }
}

@Composable
private fun FrameModeTile(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        modifier = modifier
            .height(44.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) SlapColors.AcidLime.copy(alpha = 0.14f) else SlapColors.Deck)
            .border(
                width = if (selected) 1.5.dp else 1.dp,
                color = if (selected) SlapColors.AcidLime else SlapColors.Hairline,
                shape = RoundedCornerShape(10.dp)
            )
            .clickable(onClick = onClick)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (selected) SlapColors.AcidLime else SlapColors.InkMuted,
            modifier = Modifier.size(17.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = label,
            style = SlapTypography.labelLarge,
            color = if (selected) SlapColors.AcidLime else SlapColors.InkPrimary,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun AnimatedSoundTrackPanel(
    state: AnimatedStudioUiState,
    onSelectMode: (AnimatedSoundMode) -> Unit,
    onSelectAudioFx: (AudioFxPreset) -> Unit,
    onTrimCustomAudio: (Long, Long) -> Unit,
    onToggleAudioPreview: () -> Unit,
    onImportAudio: () -> Unit,
    onStartRecord: () -> Unit,
    onStopRecord: () -> Unit,
    onCancelCountdown: () -> Unit,
    onClearCustomAudio: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // 4-Mode Sound Track Selector: Original / Voice / Import / Mute
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            AnimatedSoundMode.entries.forEach { mode ->
                val selected = state.soundMode == mode
                val enabled = !state.isRecording && (mode != AnimatedSoundMode.ORIGINAL || state.sourceHasAudio)
                val icon = when (mode) {
                    AnimatedSoundMode.ORIGINAL -> Icons.AutoMirrored.Rounded.VolumeUp
                    AnimatedSoundMode.RECORD -> Icons.Rounded.Mic
                    AnimatedSoundMode.IMPORT -> Icons.Rounded.AudioFile
                    AnimatedSoundMode.MUTE -> Icons.AutoMirrored.Rounded.VolumeOff
                }
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (selected) SlapColors.AcidLime.copy(alpha = 0.15f) else SlapColors.Deck)
                        .border(
                            width = if (selected) 1.5.dp else 1.dp,
                            color = if (selected) SlapColors.AcidLime else SlapColors.Hairline,
                            shape = RoundedCornerShape(10.dp)
                        )
                        .clickable(enabled = enabled) { onSelectMode(mode) }
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = when {
                            !enabled -> SlapColors.Hairline
                            selected -> SlapColors.AcidLime
                            else -> SlapColors.InkMuted
                        },
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = mode.label,
                        style = SlapTypography.labelSmall,
                        color = when {
                            !enabled -> SlapColors.InkMuted.copy(alpha = 0.45f)
                            selected -> SlapColors.AcidLime
                            else -> SlapColors.InkPrimary
                        }
                    )
                }
            }
        }

        when (state.soundMode) {
            AnimatedSoundMode.ORIGINAL -> {
                SoundStripControl(
                    peaks = emptyList(),
                    durationMs = state.sourceDurationMs.coerceAtLeast(100L),
                    trimStartMs = state.trimStartMs,
                    trimEndMs = state.trimEndMs,
                    maxWindowMs = state.audioMaxWindowMs,
                    isRecording = false,
                    recordingElapsedMs = 0L,
                    liveRecordingPeaks = emptyList(),
                    isPlaying = state.audioPlayback.isPlaying,
                    playbackProgress = state.audioPlayback.progress,
                    hasAudio = state.sourceHasAudio,
                    audioLabel = "Original Clip Audio",
                    encodedOpusSizeBytes = state.masteredOpusSizeBytes,
                    isMasteringAudio = state.isMasteringAudio,
                    audioFx = state.audioFx,
                    onSelectAudioFx = onSelectAudioFx,
                    showCaptureControls = false,
                    showWaveformTrimmer = false,
                    showClearButton = false,
                    onTrimChanged = { _, _ -> },
                    onTogglePlay = onToggleAudioPreview,
                    onImportAudio = {},
                    onStartRecord = {},
                    onStopRecord = {},
                    onClearAudio = {}
                )
            }

            AnimatedSoundMode.RECORD, AnimatedSoundMode.IMPORT -> {
                SoundStripControl(
                    peaks = state.customAudioPeaks,
                    durationMs = state.customAudioDurationMs,
                    trimStartMs = state.customAudioTrimStartMs,
                    trimEndMs = state.customAudioTrimEndMs,
                    maxWindowMs = state.voiceoverMaxDurationMs,
                    isRecording = state.isRecording,
                    recordingElapsedMs = state.recordingElapsedMs,
                    liveRecordingPeaks = state.liveRecordingPeaks,
                    isPlaying = state.audioPlayback.isPlaying,
                    playbackProgress = state.audioPlayback.progress,
                    hasAudio = state.customAudioFile != null,
                    audioLabel = state.customAudioLabel,
                    encodedOpusSizeBytes = state.masteredOpusSizeBytes,
                    isMasteringAudio = state.isMasteringAudio,
                    audioFx = state.audioFx,
                    onSelectAudioFx = onSelectAudioFx,
                    onTrimChanged = onTrimCustomAudio,
                    onTogglePlay = onToggleAudioPreview,
                    onImportAudio = onImportAudio,
                    onStartRecord = onStartRecord,
                    onStopRecord = onStopRecord,
                    onClearAudio = onClearCustomAudio,
                    countdownRemaining = state.voiceCountdownRemaining,
                    onCancelCountdown = onCancelCountdown
                )
            }

            AnimatedSoundMode.MUTE -> {
                Text(
                    text = "Silent animated sticker · no sound file attached",
                    style = SlapTypography.bodyMedium,
                    color = SlapColors.InkMuted,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
            }
        }
    }
}
