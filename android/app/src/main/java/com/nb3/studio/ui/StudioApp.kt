package com.nb3.studio.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tune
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nb3.studio.engine.RequestBuilder
import com.nb3.studio.model.AspectRatioOption
import com.nb3.studio.model.AsyncBatchJobRecord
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
import com.nb3.studio.ui.components.LuminousCtaButton
import com.nb3.studio.ui.components.MinimalChip
import com.nb3.studio.ui.components.PulsingBeaconDot
import com.nb3.studio.ui.components.SlidingPillTabBar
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
    val state by viewModel.persistedState.collectAsStateWithLifecycle()
    val isMonitorActive by viewModel.isMonitorActive.collectAsStateWithLifecycle()
    val isSubmitting by viewModel.isSubmittingBatch.collectAsStateWithLifecycle()
    val isRefreshing by viewModel.isRefreshingJobs.collectAsStateWithLifecycle()
    val activeTab by viewModel.activeTab.collectAsStateWithLifecycle()
    val isFullscreen by viewModel.isFullscreen.collectAsStateWithLifecycle()
    val showSettings by viewModel.showSettingsSheet.collectAsStateWithLifecycle()
    val showApiDialog by viewModel.showApiDialog.collectAsStateWithLifecycle()
    val inspectingId by viewModel.inspectingRecordId.collectAsStateWithLifecycle()
    val maskAsset by viewModel.maskEditingAsset.collectAsStateWithLifecycle()
    val apiConfigured by viewModel.apiKeyConfigured.collectAsStateWithLifecycle()
    val toast by viewModel.toastMessage.collectAsStateWithLifecycle()

    var inspectingJobError by remember { mutableStateOf<AsyncBatchJobRecord?>(null) }

    val inspectingRecord = remember(inspectingId, state.gallery) {
        inspectingId?.let { id -> state.gallery.firstOrNull { it.id == id } }
    }
    val hasActiveCloudJobs = remember(state.asyncJobs) {
        state.asyncJobs.any { StudioViewModel.isJobActive(it.state) }
    }

    // Android 17 Predictive Back handling across overlays
    BackHandler(
        enabled = inspectingJobError != null || inspectingRecord != null || maskAsset != null || showSettings || showApiDialog || isFullscreen,
    ) {
        when {
            inspectingJobError != null -> inspectingJobError = null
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
                isBusy = isSubmitting || isMonitorActive || hasActiveCloudJobs,
                isFullscreen = isFullscreen,
                darkTheme = state.darkTheme,
                compact = isLandscapeCompact,
                onSelectTab = viewModel::setTab,
                onOpenApi = { viewModel.setShowApiDialog(true) },
                onToggleFullscreen = viewModel::toggleFullscreen,
                onOpenSettings = { viewModel.setShowSettings(true) },
                onToggleTheme = viewModel::toggleTheme,
            )

            // 120Hz directional parallax + fade transition between Batch and 出力
            AnimatedContent(
                targetState = activeTab,
                transitionSpec = {
                    val forward = targetState.ordinal >= initialState.ordinal
                    val enterOffset = { fullWidth: Int -> if (forward) fullWidth / 12 else -fullWidth / 12 }
                    val exitOffset = { fullWidth: Int -> if (forward) -fullWidth / 12 else fullWidth / 12 }
                    (fadeIn(tween(220, easing = FastOutSlowInEasing)) +
                        slideInHorizontally(tween(240, easing = FastOutSlowInEasing), enterOffset))
                        .togetherWith(
                            fadeOut(tween(150)) +
                                slideOutHorizontally(tween(200, easing = FastOutSlowInEasing), exitOffset),
                        )
                },
                label = "mainTabTransition",
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) { tab ->
                when (tab) {
                    StudioTab.BATCH -> BatchWorkspaceStage(
                        state = state,
                        isSubmitting = isSubmitting,
                        isRefreshing = isRefreshing,
                        isLandscape = isLandscapeCompact,
                        onPromptChange = viewModel::updatePromptDraft,
                        onPickReferences = onPickReferences,
                        onRemoveReference = viewModel::removeReference,
                        onCycleReferenceRole = viewModel::cycleReferenceRole,
                        onEditMask = { asset -> viewModel.openMaskEditor(asset) },
                        onSelectSize = { size -> viewModel.updateConfig { it.copy(imageSize = size) } },
                        onSelectRatio = { ratio -> viewModel.updateConfig { it.copy(aspectRatio = ratio) } },
                        onSelectMode = { mode -> viewModel.updateConfig { it.copy(taskMode = mode) } },
                        onEnqueue = { viewModel.enqueueDraftToBatch(clearDraft = true) },
                        onSubmitBatch = {
                            onEnsureNotificationPermission()
                            viewModel.submitOfficialBatch()
                        },
                        onRemoveStagedItem = viewModel::removeQueueItem,
                        onClearStagedQueue = viewModel::clearStagingQueue,
                        onRefreshJobs = viewModel::refreshAsyncBatches,
                        onImportJob = viewModel::importAsyncBatchResults,
                        onCancelJob = viewModel::cancelAsyncBatch,
                        onDeleteJob = viewModel::deleteAsyncBatch,
                        onInspectJobError = { inspectingJobError = it },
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
                animationSpec = spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow),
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

    // Full Error Detail Dialog for failed cloud Batch jobs
    inspectingJobError?.let { job ->
        BatchErrorDialog(
            job = job,
            onCopy = {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("NB3 Batch Error", job.errorMessage.orEmpty()))
                viewModel.showToast("エラー内容をコピーしました")
            },
            onDismiss = { inspectingJobError = null },
        )
    }

    // Fullscreen 8K Native Loupe Inspector with smooth spring open/close
    AnimatedVisibility(
        visible = inspectingRecord != null,
        enter = fadeIn(tween(200)) + scaleIn(
            initialScale = 0.95f,
            animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
        ),
        exit = fadeOut(tween(160)) + scaleOut(targetScale = 0.96f, animationSpec = tween(160)),
    ) {
        inspectingRecord?.let { rec ->
            InspectorOverlay(
                record = rec,
                onDismiss = { viewModel.openInspector(null) },
                onSaveToGallery = { out -> viewModel.saveOutputToGallery(out, rec.title) },
                onReuseAsReference = { out -> viewModel.reuseOutputAsReference(out, rec.title) },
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
private fun BatchErrorDialog(
    job: AsyncBatchJobRecord,
    onCopy: () -> Unit,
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
                        text = job.displayName,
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
                        text = job.errorMessage.orEmpty(),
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
                    horizontalArrangement = Arrangement.End,
                ) {
                    MinimalChip(label = "コピー", onClick = onCopy)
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
    isBusy: Boolean,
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
    val labels = remember(galleryCount) {
        listOf(
            "Batch",
            if (galleryCount > 0) "出力 $galleryCount" else "出力",
        )
    }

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
            ApertureMark(size = if (compact) 22.dp else 26.dp, spinning = isBusy)

            SlidingPillTabBar(
                labels = labels,
                selectedIndex = activeTab.ordinal,
                onSelect = { idx -> onSelectTab(StudioTab.entries[idx]) },
                compact = compact,
            )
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

            IconButton(onClick = onToggleFullscreen, modifier = Modifier.size(34.dp)) {
                Icon(
                    imageVector = if (isFullscreen) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen,
                    contentDescription = "全画面",
                    tint = if (isFullscreen) palette.accent else palette.textSecondary,
                    modifier = Modifier.size(19.dp),
                )
            }

            IconButton(onClick = onOpenSettings, modifier = Modifier.size(34.dp)) {
                Icon(
                    imageVector = Icons.Rounded.Tune,
                    contentDescription = "設定",
                    tint = palette.textSecondary,
                    modifier = Modifier.size(19.dp),
                )
            }

            IconButton(onClick = onToggleTheme, modifier = Modifier.size(34.dp)) {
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
private fun BatchWorkspaceStage(
    state: StudioPersistedState,
    isSubmitting: Boolean,
    isRefreshing: Boolean,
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
    onSubmitBatch: () -> Unit,
    onRemoveStagedItem: (String) -> Unit,
    onClearStagedQueue: () -> Unit,
    onRefreshJobs: () -> Unit,
    onImportJob: (AsyncBatchJobRecord) -> Unit,
    onCancelJob: (String) -> Unit,
    onDeleteJob: (String) -> Unit,
    onInspectJobError: (AsyncBatchJobRecord) -> Unit,
) {
    val hasListContent = state.queue.isNotEmpty() || state.asyncJobs.isNotEmpty()

    if (isLandscape) {
        // POCO F7 Landscape: clean 2-column split (Batch Composer left, Staging + Cloud Batch Jobs right)
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .weight(if (hasListContent) 1.1f else 1f)
                    .fillMaxHeight()
                    .verticalScroll(rememberScrollState()),
                contentAlignment = if (hasListContent) Alignment.TopCenter else Alignment.Center,
            ) {
                BatchComposerCard(
                    state = state,
                    isSubmitting = isSubmitting,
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
                    onSubmitBatch = onSubmitBatch,
                    modifier = Modifier.fillMaxWidth(if (hasListContent) 1f else 0.78f),
                )
            }

            if (hasListContent) {
                BatchMonitorList(
                    stagedQueue = state.queue,
                    cloudJobs = state.asyncJobs,
                    isRefreshing = isRefreshing,
                    onRemoveStaged = onRemoveStagedItem,
                    onClearStaged = onClearStagedQueue,
                    onRefreshJobs = onRefreshJobs,
                    onImportJob = onImportJob,
                    onCancelJob = onCancelJob,
                    onDeleteJob = onDeleteJob,
                    onInspectJobError = onInspectJobError,
                    modifier = Modifier
                        .weight(0.9f)
                        .fillMaxHeight(),
                )
            }
        }
    } else {
        // POCO F7 Portrait: serene centered composer when clean, or composer + live cloud batch list below
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp),
            verticalArrangement = if (hasListContent) Arrangement.Top else Arrangement.Center,
        ) {
            Spacer(Modifier.height(if (hasListContent) 6.dp else 0.dp))
            BatchComposerCard(
                state = state,
                isSubmitting = isSubmitting,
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
                onSubmitBatch = onSubmitBatch,
                modifier = Modifier.fillMaxWidth(),
            )

            if (hasListContent) {
                Spacer(Modifier.height(10.dp))
                BatchMonitorList(
                    stagedQueue = state.queue,
                    cloudJobs = state.asyncJobs,
                    isRefreshing = isRefreshing,
                    onRemoveStaged = onRemoveStagedItem,
                    onClearStaged = onClearStagedQueue,
                    onRefreshJobs = onRefreshJobs,
                    onImportJob = onImportJob,
                    onCancelJob = onCancelJob,
                    onDeleteJob = onDeleteJob,
                    onInspectJobError = onInspectJobError,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                )
            } else {
                // Subtle single refresh chip only when clean so users can pull existing cloud jobs
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    MinimalChip(
                        label = if (isRefreshing) "同期中…" else "Batch同期",
                        onClick = onRefreshJobs,
                        padding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun BatchComposerCard(
    state: StudioPersistedState,
    isSubmitting: Boolean,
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
    onSubmitBatch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalStudioPalette.current
    val config = state.config
    val modelMeta = remember(config.model) {
        STUDIO_MODELS.firstOrNull { it.id == config.model } ?: STUDIO_MODELS.first()
    }
    val draftCount = remember(state.promptDraft) {
        if (state.promptDraft.isBlank()) 0 else RequestBuilder.expandBatchDraftPrompts(state.promptDraft).size
    }
    val totalToSubmit = state.queue.size + draftCount

    var showSizeMenu by remember { mutableStateOf(false) }
    var showRatioMenu by remember { mutableStateOf(false) }
    var showModeMenu by remember { mutableStateOf(false) }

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
            // Minimal borderless multi-line + matrix batch prompt input
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = if (compact) 64.dp else 94.dp, max = if (compact) 112.dp else 175.dp),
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
                                    TaskMode.UPSCALE -> "画像を Batch 自動アップスケール"
                                    TaskMode.HARD_MASK -> "マスク内（白）の変更内容を入力"
                                    else -> "プロンプト（改行・{A, B} で複数一括）"
                                },
                                color = palette.textMuted,
                                fontSize = 14.sp,
                            )
                        }
                        inner()
                    },
                )
            }

            // Inline Reference Strip with smooth spring reveal
            AnimatedVisibility(
                visible = state.references.isNotEmpty(),
                enter = fadeIn(tween(180)) + expandVertically(
                    animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
                ),
                exit = fadeOut(tween(140)) + shrinkVertically(),
            ) {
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
                    modifier = Modifier.tactileScaleClick(pressedScale = 0.945f, onClick = onPickReferences),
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

                if (draftCount > 1) {
                    Text(
                        text = "×$draftCount",
                        color = palette.accent,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            // Row 2: Queue '+' + Primary Batch-Only Luminous CTA
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = RoundedCornerShape(13.dp),
                    color = palette.surfaceElevated,
                    border = BorderStroke(1.dp, palette.border),
                    modifier = Modifier
                        .size(45.dp)
                        .tactileScaleClick(pressedScale = 0.92f, onClick = onEnqueue),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = "バッチに追加",
                            tint = palette.textPrimary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }

                val ctaLabel = when {
                    isSubmitting -> "Batch 送信中…"
                    totalToSubmit > 1 -> "Batch 送信 ($totalToSubmit)"
                    else -> "Batch 送信"
                }
                LuminousCtaButton(
                    label = ctaLabel,
                    loading = isSubmitting,
                    onClick = onSubmitBatch,
                    modifier = Modifier.weight(1f),
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Send,
                            contentDescription = null,
                            tint = palette.onAccent,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                )
            }
        }
    }
}

