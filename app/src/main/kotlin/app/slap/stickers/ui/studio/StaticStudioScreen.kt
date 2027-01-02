package app.slap.stickers.ui.studio

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Brush
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Circle
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.RoundedCorner
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.slap.stickers.model.AudioFxPreset
import app.slap.stickers.model.CutoutMode
import app.slap.stickers.model.TextOverlayState
import app.slap.stickers.model.TextOverlayStyle
import app.slap.stickers.ui.components.CenterSnapState
import app.slap.stickers.ui.components.ChatCanvasSurface
import app.slap.stickers.ui.components.DiscardChangesDialog
import app.slap.stickers.ui.components.EmojiPickerSheet
import app.slap.stickers.ui.components.EmojiTagPill
import app.slap.stickers.ui.components.SlapSlider
import app.slap.stickers.ui.components.SlapSnackbarHost
import app.slap.stickers.ui.components.SlapStudioTabRail
import app.slap.stickers.ui.components.SoundStripControl
import app.slap.stickers.ui.components.TextCenterSnapGuides
import app.slap.stickers.ui.components.TextSnapHelper
import app.slap.stickers.ui.components.detectTextTransformGestures
import app.slap.stickers.ui.preview.PreviewStickerArt
import app.slap.stickers.ui.preview.SLAP_PREVIEW_HEIGHT_DP
import app.slap.stickers.ui.preview.SLAP_PREVIEW_WIDTH_DP
import app.slap.stickers.ui.preview.SlapPreviewFixtures
import app.slap.stickers.ui.preview.SlapPreviewPhoneFrame
import app.slap.stickers.ui.theme.SlapColors
import app.slap.stickers.ui.theme.SlapEyebrowStyle
import app.slap.stickers.ui.theme.SlapRadii
import app.slap.stickers.ui.theme.SlapTabularStrongStyle
import app.slap.stickers.ui.theme.SlapTabularStyle
import app.slap.stickers.ui.theme.SlapTypography
import androidx.compose.ui.text.style.TextAlign
import java.io.File
import kotlin.math.roundToInt

private val OutlineSwatches = listOf(
    0xFFFFFFFF.toInt(),
    0xFFCCFF00.toInt(),
    0xFF0A0A0C.toInt(),
    0xFFFF3B5C.toInt(),
    0xFF00E5FF.toInt(),
    0xFFFFD600.toInt()
)

