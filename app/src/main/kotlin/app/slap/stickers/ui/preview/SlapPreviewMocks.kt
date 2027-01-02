package app.slap.stickers.ui.preview

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import app.slap.stickers.model.PackType
import app.slap.stickers.model.StickerItem
import app.slap.stickers.model.StickerPack
import app.slap.stickers.model.WhatsAppSyncState
import app.slap.stickers.ui.components.SlapSheetDragHandle
import app.slap.stickers.ui.share.SharedMediaItem
import app.slap.stickers.ui.share.SharedMediaKind
import app.slap.stickers.ui.share.SharedMediaSession
import app.slap.stickers.ui.theme.SlapColors
import app.slap.stickers.ui.theme.SlapRadii
import app.slap.stickers.ui.theme.SlapTabularStyle
import app.slap.stickers.ui.theme.SlapTheme
import app.slap.stickers.ui.vault.PackVaultItemUi
import java.io.File
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

const val SLAP_PREVIEW_WIDTH_DP = 390
const val SLAP_PREVIEW_HEIGHT_DP = 844

@Composable
fun SlapPreviewPhoneFrame(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    SlapTheme {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(SlapColors.Void)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = 34.dp, bottom = 18.dp)
            ) {
                content()
            }

            // Simulated status bar
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(34.dp)
                    .align(Alignment.TopCenter)
                    .padding(horizontal = 20.dp)
            ) {
                Text(
                    text = "9:41",
                    style = SlapTabularStyle,
                    color = SlapColors.InkPrimary.copy(alpha = 0.85f)
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(width = 12.dp, height = 8.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(SlapColors.InkPrimary.copy(alpha = 0.7f))
                    )
                    Box(
                        modifier = Modifier
                            .size(width = 20.dp, height = 10.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .border(1.dp, SlapColors.InkPrimary.copy(alpha = 0.7f), RoundedCornerShape(3.dp))
                            .padding(2.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(0.75f)
                                .clip(RoundedCornerShape(1.dp))
                                .background(SlapColors.InkPrimary.copy(alpha = 0.85f))
                        )
                    }
                }
            }

            // Simulated bottom gesture bar
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(18.dp)
                    .align(Alignment.BottomCenter)
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 120.dp, height = 4.dp)
                        .clip(CircleShape)
                        .background(SlapColors.InkMuted.copy(alpha = 0.45f))
                )
            }
        }
    }
}

@Composable
fun SlapPreviewSheetHost(
    backgroundContent: @Composable () -> Unit,
    sheetContent: @Composable () -> Unit
) {
    Box(modifier = Modifier.fillMaxSize()) {
        backgroundContent()
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.62f))
        )
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .clip(SlapRadii.SheetTop)
                .background(SlapColors.Deck)
                .border(
                    width = 1.dp,
                    color = SlapColors.BorderSubtle,
                    shape = SlapRadii.SheetTop
                )
        ) {
            SlapSheetDragHandle()
            sheetContent()
        }
    }
}

/**
 * Crisp vector-drawn placeholder sticker art for desktop Compose previews.
 */