@Composable
private fun BatchMonitorList(
    stagedQueue: List<BatchQueueItem>,
    cloudJobs: List<AsyncBatchJobRecord>,
    isRefreshing: Boolean,
    onRemoveStaged: (String) -> Unit,
    onClearStaged: () -> Unit,
    onRefreshJobs: () -> Unit,
    onImportJob: (AsyncBatchJobRecord) -> Unit,
    onCancelJob: (String) -> Unit,
    onDeleteJob: (String) -> Unit,
    onInspectJobError: (AsyncBatchJobRecord) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalStudioPalette.current

    LazyColumn(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(7.dp),
        contentPadding = PaddingValues(bottom = 16.dp),
    ) {
        if (stagedQueue.isNotEmpty()) {
            item(key = "header_staged") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "送信待機 ${stagedQueue.size}件",
                        color = palette.accent,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "消去",
                        color = palette.textMuted,
                        fontSize = 11.sp,
                        modifier = Modifier.clickable(onClick = onClearStaged),
                    )
                }
            }
            items(stagedQueue, key = { "staged_${it.id}" }) { item ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = palette.surface,
                    border = BorderStroke(1.dp, palette.border),
                    modifier = Modifier
                        .animateItem()
                        .fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(palette.accent),
                        )
                        Text(
                            text = item.prompt.ifBlank { item.title },
                            color = palette.textPrimary,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = { onRemoveStaged(item.id) }, modifier = Modifier.size(26.dp)) {
                            Icon(Icons.Rounded.Close, contentDescription = "削除", tint = palette.textMuted, modifier = Modifier.size(14.dp))
                        }
                    }
                }
            }
        }

        if (cloudJobs.isNotEmpty()) {
            item(key = "header_cloud") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Batch ${cloudJobs.size}",
                        color = palette.textSecondary,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                    IconButton(
                        onClick = onRefreshJobs,
                        enabled = !isRefreshing,
                        modifier = Modifier.size(26.dp),
                    ) {
                        if (isRefreshing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(13.dp),
                                strokeWidth = 1.8.dp,
                                color = palette.accent,
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "同期",
                                tint = palette.textSecondary,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }

            items(cloudJobs, key = { it.name.ifBlank { it.displayName } }) { job ->
                CloudBatchJobCard(
                    job = job,
                    onImport = { onImportJob(job) },
                    onCancel = { onCancelJob(job.name) },
                    onDelete = { onDeleteJob(job.name) },
                    onInspectError = { onInspectJobError(job) },
                    modifier = Modifier.animateItem(),
                )
            }
        }
    }
}