@Composable
fun StaticStudioScreen(
    packId: String,
    stickerId: String?,
    viewModel: StaticStudioViewModel,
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
    var isPeekingOriginal by remember { mutableStateOf(false) }
    var textSnapState by remember { mutableStateOf(CenterSnapState()) }

    val latestState by rememberUpdatedState(state)
    val snapThresholdPx = with(density) { TextSnapHelper.DEFAULT_SNAP_THRESHOLD_DP.dp.toPx() }

    LaunchedEffect(state.activeTab, state.sourceBitmap) {
        isPeekingOriginal = false
    }

    fun exitStudio() {
        viewModel.stopVoiceRecording()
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

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                viewModel.stopVoiceRecording()
                viewModel.stopAudioPreview()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.stopVoiceRecording()
            viewModel.stopAudioPreview()
        }
    }

    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            viewModel.loadImageFromUri(uri)
        }
    }

    val audioPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importAudioFromUri(uri)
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

    fun launchPhotoPicker() {
        try {
            photoPicker.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
        } catch (_: ActivityNotFoundException) {
            viewModel.showMessage("No photo picker available on this device.")
        }
    }

    fun launchAudioPicker() {
        try {
            audioPicker.launch(arrayOf("audio/*"))
        } catch (_: ActivityNotFoundException) {
            viewModel.showMessage("No audio file picker available on this device.")
        }
    }

    // Track active touch position for the magnifying loupe during manual brush edits
    var loupeTouchPos by remember { mutableStateOf<Offset?>(null) }
    var canvasPxSize by remember { mutableStateOf(IntSize.Zero) }
    val isEditing = state.editingStickerId != null

    StaticStudioScreenContent(
        state = state,
        isPeekingOriginal = isPeekingOriginal,
        onPeekOriginalChanged = { isPeekingOriginal = it },
        textSnapState = textSnapState,
        onTextSnapStateChanged = { textSnapState = it },
        loupeTouchPos = loupeTouchPos,
        onLoupeTouchPosChanged = { loupeTouchPos = it },
        canvasPxSize = canvasPxSize,
        onCanvasPxSizeChanged = { canvasPxSize = it },
        snackbarHostState = snackbarHostState,
        onBack = ::requestBack,
        onPickPhoto = ::launchPhotoPicker,
        onSave = {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            viewModel.saveSticker(onSaved)
        },
        onCycleCanvasBackground = viewModel::cycleCanvasBackground,
        onOpenEmojiSheet = { showEmojiSheet = true },
        onBeginBrushStroke = viewModel::beginBrushStroke,
        onAppendBrushPoint = viewModel::appendBrushPoint,
        onCommitBrushStroke = viewModel::commitBrushStroke,
        onSetSelectedTextTransform = viewModel::setSelectedTextTransform,
        onSelectTab = { tab ->
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            viewModel.selectTab(tab)
        },
        onSelectCutoutMode = { mode ->
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            viewModel.selectCutoutMode(mode)
        },
        onSelectBrush = { tool ->
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            viewModel.setBrushTool(tool)
        },
        onBrushSizeChange = viewModel::setBrushRadius,
        onUndo = viewModel::undoStroke,
        onRedo = viewModel::redoStroke,
        onOutlineWidthChange = viewModel::setOutlineWidth,
        onOutlineColorSelect = { argb ->
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            viewModel.setOutlineColor(argb)
        },
        onApplyTextOverlay = viewModel::addOrUpdateTextOverlay,
        onRemoveTextOverlay = viewModel::removeSelectedTextOverlay,
        onSelectAudioFx = viewModel::selectAudioFx,
        onAudioTrimChanged = viewModel::updateAudioTrim,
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
        onClearAudio = viewModel::clearAudio
    )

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
fun StaticStudioScreenContent(
    state: StaticStudioUiState,
    isPeekingOriginal: Boolean,
    onPeekOriginalChanged: (Boolean) -> Unit,
    textSnapState: CenterSnapState,
    onTextSnapStateChanged: (CenterSnapState) -> Unit,
    loupeTouchPos: Offset?,
    onLoupeTouchPosChanged: (Offset?) -> Unit,
    canvasPxSize: IntSize,
    onCanvasPxSizeChanged: (IntSize) -> Unit,
    snackbarHostState: SnackbarHostState,
    onBack: () -> Unit,
    onPickPhoto: () -> Unit,
    onSave: () -> Unit,
    onCycleCanvasBackground: () -> Unit,
    onOpenEmojiSheet: () -> Unit,
    onBeginBrushStroke: (Float, Float) -> Unit,
    onAppendBrushPoint: (Float, Float) -> Unit,
    onCommitBrushStroke: () -> Unit,
    onSetSelectedTextTransform: (Float, Float, Float, Float) -> Unit,
    onSelectTab: (StaticStudioTab) -> Unit,
    onSelectCutoutMode: (CutoutMode) -> Unit,
    onSelectBrush: (StaticBrushTool) -> Unit,
    onBrushSizeChange: (Float) -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onOutlineWidthChange: (Float) -> Unit,
    onOutlineColorSelect: (Int) -> Unit,
    onApplyTextOverlay: (String, TextOverlayStyle, Int, Int) -> Unit,
    onRemoveTextOverlay: () -> Unit,
    onSelectAudioFx: (AudioFxPreset) -> Unit,
    onAudioTrimChanged: (Long, Long) -> Unit,
    onToggleAudioPreview: () -> Unit,
    onImportAudio: () -> Unit,
    onStartRecord: () -> Unit,
    onStopRecord: () -> Unit,
    onClearAudio: () -> Unit,
    modifier: Modifier = Modifier,
    previewCanvasContent: (@Composable BoxScope.() -> Unit)? = null
) {
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val latestState by rememberUpdatedState(state)
    val snapThresholdPx = with(density) { TextSnapHelper.DEFAULT_SNAP_THRESHOLD_DP.dp.toPx() }
    val isEditing = state.editingStickerId != null
    val hasSource = state.sourceBitmap != null || previewCanvasContent != null

    Scaffold(
        modifier = modifier,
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
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Back",
                        tint = SlapColors.InkPrimary
                    )
                }
                Text(
                    text = if (isEditing) "Edit Sticker" else "Static Studio",
                    style = SlapTypography.titleLarge,
                    color = SlapColors.InkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                IconButton(
                    onClick = onPickPhoto,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AddPhotoAlternate,
                        contentDescription = "Pick photo",
                        tint = SlapColors.InkPrimary
                    )
                }

                Spacer(modifier = Modifier.width(6.dp))

                Button(
                    onClick = onSave,
                    enabled = hasSource && !state.isSaving,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = SlapColors.AcidLime,
                        contentColor = SlapColors.AcidLimeInk,
                        disabledContainerColor = SlapColors.Deck,
                        disabledContentColor = SlapColors.InkMuted
                    ),
                    shape = SlapRadii.Button,
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    modifier = Modifier
                        .padding(end = 8.dp)
                        .height(44.dp)
                ) {
                    if (state.isSaving) {
                        CircularProgressIndicator(
                            color = SlapColors.AcidLimeInk,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(16.dp)
                        )
                    } else {
                        Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(5.dp))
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
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
            ) {
                ChatCanvasSurface(
                    mode = state.canvasBackground,
                    onCycleMode = onCycleCanvasBackground,
                    topStartContent = {
                        EmojiTagPill(
                            emojis = state.emojis,
                            onClick = onOpenEmojiSheet
                        )
                    },
                    modifier = Modifier
                        .widthIn(max = 324.dp)
                        .fillMaxWidth()
                        .aspectRatio(1f)
                        .onSizeChanged(onCanvasPxSizeChanged)
                ) {
                    val previewBitmap = state.renderedPreview
                    val displayBitmap = if (isPeekingOriginal && state.sourceBitmap != null) {
                        state.sourceBitmap
                    } else {
                        previewBitmap
                    }
                    if (previewCanvasContent != null) {
                        previewCanvasContent()
                    } else if (displayBitmap == null) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .fillMaxSize()
                                .clickable(onClick = onPickPhoto)
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(
                                    imageVector = Icons.Rounded.AddPhotoAlternate,
                                    contentDescription = null,
                                    tint = SlapColors.AcidLime,
                                    modifier = Modifier.size(40.dp)
                                )
                                Spacer(modifier = Modifier.height(10.dp))
                                Text(
                                    text = "Pick Photo",
                                    style = SlapTypography.titleMedium,
                                    color = SlapColors.InkPrimary
                                )
                            }
                        }
                    } else {
                        val isBrushActive = state.brushTool != StaticBrushTool.NONE && !isPeekingOriginal
                        val displayImageBitmap = remember(displayBitmap) { displayBitmap.asImageBitmap() }
                        Image(
                            bitmap = displayImageBitmap,
                            contentDescription = if (isPeekingOriginal) "Original photo" else "Sticker preview",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxSize()
                                .pointerInput(isBrushActive, isPeekingOriginal) {
                                    if (isPeekingOriginal) return@pointerInput
                                    if (isBrushActive) {
                                        detectDragGestures(
                                            onDragStart = { offset ->
                                                onLoupeTouchPosChanged(offset)
                                                val w = size.width.coerceAtLeast(1).toFloat()
                                                val h = size.height.coerceAtLeast(1).toFloat()
                                                onBeginBrushStroke(offset.x / w, offset.y / h)
                                            },
                                            onDrag = { change, _ ->
                                                change.consume()
                                                val pos = change.position
                                                onLoupeTouchPosChanged(pos)
                                                val w = size.width.coerceAtLeast(1).toFloat()
                                                val h = size.height.coerceAtLeast(1).toFloat()
                                                onAppendBrushPoint(pos.x / w, pos.y / h)
                                            },
                                            onDragEnd = {
                                                onLoupeTouchPosChanged(null)
                                                onCommitBrushStroke()
                                            },
                                            onDragCancel = {
                                                onLoupeTouchPosChanged(null)
                                                onCommitBrushStroke()
                                            }
                                        )
                                    } else {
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
                                                onTextSnapStateChanged(activeSnap)
                                            },
                                            onGestureEnd = {
                                                activeSnap = CenterSnapState()
                                                onTextSnapStateChanged(activeSnap)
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
                                                onTextSnapStateChanged(activeSnap)
                                                if (snapped.enteredSnap) {
                                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                }
                                                onSetSelectedTextTransform(
                                                    snapped.offsetXFraction,
                                                    snapped.offsetYFraction,
                                                    zoom,
                                                    rotation
                                                )
                                            }
                                        )
                                    }
                                }
                        )

                        if (!isBrushActive && !isPeekingOriginal) {
                            TextCenterSnapGuides(snapState = textSnapState)
                        }

                        if (isPeekingOriginal) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .padding(10.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(SlapColors.Void.copy(alpha = 0.84f))
                                    .border(1.dp, SlapColors.AcidLime, RoundedCornerShape(8.dp))
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Text(
                                    text = "Original",
                                    style = SlapTypography.labelSmall,
                                    color = SlapColors.AcidLime
                                )
                            }
                        }

                        val touch = loupeTouchPos
                        if (isBrushActive && touch != null && previewBitmap != null && canvasPxSize.width > 0) {
                            MagnifyingLoupe(
                                bitmap = previewBitmap,
                                touchOffset = touch,
                                canvasSize = canvasPxSize,
                                brushRadiusNormalized = state.brushRadiusNormalized,
                                isErase = state.brushTool == StaticBrushTool.ERASE
                            )
                        }
                    }

                    if (state.isRunningCutout) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .fillMaxSize()
                                .background(SlapColors.Void.copy(alpha = 0.65f))
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                CircularProgressIndicator(color = SlapColors.AcidLime, strokeWidth = 2.5.dp)
                                Spacer(modifier = Modifier.height(10.dp))
                                Text("Isolating subject...", style = SlapTypography.labelMedium, color = SlapColors.InkPrimary)
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            SlapStudioTabRail(
                tabs = StaticStudioTab.entries,
                selectedTab = state.activeTab,
                labelOf = { it.label },
                indicatorDotColorOf = { tab ->
                    if (tab == StaticStudioTab.SOUND && (state.isRecording || state.audioSourceFile != null)) {
                        if (state.isRecording) SlapColors.SignalRed else SlapColors.AcidLime
                    } else {
                        null
                    }
                },
                onSelect = onSelectTab,
                modifier = Modifier.padding(horizontal = 16.dp)
            )

            Spacer(modifier = Modifier.height(12.dp))
            HorizontalDivider(color = SlapColors.Hairline, thickness = 1.dp)

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                when (state.activeTab) {
                    StaticStudioTab.CUTOUT -> CutoutPanel(
                        state = state,
                        hasSourceOverride = hasSource,
                        isPeekingOriginal = isPeekingOriginal,
                        onPeekOriginalChanged = onPeekOriginalChanged,
                        onSelectCutoutMode = onSelectCutoutMode,
                        onSelectBrush = onSelectBrush,
                        onBrushSizeChange = onBrushSizeChange,
                        onUndo = onUndo,
                        onRedo = onRedo
                    )

                    StaticStudioTab.OUTLINE -> OutlinePanel(
                        widthPx = state.outlineWidthPx,
                        colorArgb = state.outlineColorArgb,
                        onWidthChange = onOutlineWidthChange,
                        onColorSelect = onOutlineColorSelect
                    )

                    StaticStudioTab.TEXT -> TextOverlayPanel(
                        currentOverlay = state.textOverlays.firstOrNull { it.id == state.selectedTextId }
                            ?: state.textOverlays.lastOrNull(),
                        onApply = onApplyTextOverlay,
                        onRemove = onRemoveTextOverlay
                    )

                    StaticStudioTab.SOUND -> SoundStripControl(
                        peaks = state.audioPeaks,
                        durationMs = state.audioDurationMs,
                        trimStartMs = state.audioTrimStartMs,
                        trimEndMs = state.audioTrimEndMs,
                        isRecording = state.isRecording,
                        recordingElapsedMs = state.recordingElapsedMs,
                        liveRecordingPeaks = state.liveRecordingPeaks,
                        isPlaying = state.audioPlayback.isPlaying,
                        playbackProgress = state.audioPlayback.progress,
                        hasAudio = state.audioSourceFile != null,
                        audioLabel = state.audioLabel,
                        encodedOpusSizeBytes = state.masteredOpusSizeBytes,
                        isMasteringAudio = state.isMasteringAudio,
                        audioFx = state.audioFx,
                        onSelectAudioFx = onSelectAudioFx,
                        onTrimChanged = onAudioTrimChanged,
                        onTogglePlay = onToggleAudioPreview,
                        onImportAudio = onImportAudio,
                        onStartRecord = onStartRecord,
                        onStopRecord = onStopRecord,
                        onClearAudio = onClearAudio
                    )
                }
            }
        }
    }
}

