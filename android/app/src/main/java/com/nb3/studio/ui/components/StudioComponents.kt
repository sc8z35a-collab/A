package com.nb3.studio.ui.components

import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nb3.studio.R
import com.nb3.studio.graphics.HighResImageEngine
import com.nb3.studio.ui.theme.LocalStudioPalette
import java.io.File

/**
 * Bounded 24MB Display P3 thumbnail cache for lock-free 120Hz scrolling.
 * Integrates with NB3Application.onTrimMemory() so HyperOS 4 LMKD never kills the background app.
 */
object ThumbnailMemoryCache {
    private const val MAX_KB = 24 * 1024
    private val cache = object : LruCache<String, Bitmap>(MAX_KB) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.allocationByteCount / 1024).coerceAtLeast(1)
    }

    fun get(key: String): Bitmap? = cache.get(key)

    fun put(key: String, bmp: Bitmap) {
        if (!bmp.isRecycled) cache.put(key, bmp)
    }

    fun trimToHalf() {
        cache.trimToSize(MAX_KB / 2)
    }

    fun evictAll() {
        cache.evictAll()
    }
}

/**
 * GPU-composited 120Hz spring tactile press modifier with POCO F7 X-axis haptic feedback.
 */
fun Modifier.tactileScaleClick(
    enabled: Boolean = true,
    pressedScale: Float = 0.955f,
    haptic: Boolean = true,
    onClick: () -> Unit,
): Modifier = composed {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val hapticFeedback = LocalHapticFeedback.current
    val scale by animateFloatAsState(
        targetValue = if (isPressed && enabled) pressedScale else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMedium,
        ),
        label = "tactileScale",
    )
    this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .clickable(
            interactionSource = interactionSource,
            indication = null,
            enabled = enabled,
            onClick = {
                if (haptic) {
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                }
                onClick()
            },
        )
}

/**
 * 120Hz spring sliding capsule tab bar for 2-tab minimal navigation (`Batch` / `出力`).
 */
