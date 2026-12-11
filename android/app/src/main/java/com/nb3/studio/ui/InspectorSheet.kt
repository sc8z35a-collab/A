package com.nb3.studio.ui

import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Compare
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nb3.studio.graphics.HighResImageEngine
import com.nb3.studio.model.GalleryRecord
import com.nb3.studio.model.GeneratedMediaOutput
import com.nb3.studio.ui.components.CheckerboardCanvas
import com.nb3.studio.ui.components.MinimalChip
import com.nb3.studio.ui.components.tactileScaleClick
import com.nb3.studio.ui.theme.LocalStudioPalette
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.max

private enum class BackdropStyle(val label: String) {
    OLED("黒"),
    CHECKER("透過"),
    WHITE("白"),
}

/**
 * Fullscreen 120Hz Hardware-Accelerated 8K Loupe Inspector:
 * - Single-tap hides/shows floating chrome for pure edge-to-edge OLED viewing
 * - Spring-animated double-tap zoom (1x <-> 3x) + spring pan reset
 * - Zero-OOM 8K BitmapRegionDecoder sharp 1:1 region upgrade at >= 2.2x
 */
@Composable
fun InspectorOverlay(
    record: GalleryRecord,
    onDismiss: () -> Unit,
    onSaveToGallery: (GeneratedMediaOutput) -> Unit,
    onReuseAsReference: (GeneratedMediaOutput) -> Unit,
    onDelete: () -> Unit,
) {
    val context = LocalContext.current
    val palette = LocalStudioPalette.current
    val scope = rememberCoroutineScope()

    var selectedIdx by remember(record.id) { mutableIntStateOf(0) }
    val activeOutput = record.outputs.getOrNull(selectedIdx) ?: record.outputs.firstOrNull()

    val zoomAnim = remember(selectedIdx) { Animatable(1f) }
    val panAnim = remember(selectedIdx) { Animatable(Offset.Zero, Offset.VectorConverter) }
    val scale = zoomAnim.value
    val pan = panAnim.value

    var showChrome by remember { mutableStateOf(true) }
    var backdrop by remember { mutableStateOf(BackdropStyle.OLED) }
    var compareRef by remember { mutableStateOf(false) }

    var fitBitmap by remember(activeOutput?.filePath, compareRef) { mutableStateOf<Bitmap?>(null) }
    var hdRegionBitmap by remember(activeOutput?.filePath) { mutableStateOf<Bitmap?>(null) }

    val targetPath = if (compareRef && !record.baseReferenceFilePath.isNullOrBlank()) {
        record.baseReferenceFilePath
    } else {
        activeOutput?.filePath
    }

    LaunchedEffect(targetPath) {
        fitBitmap = null
        hdRegionBitmap = null
        if (!targetPath.isNullOrBlank() && !targetPath.endsWith(".svg", ignoreCase = true)) {
            fitBitmap = HighResImageEngine.decodeDisplayBitmap(File(targetPath), maxDimPx = 2200)
        }
    }

    // Native 8K BitmapRegionDecoder sharp center-window upgrade when zoomed >= 2.2x on >2400px images
    LaunchedEffect(targetPath, scale, pan) {
        if (targetPath.isNullOrBlank() || compareRef || activeOutput == null || activeOutput.isSvg) {
            hdRegionBitmap = null
            return@LaunchedEffect
        }
        val longest = max(activeOutput.width, activeOutput.height)
        if (scale < 2.2f || longest <= 2400) {
            hdRegionBitmap = null
            return@LaunchedEffect
        }
        delay(150)
        val halfSpan = (0.5f / scale).coerceIn(0.08f, 0.5f)
        val cx = (0.5f - (pan.x / (900f * scale))).coerceIn(halfSpan, 1f - halfSpan)
        val cy = (0.5f - (pan.y / (900f * scale))).coerceIn(halfSpan, 1f - halfSpan)
        hdRegionBitmap = HighResImageEngine.decodeRegion8K(
            file = File(targetPath),
            normLeft = cx - halfSpan,
            normTop = cy - halfSpan,
            normRight = cx + halfSpan,
            normBottom = cy + halfSpan,
            maxOutputDimPx = 1800,
        )
    }

    val solidBg by animateColorAsState(
        targetValue = if (backdrop == BackdropStyle.WHITE) Color(0xFFF4F4F2) else Color(0xFF040507),
        animationSpec = tween(220),
        label = "inspectorBg",
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(solidBg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .displayCutoutPadding(),
    ) {
        // Backdrop + Interactive 120fps Canvas
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(selectedIdx) {
                    detectTapGestures(
                        onTap = { showChrome = !showChrome },
                        onDoubleTap = {
                            val target = if (zoomAnim.value > 1.2f) 1f else 3f
                            val zoomSpring = spring<Float>(
                                dampingRatio = Spring.DampingRatioNoBouncy,
                                stiffness = Spring.StiffnessMediumLow,
                            )
                            val panSpring = spring<Offset>(
                                dampingRatio = Spring.DampingRatioNoBouncy,
                                stiffness = Spring.StiffnessMediumLow,
                            )
                            scope.launch { zoomAnim.animateTo(target, zoomSpring) }
                            if (target == 1f) {
                                scope.launch { panAnim.animateTo(Offset.Zero, panSpring) }
                            }
                        },
                    )
                }
                .pointerInput(selectedIdx) {
                    detectTransformGestures { _, gesturePan, gestureZoom, _ ->
                        val nextScale = (zoomAnim.value * gestureZoom).coerceIn(1f, 6f)
                        scope.launch {
                            zoomAnim.snapTo(nextScale)
                            if (nextScale <= 1.01f) {
                                panAnim.snapTo(Offset.Zero)
                            } else {
                                panAnim.snapTo(panAnim.value + gesturePan)
                            }
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            if (backdrop == BackdropStyle.CHECKER) {
                CheckerboardCanvas()
            }

            val region = hdRegionBitmap
            val bmp = fitBitmap
            if (region != null && !region.isRecycled && scale >= 2.2f) {
                Image(
                    bitmap = region.asImageBitmap(),
                    contentDescription = record.title,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            } else if (bmp != null && !bmp.isRecycled) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = record.title,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                            translationX = pan.x
                            translationY = pan.y
                        },
                )
            } else if (activeOutput?.isSvg == true) {
                Text(
                    text = "SVG ベクター出力 (${File(activeOutput.filePath).length() / 1024} KB)",
                    color = palette.accent,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 13.sp,
                )
            }
        }

        // Top floating chrome (hides smoothly on single tap)
        AnimatedVisibility(
            visible = showChrome,
            enter = fadeIn(tween(180)) + slideInVertically(
                animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
                initialOffsetY = { -it / 2 },
            ),
            exit = fadeOut(tween(150)) + slideOutVertically(targetOffsetY = { -it / 2 }),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = Color(0xCC0B0E14),
                    border = BorderStroke(1.dp, palette.border),
                ) {
                    val info = buildString {
                        append(record.imageSize.wireValue)
                        if (activeOutput != null && activeOutput.width > 0) {
                            append(" · ${activeOutput.width}×${activeOutput.height}")
                        }
                        if (scale > 1.05f) {
                            append(" · ${"%.1f".format(scale)}x")
                            if (hdRegionBitmap != null) append(" HD")
                        }
                    }
                    Text(
                        text = info,
                        color = palette.textPrimary,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    MinimalChip(
                        label = backdrop.label,
                        onClick = {
                            val entries = BackdropStyle.entries
                            backdrop = entries[(entries.indexOf(backdrop) + 1) % entries.size]
                        },
                        padding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    )
                    if (!record.baseReferenceFilePath.isNullOrBlank()) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (compareRef) palette.accentSoft else Color(0xCC0B0E14),
                            border = BorderStroke(1.dp, if (compareRef) palette.accent else palette.border),
                            modifier = Modifier.tactileScaleClick(pressedScale = 0.94f) { compareRef = !compareRef },
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Compare,
                                contentDescription = "比較",
                                tint = if (compareRef) palette.accent else palette.textPrimary,
                                modifier = Modifier.padding(7.dp).size(18.dp),
                            )
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = Color(0xCC0B0E14),
                        border = BorderStroke(1.dp, palette.border),
                    ) {
                        IconButton(onClick = onDismiss, modifier = Modifier.size(34.dp)) {
                            Icon(Icons.Rounded.Close, contentDescription = "閉じる", tint = Color.White, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }

        // Bottom minimal dock (hides smoothly on single tap)
        AnimatedVisibility(
            visible = showChrome,
            enter = fadeIn(tween(180)) + slideInVertically(
                animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
                initialOffsetY = { it / 2 },
            ),
            exit = fadeOut(tween(150)) + slideOutVertically(targetOffsetY = { it / 2 }),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(12.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (record.outputs.size > 1) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        itemsIndexed(record.outputs) { idx, out ->
                            MinimalChip(
                                label = out.layerLabel ?: "L$idx",
                                selected = idx == selectedIdx,
                                onClick = { selectedIdx = idx },
                            )
                        }
                    }
                }

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = Color(0xE60B0E14),
                    border = BorderStroke(1.dp, palette.border),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        InspectorAction(
                            icon = Icons.Rounded.Download,
                            label = "保存",
                            tint = palette.accent,
                            onClick = { activeOutput?.let(onSaveToGallery) },
                        )
                        InspectorAction(
                            icon = Icons.Rounded.Share,
                            label = "共有",
                            tint = Color.White,
                            onClick = {
                                activeOutput?.let { out ->
                                    val share = HighResImageEngine.buildShareIntent(
                                        context,
                                        File(out.filePath),
                                        out.mimeType,
                                    )
                                    runCatching { context.startActivity(Intent.createChooser(share, null)) }
                                }
                            },
                        )
                        InspectorAction(
                            icon = Icons.Rounded.Layers,
                            label = "参照へ",
                            tint = Color.White,
                            onClick = { activeOutput?.let(onReuseAsReference) },
                        )
                        InspectorAction(
                            icon = Icons.Rounded.DeleteOutline,
                            label = "削除",
                            tint = palette.rose,
                            onClick = onDelete,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun InspectorAction(
    icon: ImageVector,
    label: String,
    tint: Color,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .tactileScaleClick(pressedScale = 0.93f, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(19.dp))
        Spacer(Modifier.height(2.dp))
        Text(label, color = tint, fontSize = 10.sp, fontWeight = FontWeight.Medium)
    }
}