@Composable
private fun MagnifyingLoupe(
    bitmap: android.graphics.Bitmap,
    touchOffset: Offset,
    canvasSize: IntSize,
    brushRadiusNormalized: Float,
    isErase: Boolean
) {
    val density = LocalDensity.current
    val loupeSizeDp = 112.dp
    val loupeSizePx = with(density) { loupeSizeDp.toPx() }
    val zoom = 2.2f

    // Place loupe cleanly above the finger (or to the side if near top edge)
    val targetX = (touchOffset.x - loupeSizePx / 2f).coerceIn(8f, (canvasSize.width - loupeSizePx - 8f).coerceAtLeast(8f))
    val targetY = if (touchOffset.y > loupeSizePx + 32f) {
        touchOffset.y - loupeSizePx - 28f
    } else {
        (touchOffset.y + 40f).coerceAtMost((canvasSize.height - loupeSizePx - 8f).coerceAtLeast(8f))
    }

    val imageBitmap = remember(bitmap) { bitmap.asImageBitmap() }

    Box(
        modifier = Modifier
            .offset { IntOffset(targetX.roundToInt(), targetY.roundToInt()) }
            .size(loupeSizeDp)
            .clip(CircleShape)
            .background(SlapColors.Void)
            .border(2.dp, if (isErase) SlapColors.SignalRed else SlapColors.AcidLime, CircleShape)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val normX = (touchOffset.x / canvasSize.width.coerceAtLeast(1)).coerceIn(0f, 1f)
            val normY = (touchOffset.y / canvasSize.height.coerceAtLeast(1)).coerceIn(0f, 1f)

            val srcSpan = (bitmap.width / zoom).roundToInt().coerceAtLeast(32)
            val srcX = ((normX * bitmap.width) - srcSpan / 2f).roundToInt().coerceIn(0, (bitmap.width - srcSpan).coerceAtLeast(0))
            val srcY = ((normY * bitmap.height) - srcSpan / 2f).roundToInt().coerceIn(0, (bitmap.height - srcSpan).coerceAtLeast(0))

            drawImage(
                image = imageBitmap,
                srcOffset = IntOffset(srcX, srcY),
                srcSize = IntSize(srcSpan.coerceAtMost(bitmap.width - srcX), srcSpan.coerceAtMost(bitmap.height - srcY)),
                dstOffset = IntOffset.Zero,
                dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt())
            )

            // Brush radius reticle inside the loupe
            val reticleRadius = (brushRadiusNormalized * canvasSize.width * (size.width / canvasSize.width) * zoom)
                .coerceIn(6f, size.width * 0.45f)
            drawCircle(
                color = if (isErase) SlapColors.SignalRed else SlapColors.AcidLime,
                radius = reticleRadius,
                center = center,
                style = Stroke(width = 2.dp.toPx())
            )
        }
    }
}

