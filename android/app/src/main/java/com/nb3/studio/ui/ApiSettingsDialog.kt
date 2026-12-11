package com.nb3.studio.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nb3.studio.model.HarmCategory
import com.nb3.studio.model.SafetyThresholdOption
import com.nb3.studio.model.StudioConfig
import com.nb3.studio.ui.components.MinimalChip
import com.nb3.studio.ui.theme.LocalStudioPalette

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ApiSettingsDialog(
    viewModel: StudioViewModel,
    config: StudioConfig,
    onDismiss: () -> Unit,
    onUpdateConfig: ((StudioConfig) -> StudioConfig) -> Unit,
    onOpenBatterySettings: () -> Unit,
) {
    val palette = LocalStudioPalette.current
    val verifyMsg by viewModel.apiVerifyMessage.collectAsStateWithLifecycle()
    val isVerifying by viewModel.isVerifyingKey.collectAsStateWithLifecycle()

    var keyInput by remember { mutableStateOf(viewModel.loadApiKeyForEditing()) }
    var revealKey by remember { mutableStateOf(false) }
    var showSafety by remember { mutableStateOf(false) }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = palette.surface,
            border = BorderStroke(1.dp, palette.border),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 620.dp),
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Rounded.Key, contentDescription = null, tint = palette.accent, modifier = Modifier.size(18.dp))
                        Text("Gemini Studio API", color = palette.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Rounded.Close, contentDescription = "閉じる", tint = palette.textSecondary, modifier = Modifier.size(17.dp))
                    }
                }

                // Encrypted Key Input
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = palette.surfaceElevated,
                    border = BorderStroke(1.dp, palette.border),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        BasicTextField(
                            value = keyInput,
                            onValueChange = { keyInput = it },
                            singleLine = true,
                            visualTransformation = if (revealKey) VisualTransformation.None else PasswordVisualTransformation(),
                            textStyle = TextStyle(
                                color = palette.textPrimary,
                                fontSize = 13.sp,
                                fontFamily = FontFamily.Monospace,
                            ),
                            cursorBrush = SolidColor(palette.accent),
                            modifier = Modifier.weight(1f),
                            decorationBox = { inner ->
                                if (keyInput.isEmpty()) {
                                    Text("AIza...", color = palette.textMuted, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
                                }
                                inner()
                            },
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (revealKey) "隠す" else "表示",
                            color = palette.textSecondary,
                            fontSize = 11.sp,
                            modifier = Modifier.clickable { revealKey = !revealKey },
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { viewModel.saveApiKey(keyInput) },
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.accent,
                            contentColor = palette.onAccent,
                        ),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        modifier = Modifier.height(36.dp),
                    ) {
                        Text("暗号化保存", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }

                    MinimalChip(
                        label = if (isVerifying) "確認中…" else "接続確認",
                        onClick = { if (!isVerifying) viewModel.verifyApiKey(keyInput) },
                    )

                    if (keyInput.isNotEmpty()) {
                        MinimalChip(
                            label = "削除",
                            onClick = {
                                keyInput = ""
                                viewModel.clearApiKey()
                            },
                        )
                    }
                }

                if (isVerifying) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = palette.accent,
                    )
                }

                verifyMsg?.let { msg ->
                    Text(
                        text = msg,
                        color = if (msg.contains("エラー")) palette.rose else palette.emerald,
                        fontSize = 11.sp,
                    )
                }

                // API Version & Retries
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MinimalChip("v1beta", selected = config.apiVersion == "v1beta", onClick = {
                        onUpdateConfig { it.copy(apiVersion = "v1beta") }
                    })
                    MinimalChip("v1", selected = config.apiVersion == "v1", onClick = {
                        onUpdateConfig { it.copy(apiVersion = "v1") }
                    })
                    MinimalChip("リトライ ${config.maxRetries}", onClick = {
                        onUpdateConfig { it.copy(maxRetries = (it.maxRetries + 1) % 5) }
                    })
                    MinimalChip("${config.timeoutSeconds}s", onClick = {
                        val next = when (config.timeoutSeconds) {
                            180 -> 360
                            360 -> 540
                            else -> 180
                        }
                        onUpdateConfig { it.copy(timeoutSeconds = next) }
                    })
                }

                // HyperOS 4 / Android 17 Background Optimization Shortcut
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = palette.surfaceElevated,
                    border = BorderStroke(1.dp, palette.border),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onOpenBatterySettings),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Rounded.BatteryChargingFull, contentDescription = null, tint = palette.accent, modifier = Modifier.size(16.dp))
                        Text("HyperOS バッテリー制限設定", color = palette.textPrimary, fontSize = 12.sp)
                    }
                }

                // Collapsible 9-category Safety settings
                Text(
                    text = if (showSafety) "安全性設定 ▲" else "安全性設定 ▼",
                    color = palette.textSecondary,
                    fontSize = 12.sp,
                    modifier = Modifier.clickable { showSafety = !showSafety },
                )

                if (showSafety) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        HarmCategory.entries.forEach { cat ->
                            val current = config.safetySettings[cat.wireKey] ?: SafetyThresholdOption.DEFAULT
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(cat.label, color = palette.textSecondary, fontSize = 11.sp)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    MinimalChip(
                                        label = current.label,
                                        selected = current != SafetyThresholdOption.DEFAULT,
                                        padding = PaddingValues(horizontal = 9.dp, vertical = 4.dp),
                                        onClick = {
                                            val all = SafetyThresholdOption.entries
                                            val next = all[(all.indexOf(current) + 1) % all.size]
                                            onUpdateConfig { cur ->
                                                cur.copy(safetySettings = cur.safetySettings + (cat.wireKey to next))
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