@Composable
fun PreviewStickerArt(
    seed: Int,
    modifier: Modifier = Modifier,
    showOutline: Boolean = true,
    outlineWidthPx: Float = 8f,
    outlineColor: Color = Color.White
) {
    val variant = abs(seed) % 6
    val palette = when (variant) {
        0 -> Triple(Color(0xFFCCFF00), Color(0xFF15171A), Color(0xFFFF3B5C))
        1 -> Triple(Color(0xFFFF3B5C), Color(0xFF1C1018), Color(0xFFFFD600))
        2 -> Triple(Color(0xFF38BDF8), Color(0xFF0E1B28), Color(0xFFCCFF00))
        3 -> Triple(Color(0xFFFFB020), Color(0xFF21170C), Color(0xFF141418))
        4 -> Triple(Color(0xFF4ADE80), Color(0xFF0E2016), Color(0xFFFAFAFA))
        else -> Triple(Color(0xFFF472B6), Color(0xFF22101D), Color(0xFFCCFF00))
    }

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val cx = w / 2f
        val cy = h / 2f
        val r = minOf(w, h) * 0.38f
        val strokeW = (outlineWidthPx / 512f * minOf(w, h) * 2.2f).coerceIn(2f, minOf(w, h) * 0.08f)

        when (variant) {
            0 -> {
                // Lightning bolt die-cut badge
                val bolt = Path().apply {
                    moveTo(cx + r * 0.12f, cy - r * 0.92f)
                    lineTo(cx - r * 0.65f, cy + r * 0.08f)
                    lineTo(cx - r * 0.04f, cy + r * 0.08f)
                    lineTo(cx - r * 0.18f, cy + r * 0.92f)
                    lineTo(cx + r * 0.66f, cy - r * 0.12f)
                    lineTo(cx + r * 0.04f, cy - r * 0.12f)
                    close()
                }
                if (showOutline && outlineWidthPx > 0.5f) {
                    drawPath(
                        path = bolt,
                        color = outlineColor,
                        style = Stroke(width = strokeW * 2f, join = StrokeJoin.Round, cap = StrokeCap.Round)
                    )
                }
                drawPath(path = bolt, color = palette.first)
                drawPath(path = bolt, color = palette.second, style = Stroke(width = 2.dp.toPx(), join = StrokeJoin.Round))
            }

            1 -> {
                // Expressive star sticker with sunglasses
                val star = Path().apply {
                    val points = 10
                    for (i in 0 until points) {
                        val angle = (i * 36.0 - 90.0) * Math.PI / 180.0
                        val radius = if (i % 2 == 0) r * 0.96f else r * 0.56f
                        val x = cx + (cos(angle) * radius).toFloat()
                        val y = cy + (sin(angle) * radius).toFloat()
                        if (i == 0) moveTo(x, y) else lineTo(x, y)
                    }
                    close()
                }
                if (showOutline && outlineWidthPx > 0.5f) {
                    drawPath(star, outlineColor, style = Stroke(width = strokeW * 2f, join = StrokeJoin.Round))
                }
                drawPath(star, palette.first)
                drawRoundRect(
                    color = palette.second,
                    topLeft = Offset(cx - r * 0.36f, cy - r * 0.14f),
                    size = Size(r * 0.30f, r * 0.22f),
                    cornerRadius = CornerRadius(4f, 4f)
                )
                drawRoundRect(
                    color = palette.second,
                    topLeft = Offset(cx + r * 0.06f, cy - r * 0.14f),
                    size = Size(r * 0.30f, r * 0.22f),
                    cornerRadius = CornerRadius(4f, 4f)
                )
                drawLine(
                    color = palette.second,
                    start = Offset(cx - r * 0.06f, cy - r * 0.04f),
                    end = Offset(cx + r * 0.06f, cy - r * 0.04f),
                    strokeWidth = 2.dp.toPx()
                )
            }

            2 -> {
                // Pocket sampler cassette sticker
                val rectW = r * 1.65f
                val rectH = r * 1.12f
                val topLeft = Offset(cx - rectW / 2f, cy - rectH / 2f)
                if (showOutline && outlineWidthPx > 0.5f) {
                    drawRoundRect(
                        color = outlineColor,
                        topLeft = topLeft - Offset(strokeW, strokeW),
                        size = Size(rectW + strokeW * 2f, rectH + strokeW * 2f),
                        cornerRadius = CornerRadius(r * 0.24f, r * 0.24f)
                    )
                }
                drawRoundRect(
                    color = palette.second,
                    topLeft = topLeft,
                    size = Size(rectW, rectH),
                    cornerRadius = CornerRadius(r * 0.18f, r * 0.18f)
                )
                drawRoundRect(
                    color = palette.first,
                    topLeft = Offset(topLeft.x + rectW * 0.1f, topLeft.y + rectH * 0.16f),
                    size = Size(rectW * 0.8f, rectH * 0.44f),
                    cornerRadius = CornerRadius(r * 0.1f, r * 0.1f)
                )
                drawCircle(color = palette.second, radius = r * 0.15f, center = Offset(cx - rectW * 0.2f, cy - rectH * 0.08f))
                drawCircle(color = palette.second, radius = r * 0.15f, center = Offset(cx + rectW * 0.2f, cy - rectH * 0.08f))
                drawCircle(color = palette.third, radius = r * 0.06f, center = Offset(cx - rectW * 0.2f, cy - rectH * 0.08f))
                drawCircle(color = palette.third, radius = r * 0.06f, center = Offset(cx + rectW * 0.2f, cy - rectH * 0.08f))
            }

            3 -> {
                // Cat mascot head cutout
                val head = Path().apply {
                    moveTo(cx - r * 0.72f, cy - r * 0.15f)
                    lineTo(cx - r * 0.62f, cy - r * 0.88f)
                    lineTo(cx - r * 0.16f, cy - r * 0.56f)
                    lineTo(cx + r * 0.16f, cy - r * 0.56f)
                    lineTo(cx + r * 0.62f, cy - r * 0.88f)
                    lineTo(cx + r * 0.72f, cy - r * 0.15f)
                    cubicTo(cx + r * 0.84f, cy + r * 0.65f, cx + r * 0.35f, cy + r * 0.86f, cx, cy + r * 0.86f)
                    cubicTo(cx - r * 0.35f, cy + r * 0.86f, cx - r * 0.84f, cy + r * 0.65f, cx - r * 0.72f, cy - r * 0.15f)
                    close()
                }
                if (showOutline && outlineWidthPx > 0.5f) {
                    drawPath(head, outlineColor, style = Stroke(width = strokeW * 2f, join = StrokeJoin.Round))
                }
                drawPath(head, palette.first)
                drawCircle(color = palette.second, radius = r * 0.11f, center = Offset(cx - r * 0.26f, cy + r * 0.04f))
                drawCircle(color = palette.second, radius = r * 0.11f, center = Offset(cx + r * 0.26f, cy + r * 0.04f))
                drawOval(
                    color = Color(0xFFFF3B5C),
                    topLeft = Offset(cx - r * 0.10f, cy + r * 0.18f),
                    size = Size(r * 0.20f, r * 0.13f)
                )
            }

            4 -> {
                // Smiley vinyl disc sticker
                if (showOutline && outlineWidthPx > 0.5f) {
                    drawCircle(color = outlineColor, radius = r * 0.92f + strokeW, center = Offset(cx, cy))
                }
                drawCircle(color = palette.first, radius = r * 0.92f, center = Offset(cx, cy))
                drawCircle(color = palette.second, radius = r * 0.12f, center = Offset(cx - r * 0.28f, cy - r * 0.18f))
                drawCircle(color = palette.second, radius = r * 0.12f, center = Offset(cx + r * 0.28f, cy - r * 0.18f))
                val smile = Path().apply {
                    moveTo(cx - r * 0.38f, cy + r * 0.16f)
                    quadraticTo(cx, cy + r * 0.58f, cx + r * 0.38f, cy + r * 0.16f)
                }
                drawPath(
                    path = smile,
                    color = palette.second,
                    style = Stroke(width = (r * 0.13f).coerceAtLeast(3f), cap = StrokeCap.Round)
                )
            }

            else -> {
                // Speech bubble sticker
                val bubble = Path().apply {
                    moveTo(cx - r * 0.78f, cy - r * 0.56f)
                    lineTo(cx + r * 0.78f, cy - r * 0.56f)
                    lineTo(cx + r * 0.78f, cy + r * 0.38f)
                    lineTo(cx - r * 0.12f, cy + r * 0.38f)
                    lineTo(cx - r * 0.55f, cy + r * 0.82f)
                    lineTo(cx - r * 0.44f, cy + r * 0.38f)
                    lineTo(cx - r * 0.78f, cy + r * 0.38f)
                    close()
                }
                if (showOutline && outlineWidthPx > 0.5f) {
                    drawPath(bubble, outlineColor, style = Stroke(width = strokeW * 2f, join = StrokeJoin.Round))
                }
                drawPath(bubble, palette.first)
                drawCircle(color = palette.second, radius = r * 0.10f, center = Offset(cx - r * 0.32f, cy - r * 0.08f))
                drawCircle(color = palette.second, radius = r * 0.10f, center = Offset(cx, cy - r * 0.08f))
                drawCircle(color = palette.second, radius = r * 0.10f, center = Offset(cx + r * 0.32f, cy - r * 0.08f))
            }
        }
    }
}

