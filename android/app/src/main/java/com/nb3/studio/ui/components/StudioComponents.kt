package com.nb3.studio.ui.components

import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nb3.studio.graphics.HighResImageEngine
import com.nb3.studio.ui.theme.LocalStudioPalette
import java.io.File
import kotlin.math.cos
import kotlin.math.sin

/**
 * Bounded 24MB Display P3 thumbnail cache for lock-free 120Hz scrolling.
 */
object ThumbnailMemoryCache {
    private val cache = object : LruCache<String, Bitmap>(24 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.allocationByteCount / 1024).coerceAtLeast(1)
    }

    fun get(key: String): Bitmap? = cache.get(key)
    fun put(key: String, bmp: Bitmap) {
        if (!bmp.isRecycled) cache.put(key, bmp)
    }
}

@Composable
fun AsyncFileImage(
    filePath: String,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    maxDimPx: Int = 512,
    contentScale: ContentScale = ContentScale.Crop,
) {
    val palette = LocalStudioPalette.current
    val cacheKey = "$filePath@$maxDimPx"
    var bitmap by remember(cacheKey) { mutableStateOf(ThumbnailMemoryCache.get(cacheKey)) }

    LaunchedEffect(cacheKey) {
        if (bitmap == null) {
            val decoded = HighResImageEngine.decodeThumbnail(File(filePath), maxDimPx)
            if (decoded != null) {
                ThumbnailMemoryCache.put(cacheKey, decoded)
                bitmap = decoded
            }
        }
    }

    val current = bitmap
    if (current != null && !current.isRecycled) {
        Image(
            bitmap = current.asImageBitmap(),
            contentDescription = contentDescription,
            contentScale = contentScale,
            modifier = modifier,
        )
    } else {
        Box(
            modifier = modifier.background(palette.surfaceElevated),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = if (filePath.endsWith(".svg", ignoreCase = true)) "SVG" else "…",
                color = palette.textMuted,
                fontSize = 11.sp,
            )
        }
    }
}

@Composable
fun ApertureMark(size: Dp = 22.dp, color: Color = LocalStudioPalette.current.accent) {
    Canvas(modifier = Modifier.size(size)) {
        val r = this.size.minDimension / 2f
        val c = Offset(this.size.width / 2f, this.size.height / 2f)
        drawCircle(
            color = color,
            radius = r * 0.88f,
            center = c,
            style = Stroke(width = r * 0.14f),
        )
        for (i in 0 until 6) {
            val angle = Math.toRadians((i * 60.0) - 90.0)
            val x1 = c.x + (r * 0.86f * cos(angle)).toFloat()
            val y1 = c.y + (r * 0.86f * sin(angle)).toFloat()
            val nextAngle = Math.toRadians(((i + 1) * 60.0) - 90.0)
            val x2 = c.x + (r * 0.34f * cos(nextAngle)).toFloat()
            val y2 = c.y + (r * 0.34f * sin(nextAngle)).toFloat()
            drawLine(color = color, start = Offset(x1, y1), end = Offset(x2, y2), strokeWidth = r * 0.11f)
        }
        drawCircle(color = color, radius = r * 0.2f, center = c)
    }
}

@Composable
fun MinimalChip(
    label: String,
    selected: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingDotColor: Color? = null,
    padding: PaddingValues = PaddingValues(horizontal = 11.dp, vertical = 7.dp),
) {
    val palette = LocalStudioPalette.current
    val bg = if (selected) palette.accentSoft else palette.surfaceElevated
    val border = if (selected) palette.accent.copy(alpha = 0.7f) else palette.border
    val textColor = if (selected) palette.accent else palette.textPrimary

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = bg,
        border = BorderStroke(1.dp, border),
        modifier = modifier.clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(padding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (leadingDotColor != null) {
                Canvas(modifier = Modifier.size(6.dp)) {
                    drawCircle(color = leadingDotColor)
                }
                Spacer(Modifier.width(6.dp))
            }
            Text(
                text = label,
                color = textColor,
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
            )
        }
    }
}

@Composable
fun CheckerboardCanvas(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.fillMaxSize()) {
        val cell = 14.dp.toPx()
        val c1 = Color(0xFF1A1E28)
        val c2 = Color(0xFF262C3B)
        var y = 0f
        var row = 0
        while (y < size.height) {
            var x = 0f
            var col = 0
            while (x < size.width) {
                drawRect(
                    color = if ((row + col) % 2 == 0) c1 else c2,
                    topLeft = Offset(x, y),
                    size = Size(cell, cell),
                )
                x += cell
                col++
            }
            y += cell
            row++
        }
    }
}