@Composable
private fun CloudBatchJobCard(
    job: AsyncBatchJobRecord,
    onImport: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
    onInspectError: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalStudioPalette.current
    val active = StudioViewModel.isJobActive(job.state)
    val succeeded = job.state == "JOB_STATE_SUCCEEDED"
    val hasError = !job.errorMessage.isNullOrBlank()
    val beaconColor = when {
        succeeded -> palette.emerald
        active -> palette.accent
        else -> palette.rose
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = palette.surface,
        border = BorderStroke(
            width = 1.dp,
            color = if (active) palette.accent.copy(alpha = 0.48f) else palette.border,
        ),
        modifier = modifier
            .fillMaxWidth()
            .tactileScaleClick(enabled = hasError, pressedScale = 0.985f, onClick = onInspectError),
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                PulsingBeaconDot(color = beaconColor, active = active, size = 8.dp)

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = job.displayName,
                        color = palette.textPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val meta = buildString {
                        append(job.state.removePrefix("JOB_STATE_"))
                        job.requestCount?.let { append(" · ${it}件") }
                        job.stageLabel?.let { append(" · $it") }
                    }
                    Text(
                        text = meta,
                        color = beaconColor,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (hasError) {
                        Text(
                            text = job.errorMessage.orEmpty(),
                            color = palette.rose,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                if (succeeded) {
                    MinimalChip(
                        label = if (job.importedToGallery) "済" else "取込",
                        selected = !job.importedToGallery,
                        onClick = onImport,
                        padding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
                if (active) {
                    IconButton(onClick = onCancel, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Rounded.Stop, contentDescription = "停止", tint = palette.rose, modifier = Modifier.size(16.dp))
                    }
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Rounded.DeleteOutline, contentDescription = "削除", tint = palette.textMuted, modifier = Modifier.size(16.dp))
                }
            }

            if (active) {
                ActiveProgressSweep()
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
            .tactileScaleClick(pressedScale = 0.945f, onClick = onCycleRole),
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
                    .tactileScaleClick(pressedScale = 0.955f) { onOpenInspector(record) },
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