@Composable
fun PreviewAnimatedClipFrame(
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        drawRect(
            brush = Brush.linearGradient(
                colors = listOf(Color(0xFF1A2230), Color(0xFF28182C), Color(0xFF16241C)),
                start = Offset.Zero,
                end = Offset(size.width, size.height)
            )
        )
        val cx = size.width / 2f
        val cy = size.height / 2f
        val r = minOf(size.width, size.height) * 0.28f
        drawCircle(
            color = Color(0xFFCCFF00).copy(alpha = 0.18f),
            radius = r * 1.45f,
            center = Offset(cx, cy)
        )
        drawCircle(
            color = Color(0xFFCCFF00),
            radius = r,
            center = Offset(cx, cy)
        )
        drawCircle(
            color = Color(0xFF0A0A0C),
            radius = r * 0.14f,
            center = Offset(cx - r * 0.3f, cy - r * 0.18f)
        )
        drawCircle(
            color = Color(0xFF0A0A0C),
            radius = r * 0.14f,
            center = Offset(cx + r * 0.3f, cy - r * 0.18f)
        )
        val grin = Path().apply {
            moveTo(cx - r * 0.42f, cy + r * 0.14f)
            quadraticTo(cx, cy + r * 0.56f, cx + r * 0.42f, cy + r * 0.14f)
        }
        drawPath(
            path = grin,
            color = Color(0xFF0A0A0C),
            style = Stroke(width = 6.dp.toPx(), cap = StrokeCap.Round)
        )
    }
}