@Composable
private fun CutoutPanel(
    state: StaticStudioUiState,
    hasSourceOverride: Boolean = state.sourceBitmap != null,
    isPeekingOriginal: Boolean,
    onPeekOriginalChanged: (Boolean) -> Unit,
    onSelectCutoutMode: (CutoutMode) -> Unit,
    onSelectBrush: (StaticBrushTool) -> Unit,
    onBrushSizeChange: (Float) -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit
) {
    val haptics = LocalHapticFeedback.current
    val hasSource = hasSourceOverride

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Row 1: 4 Shape Cutout Presets (Smart AI / Circle / Rounded / Original)
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            CutoutMode.entries.forEach { mode ->
                val selected = state.cutoutMode == mode
                val icon = when (mode) {
                    CutoutMode.SMART_AI -> Icons.Rounded.AutoFixHigh
                    CutoutMode.CIRCLE -> Icons.Rounded.Circle
                    CutoutMode.ROUNDED_SQUARE -> Icons.Rounded.RoundedCorner
                    CutoutMode.ORIGINAL -> Icons.Rounded.Image
                }
                val bg by animateColorAsState(
                    targetValue = if (selected) SlapColors.AcidLimeMuted else SlapColors.Deck,
                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                    label = "cutout_mode_bg"
                )
                val borderColor by animateColorAsState(
                    targetValue = if (selected) SlapColors.AcidLime else SlapColors.Hairline,
                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                    label = "cutout_mode_border"
                )
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier
                        .weight(1f)
                        .height(54.dp)
                        .clip(SlapRadii.Tile)
                        .background(bg)
                        .border(
                            width = if (selected) 1.5.dp else 1.dp,
                            color = borderColor,
                            shape = SlapRadii.Tile
                        )
                        .clickable(enabled = hasSource && !state.isRunningCutout) {
                            onSelectCutoutMode(mode)
                        }
                        .padding(horizontal = 4.dp)
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = when {
                            !hasSource -> SlapColors.InkDisabled
                            selected -> SlapColors.AcidLime
                            else -> SlapColors.InkSecondary
                        },
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = mode.label,
                        style = SlapTypography.labelSmall,
                        color = when {
                            !hasSource -> SlapColors.InkDisabled
                            selected -> SlapColors.AcidLime
                            else -> SlapColors.InkPrimary
                        },
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        // Row 2: Uniform 48.dp Manual Erase / Restore + Hold-to-Peek + Undo / Redo
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            BrushModeButton(
                label = "Erase",
                icon = Icons.Rounded.CleaningServices,
                active = state.brushTool == StaticBrushTool.ERASE,
                enabled = hasSource,
                activeColor = SlapColors.SignalRed,
                activeBg = SlapColors.SignalRedMuted,
                onClick = { onSelectBrush(StaticBrushTool.ERASE) },
                modifier = Modifier.weight(1f)
            )
            BrushModeButton(
                label = "Restore",
                icon = Icons.Rounded.Brush,
                active = state.brushTool == StaticBrushTool.RESTORE,
                enabled = hasSource,
                activeColor = SlapColors.AcidLime,
                activeBg = SlapColors.AcidLimeMuted,
                onClick = { onSelectBrush(StaticBrushTool.RESTORE) },
                modifier = Modifier.weight(1f)
            )
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(48.dp)
                    .clip(SlapRadii.Tile)
                    .background(if (isPeekingOriginal && hasSource) SlapColors.AcidLimeMuted else SlapColors.SurfaceControl)
                    .border(
                        width = if (isPeekingOriginal && hasSource) 1.5.dp else 1.dp,
                        color = if (isPeekingOriginal && hasSource) SlapColors.AcidLime else SlapColors.Hairline,
                        shape = SlapRadii.Tile
                    )
                    .pointerInput(hasSource) {
                        if (!hasSource) return@pointerInput
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false)
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onPeekOriginalChanged(true)
                            try {
                                waitForUpOrCancellation()
                            } finally {
                                onPeekOriginalChanged(false)
                            }
                        }
                    }
            ) {
                Icon(
                    imageVector = Icons.Rounded.Visibility,
                    contentDescription = "Hold to peek original",
                    tint = when {
                        !hasSource -> SlapColors.InkDisabled
                        isPeekingOriginal -> SlapColors.AcidLime
                        else -> SlapColors.InkPrimary
                    },
                    modifier = Modifier.size(19.dp)
                )
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(48.dp)
                    .clip(SlapRadii.Tile)
                    .background(if (state.brushStrokes.isNotEmpty()) SlapColors.SurfaceControl else SlapColors.SurfaceRecessed)
                    .border(1.dp, SlapColors.Hairline, SlapRadii.Tile)
                    .clickable(enabled = state.brushStrokes.isNotEmpty(), onClick = onUndo)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.Undo,
                    contentDescription = "Undo",
                    tint = if (state.brushStrokes.isNotEmpty()) SlapColors.InkPrimary else SlapColors.InkDisabled,
                    modifier = Modifier.size(19.dp)
                )
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(48.dp)
                    .clip(SlapRadii.Tile)
                    .background(if (state.redoStrokes.isNotEmpty()) SlapColors.SurfaceControl else SlapColors.SurfaceRecessed)
                    .border(1.dp, SlapColors.Hairline, SlapRadii.Tile)
                    .clickable(enabled = state.redoStrokes.isNotEmpty(), onClick = onRedo)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.Redo,
                    contentDescription = "Redo",
                    tint = if (state.redoStrokes.isNotEmpty()) SlapColors.InkPrimary else SlapColors.InkDisabled,
                    modifier = Modifier.size(19.dp)
                )
            }
        }

        if (state.brushTool != StaticBrushTool.NONE) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(SlapRadii.Tile)
                    .background(SlapColors.Deck)
                    .border(1.dp, SlapColors.Hairline, SlapRadii.Tile)
                    .padding(horizontal = 14.dp, vertical = 4.dp)
            ) {
                Text(
                    text = "BRUSH",
                    style = SlapEyebrowStyle,
                    color = SlapColors.InkMuted,
                    modifier = Modifier.width(50.dp)
                )
                SlapSlider(
                    value = state.brushRadiusNormalized,
                    onValueChange = onBrushSizeChange,
                    valueRange = 0.02f..0.14f,
                    activeColor = if (state.brushTool == StaticBrushTool.ERASE) SlapColors.SignalRed else SlapColors.AcidLime,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "${(state.brushRadiusNormalized * 512).roundToInt()}px",
                    style = SlapTabularStrongStyle,
                    color = SlapColors.InkPrimary,
                    textAlign = TextAlign.End,
                    modifier = Modifier.width(44.dp)
                )
            }
        }
    }
}

