package app.slap.stickers.ui.studio

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTransformGestures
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import app.slap.stickers.media.WhatsAppConstraints
import app.slap.stickers.model.AnimatedSoundMode
import app.slap.stickers.model.FrameFitMode
import app.slap.stickers.ui.components.ChatCanvasSurface
import app.slap.stickers.ui.components.SoundStripControl
import app.slap.stickers.ui.components.formatMs
import app.slap.stickers.ui.theme.SlapColors
import app.slap.stickers.ui.theme.SlapTabularStyle
import app.slap.stickers.ui.theme.SlapTypography
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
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
    onSaved: () -> Unit
) {
    LaunchedEffect(packId, stickerId) {
        viewModel.initialize(packId, stickerId)
    }

    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(state.statusMessage) {
        val msg = state.statusMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearStatusMessage()
        }
    }

    DisposableEffect(Unit) {
        onDispose { viewModel.stopSyncedPreview() }
    }

    val mediaPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            viewModel.loadMediaFromUri(uri)
        }
    }

    val audioPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            viewModel.importCustomAudio(uri)
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.showMessage(
            if (granted) "Microphone ready — press and hold to record."
            else "Microphone permission denied."
        )
    }

    Scaffold(
        containerColor = SlapColors.Void,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 8.dp)
            ) {
                IconButton(onClick = {
                    viewModel.stopSyncedPreview()
                    onBack()
                }) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Back",
                        tint = SlapColors.InkPrimary
                    )
                }
                Text(
                    text = "Animated Studio",
                    style = SlapTypography.titleLarge,
                    color = SlapColors.InkPrimary,
                    modifier = Modifier.weight(1f)
                )

                IconButton(
                    onClick = {
                        mediaPicker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                        )
                    }
                ) {
                    Icon(
                        imageVector = Icons.Rounded.VideoLibrary,
                        contentDescription = "Import video or GIF",
                        tint = SlapColors.InkPrimary
                    )
                }

                Spacer(modifier = Modifier.width(4.dp))

                Button(
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        viewModel.saveAnimatedSticker(onSaved)
                    },
                    enabled = state.sourceFile != null && !state.isSaving,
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
                        Text("Save", style = SlapTypography.labelLarge)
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
        ) {
            // Square Preview Canvas with 1-tap Chat Background Toggle & Live Synced Preview button
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
            ) {
                ChatCanvasSurface(
                    mode = state.canvasBackground,
                    onCycleMode = viewModel::cycleCanvasBackground,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f)
                ) {
                    val srcFile = state.sourceFile
                    val clipCornerDp = (state.cornerRadiusPx * 0.6f).dp
                    if (srcFile == null) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .fillMaxSize()
                                .clickable {
                                    mediaPicker.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                                    )
                                }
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
                                .clip(RoundedCornerShape(clipCornerDp))
                        ) {
                            if (state.isGifSource) {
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
                            } else if (state.isSyncedPreviewPlaying) {
                                SyncedVideoPreview(
                                    file = srcFile,
                                    startMs = state.trimStartMs,
                                    endMs = state.trimEndMs,
                                    squareCrop = state.frameFitMode == FrameFitMode.SQUARE_CROP,
                                    muteOriginalAudio = state.soundMode != AnimatedSoundMode.ORIGINAL,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                val frameBmp = state.scrubPreviewFrame ?: state.filmstripFrames.firstOrNull()
                                if (frameBmp != null) {
                                    Image(
                                        bitmap = frameBmp.asImageBitmap(),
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

                            // Interactive Text Overlay layer on top of video/GIF
                            state.overlayPreviewBitmap?.let { overlayBmp ->
                                Image(
                                    bitmap = overlayBmp.asImageBitmap(),
                                    contentDescription = "Text overlay",
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .pointerInput(Unit) {
                                            detectTransformGestures { _, pan, zoom, rotation ->
                                                val w = size.width.coerceAtLeast(1).toFloat()
                                                val h = size.height.coerceAtLeast(1).toFloat()
                                                viewModel.transformSelectedText(
                                                    panXFraction = pan.x / w,
                                                    panYFraction = pan.y / h,
                                                    zoomChange = zoom,
                                                    rotationDelta = rotation
                                                )
                                            }
                                        }
                                )
                            }
                        }

                        // Live Synced Preview Play/Stop Button anchored bottom-start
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
                        Text(
                            text = tab.label,
                            style = SlapTypography.labelLarge,
                            color = if (selected) SlapColors.AcidLimeInk else SlapColors.InkPrimary
                        )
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
                    AnimatedStudioTab.TRIM -> AnimatedTrimPanel(
                        state = state,
                        onTrimChanged = viewModel::updateTrimRange,
                        onFirstFrameChanged = viewModel::setFirstFrameMs
                    )

                    AnimatedStudioTab.FRAME -> AnimatedFramePanel(
                        fitMode = state.frameFitMode,
                        cornerRadiusPx = state.cornerRadiusPx,
                        onFitModeSelect = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            viewModel.setFrameFitMode(it)
                        },
                        onCornerRadiusChange = viewModel::setCornerRadiusPx
                    )

                    AnimatedStudioTab.TEXT -> TextOverlayPanel(
                        currentOverlay = state.textOverlays.firstOrNull { it.id == state.selectedTextId }
                            ?: state.textOverlays.lastOrNull(),
                        onApply = { text, style, fg, stroke ->
                            viewModel.addOrUpdateTextOverlay(text, style, fg, stroke)
                        },
                        onRemove = viewModel::removeSelectedTextOverlay
                    )

                    AnimatedStudioTab.SOUND -> AnimatedSoundTrackPanel(
                        state = state,
                        onSelectMode = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            viewModel.selectSoundMode(it)
                        },
                        onTrimCustomAudio = viewModel::updateCustomAudioTrim,
                        onToggleCustomAudioPreview = viewModel::toggleCustomAudioPreview,
                        onImportAudio = { audioPicker.launch("audio/*") },
                        onStartRecord = {
                            val granted = ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.RECORD_AUDIO
                            ) == PackageManager.PERMISSION_GRANTED
                            if (granted) {
                                viewModel.startVoiceRecording()
                            } else {
                                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        },
                        onStopRecord = viewModel::stopVoiceRecording,
                        onClearCustomAudio = viewModel::clearCustomAudio
                    )
                }
            }
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun SyncedVideoPreview(
    file: File,
    startMs: Long,
    endMs: Long,
    squareCrop: Boolean,
    muteOriginalAudio: Boolean,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val safeStart = startMs.coerceAtLeast(0L)
    val safeEnd = endMs.coerceAtLeast(safeStart + 100L)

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
                prepare()
                playWhenReady = true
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

    LaunchedEffect(muteOriginalAudio) {
        try {
            player.volume = if (muteOriginalAudio) 0f else 1f
        } catch (_: Throwable) {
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
            PlayerView(ctx).apply {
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
    onTrimChanged: (Long, Long) -> Unit,
    onFirstFrameChanged: (Long) -> Unit
) {
    val haptics = LocalHapticFeedback.current
    val safeDuration = state.sourceDurationMs.coerceAtLeast(100L)
    val minSpan = min(300L, safeDuration)
    val clampedStart = state.trimStartMs.coerceIn(0L, (safeDuration - minSpan).coerceAtLeast(0L))
    val clampedEnd = state.trimEndMs.coerceIn(min(safeDuration, clampedStart + minSpan), safeDuration)
    val clampedFirst = state.firstFrameMs.coerceIn(clampedStart, clampedEnd)

    val startFrac = (clampedStart.toFloat() / safeDuration).coerceIn(0f, 1f)
    val endFrac = (clampedEnd.toFloat() / safeDuration).coerceIn(startFrac, 1f)
    val firstFrac = (clampedFirst.toFloat() / safeDuration).coerceIn(startFrac, endFrac)

    // 1 = left trim handle, 2 = right trim handle, 3 = first-frame pin
    var draggingTarget by remember { mutableIntStateOf(0) }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "${formatMs(clampedStart)} – ${formatMs(clampedEnd)}",
                style = SlapTabularStyle,
                color = SlapColors.InkPrimary
            )
            Text(
                text = "${formatMs((clampedEnd - clampedStart).coerceAtLeast(0L))} / 10.0s max",
                style = SlapTabularStyle,
                color = SlapColors.AcidLime
            )
        }

        // Filmstrip + Dual-Handle Trimmer + First Frame Marker
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(62.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(SlapColors.Deck)
                .border(1.dp, SlapColors.Hairline, RoundedCornerShape(10.dp))
        ) {
            if (state.filmstripFrames.isNotEmpty()) {
                Row(modifier = Modifier.fillMaxSize()) {
                    state.filmstripFrames.forEach { frame ->
                        Image(
                            bitmap = frame.asImageBitmap(),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                        )
                    }
                }
            }

            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(safeDuration, clampedStart, clampedEnd, clampedFirst) {
                        detectHorizontalDragGestures(
                            onDragStart = { offset ->
                                val frac = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                val dLeft = abs(frac - startFrac)
                                val dRight = abs(frac - endFrac)
                                val dFirst = abs(frac - firstFrac)
                                draggingTarget = when {
                                    dFirst < 0.06f && dFirst <= dLeft && dFirst <= dRight -> 3
                                    dLeft <= dRight -> 1
                                    else -> 2
                                }
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            },
                            onDragEnd = { draggingTarget = 0 },
                            onDragCancel = { draggingTarget = 0 },
                            onHorizontalDrag = { change, dragAmount ->
                                change.consume()
                                val deltaMs = ((dragAmount / size.width.coerceAtLeast(1)) * safeDuration).toLong()
                                when (draggingTarget) {
                                    1 -> {
                                        val maxStart = (clampedEnd - minSpan).coerceAtLeast(0L)
                                        val newStart = (clampedStart + deltaMs).coerceIn(0L, maxStart)
                                        val minEnd = min(safeDuration, newStart + minSpan)
                                        val maxEnd = min(safeDuration, newStart + WhatsAppConstraints.MAX_ANIMATED_DURATION_MS).coerceAtLeast(minEnd)
                                        val newEnd = clampedEnd.coerceIn(minEnd, maxEnd)
                                        onTrimChanged(newStart, newEnd)
                                    }
                                    2 -> {
                                        val minEnd = min(safeDuration, clampedStart + minSpan)
                                        val maxEnd = min(safeDuration, clampedStart + WhatsAppConstraints.MAX_ANIMATED_DURATION_MS).coerceAtLeast(minEnd)
                                        val newEnd = (clampedEnd + deltaMs).coerceIn(minEnd, maxEnd)
                                        onTrimChanged(clampedStart, newEnd)
                                    }
                                    3 -> {
                                        onFirstFrameChanged((clampedFirst + deltaMs).coerceIn(clampedStart, clampedEnd))
                                    }
                                }
                            }
                        )
                    }
            ) {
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
                drawRoundRect(
                    color = SlapColors.AcidLime,
                    topLeft = Offset((leftX - handleW / 2f).coerceIn(0f, size.width - handleW), 0f),
                    size = Size(handleW, size.height),
                    cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                )
                drawRoundRect(
                    color = SlapColors.AcidLime,
                    topLeft = Offset((rightX - handleW / 2f).coerceIn(0f, size.width - handleW), 0f),
                    size = Size(handleW, size.height),
                    cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                )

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
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "Frame 1",
                style = SlapTypography.labelMedium,
                color = SlapColors.InkMuted,
                modifier = Modifier.width(56.dp)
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
                modifier = Modifier.weight(1f)
            )
            Text(
                text = formatMs(clampedFirst),
                style = SlapTabularStyle,
                color = SlapColors.InkPrimary,
                modifier = Modifier.width(42.dp)
            )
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
                modifier = Modifier.weight(1f)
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
            color = if (selected) SlapColors.AcidLime else SlapColors.InkPrimary
        )
    }
}