@Composable
fun PreviewFilmstripStrip(modifier: Modifier = Modifier) {
    val frameTints = listOf(
        Color(0xFF1B2430),
        Color(0xFF222938),
        Color(0xFF2A2438),
        Color(0xFF332336),
        Color(0xFF2D2A33),
        Color(0xFF223029),
        Color(0xFF1C2D2C),
        Color(0xFF1A252E)
    )
    Row(modifier = modifier.fillMaxSize()) {
        frameTints.forEachIndexed { idx, bg ->
            Canvas(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            ) {
                drawRect(color = bg)
                val shiftX = ((idx - 3.5f) / 4f) * size.width * 0.22f
                drawCircle(
                    color = if (idx % 2 == 0) Color(0xFFCCFF00).copy(alpha = 0.72f) else Color(0xFFFF3B5C).copy(alpha = 0.65f),
                    radius = minOf(size.width, size.height) * 0.24f,
                    center = Offset(size.width / 2f + shiftX, size.height / 2f)
                )
            }
        }
    }
}

object SlapPreviewFixtures {
    val waveformPeaks: List<Float> = listOf(
        0.18f, 0.26f, 0.42f, 0.65f, 0.88f, 0.74f, 0.52f, 0.36f,
        0.48f, 0.78f, 0.94f, 0.82f, 0.60f, 0.44f, 0.32f, 0.58f,
        0.86f, 0.98f, 0.76f, 0.62f, 0.40f, 0.28f, 0.50f, 0.72f,
        0.90f, 0.84f, 0.68f, 0.46f, 0.34f, 0.54f, 0.80f, 0.92f,
        0.70f, 0.48f, 0.38f, 0.62f, 0.84f, 0.74f, 0.52f, 0.36f,
        0.24f, 0.42f, 0.58f, 0.44f, 0.30f, 0.22f, 0.16f, 0.14f
    )

