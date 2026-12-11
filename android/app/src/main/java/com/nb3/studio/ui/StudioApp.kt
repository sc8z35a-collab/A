package com.nb3.studio.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutoutPadding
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.Brush
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nb3.studio.engine.PromptMatrix
import com.nb3.studio.model.AspectRatioOption
import com.nb3.studio.model.AsyncBatchJobRecord
import com.nb3.studio.model.BatchItemStatus
import com.nb3.studio.model.BatchQueueItem
import com.nb3.studio.model.GalleryRecord
import com.nb3.studio.model.ImageSizeOption
import com.nb3.studio.model.ReferenceAsset
import com.nb3.studio.model.STUDIO_MODELS
import com.nb3.studio.model.StudioPersistedState
import com.nb3.studio.model.TaskMode
import com.nb3.studio.ui.components.ActiveProgressSweep
import com.nb3.studio.ui.components.ApertureMark
import com.nb3.studio.ui.components.AsyncFileImage
import com.nb3.studio.ui.components.MinimalChip
import com.nb3.studio.ui.components.tactileScaleClick
import com.nb3.studio.ui.theme.LocalStudioPalette

@Composable
fun StudioApp(
    viewModel: StudioViewModel,
    onPickReferences: () -> Unit,
    onEnsureNotificationPermission: () -> Unit,
    onOpenBatterySettings: () -> Unit,
) {
    val palette = LocalStudioPalette.current
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val state by viewModel.persistedState.collectAsStateWithLifecycle()
    val isRunning by viewModel.isBatchRunning.collectAsStateWithLifecycle()
    val activeTab by viewModel.activeTab.collectAsStateWithLifecycle()
    val isFullscreen by viewModel.isFullscreen.collectAsStateWithLifecycle()
    val showSettings by viewModel.showSettingsSheet.collectAsStateWithLifecycle()
    val showApiDialog by viewModel.showApiDialog.collectAsStateWithLifecycle()
    val inspectingId by viewModel.inspectingRecordId.collectAsStateWithLifecycle()
    val maskAsset by viewModel.maskEditingAsset.collectAsStateWithLifecycle()
    val apiConfigured by viewModel.apiKeyConfigured.collectAsStateWithLifecycle()
    val toast by viewModel.toastMessage.collectAsStateWithLifecycle()
    val isAsyncBusy by viewModel.isAsyncBusy.collectAsStateWithLifecycle()

    var inspectingErrorItem by remember { mutableStateOf<BatchQueueItem?>(null) }

    val inspectingRecord = remember(inspectingId, state.gallery) {
        inspectingId?.let { id -> state.gallery.firstOrNull { it.id == id } }
    }

    // Android 17 Predictive Back handling across overlays & tabs
    BackHandler(
        enabled = inspectingErrorItem != null || inspectingRecord != null || maskAsset != null || showSettings || showApiDialog || isFullscreen,
    ) {
        when {
            inspectingErrorItem != null -> inspectingErrorItem = null
            maskAsset != null -> viewModel.openMaskEditor(null)
            inspectingRecord != null -> viewModel.openInspector(null)
            showApiDialog -> viewModel.setShowApiDialog(false)
            showSettings -> viewModel.setShowSettings(false)
            isFullscreen -> viewModel.setFullscreen(false)
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.canvas)
            .let { mod ->
                if (isFullscreen) {
                    mod.displayCutoutPadding().imePadding()
                } else {
                    mod.statusBarsPadding().navigationBarsPadding().displayCutoutPadding().imePadding()
                }
            },
    ) {
        val isLandscape = maxWidth > maxHeight
        val isLandscapeCompact = isLandscape && maxHeight < 560.dp

        Column(modifier = Modifier.fillMaxSize()) {
            StudioTopBar(
                activeTab = activeTab,
                galleryCount = state.gallery.size,
                apiConfigured = apiConfigured,
                isRunning = isRunning,
                isFullscreen = isFullscreen,
                darkTheme = state.darkTheme,
                compact = isLandscapeCompact,
                onSelectTab = viewModel::setTab,
                onOpenApi = { viewModel.setShowApiDialog(true) },
                onToggleFullscreen = viewModel::toggleFullscreen,
                onOpenSettings = { viewModel.setShowSettings(true) },
                onToggleTheme = viewModel::toggleTheme,
            )

            // 120Hz directional parallax + fade tab transition
            AnimatedContent(
                targetState = activeTab,
                transitionSpec = {
                    val forward = targetState.ordinal >= initialState.ordinal
                    val enterOffset = { fullWidth: Int -> if (forward) fullWidth / 14 else -fullWidth / 14 }
                    val exitOffset = { fullWidth: Int -> if (forward) -fullWidth / 14 else fullWidth / 14 }
                    (fadeIn(tween(210, easing = FastOutSlowInEasing)) +
                        slideInHorizontally(tween(230, easing = FastOutSlowInEasing), enterOffset))
                        .togetherWith(
                            fadeOut(tween(150)) +
                                slideOutHorizontally(tween(190, easing = FastOutSlowInEasing), exitOffset),
                        )
                },
                label = "tabTransition",
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) { tab ->
                when (tab) {
                    StudioTab.CREATE -> CreateStage(
                        state = state,
                        isRunning = isRunning,
                        isLandscape = isLandscapeCompact,
                        onPromptChange = viewModel::updatePromptDraft,
                        onPickReferences = onPickReferences,
                        onRemoveReference = viewModel::removeReference,
                        onCycleReferenceRole = viewModel::cycleReferenceRole,
                        onEditMask = { asset -> viewModel.openMaskEditor(asset) },
                        onSelectSize = { size -> viewModel.updateConfig { it.copy(imageSize = size) } },
                        onSelectRatio = { ratio -> viewModel.updateConfig { it.copy(aspectRatio = ratio) } },
                        onSelectMode = { mode -> viewModel.updateConfig { it.copy(taskMode = mode) } },
                        onEnqueue = { viewModel.enqueueDraft(clearDraft = true) },
                        onRunOrStop = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            if (isRunning) {
                                viewModel.stopBatch()
                            } else {
                                onEnsureNotificationPermission()
                                viewModel.executeBatch()
                            }
                        },
                        onRemoveQueueItem = viewModel::removeQueueItem,
                        onRetryQueueItem = {
                            onEnsureNotificationPermission()
                            viewModel.retryQueueItem(it)
                        },
                        onClearCompleted = viewModel::clearCompletedQueue,
                        onClearAll = viewModel::clearAllQueue,
                        onOpenGalleryResult = { item ->
                            val match = state.gallery.firstOrNull { g ->
                                item.result?.interactionId != null && g.interactionId == item.result.interactionId
                            } ?: state.gallery.firstOrNull { it.title == item.title }
                            if (match != null) {
                                viewModel.openInspector(match.id)
                            } else {
                                viewModel.setTab(StudioTab.GALLERY)
                            }
                        },
                        onInspectError = { item -> inspectingErrorItem = item },
                    )

                    StudioTab.ASYNC_BATCH -> AsyncBatchStage(
                        queueCount = state.queue.size,
                        hasPrompt = state.promptDraft.isNotBlank(),
                        jobs = state.asyncJobs,
                        busy = isAsyncBusy,
                        onSubmit = viewModel::submitAsyncBatch,
                        onRefresh = viewModel::refreshAsyncBatches,
                        onImport = viewModel::importAsyncBatchResults,
                        onCancel = viewModel::cancelAsyncBatch,
                        onDelete = viewModel::deleteAsyncBatch,
                    )

                    StudioTab.GALLERY -> GalleryStage(
                        records = state.gallery,
                        isLandscape = isLandscape,
                        onOpenInspector = { viewModel.openInspector(it.id) },
                    )
                }
            }
        }

        // Spring-animated floating minimal toast
        AnimatedVisibility(
            visible = toast != null,
            enter = fadeIn(tween(180)) + slideInVertically(
                animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
                initialOffsetY = { it / 2 },
            ),
            exit = fadeOut(tween(150)) + slideOutVertically(targetOffsetY = { it / 2 }),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 18.dp),
        ) {
            toast?.let { msg ->
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = palette.surfaceElevated,
                    border = BorderStroke(1.dp, palette.border),
                    shadowElevation = 6.dp,
                ) {
                    Text(
                        text = msg,
                        color = palette.textPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            }
        }
    }

    // Minimal settings bottom sheet
    if (showSettings) {
        SettingsBottomSheet(
            config = state.config,
            references = state.references,
            hasMask = state.activeMask != null,
            onDismiss = { viewModel.setShowSettings(false) },
            onUpdateConfig = viewModel::updateConfig,
            onOpenMaskEditor = {
                viewModel.setShowSettings(false)
                state.references.firstOrNull()?.let(viewModel::openMaskEditor)
                    ?: viewModel.showToast("先に参考画像を追加してください")
            },
        )
    }

    // Hardware Keystore API Key & Safety dialog
    if (showApiDialog) {
        ApiSettingsDialog(
            viewModel = viewModel,
            config = state.config,
            onDismiss = { viewModel.setShowApiDialog(false) },
            onUpdateConfig = viewModel::updateConfig,
            onOpenBatterySettings = onOpenBatterySettings,
        )
    }

    // Full Error Detail Dialog (tap any failed queue row to read complete message / copy / retry)
    inspectingErrorItem?.let { failedItem ->
        ErrorDetailDialog(
            item = failedItem,
            onCopy = {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("NB3 Error", failedItem.error.orEmpty()))
                viewModel.showToast("エラー内容をコピーしました")
            },
            onRetry = {
                inspectingErrorItem = null
                onEnsureNotificationPermission()
                viewModel.retryQueueItem(failedItem.id)
            },
            onDismiss = { inspectingErrorItem = null },
        )
    }

    // Fullscreen 8K Native Loupe Inspector with smooth spring open/close
    AnimatedVisibility(
        visible = inspectingRecord != null,
        enter = fadeIn(tween(200)) + scaleIn(
            initialScale = 0.96f,
            animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
        ),
        exit = fadeOut(tween(160)) + scaleOut(targetScale = 0.97f, animationSpec = tween(160)),
    ) {
        inspectingRecord?.let { rec ->
            InspectorOverlay(
                record = rec,
                onDismiss = { viewModel.openInspector(null) },
                onSaveToGallery = { out -> viewModel.saveOutputToGallery(out, rec.title) },
                onReuseAsReference = { out -> viewModel.reuseOutputAsReference(out, rec.title) },
                onFollowUpEdit = { prompt -> viewModel.queueFollowUpEdit(rec, prompt) },
                onDelete = { viewModel.deleteGalleryRecord(rec.id) },
            )
        }
    }

    // Native 120fps Hard-Mask Painter with smooth spring open/close
    AnimatedVisibility(
        visible = maskAsset != null,
        enter = fadeIn(tween(200)) + scaleIn(
            initialScale = 0.97f,
            animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
        ),
        exit = fadeOut(tween(160)),
    ) {
        maskAsset?.let { asset ->
            MaskEditorOverlay(
                baseAsset = asset,
                onDismiss = { viewModel.openMaskEditor(null) },
                onSaveMask = { bmp -> viewModel.saveHardMask(asset, bmp) },
            )
        }
    }
}