@Composable
private fun AnimatedSoundTrackPanel(
    state: AnimatedStudioUiState,
    onSelectMode: (AnimatedSoundMode) -> Unit,
    onTrimCustomAudio: (Long, Long) -> Unit,
    onToggleCustomAudioPreview: () -> Unit,
    onImportAudio: () -> Unit,
    onStartRecord: () -> Unit,
    onStopRecord: () -> Unit,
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
                val enabled = mode != AnimatedSoundMode.ORIGINAL || state.sourceHasAudio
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
                        .height(52.dp)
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
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(SlapColors.Deck)
                        .border(1.dp, SlapColors.Hairline, RoundedCornerShape(12.dp))
                        .padding(14.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(SlapColors.AcidLime)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = "Synced video audio (${formatMs(state.trimmedDurationMs)}) · auto-mastered to Ogg Opus",
                        style = SlapTypography.bodyMedium,
                        color = SlapColors.InkPrimary
                    )
                }
            }

            AnimatedSoundMode.RECORD, AnimatedSoundMode.IMPORT -> {
                SoundStripControl(
                    peaks = state.customAudioPeaks,
                    durationMs = state.customAudioDurationMs,
                    trimStartMs = state.customAudioTrimStartMs,
                    trimEndMs = state.customAudioTrimEndMs,
                    maxWindowMs = state.trimmedDurationMs.coerceIn(1_000L, WhatsAppConstraints.MAX_SOUND_DURATION_MS),
                    isRecording = state.isRecording,
                    recordingElapsedMs = state.recordingElapsedMs,
                    liveRecordingPeaks = state.liveRecordingPeaks,
                    isPlaying = state.audioPlayback.isPlaying,
                    playbackProgress = state.audioPlayback.progress,
                    hasAudio = state.customAudioFile != null,
                    audioLabel = state.customAudioLabel,
                    onTrimChanged = onTrimCustomAudio,
                    onTogglePlay = onToggleCustomAudioPreview,
                    onImportAudio = onImportAudio,
                    onStartRecord = onStartRecord,
                    onStopRecord = onStopRecord,
                    onClearAudio = onClearCustomAudio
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
