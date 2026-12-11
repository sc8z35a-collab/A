package com.nb3.studio.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nb3.studio.model.AspectRatioOption
import com.nb3.studio.model.BackgroundMode
import com.nb3.studio.model.ImageSizeOption
import com.nb3.studio.model.OutputMimeType
import com.nb3.studio.model.PerceptionPreset
import com.nb3.studio.model.ReferenceAsset
import com.nb3.studio.model.STUDIO_MODELS
import com.nb3.studio.model.ServiceTierOption
import com.nb3.studio.model.StudioConfig
import com.nb3.studio.model.TaskMode
import com.nb3.studio.model.ThinkingLevelOption
import com.nb3.studio.model.getResolutionSpec
import com.nb3.studio.ui.components.MinimalChip
import com.nb3.studio.ui.theme.LocalStudioPalette
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsBottomSheet(
    config: StudioConfig,
    references: List<ReferenceAsset>,
    hasMask: Boolean,
    onDismiss: () -> Unit,
    onUpdateConfig: ((StudioConfig) -> StudioConfig) -> Unit,
    onOpenMaskEditor: () -> Unit,
) {
    val palette = LocalStudioPalette.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val modelMeta = remember(config.model) {
        STUDIO_MODELS.firstOrNull { it.id == config.model } ?: STUDIO_MODELS.first()
    }
    val resSpec = remember(config.aspectRatio, config.imageSize) {
        getResolutionSpec(config.aspectRatio, config.imageSize)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.surface,
        contentColor = palette.textPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Model
            SettingBlock("モデル") {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    STUDIO_MODELS.forEach { m ->
                        MinimalChip(
                            label = "${m.shortName} · ${m.badge}",
                            selected = config.model == m.id,
                            onClick = {
                                onUpdateConfig { cur ->
                                    val nextSize = if (!m.supports8K && cur.imageSize == ImageSizeOption.S8K) {
                                        ImageSizeOption.S4K
                                    } else if (!m.supports512 && cur.imageSize == ImageSizeOption.S512) {
                                        ImageSizeOption.S1K
                                    } else {
                                        cur.imageSize
                                    }
                                    cur.copy(model = m.id, imageSize = nextSize)
                                }
                            },
                        )
                    }
                }
            }

            // Mode
            SettingBlock("モード") {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TaskMode.entries.forEach { mode ->
                        MinimalChip(
                            label = mode.shortLabel,
                            selected = config.taskMode == mode,
                            onClick = { onUpdateConfig { it.copy(taskMode = mode) } },
                        )
                    }
                }

                if (config.taskMode == TaskMode.LAYER_DECOMPOSE) {
                    Spacer(Modifier.height(8.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("層数", color = palette.textSecondary, fontSize = 12.sp)
                        (3..6).forEach { count ->
                            MinimalChip(
                                label = "${count}層",
                                selected = config.layerCount == count,
                                onClick = { onUpdateConfig { it.copy(layerCount = count) } },
                            )
                        }
                    }
                }

                if (config.taskMode == TaskMode.DENSE_PERCEPTION) {
                    Spacer(Modifier.height(8.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        PerceptionPreset.entries.forEach { preset ->
                            MinimalChip(
                                label = preset.label,
                                selected = config.perceptionPreset == preset,
                                onClick = { onUpdateConfig { it.copy(perceptionPreset = preset) } },
                            )
                        }
                    }
                }

                if (config.taskMode == TaskMode.HARD_MASK) {
                    Spacer(Modifier.height(8.dp))
                    MinimalChip(
                        label = if (hasMask) "マスク再描画 (済)" else "マスク描画を開く (${references.size}枚)",
                        selected = true,
                        onClick = onOpenMaskEditor,
                    )
                }
            }

            // Resolution & Aspect Ratio
            SettingBlock("解像度 · ${resSpec.width}×${resSpec.height}") {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val sizes = buildList {
                        if (modelMeta.supports512) add(ImageSizeOption.S512)
                        add(ImageSizeOption.S1K)
                        add(ImageSizeOption.S2K)
                        add(ImageSizeOption.S4K)
                        if (modelMeta.supports8K) add(ImageSizeOption.S8K)
                    }
                    sizes.forEach { sz ->
                        MinimalChip(
                            label = sz.wireValue,
                            selected = config.imageSize == sz,
                            onClick = { onUpdateConfig { it.copy(imageSize = sz) } },
                        )
                    }
                }
            }

            if (config.taskMode != TaskMode.UPSCALE) {
                SettingBlock("比率") {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        AspectRatioOption.entries.forEach { ratio ->
                            MinimalChip(
                                label = ratio.label,
                                selected = config.aspectRatio == ratio,
                                onClick = { onUpdateConfig { it.copy(aspectRatio = ratio) } },
                            )
                        }
                    }
                }
            }

            // Format, Background, Thinking
            SettingBlock("形式 · 背景 · 思考") {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutputMimeType.entries.forEach { mime ->
                        MinimalChip(
                            label = mime.label,
                            selected = config.mimeType == mime,
                            onClick = { onUpdateConfig { it.copy(mimeType = mime) } },
                        )
                    }
                    BackgroundMode.entries.forEach { bg ->
                        MinimalChip(
                            label = bg.label,
                            selected = config.background == bg,
                            onClick = {
                                onUpdateConfig {
                                    it.copy(
                                        background = bg,
                                        mimeType = if (bg == BackgroundMode.TRANSPARENT) OutputMimeType.PNG else it.mimeType,
                                    )
                                }
                            },
                        )
                    }
                    ThinkingLevelOption.entries.forEach { lv ->
                        MinimalChip(
                            label = lv.label,
                            selected = config.thinkingLevel == lv,
                            onClick = { onUpdateConfig { it.copy(thinkingLevel = lv) } },
                        )
                    }
                }
            }

            // Parallel Concurrency & Service Tier
            SettingBlock("並列 ${config.concurrency} · Tier") {
                Slider(
                    value = config.concurrency.toFloat(),
                    onValueChange = { v -> onUpdateConfig { it.copy(concurrency = v.roundToInt().coerceIn(1, 8)) } },
                    valueRange = 1f..8f,
                    steps = 6,
                    colors = SliderDefaults.colors(
                        thumbColor = palette.accent,
                        activeTrackColor = palette.accent,
                    ),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ServiceTierOption.entries.forEach { tier ->
                        MinimalChip(
                            label = tier.label,
                            selected = config.serviceTier == tier,
                            onClick = { onUpdateConfig { it.copy(serviceTier = tier) } },
                        )
                    }
                }
            }

            // Grounding & Gallery Auto-save toggles
            SettingBlock("オプション") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    MinimalToggleRow("Pictures/NB3 へ自動保存", config.autoSaveToGallery) { checked ->
                        onUpdateConfig { it.copy(autoSaveToGallery = checked) }
                    }
                    MinimalToggleRow("Google Web検索", config.enableWebSearch) { checked ->
                        onUpdateConfig { it.copy(enableWebSearch = checked) }
                    }
                    MinimalToggleRow("Google 画像検索", config.enableImageSearch) { checked ->
                        onUpdateConfig { it.copy(enableImageSearch = checked) }
                    }
                    MinimalToggleRow("テキスト応答を含める", config.includeTextModality) { checked ->
                        onUpdateConfig { it.copy(includeTextModality = checked) }
                    }
                }
            }

            // Seed
            SettingBlock("Seed") {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = palette.surfaceElevated,
                        border = BorderStroke(1.dp, palette.border),
                        modifier = Modifier.weight(1f),
                    ) {
                        BasicTextField(
                            value = config.seed?.toString().orEmpty(),
                            onValueChange = { raw ->
                                val parsed = raw.filter { it.isDigit() }.take(12).toLongOrNull()
                                onUpdateConfig { it.copy(seed = parsed) }
                            },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            textStyle = TextStyle(
                                color = palette.textPrimary,
                                fontSize = 13.sp,
                                fontFamily = FontFamily.Monospace,
                            ),
                            cursorBrush = SolidColor(palette.accent),
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            decorationBox = { inner ->
                                if (config.seed == null) {
                                    Text("ランダム", color = palette.textMuted, fontSize = 13.sp)
                                }
                                inner()
                            },
                        )
                    }
                    MinimalChip(
                        label = "連番",
                        selected = config.autoIncrementSeed,
                        onClick = { onUpdateConfig { it.copy(autoIncrementSeed = !it.autoIncrementSeed) } },
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingBlock(title: String, content: @Composable () -> Unit) {
    val palette = LocalStudioPalette.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = title,
            color = palette.textSecondary,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.4.sp,
        )
        content()
    }
}

@Composable
private fun MinimalToggleRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val palette = LocalStudioPalette.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, color = palette.textPrimary, fontSize = 13.sp)
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = palette.onAccent,
                checkedTrackColor = palette.accent,
            ),
        )
    }
}