@Composable
private fun BrushModeButton(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    active: Boolean,
    enabled: Boolean,
    activeColor: Color,
    activeBg: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        modifier = modifier
            .height(48.dp)
            .clip(SlapRadii.Tile)
            .background(if (active && enabled) activeBg else SlapColors.Deck)
            .border(
                width = if (active && enabled) 1.5.dp else 1.dp,
                color = if (active && enabled) activeColor else SlapColors.Hairline,
                shape = SlapRadii.Tile
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = when {
                !enabled -> SlapColors.InkDisabled
                active -> activeColor
                else -> SlapColors.InkSecondary
            },
            modifier = Modifier.size(17.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = label,
            style = SlapTypography.labelLarge,
            color = when {
                !enabled -> SlapColors.InkDisabled
                active -> activeColor
                else -> SlapColors.InkPrimary
            },
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun SwatchCircle(
    argb: Int,
    selected: Boolean,
    sizeDp: androidx.compose.ui.unit.Dp,
    touchSizeDp: androidx.compose.ui.unit.Dp = 48.dp,
    onClick: () -> Unit
) {
    val isDarkSwatch = argb == 0xFF0A0A0C.toInt()
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(touchSizeDp)
            .clip(CircleShape)
            .clickable(onClick = onClick)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(sizeDp)
                .clip(CircleShape)
                .then(
                    if (selected) {
                        Modifier
                            .border(2.dp, SlapColors.InkPrimary, CircleShape)
                            .padding(3.dp)
                    } else {
                        Modifier
                    }
                )
                .clip(CircleShape)
                .background(Color(argb))
                .border(
                    width = 1.dp,
                    color = if (isDarkSwatch) SlapColors.SwatchBorderDark else SlapColors.Hairline,
                    shape = CircleShape
                )
        ) {}
    }
}

@Composable
private fun OutlinePanel(
    widthPx: Float,
    colorArgb: Int,
    onWidthChange: (Float) -> Unit,
    onColorSelect: (Int) -> Unit
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(SlapRadii.Tile)
            .background(SlapColors.Deck)
            .border(1.dp, SlapColors.Hairline, SlapRadii.Tile)
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "STROKE",
                style = SlapEyebrowStyle,
                color = SlapColors.InkMuted,
                modifier = Modifier.width(56.dp)
            )
            SlapSlider(
                value = widthPx,
                onValueChange = onWidthChange,
                valueRange = 0f..24f,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = "${widthPx.roundToInt()}px",
                style = SlapTabularStrongStyle,
                color = SlapColors.InkPrimary,
                textAlign = TextAlign.End,
                modifier = Modifier.width(42.dp)
            )
        }

        HorizontalDivider(color = SlapColors.Hairline, thickness = 1.dp)

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = "COLOR",
                style = SlapEyebrowStyle,
                color = SlapColors.InkMuted
            )
            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlineSwatches.forEach { argb ->
                    SwatchCircle(
                        argb = argb,
                        selected = argb == colorArgb,
                        sizeDp = 34.dp,
                        touchSizeDp = 48.dp,
                        onClick = { onColorSelect(argb) }
                    )
                }
            }
        }
    }
}

