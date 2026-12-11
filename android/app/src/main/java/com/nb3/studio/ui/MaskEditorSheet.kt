package com.nb3.studio.ui

import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint as AndroidPaint
import android.graphics.Path as AndroidPath
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.InvertColors
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nb3.studio.graphics.HighResImageEngine
import com.nb3.studio.model.ReferenceAsset
import com.nb3.studio.ui.components.MinimalChip
import com.nb3.studio.ui.theme.LocalStudioPalette
import java.io.File

private data class NormalizedStroke(
    val points: List<Offset>, // normalized 0f..1f
    val normalizedRadius: Float,
    val erase: Boolean,
)

/**
 * 120fps Jetpack Compose Hard-Mask Painter for Nano Banana 3 (`reference_type = "mask"`).
 * Exports an exact base-image-resolution pure-black (#000000 preserve) + pure-white (#FFFFFF edit) PNG.
 */
@Composable
fun MaskEditorOverlay(
    baseAsset: ReferenceAsset,
    onDismiss: () -> Unit,
    onSaveMask: (Bitmap) -> Unit,
) {
    val palette = LocalStudioPalette.current
    var baseBitmap by remember(baseAsset.filePath) { mutableStateOf<Bitmap?>(null) }
    var isEraser by remember { mutableStateOf(false) }
    var inverted by remember { mutableStateOf(false) }
    var brushNorm by remember { mutableFloatStateOf(0.055f) }
    var canvasSize by remember { mutableStateOf(IntSize(1, 1)) }

    val strokes = remember { mutableStateListOf<NormalizedStroke>() }
    var activePoints by remember { mutableStateOf<List<Offset>>(emptyList()) }

    LaunchedEffect(baseAsset.filePath) {
        baseBitmap = HighResImageEngine.decodeDisplayBitmap(File(baseAsset.filePath), maxDimPx = 1600)
    }

    val aspect = remember(baseAsset) {
        if (baseAsset.width > 0 && baseAsset.height > 0) {
            baseAsset.width.toFloat() / baseAsset.height.toFloat()
        } else {
            1f
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF050608))
            .statusBarsPadding()
            .navigationBarsPadding()
            .displayCutoutPadding()
            .padding(12.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        // Top Bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "マスク描画（塗り＝編集）",
                color = palette.textPrimary,
                fontSize = 13.sp,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = { if (strokes.isNotEmpty()) strokes.removeAt(strokes.lastIndex) },
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(Icons.AutoMirrored.Rounded.Undo, contentDescription = "戻す", tint = palette.textSecondary, modifier = Modifier.size(18.dp))
                }
                IconButton(
                    onClick = { inverted = !inverted },
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(
                        Icons.Rounded.InvertColors,
                        contentDescription = "反転",
                        tint = if (inverted) palette.accent else palette.textSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Rounded.Close, contentDescription = "閉じる", tint = Color.White, modifier = Modifier.size(18.dp))
                }
            }
        }

        // Interactive Canvas Area
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .aspectRatio(aspect, matchHeightConstraintsFirst = aspect < 1f)
                    .onSizeChanged { canvasSize = it }
                    .pointerInput(isEraser, brushNorm) {
                        detectDragGestures(
                            onDragStart = { pos ->
                                val norm = Offset(
                                    (pos.x / canvasSize.width.coerceAtLeast(1)).coerceIn(0f, 1f),
                                    (pos.y / canvasSize.height.coerceAtLeast(1)).coerceIn(0f, 1f),
                                )
                                activePoints = listOf(norm)
                            },
                            onDrag = { change, _ ->
                                change.consume()
                                val pos = change.position
                                val norm = Offset(
                                    (pos.x / canvasSize.width.coerceAtLeast(1)).coerceIn(0f, 1f),
                                    (pos.y / canvasSize.height.coerceAtLeast(1)).coerceIn(0f, 1f),
                                )
                                activePoints = activePoints + norm
                            },
                            onDragEnd = {
                                if (activePoints.isNotEmpty()) {
                                    strokes.add(
                                        NormalizedStroke(
                                            points = activePoints,
                                            normalizedRadius = brushNorm,
                                            erase = isEraser,
                                        ),
                                    )
                                    activePoints = emptyList()
                                }
                            },
                            onDragCancel = { activePoints = emptyList() },
                        )
                    },
            ) {
                baseBitmap?.let { bmp ->
                    if (!bmp.isRecycled) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = baseAsset.name,
                            contentScale = ContentScale.FillBounds,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }

                Canvas(modifier = Modifier.fillMaxSize()) {
                    if (inverted) {
                        drawRect(color = palette.accent.copy(alpha = 0.38f))
                    }
                    val all = if (activePoints.isNotEmpty()) {
                        strokes + NormalizedStroke(activePoints, brushNorm, isEraser)
                    } else {
                        strokes
                    }
                    val minSide = size.minDimension
                    for (stroke in all) {
                        val color = if (stroke.erase) Color(0x88000000) else palette.accent.copy(alpha = 0.58f)
                        val strokeW = stroke.normalizedRadius * minSide * 2f
                        if (stroke.points.size == 1) {
                            val pt = stroke.points[0]
                            drawCircle(
                                color = color,
                                radius = strokeW / 2f,
                                center = Offset(pt.x * size.width, pt.y * size.height),
                            )
                        } else if (stroke.points.size > 1) {
                            val path = Path().apply {
                                val first = stroke.points[0]
                                moveTo(first.x * size.width, first.y * size.height)
                                for (i in 1 until stroke.points.size) {
                                    val pt = stroke.points[i]
                                    lineTo(pt.x * size.width, pt.y * size.height)
                                }
                            }
                            drawPath(
                                path = path,
                                color = color,
                                style = Stroke(width = strokeW, cap = StrokeCap.Round, join = StrokeJoin.Round),
                            )
                        }
                    }
                }
            }
        }

        // Minimal Bottom Controls
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = palette.surface,
            border = BorderStroke(1.dp, palette.border),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Slider(
                    value = brushNorm,
                    onValueChange = { brushNorm = it },
                    valueRange = 0.015f..0.14f,
                    colors = SliderDefaults.colors(
                        thumbColor = palette.accent,
                        activeTrackColor = palette.accent,
                    ),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        MinimalChip("ブラシ", selected = !isEraser, onClick = { isEraser = false })
                        MinimalChip("消しゴム", selected = isEraser, onClick = { isEraser = true })
                        MinimalChip("クリア", onClick = {
                            strokes.clear()
                            inverted = false
                        })
                    }
                    Button(
                        onClick = {
                            val outW = baseAsset.width.coerceIn(512, 4096)
                            val outH = baseAsset.height.coerceIn(512, 4096)
                            val bmp = rasterizeBinaryMask(outW, outH, strokes.toList(), inverted)
                            onSaveMask(bmp)
                        },
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.accent,
                            contentColor = palette.onAccent,
                        ),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        modifier = Modifier.height(36.dp),
                    ) {
                        Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text("保存", fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

private fun rasterizeBinaryMask(
    width: Int,
    height: Int,
    strokes: List<NormalizedStroke>,
    inverted: Boolean,
): Bitmap {
    val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = AndroidCanvas(bmp)
    canvas.drawColor(if (inverted) AndroidColor.WHITE else AndroidColor.BLACK)

    val minSide = minOf(width, height).toFloat()
    val paint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
        style = AndroidPaint.Style.STROKE
        strokeCap = AndroidPaint.Cap.ROUND
        strokeJoin = AndroidPaint.Join.ROUND
    }
    val dotPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
        style = AndroidPaint.Style.FILL
    }

    for (stroke in strokes) {
        val isWhite = if (inverted) stroke.erase else !stroke.erase
        val c = if (isWhite) AndroidColor.WHITE else AndroidColor.BLACK
        val sw = stroke.normalizedRadius * minSide * 2f
        if (stroke.points.size == 1) {
            dotPaint.color = c
            val pt = stroke.points[0]
            canvas.drawCircle(pt.x * width, pt.y * height, sw / 2f, dotPaint)
        } else if (stroke.points.size > 1) {
            paint.color = c
            paint.strokeWidth = sw
            val p = AndroidPath().apply {
                val f = stroke.points[0]
                moveTo(f.x * width, f.y * height)
                for (i in 1 until stroke.points.size) {
                    val pt = stroke.points[i]
                    lineTo(pt.x * width, pt.y * height)
                }
            }
            canvas.drawPath(p, paint)
        }
    }
    return bmp
}