    private fun mockStickers(prefix: String, count: Int, withSoundEvery: Int = 3): List<StickerItem> =
        List(count) { idx ->
            val hasSound = withSoundEvery > 0 && idx % withSoundEvery == 0
            StickerItem(
                id = "${prefix}_s$idx",
                imageFileName = "${prefix}_art_$idx.webp",
                emojis = when (idx % 4) {
                    0 -> listOf("🔥", "😂")
                    1 -> listOf("💀")
                    2 -> listOf("⚡", "🔊")
                    else -> listOf("😎", "💯")
                },
                soundFileName = if (hasSound) "${prefix}_s$idx.opus" else null,
                soundDurationMs = if (hasSound) 2_400L else 0L,
                fileSizeBytes = 38_400L + idx * 4_200L,
                soundSizeBytes = if (hasSound) 16_384L else 0L
            )
        }

    val vaultItems: List<PackVaultItemUi> by lazy {
        val pack1 = StickerPack(
            id = "pack_memes",
            name = "Late Night Memes",
            publisher = "Darknown",
            type = PackType.STATIC,
            stickers = mockStickers("memes", 14, withSoundEvery = 4)
        )
        val pack2 = StickerPack(
            id = "pack_loops",
            name = "Reaction Loops",
            publisher = "Darknown",
            type = PackType.ANIMATED,
            stickers = mockStickers("loops", 9, withSoundEvery = 2)
        )
        val pack3 = StickerPack(
            id = "pack_desk",
            name = "Studio Cuts",
            publisher = "SLAP Studio",
            type = PackType.STATIC,
            stickers = mockStickers("desk", 6, withSoundEvery = 3)
        )
        val pack4 = StickerPack(
            id = "pack_wip",
            name = "Draft Clips",
            publisher = "Darknown",
            type = PackType.STATIC,
            stickers = mockStickers("wip", 2, withSoundEvery = 0)
        )
        listOf(
            PackVaultItemUi(
                pack = pack1,
                syncState = WhatsAppSyncState.SYNCED,
                mosaicFiles = List(4) { idx -> File("preview_m1_$idx.webp") }
            ),
            PackVaultItemUi(
                pack = pack2,
                syncState = WhatsAppSyncState.NEEDS_UPDATE,
                mosaicFiles = List(4) { idx -> File("preview_m2_${idx + 2}.webp") }
            ),
            PackVaultItemUi(
                pack = pack3,
                syncState = WhatsAppSyncState.NOT_ADDED,
                mosaicFiles = List(4) { idx -> File("preview_m3_${idx + 4}.webp") }
            ),
            PackVaultItemUi(
                pack = pack4,
                syncState = WhatsAppSyncState.NOT_ADDED,
                mosaicFiles = listOf(File("preview_m4_1.webp"), File("preview_m4_3.webp"), null, null)
            )
        )
    }

    val detailPack: StickerPack by lazy {
        StickerPack(
            id = "pack_memes",
            name = "Late Night Memes",
            publisher = "Darknown",
            type = PackType.STATIC,
            stickers = mockStickers("detail", 9, withSoundEvery = 3)
        )
    }

    val sharePacks: List<StickerPack> by lazy {
        listOf(
            detailPack,
            StickerPack(
                id = "pack_desk",
                name = "Studio Cuts",
                publisher = "SLAP Studio",
                type = PackType.STATIC,
                stickers = mockStickers("desk", 6, withSoundEvery = 0)
            ),
            StickerPack(
                id = "pack_archive",
                name = "Archive Dump",
                publisher = "Darknown",
                type = PackType.STATIC,
                stickers = mockStickers("arch", 30, withSoundEvery = 0)
            )
        )
    }

    val shareSession: SharedMediaSession by lazy {
        SharedMediaSession(
            targetPackType = PackType.STATIC,
            items = listOf(
                SharedMediaItem(File("shared_1.jpg"), SharedMediaKind.STATIC_IMAGE, "photo_1.jpg"),
                SharedMediaItem(File("shared_2.jpg"), SharedMediaKind.STATIC_IMAGE, "photo_2.jpg"),
                SharedMediaItem(File("shared_3.jpg"), SharedMediaKind.STATIC_IMAGE, "photo_3.jpg")
            )
        )
    }
}