@Composable
private fun ErrorDetailDialog(
    item: BatchQueueItem,
    onCopy: () -> Unit,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalStudioPalette.current
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = palette.surface,
            border = BorderStroke(1.dp, palette.border),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = item.title,
                        color = palette.textPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Rounded.Close, contentDescription = "閉じる", tint = palette.textSecondary, modifier = Modifier.size(16.dp))
                    }
                }

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = palette.surfaceElevated,
                    border = BorderStroke(1.dp, palette.rose.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp),
                ) {
                    Text(
                        text = item.error.orEmpty(),
                        color = palette.rose,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier
                            .verticalScroll(rememberScrollState())
                            .padding(12.dp),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                ) {
                    MinimalChip(label = "コピー", onClick = onCopy)
                    Button(
                        onClick = onRetry,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.accent,
                            contentColor = palette.onAccent,
                        ),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        modifier = Modifier.height(34.dp),
                    ) {
                        Icon(Icons.Rounded.Replay, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("再実行", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun StudioTopBar(
    activeTab: StudioTab,
    galleryCount: Int,
    apiConfigured: Boolean,
    isRunning: Boolean,
    isFullscreen: Boolean,
    darkTheme: Boolean,
    compact: Boolean,
    onSelectTab: (StudioTab) -> Unit,
    onOpenApi: () -> Unit,
    onToggleFullscreen: () -> Unit,
    onOpenSettings: () -> Unit,
    onToggleTheme: () -> Unit,
) {
    val palette = LocalStudioPalette.current
    val height = if (compact) 44.dp else 54.dp

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(height)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ApertureMark(size = if (compact) 22.dp else 26.dp, spinning = isRunning)

            Surface(
                shape = RoundedCornerShape(999.dp),
                color = palette.surface,
                border = BorderStroke(1.dp, palette.border),
            ) {
                Row(
                    modifier = Modifier.padding(2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StudioTab.entries.forEach { tab ->
                        val selected = tab == activeTab
                        val tabBg by animateColorAsState(
                            targetValue = if (selected) palette.accentSoft else Color.Transparent,
                            animationSpec = tween(200),
                            label = "tabBg",
                        )
                        val tabText by animateColorAsState(
                            targetValue = if (selected) palette.accent else palette.textSecondary,
                            animationSpec = tween(200),
                            label = "tabText",
                        )
                        val label = if (tab == StudioTab.GALLERY && galleryCount > 0) {
                            "${tab.label} $galleryCount"
                        } else {
                            tab.label
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(tabBg)
                                .tactileScaleClick(pressedScale = 0.94f) { onSelectTab(tab) }
                                .padding(horizontal = if (compact) 10.dp else 12.dp, vertical = 5.dp),
                        ) {
                            Text(
                                text = label,
                                color = tabText,
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            )
                        }
                    }
                }
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            MinimalChip(
                label = "API",
                leadingDotColor = if (apiConfigured) palette.emerald else palette.rose,
                selected = false,
                onClick = onOpenApi,
                padding = PaddingValues(horizontal = 9.dp, vertical = 5.dp),
            )

            IconButton(
                onClick = onToggleFullscreen,
                modifier = Modifier.size(34.dp),
            ) {
                Icon(
                    imageVector = if (isFullscreen) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen,
                    contentDescription = "全画面",
                    tint = if (isFullscreen) palette.accent else palette.textSecondary,
                    modifier = Modifier.size(19.dp),
                )
            }

            IconButton(
                onClick = onOpenSettings,
                modifier = Modifier.size(34.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Tune,
                    contentDescription = "設定",
                    tint = palette.textSecondary,
                    modifier = Modifier.size(19.dp),
                )
            }

            IconButton(
                onClick = onToggleTheme,
                modifier = Modifier.size(34.dp),
            ) {
                Icon(
                    imageVector = if (darkTheme) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
                    contentDescription = "テーマ",
                    tint = palette.textSecondary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun CreateStage(
    state: StudioPersistedState,
    isRunning: Boolean,
    isLandscape: Boolean,
    onPromptChange: (String) -> Unit,
    onPickReferences: () -> Unit,
    onRemoveReference: (String) -> Unit,
    onCycleReferenceRole: (String) -> Unit,
    onEditMask: (ReferenceAsset) -> Unit,
    onSelectSize: (ImageSizeOption) -> Unit,
    onSelectRatio: (AspectRatioOption) -> Unit,
    onSelectMode: (TaskMode) -> Unit,
    onEnqueue: () -> Unit,
    onRunOrStop: () -> Unit,
    onRemoveQueueItem: (String) -> Unit,
    onRetryQueueItem: (String) -> Unit,
    onClearCompleted: () -> Unit,
    onClearAll: () -> Unit,
    onOpenGalleryResult: (BatchQueueItem) -> Unit,
    onInspectError: (BatchQueueItem) -> Unit,
) {
    if (isLandscape) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .weight(if (state.queue.isEmpty()) 1f else 1.15f)
                    .fillMaxHeight()
                    .verticalScroll(rememberScrollState()),
                contentAlignment = if (state.queue.isEmpty()) Alignment.Center else Alignment.TopCenter,
            ) {
                ComposerCard(
                    state = state,
                    isRunning = isRunning,
                    compact = true,
                    onPromptChange = onPromptChange,
                    onPickReferences = onPickReferences,
                    onRemoveReference = onRemoveReference,
                    onCycleReferenceRole = onCycleReferenceRole,
                    onEditMask = onEditMask,
                    onSelectSize = onSelectSize,
                    onSelectRatio = onSelectRatio,
                    onSelectMode = onSelectMode,
                    onEnqueue = onEnqueue,
                    onRunOrStop = onRunOrStop,
                    modifier = Modifier.fillMaxWidth(if (state.queue.isEmpty()) 0.78f else 1f),
                )
            }

            if (state.queue.isNotEmpty()) {
                QueuePanel(
                    queue = state.queue,
                    onRemove = onRemoveQueueItem,
                    onRetry = onRetryQueueItem,
                    onClearCompleted = onClearCompleted,
                    onClearAll = onClearAll,
                    onOpenResult = onOpenGalleryResult,
                    onInspectError = onInspectError,
                    modifier = Modifier
                        .weight(0.85f)
                        .fillMaxHeight(),
                )
            }
        }
    } else {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp),
            verticalArrangement = if (state.queue.isEmpty()) Arrangement.Center else Arrangement.Top,
        ) {
            Spacer(Modifier.height(if (state.queue.isEmpty()) 0.dp else 6.dp))
            ComposerCard(
                state = state,
                isRunning = isRunning,
                compact = false,
                onPromptChange = onPromptChange,
                onPickReferences = onPickReferences,
                onRemoveReference = onRemoveReference,
                onCycleReferenceRole = onCycleReferenceRole,
                onEditMask = onEditMask,
                onSelectSize = onSelectSize,
                onSelectRatio = onSelectRatio,
                onSelectMode = onSelectMode,
                onEnqueue = onEnqueue,
                onRunOrStop = onRunOrStop,
                modifier = Modifier.fillMaxWidth(),
            )

            if (state.queue.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                QueuePanel(
                    queue = state.queue,
                    onRemove = onRemoveQueueItem,
                    onRetry = onRetryQueueItem,
                    onClearCompleted = onClearCompleted,
                    onClearAll = onClearAll,
                    onOpenResult = onOpenGalleryResult,
                    onInspectError = onInspectError,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun ComposerCard(
    state: StudioPersistedState,
    isRunning: Boolean,
    compact: Boolean,
    onPromptChange: (String) -> Unit,
    onPickReferences: () -> Unit,
    onRemoveReference: (String) -> Unit,
    onCycleReferenceRole: (String) -> Unit,
    onEditMask: (ReferenceAsset) -> Unit,
    onSelectSize: (ImageSizeOption) -> Unit,
    onSelectRatio: (AspectRatioOption) -> Unit,
    onSelectMode: (TaskMode) -> Unit,
    onEnqueue: () -> Unit,
    onRunOrStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalStudioPalette.current
    val config = state.config
    val modelMeta = remember(config.model) {
        STUDIO_MODELS.firstOrNull { it.id == config.model } ?: STUDIO_MODELS.first()
    }
    val matrixCount = remember(state.promptDraft) {
        if (state.promptDraft.contains('{')) PromptMatrix.expand(state.promptDraft).totalCombinations else 0
    }
    val pendingCount = remember(state.queue) {
        state.queue.count { it.status == BatchItemStatus.QUEUED || it.status == BatchItemStatus.FAILED }
    }

    var showSizeMenu by remember { mutableStateOf(false) }
    var showRatioMenu by remember { mutableStateOf(false) }
    var showModeMenu by remember { mutableStateOf(false) }

    val ctaBg by animateColorAsState(
        targetValue = if (isRunning) palette.rose else palette.accent,
        animationSpec = tween(200),
        label = "ctaBg",
    )

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = palette.surface,
        border = BorderStroke(1.dp, palette.border),
        modifier = modifier.animateContentSize(
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessMediumLow,
            ),
        ),
    ) {
        Column(
            modifier = Modifier.padding(if (compact) 12.dp else 14.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 9.dp else 11.dp),
        ) {
            // Minimal borderless prompt input
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = if (compact) 64.dp else 96.dp, max = if (compact) 110.dp else 180.dp),
            ) {
                BasicTextField(
                    value = state.promptDraft,
                    onValueChange = onPromptChange,
                    textStyle = TextStyle(
                        color = palette.textPrimary,
                        fontSize = 15.sp,
                        lineHeight = 22.sp,
                    ),
                    cursorBrush = SolidColor(palette.accent),
                    modifier = Modifier.fillMaxWidth(),
                    decorationBox = { inner ->
                        if (state.promptDraft.isEmpty()) {
                            Text(
                                text = when (config.taskMode) {
                                    TaskMode.UPSCALE -> "参考画像を自動最適化アップスケール"
                                    TaskMode.HARD_MASK -> "マスク内（白）の変更内容を入力"
                                    else -> "プロンプト（{A, B} で一括展開）"
                                },
                                color = palette.textMuted,
                                fontSize = 14.sp,
                            )
                        }
                        inner()
                    },
                )
            }

            // Inline Reference Strip with smooth spring item animations
            if (state.references.isNotEmpty()) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    items(state.references, key = { it.id }) { ref ->
                        ReferenceThumbCard(
                            asset = ref,
                            hasMask = state.activeMask?.baseAssetId == ref.id,
                            onCycleRole = { onCycleReferenceRole(ref.id) },
                            onEditMask = { onEditMask(ref) },
                            onRemove = { onRemoveReference(ref.id) },
                            modifier = Modifier.animateItem(),
                        )
                    }
                }
            }

            // Row 1: Compact Thumb Controls
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = palette.surfaceElevated,
                    border = BorderStroke(
                        1.dp,
                        if (state.references.isNotEmpty()) palette.accent.copy(alpha = 0.6f) else palette.border,
                    ),
                    modifier = Modifier.tactileScaleClick(pressedScale = 0.95f, onClick = onPickReferences),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AddPhotoAlternate,
                            contentDescription = "画像",
                            tint = if (state.references.isNotEmpty()) palette.accent else palette.textSecondary,
                            modifier = Modifier.size(15.dp),
                        )
                        Text(
                            text = if (state.references.isEmpty()) "画像" else "${state.references.size}/14",
                            color = palette.textPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }

                Box {
                    MinimalChip(
                        label = config.imageSize.wireValue,
                        selected = config.imageSize == ImageSizeOption.S8K,
                        onClick = { showSizeMenu = true },
                    )
                    DropdownMenu(expanded = showSizeMenu, onDismissRequest = { showSizeMenu = false }) {
                        val sizes = buildList {
                            if (modelMeta.supports512) add(ImageSizeOption.S512)
                            add(ImageSizeOption.S1K)
                            add(ImageSizeOption.S2K)
                            add(ImageSizeOption.S4K)
                            if (modelMeta.supports8K) add(ImageSizeOption.S8K)
                        }
                        sizes.forEach { sz ->
                            DropdownMenuItem(
                                text = { Text(sz.wireValue) },
                                onClick = {
                                    onSelectSize(sz)
                                    showSizeMenu = false
                                },
                            )
                        }
                    }
                }

                if (config.taskMode != TaskMode.UPSCALE) {
                    Box {
                        MinimalChip(
                            label = config.aspectRatio.label,
                            onClick = { showRatioMenu = true },
                        )
                        DropdownMenu(expanded = showRatioMenu, onDismissRequest = { showRatioMenu = false }) {
                            AspectRatioOption.entries.forEach { ratio ->
                                DropdownMenuItem(
                                    text = { Text(ratio.label) },
                                    onClick = {
                                        onSelectRatio(ratio)
                                        showRatioMenu = false
                                    },
                                )
                            }
                        }
                    }
                }

                Box {
                    MinimalChip(
                        label = config.taskMode.shortLabel,
                        selected = config.taskMode != TaskMode.GENERATE,
                        onClick = { showModeMenu = true },
                    )
                    DropdownMenu(expanded = showModeMenu, onDismissRequest = { showModeMenu = false }) {
                        TaskMode.entries.forEach { m ->
                            DropdownMenuItem(
                                text = { Text(m.label) },
                                onClick = {
                                    onSelectMode(m)
                                    showModeMenu = false
                                },
                            )
                        }
                    }
                }

                Spacer(Modifier.weight(1f))

                if (matrixCount > 1) {
                    Text(
                        text = "×$matrixCount",
                        color = palette.accent,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            // Row 2: Queue '+' + Primary Tactile Execute / Stop CTA
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = palette.surfaceElevated,
                    border = BorderStroke(1.dp, palette.border),
                    modifier = Modifier
                        .size(44.dp)
                        .tactileScaleClick(pressedScale = 0.93f, onClick = onEnqueue),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = "キュー追加",
                            tint = palette.textPrimary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = ctaBg,
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp)
                        .tactileScaleClick(pressedScale = 0.97f, haptic = false, onClick = onRunOrStop),
                ) {
                    Row(
                        modifier = Modifier.fillMaxSize(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val contentColor = if (isRunning) palette.textPrimary else palette.onAccent
                        if (isRunning) {
                            Icon(Icons.Rounded.Stop, contentDescription = null, tint = contentColor, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("停止", color = contentColor, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        } else {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = contentColor, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            val label = when {
                                pendingCount > 0 -> "実行 ($pendingCount)"
                                matrixCount > 1 -> "一括実行 ($matrixCount)"
                                else -> "実行"
                            }
                            Text(label, color = contentColor, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReferenceThumbCard(
    asset: ReferenceAsset,
    hasMask: Boolean,
    onCycleRole: () -> Unit,
    onEditMask: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalStudioPalette.current
    Box(
        modifier = modifier
            .size(64.dp)
            .clip(RoundedCornerShape(10.dp))
            .border(
                width = 1.dp,
                color = if (hasMask) palette.accent else palette.border,
                shape = RoundedCornerShape(10.dp),
            )
            .tactileScaleClick(pressedScale = 0.95f, onClick = onCycleRole),
    ) {
        AsyncFileImage(
            filePath = asset.filePath,
            contentDescription = asset.name,
            maxDimPx = 220,
            modifier = Modifier.fillMaxSize(),
        )
        Box(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(3.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(palette.canvas.copy(alpha = 0.78f))
                .padding(horizontal = 4.dp, vertical = 1.dp),
        ) {
            Text(
                text = if (hasMask) "MASK" else asset.role.label,
                color = if (hasMask) palette.accent else palette.textPrimary,
                fontSize = 9.sp,
                fontWeight = FontWeight.Medium,
            )
        }
        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(3.dp)
                .size(18.dp)
                .clip(CircleShape)
                .background(palette.canvas.copy(alpha = 0.75f))
                .clickable(onClick = onEditMask),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.Brush,
                contentDescription = "マスク",
                tint = if (hasMask) palette.accent else palette.textSecondary,
                modifier = Modifier.size(11.dp),
            )
        }
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(3.dp)
                .size(18.dp)
                .clip(CircleShape)
                .background(palette.canvas.copy(alpha = 0.75f))
                .clickable(onClick = onRemove),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = "削除",
                tint = palette.textPrimary,
                modifier = Modifier.size(11.dp),
            )
        }
    }
}

@Composable
private fun QueuePanel(
    queue: List<BatchQueueItem>,
    onRemove: (String) -> Unit,
    onRetry: (String) -> Unit,
    onClearCompleted: () -> Unit,
    onClearAll: () -> Unit,
    onOpenResult: (BatchQueueItem) -> Unit,
    onInspectError: (BatchQueueItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalStudioPalette.current
    val doneCount = queue.count { it.status == BatchItemStatus.COMPLETED }

    Column(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "キュー $doneCount/${queue.size}",
                color = palette.textSecondary,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (doneCount > 0) {
                    Text(
                        text = "完了を消去",
                        color = palette.textSecondary,
                        fontSize = 11.sp,
                        modifier = Modifier.clickable(onClick = onClearCompleted),
                    )
                }
                Text(
                    text = "全消去",
                    color = palette.textMuted,
                    fontSize = 11.sp,
                    modifier = Modifier.clickable(onClick = onClearAll),
                )
            }
        }

        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(6.dp),
            contentPadding = PaddingValues(bottom = 14.dp),
        ) {
            items(queue, key = { it.id }) { item ->
                QueueRow(
                    item = item,
                    onRemove = { onRemove(item.id) },
                    onRetry = { onRetry(item.id) },
                    onOpenResult = { onOpenResult(item) },
                    onInspectError = { onInspectError(item) },
                    modifier = Modifier.animateItem(),
                )
            }
        }
    }
}

@Composable
private fun QueueRow(
    item: BatchQueueItem,
    onRemove: () -> Unit,
    onRetry: () -> Unit,
    onOpenResult: () -> Unit,
    onInspectError: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalStudioPalette.current
    val isActive = item.status == BatchItemStatus.RUNNING || item.status == BatchItemStatus.RETRYING
    val hasError = !item.error.isNullOrBlank()
    val statusColor = when (item.status) {
        BatchItemStatus.QUEUED -> palette.textMuted
        BatchItemStatus.RUNNING, BatchItemStatus.RETRYING -> palette.accent
        BatchItemStatus.COMPLETED -> palette.emerald
        BatchItemStatus.FAILED -> palette.rose
        BatchItemStatus.CANCELLED -> palette.textMuted
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = palette.surface,
        border = BorderStroke(
            width = 1.dp,
            color = if (isActive) palette.accent.copy(alpha = 0.45f) else palette.border,
        ),
        modifier = modifier
            .fillMaxWidth()
            .tactileScaleClick(
                enabled = item.status == BatchItemStatus.COMPLETED || hasError,
                pressedScale = 0.985f,
                onClick = {
                    if (item.status == BatchItemStatus.COMPLETED) onOpenResult()
                    else if (hasError) onInspectError()
                },
            ),
    ) {
        Column {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                val previewPath = item.result?.outputs?.firstOrNull()?.filePath
                if (previewPath != null) {
                    AsyncFileImage(
                        filePath = previewPath,
                        contentDescription = item.title,
                        maxDimPx = 140,
                        modifier = Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(7.dp)),
                    )
                } else if (isActive) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = palette.accent,
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(statusColor),
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.prompt.ifBlank { item.title },
                        color = palette.textPrimary,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val note = item.statusNote
                    val err = item.error
                    if (!note.isNullOrBlank()) {
                        Text(
                            text = note,
                            color = palette.accent,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    } else if (!err.isNullOrBlank()) {
                        Text(
                            text = err,
                            color = palette.rose,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                if (item.status == BatchItemStatus.FAILED || item.status == BatchItemStatus.CANCELLED) {
                    IconButton(onClick = onRetry, modifier = Modifier.size(28.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.Replay,
                            contentDescription = "再実行",
                            tint = palette.accent,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
                IconButton(onClick = onRemove, modifier = Modifier.size(28.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "削除",
                        tint = palette.textMuted,
                        modifier = Modifier.size(15.dp),
                    )
                }
            }

            if (isActive) {
                ActiveProgressSweep()
            }
        }
    }
}

@Composable
private fun AsyncBatchStage(
    queueCount: Int,
    hasPrompt: Boolean,
    jobs: List<AsyncBatchJobRecord>,
    busy: Boolean,
    onSubmit: (String) -> Unit,
    onRefresh: () -> Unit,
    onImport: (String) -> Unit,
    onCancel: (String) -> Unit,
    onDelete: (String) -> Unit,
) {
    val palette = LocalStudioPalette.current
    var jobName by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = palette.surface,
            border = BorderStroke(1.dp, palette.border),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                BasicTextField(
                    value = jobName,
                    onValueChange = { jobName = it },
                    singleLine = true,
                    textStyle = TextStyle(color = palette.textPrimary, fontSize = 13.sp),
                    cursorBrush = SolidColor(palette.accent),
                    modifier = Modifier.weight(1f),
                    decorationBox = { inner ->
                        if (jobName.isEmpty()) {
                            Text(
                                text = "Async Batch名 (${if (queueCount > 0) "${queueCount}件" else if (hasPrompt) "下書き" else "0件"})",
                                color = palette.textMuted,
                                fontSize = 13.sp,
                            )
                        }
                        inner()
                    },
                )

                Button(
                    onClick = { onSubmit(jobName) },
                    enabled = !busy && (queueCount > 0 || hasPrompt),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.accent,
                        contentColor = palette.onAccent,
                    ),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                    modifier = Modifier.height(36.dp),
                ) {
                    Text("送信", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }

                IconButton(
                    onClick = onRefresh,
                    enabled = !busy,
                    modifier = Modifier.size(36.dp),
                ) {
                    if (busy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = palette.accent,
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "更新",
                            tint = palette.textSecondary,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                }
            }
        }

        if (jobs.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Text("Async Batch なし", color = palette.textMuted, fontSize = 13.sp)
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(jobs, key = { it.name }) { job ->
                    val succeeded = job.state == "JOB_STATE_SUCCEEDED"
                    val running = job.state == "JOB_STATE_PENDING" || job.state == "JOB_STATE_RUNNING"
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = palette.surface,
                        border = BorderStroke(1.dp, palette.border),
                        modifier = Modifier.animateItem(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = job.displayName,
                                    color = palette.textPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = job.state.removePrefix("JOB_STATE_") +
                                        (job.requestCount?.let { " · ${it}件" } ?: ""),
                                    color = when {
                                        succeeded -> palette.emerald
                                        running -> palette.accent
                                        else -> palette.rose
                                    },
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                )
                            }
                            if (succeeded) {
                                MinimalChip(
                                    label = if (job.importedToGallery) "済" else "取込",
                                    selected = !job.importedToGallery,
                                    onClick = { onImport(job.name) },
                                )
                            }
                            if (running) {
                                IconButton(onClick = { onCancel(job.name) }, modifier = Modifier.size(30.dp)) {
                                    Icon(Icons.Rounded.Stop, contentDescription = "停止", tint = palette.rose, modifier = Modifier.size(16.dp))
                                }
                            }
                            IconButton(onClick = { onDelete(job.name) }, modifier = Modifier.size(30.dp)) {
                                Icon(Icons.Rounded.DeleteOutline, contentDescription = "削除", tint = palette.textMuted, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GalleryStage(
    records: List<GalleryRecord>,
    isLandscape: Boolean,
    onOpenInspector: (GalleryRecord) -> Unit,
) {
    val palette = LocalStudioPalette.current
    if (records.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("出力なし", color = palette.textMuted, fontSize = 13.sp)
        }
        return
    }

    LazyVerticalGrid(
        columns = GridCells.Fixed(if (isLandscape) 4 else 2),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        items(records, key = { it.id }) { record ->
            val firstOut = record.outputs.firstOrNull()
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = palette.surface,
                border = BorderStroke(1.dp, palette.border),
                modifier = Modifier
                    .animateItem()
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .tactileScaleClick(pressedScale = 0.96f) { onOpenInspector(record) },
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    if (firstOut != null) {
                        AsyncFileImage(
                            filePath = firstOut.filePath,
                            contentDescription = record.title,
                            maxDimPx = 480,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(6.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(palette.canvas.copy(alpha = 0.78f))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        val badge = buildString {
                            append(record.imageSize.wireValue)
                            if (record.outputs.size > 1) append(" · ${record.outputs.size}L")
                        }
                        Text(
                            text = badge,
                            color = if (record.imageSize == ImageSizeOption.S8K) palette.accent else palette.textPrimary,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    if (firstOut?.savedMediaStoreUri != null) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(6.dp)
                                .size(20.dp)
                                .clip(CircleShape)
                                .background(palette.canvas.copy(alpha = 0.75f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Download,
                                contentDescription = "保存済",
                                tint = palette.emerald,
                                modifier = Modifier.size(12.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