@Composable
fun SlidingPillTabBar(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    compact: Boolean,
) {
    val palette = LocalStudioPalette.current
    val tabWidth = if (compact) 74.dp else 82.dp
    val barHeight = if (compact) 30.dp else 34.dp
    val indicatorOffset by animateDpAsState(
        targetValue = tabWidth * selectedIndex,
        animationSpec = spring(
            dampingRatio = 0.78f,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "slidingPillOffset",
    )

    Surface(
        shape = RoundedCornerShape(999.dp),
        color = palette.surface,
        border = BorderStroke(1.dp, palette.border),
    ) {
        Box(
            modifier = Modifier
                .padding(2.dp)
                .width(tabWidth * labels.size)
                .height(barHeight),
        ) {
            // Sliding Display P3 gold capsule
            Box(
                modifier = Modifier
                    .offset(x = indicatorOffset)
                    .width(tabWidth)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(999.dp))
                    .background(palette.accentSoft)
                    .padding(1.dp),
            )

            Row(modifier = Modifier.fillMaxSize()) {
                labels.forEachIndexed { idx, label ->
                    val selected = idx == selectedIndex
                    val textColor by animateColorAsState(
                        targetValue = if (selected) palette.accent else palette.textSecondary,
                        animationSpec = tween(180),
                        label = "slidingTabText",
                    )
                    Box(
                        modifier = Modifier
                            .width(tabWidth)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(999.dp))
                            .tactileScaleClick(pressedScale = 0.94f) { onSelect(idx) },
                        contentAlignment = Alignment.Center,
                    ) {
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
        }
    }
}

/**
 * Primary luminous gold CTA button with subtle GPU specular sheen sweep during submission/activity.
 */
@Composable
fun LuminousCtaButton(
    label: String,
    loading: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: (@Composable () -> Unit)? = null,
) {
    val palette = LocalStudioPalette.current
    val haptic = LocalHapticFeedback.current

    Surface(
        shape = RoundedCornerShape(13.dp),
        color = palette.accent,
        modifier = modifier
            .height(45.dp)
            .tactileScaleClick(enabled = !loading, pressedScale = 0.965f, haptic = false) {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onClick()
            },
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            // Subtle vertical metallic gradient highlight
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.White.copy(alpha = 0.16f),
                                Color.Transparent,
                                Color.Black.copy(alpha = 0.08f),
                            ),
                        ),
                    ),
            )

            if (loading) {
                val shimmer = rememberInfiniteTransition(label = "ctaSheen")
                val phase by shimmer.animateFloat(
                    initialValue = -0.4f,
                    targetValue = 1.4f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(1200, easing = FastOutSlowInEasing),
                        repeatMode = RepeatMode.Restart,
                    ),
                    label = "ctaPhase",
                )
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val beamW = size.width * 0.45f
                    val startX = phase * size.width - beamW / 2f
                    drawRect(
                        brush = Brush.horizontalGradient(
                            colors = listOf(Color.Transparent, Color.White.copy(alpha = 0.28f), Color.Transparent),
                            startX = startX,
                            endX = startX + beamW,
                        ),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (loading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = palette.onAccent,
                    )
                    Spacer(Modifier.width(8.dp))
                } else if (leadingIcon != null) {
                    leadingIcon()
                    Spacer(Modifier.width(6.dp))
                }
                Text(
                    text = label,
                    color = palette.onAccent,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

/**
 * Breathing Display P3 beacon dot for active cloud Batch jobs (pure GPU graphicsLayer, zero idle draw when inactive).
 */
@Composable
fun PulsingBeaconDot(
    color: Color,
    active: Boolean,
    size: Dp = 10.dp,
) {
    if (!active) {
        Box(
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .background(color),
        )
        return
    }
    val transition = rememberInfiniteTransition(label = "beacon")
    val pulse by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "beaconPulse",
    )
    Box(modifier = Modifier.size(size * 2f), contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier
                .size(size)
                .graphicsLayer {
                    val s = 1f + pulse * 1.15f
                    scaleX = s
                    scaleY = s
                    alpha = (1f - pulse) * 0.55f
                }
                .clip(CircleShape)
                .background(color),
        )
        Box(
            modifier = Modifier
                .size(size * 0.85f)
                .clip(CircleShape)
                .background(color),
        )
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

/**
 * Circular transparent obsidian-and-gold optical emblem.
 * Rotates smoothly on GPU ONLY while [spinning] is true (zero idle frames / zero idle battery draw).
 */
@Composable
fun ApertureMark(
    size: Dp = 26.dp,
    spinning: Boolean = false,
) {
    val rotation = if (spinning) {
        val transition = rememberInfiniteTransition(label = "apertureSpin")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 5200, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "apertureAngle",
        ).value
    } else {
        0f
    }

    Image(
        painter = painterResource(id = R.drawable.ic_nb3_emblem),
        contentDescription = "NB3",
        contentScale = ContentScale.Fit,
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .graphicsLayer { rotationZ = rotation },
    )
}

/**
 * Subtle GPU-composited golden shimmer sweep for actively running cloud Batch items.
 */
@Composable
fun ActiveProgressSweep(modifier: Modifier = Modifier) {
    val palette = LocalStudioPalette.current
    val transition = rememberInfiniteTransition(label = "progressSweep")
    val phase by transition.animateFloat(
        initialValue = -0.35f,
        targetValue = 1.35f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1500, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "sweepPhase",
    )

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(2.dp),
    ) {
        val w = size.width
        val beamW = w * 0.44f
        val startX = (phase * w) - (beamW / 2f)
        drawRect(
            color = palette.accent.copy(alpha = 0.14f),
            size = size,
        )
        drawRect(
            brush = Brush.horizontalGradient(
                colors = listOf(Color.Transparent, palette.accent, Color.Transparent),
                startX = startX,
                endX = startX + beamW,
            ),
            topLeft = Offset(startX.coerceAtLeast(0f), 0f),
            size = Size(beamW.coerceAtMost(w), size.height),
        )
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
    val bg by animateColorAsState(
        targetValue = if (selected) palette.accentSoft else palette.surfaceElevated,
        animationSpec = tween(180),
        label = "chipBg",
    )
    val border by animateColorAsState(
        targetValue = if (selected) palette.accent.copy(alpha = 0.72f) else palette.border,
        animationSpec = tween(180),
        label = "chipBorder",
    )
    val textColor by animateColorAsState(
        targetValue = if (selected) palette.accent else palette.textPrimary,
        animationSpec = tween(180),
        label = "chipText",
    )

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = bg,
        border = BorderStroke(1.dp, border),
        modifier = modifier.tactileScaleClick(pressedScale = 0.945f, onClick = onClick),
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