@Composable
fun TextOverlayPanel(
    currentOverlay: TextOverlayState?,
    onApply: (String, TextOverlayStyle, Int, Int) -> Unit,
    onRemove: () -> Unit
) {
    var draft by remember { mutableStateOf(currentOverlay?.text.orEmpty()) }
    var style by remember { mutableStateOf(currentOverlay?.style ?: TextOverlayStyle.IMPACT) }
    var textColor by remember { mutableIntStateOf(currentOverlay?.textColorArgb ?: 0xFFFFFFFF.toInt()) }
    var syncedOverlayId by remember { mutableStateOf(currentOverlay?.id) }
    val strokeColor = if (textColor == 0xFF0A0A0C.toInt()) 0xFFFFFFFF.toInt() else 0xFF0A0A0C.toInt()

    // Sync only when switching to an externally loaded or different overlay (never reset cursor/spaces on first-char creation!)
    LaunchedEffect(currentOverlay?.id) {
        val ov = currentOverlay
        if (ov != null && ov.id != syncedOverlayId) {
            syncedOverlayId = ov.id
            if (draft.trim() != ov.text) {
                draft = ov.text
            }
            style = ov.style
            textColor = ov.textColorArgb
        } else if (ov == null) {
            syncedOverlayId = null
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            OutlinedTextField(
                value = draft,
                onValueChange = {
                    if (it.length <= 64) {
                        draft = it
                        onApply(it, style, textColor, strokeColor)
                    }
                },
                placeholder = { Text("Add caption...", color = SlapColors.InkMuted) },
                singleLine = false,
                maxLines = 2,
                shape = SlapRadii.Button,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = SlapColors.AcidLime,
                    unfocusedBorderColor = SlapColors.Hairline,
                    focusedTextColor = SlapColors.InkPrimary,
                    unfocusedTextColor = SlapColors.InkPrimary,
                    cursorColor = SlapColors.AcidLime
                ),
                modifier = Modifier.weight(1f)
            )
            if (currentOverlay != null) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(48.dp)
                        .clip(SlapRadii.Tile)
                        .background(SlapColors.SurfaceControl)
                        .border(1.dp, SlapColors.Hairline, SlapRadii.Tile)
                        .clickable {
                            draft = ""
                            onRemove()
                        }
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = "Remove text",
                        tint = SlapColors.SignalRed,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            TextOverlayStyle.entries.forEach { option ->
                val selected = style == option
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .height(44.dp)
                        .clip(SlapRadii.Chip)
                        .background(if (selected) SlapColors.AcidLimeMuted else SlapColors.Deck)
                        .border(
                            width = if (selected) 1.5.dp else 1.dp,
                            color = if (selected) SlapColors.AcidLime else SlapColors.Hairline,
                            shape = SlapRadii.Chip
                        )
                        .clickable {
                            style = option
                            if (draft.isNotBlank()) onApply(draft, option, textColor, strokeColor)
                        }
                        .padding(horizontal = 14.dp)
                ) {
                    Text(
                        text = option.label,
                        style = SlapTypography.labelLarge,
                        color = if (selected) SlapColors.AcidLime else SlapColors.InkPrimary
                    )
                }
            }

            Spacer(modifier = Modifier.weight(1f))

            listOf(0xFFFFFFFF.toInt(), 0xFFCCFF00.toInt(), 0xFFFF3B5C.toInt(), 0xFF0A0A0C.toInt()).forEach { argb ->
                SwatchCircle(
                    argb = argb,
                    selected = textColor == argb,
                    sizeDp = 28.dp,
                    touchSizeDp = 42.dp,
                    onClick = {
                        textColor = argb
                        val newStroke = if (argb == 0xFF0A0A0C.toInt()) 0xFFFFFFFF.toInt() else 0xFF0A0A0C.toInt()
                        if (draft.isNotBlank()) onApply(draft, style, argb, newStroke)
                    }
                )
            }
        }
    }
}

@Composable
private fun StaticStudioPreviewScaffold(state: StaticStudioUiState) {
    SlapPreviewPhoneFrame {
        StaticStudioScreenContent(
            state = state,
            isPeekingOriginal = false,
            onPeekOriginalChanged = {},
            textSnapState = CenterSnapState(),
            onTextSnapStateChanged = {},
            loupeTouchPos = null,
            onLoupeTouchPosChanged = {},
            canvasPxSize = IntSize.Zero,
            onCanvasPxSizeChanged = {},
            snackbarHostState = remember { SnackbarHostState() },
            onBack = {},
            onPickPhoto = {},
            onSave = {},
            onCycleCanvasBackground = {},
            onOpenEmojiSheet = {},
            onBeginBrushStroke = { _, _ -> },
            onAppendBrushPoint = { _, _ -> },
            onCommitBrushStroke = {},
            onSetSelectedTextTransform = { _, _, _, _ -> },
            onSelectTab = {},
            onSelectCutoutMode = {},
            onSelectBrush = {},
            onBrushSizeChange = {},
            onUndo = {},
            onRedo = {},
            onOutlineWidthChange = {},
            onOutlineColorSelect = {},
            onApplyTextOverlay = { _, _, _, _ -> },
            onRemoveTextOverlay = {},
            onSelectAudioFx = {},
            onAudioTrimChanged = { _, _ -> },
            onToggleAudioPreview = {},
            onImportAudio = {},
            onStartRecord = {},
            onStopRecord = {},
            onClearAudio = {},
            previewCanvasContent = {
                PreviewStickerArt(
                    seed = 3,
                    showOutline = state.outlineWidthPx > 0.5f,
                    outlineWidthPx = state.outlineWidthPx,
                    outlineColor = Color(state.outlineColorArgb),
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(28.dp)
                )
            }
        )
    }
}

@Preview(
    name = "Static Studio - Cutout",
    widthDp = SLAP_PREVIEW_WIDTH_DP,
    heightDp = SLAP_PREVIEW_HEIGHT_DP,
    showBackground = true,
    backgroundColor = 0xFF0A0A0C
)
@Composable
fun StaticStudioCutoutPreview() {
    StaticStudioPreviewScaffold(
        StaticStudioUiState(
            cutoutMode = CutoutMode.SMART_AI,
            brushTool = StaticBrushTool.ERASE,
            brushRadiusNormalized = 0.06f,
            outlineWidthPx = 8f,
            emojis = listOf("🔥", "😂"),
            activeTab = StaticStudioTab.CUTOUT
        )
    )
}

@Preview(
    name = "Static Studio - Outline",
    widthDp = SLAP_PREVIEW_WIDTH_DP,
    heightDp = SLAP_PREVIEW_HEIGHT_DP,
    showBackground = true,
    backgroundColor = 0xFF0A0A0C
)
@Composable
fun StaticStudioOutlinePreview() {
    StaticStudioPreviewScaffold(
        StaticStudioUiState(
            cutoutMode = CutoutMode.SMART_AI,
            outlineWidthPx = 10f,
            outlineColorArgb = 0xFFCCFF00.toInt(),
            emojis = listOf("⚡", "😎"),
            activeTab = StaticStudioTab.OUTLINE
        )
    )
}

@Preview(
    name = "Static Studio - Sound",
    widthDp = SLAP_PREVIEW_WIDTH_DP,
    heightDp = SLAP_PREVIEW_HEIGHT_DP,
    showBackground = true,
    backgroundColor = 0xFF0A0A0C
)
@Composable
fun StaticStudioSoundPreview() {
    StaticStudioPreviewScaffold(
        StaticStudioUiState(
            cutoutMode = CutoutMode.SMART_AI,
            outlineWidthPx = 8f,
            emojis = listOf("🔊", "🔥"),
            activeTab = StaticStudioTab.SOUND,
            audioSourceFile = File("preview_clip.m4a"),
            audioLabel = "vine_boom_cut.wav",
            audioDurationMs = 8_200L,
            audioTrimStartMs = 1_200L,
            audioTrimEndMs = 4_800L,
            audioPeaks = SlapPreviewFixtures.waveformPeaks,
            audioFx = AudioFxPreset.BASS_BOOST,
            masteredOpusSizeBytes = 18_432L
        )
    )
}
