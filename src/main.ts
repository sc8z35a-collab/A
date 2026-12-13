import {
  cancelAsyncBatchJob,
  deleteAsyncBatchJob,
  batchState,
  isActive,
  mergeBatchList,
  needsCheck,
  listAsyncBatchJobs,
  submitAsyncBatchJob,
} from './api/asyncBatchApi';
import { LiveBatchQueueEngine, type BatchRunStats } from './api/batchQueueEngine';
import { verifyGeminiApiKey } from './api/geminiClient';
import { resolveEffectiveItemConfig, validateBatchItem } from './api/requestBuilder';
import { ASPECT_RATIOS, HARM_CATEGORIES, STUDIO_MODELS, TASK_MODES } from './constants';
import type {
  AspectRatioOption,
  AsyncBatchJobRecord,
  BackgroundMode,
  BatchQueueItem,
  DensePerceptionPreset,
  GalleryRecord,
  GeneratedMediaOutput,
  ImageSizeOption,
  MaskData,
  OutputMimeType,
  ReferenceAsset,
  ReferenceRole,
  SafetyThresholdOption,
  ServiceTierOption,
  StudioConfig,
  StudioTaskMode,
  ThinkingLevelOption,
} from './types';
import { checkBatch } from './api/batchMonitor';
import { closeStudioDialog, escapeHtml, initDialogEnhancements, qs, showToast } from './ui/dom';
import { OpticalInspectorModal } from './ui/inspectorModal';
import { HardMaskEditorModal } from './ui/maskEditor';
import {
  FullscreenController,
  ScreenWakeLockController,
  initVisualViewportSync,
  requestPersistentStorage,
  updateThemeColorMeta,
  yieldToMain,
} from './utils/deviceOpt';
import {
  blobToBase64,
  downloadDataUrl,
  exportGalleryAsZip,
  fileToReferenceAsset,
  formatDuration,
  generateId,
  measureImageDimensions,
  mimeToExtension,
  sanitizeFilename,
} from './utils/imageUtils';
import { expandPromptMatrix } from './utils/promptMatrix';
import {
  clearGalleryRecords,
  deleteGalleryRecord,
  loadAsyncBatchJobs,
  loadBatchQueue,
  loadGalleryRecords,
  loadReferences,
  loadSavedApiKey,
  loadSharedMask,
  loadStudioConfig,
  loadThemePreference,
  loadWorkspaceDraft,
  saveBatchResults,
  saveApiKey,
  saveAsyncBatchJobs,
  saveBatchQueue,
  saveBatchQueueLightSync,
  saveGalleryRecord,
  saveReferences,
  saveSharedMask,
  saveStudioConfig,
  saveThemePreference,
  saveWorkspaceDraft,
  type StoredActiveTab,
  type ThemePreference,
} from './utils/storage';

type ActiveTab = StoredActiveTab;

class NanoBanana3StudioApp {
  private config: StudioConfig;
  private apiKey = '';
  private persistApiKey = true;
  private apiKeyVerified = false;
  private theme: ThemePreference = 'dark';
  private activeTab: ActiveTab = 'live-queue';

  private references: ReferenceAsset[] = [];
  private queue: BatchQueueItem[] = [];
  private gallery: GalleryRecord[] = [];
  private asyncJobs: AsyncBatchJobRecord[] = [];
  private sharedMask: MaskData | undefined;
  private galleryFilter = '';

  private submitting = false;
  private checking = new Set<string>();
  private pollTimer?: number;
  private ready = false;
  private batchEngine = new LiveBatchQueueEngine();
  private wakeLock = new ScreenWakeLockController();
  private fullscreen: FullscreenController;
  private maskEditor: HardMaskEditorModal;
  private inspector: OpticalInspectorModal;

  constructor() {
    this.config = loadStudioConfig();
    const savedKey = loadSavedApiKey();
    this.apiKey = savedKey.apiKey;
    this.persistApiKey = savedKey.persistInLocal;
    this.theme = loadThemePreference();
    this.asyncJobs = loadAsyncBatchJobs().filter(job => job.name).map(job => ({
      ...job, state: batchState(job.state),
    }));
    const draft = loadWorkspaceDraft();
    this.activeTab = draft.activeTab;

    initDialogEnhancements();
    initVisualViewportSync();
    void requestPersistentStorage();

    this.fullscreen = new FullscreenController((isFs) => {
      const btn = document.getElementById('btn-fullscreen');
      const icon = document.getElementById('fullscreen-icon');
      if (btn) btn.setAttribute('aria-pressed', isFs ? 'true' : 'false');
      if (icon) {
        icon.innerHTML = isFs
          ? '<polyline points="7 3 7 7 3 7"/><polyline points="17 7 13 7 13 3"/><polyline points="13 17 13 13 17 13"/><polyline points="3 13 7 13 7 17"/>'
          : '<polyline points="3 7 3 3 7 3"/><polyline points="13 3 17 3 17 7"/><polyline points="17 13 17 17 13 17"/><polyline points="7 17 3 17 3 13"/>';
      }
    });

    this.maskEditor = new HardMaskEditorModal();
    this.inspector = new OpticalInspectorModal({
      onUseAsReference: async (record, output) => {
        await this.addOutputToReferences(record, output);
      },
      onSendToMaskEditor: async (record, output) => {
        const asset = await this.addOutputToReferences(record, output);
        if (asset) {
          this.setTaskMode('hard_mask');
          this.openMaskEditorForShared(asset.id);
        }
      },
      onQueueFollowUpEdit: (record, followUpPrompt) => {
        const item = this.createQueueItem({
          title: `${record.title} +`,
          prompt: followUpPrompt,
          useGlobalReferences: false,
          overrides: {
            previousInteractionId: record.interactionId,
            imageSize: record.imageSize,
            aspectRatio: record.aspectRatio,
            taskMode: 'generate',
          },
        });
        this.queue.push(item);
        this.persistQueue();
        this.switchTab('live-queue');
        this.renderQueue();
        this.updateBadges();
        showToast('+1件', 'ok');
      },
      onUpdateRecordOutput: async (record) => {
        await saveGalleryRecord(record);
        this.renderGallery();
      },
    });

    this.applyTheme(this.theme);
    this.populateStaticControls();

    // Restore synchronous prompt draft & attach toggle immediately before binding events
    qs<HTMLTextAreaElement>('#composer-prompt').value = draft.prompt;
    qs<HTMLInputElement>('#composer-attach-global-refs').checked = draft.attachGlobalRefs;

    this.bindEvents();
    this.bindLifecyclePersistence();
    this.syncControlsFromConfig();
    this.updateApiKeyPill();
    this.updateMatrixPreview();
    this.renderReferenceBank();
    this.renderQueue();
    this.renderAsyncJobs();
    this.switchTab(this.activeTab, false);
    this.updateBadges();

    void this.bootstrapPersistentData();
  }

  private async bootstrapPersistentData(): Promise<void> {
    const [storedGallery, storedQueue, storedRefs, storedMask] = await Promise.all([
      loadGalleryRecords(),
      loadBatchQueue(),
      loadReferences(),
      loadSharedMask(),
    ]);

    this.gallery = storedGallery.filter(record => !record.isDemo && record.sourceEngine !== 'demo');
    // Older builds marked even zero-image imports as complete. Offer manual recovery,
    // without silently restoring images that the user deliberately deleted.
    for (const job of this.asyncJobs) {
      if (job.importedToGallery && job.importedCount == null && job.state === 'JOB_STATE_SUCCEEDED') {
        const found = this.gallery.some(record => record.rawRequest?.batchJob === job.name);
        if (!found) {
          job.importedToGallery = false;
          job.manualRetry = true;
        }
      }
    }
    this.renderAsyncJobs();

    if (storedQueue.length > 0 && this.queue.length === 0) {
      this.queue = storedQueue;
    }

    if (storedRefs.length > 0 && this.references.length === 0) {
      this.references = storedRefs;
    }

    if (storedMask && !this.sharedMask) {
      this.sharedMask = storedMask;
    }

    this.renderReferenceBank();
    this.renderQueue();
    this.renderGallery();
    this.updateMatrixPreview();
    this.updateBadges();
    this.ready = true;
    this.scheduleChecks(0);
  }

  private bindLifecyclePersistence(): void {
    const flushSync = () => {
      saveBatchQueueLightSync(this.queue);
      saveStudioConfig(this.config);
      this.persistDraft();
    };

    window.addEventListener('pagehide', flushSync);
    // Page Lifecycle API 'freeze' protects against Xiaomi HyperOS 4 background tab freezing
    document.addEventListener('freeze', flushSync);
    document.addEventListener('visibilitychange', () => {
      if (document.visibilityState === 'hidden') flushSync();
      else this.scheduleChecks(0);
    });

    window.addEventListener('online', () => this.scheduleChecks(0));
    window.addEventListener('pageshow', () => this.scheduleChecks(0));
    window.addEventListener('beforeunload', (e) => {
      flushSync();
      if (this.batchEngine.isRunning || this.submitting) {
        e.preventDefault();
        e.returnValue = '';
      }
    });
  }

  private persistQueue(): void {
    void saveBatchQueue(this.queue);
  }

  private persistReferences(): void {
    void saveReferences(this.references);
  }

  private persistMask(): void {
    void saveSharedMask(this.sharedMask);
  }

  private persistDraft(): void {
    saveWorkspaceDraft({
      prompt: qs<HTMLTextAreaElement>('#composer-prompt').value,
      attachGlobalRefs: qs<HTMLInputElement>('#composer-attach-global-refs').checked,
      activeTab: this.activeTab,
    });
  }

  private applyTheme(pref: ThemePreference): void {
    this.theme = pref;
    const effective: 'dark' | 'light' =
      pref === 'system'
        ? window.matchMedia('(prefers-color-scheme: light)').matches
          ? 'light'
          : 'dark'
        : pref;
    document.documentElement.dataset.theme = effective;
    updateThemeColorMeta(effective);
    const icon = document.getElementById('theme-icon');
    if (icon) {
      icon.innerHTML =
        effective === 'dark'
          ? '<circle cx="10" cy="10" r="4"/><path d="M10 2v2M10 16v2M2 10h2M16 10h2M4.3 4.3l1.4 1.4M14.3 14.3l1.4 1.4M15.7 4.3l-1.4 1.4M5.7 14.3l-1.4 1.4"/>'
          : '<path d="M16.5 11.8A6.8 6.8 0 0 1 8.2 3.5a7 7 0 1 0 8.3 8.3Z"/>';
    }
  }

  private populateStaticControls(): void {
    // 1. Models dropdown
    const modelSelect = qs<HTMLSelectElement>('#select-model');
    modelSelect.innerHTML = '';
    for (const m of STUDIO_MODELS) {
      const opt = document.createElement('option');
      opt.value = m.id;
      opt.textContent = m.name;
      modelSelect.appendChild(opt);
    }

    const modeQuick = qs<HTMLSelectElement>('#select-mode-quick');
    for (const mode of TASK_MODES) modeQuick.add(new Option(mode.shortLabel, mode.id));
    const ratioQuick = qs<HTMLSelectElement>('#select-aspect-ratio-quick');
    for (const ratio of ASPECT_RATIOS) ratioQuick.add(new Option(ratio.label, ratio.value));

    // 4. Safety settings 9-category grid
    const safetyGrid = qs<HTMLElement>('#safety-settings-grid');
    safetyGrid.innerHTML = '';
    const thresholds: Array<{ value: SafetyThresholdOption; label: string }> = [
      { value: 'default', label: 'Default' },
      { value: 'block_low_and_above', label: 'Low+' },
      { value: 'block_medium_and_above', label: 'Med+' },
      { value: 'block_only_high', label: 'High' },
      { value: 'block_none', label: 'None' },
      { value: 'off', label: 'Off' },
    ];
    for (const cat of HARM_CATEGORIES) {
      const div = document.createElement('div');
      div.className = 'safety-item';
      const label = document.createElement('label');
      label.className = 'field-label';
      label.htmlFor = `safety-${cat.key}`;
      label.textContent = cat.label;
      const sel = document.createElement('select');
      sel.id = `safety-${cat.key}`;
      sel.className = 'mini-select';
      sel.dataset.harmKey = cat.key;
      for (const t of thresholds) {
        const opt = document.createElement('option');
        opt.value = t.value;
        opt.textContent = t.label;
        sel.appendChild(opt);
      }
      div.append(label, sel);
      safetyGrid.appendChild(div);
    }
  }

  private async closeDrawerIfOpen(): Promise<void> {
    const drawer = qs<HTMLDialogElement>('#settings-drawer');
    if (drawer.open) {
      await closeStudioDialog(drawer);
    }
  }

  private bindEvents(): void {
    // Workspace tabs
    document.querySelectorAll<HTMLButtonElement>('[data-view-tab]').forEach((btn) => {
      btn.addEventListener('click', () => {
        const target = btn.dataset.viewTab as ActiveTab;
        if (target) this.switchTab(target);
      });
    });

    // Fullscreen toggle (Native Fullscreen API + immersive fallback)
    qs<HTMLButtonElement>('#btn-fullscreen').addEventListener('click', () => {
      void this.fullscreen.toggle();
    });

    // Settings Slide-Over Drawer
    const drawer = qs<HTMLDialogElement>('#settings-drawer');
    qs<HTMLButtonElement>('#btn-open-settings-drawer').addEventListener('click', () => {
      drawer.showModal();
    });
    qs<HTMLButtonElement>('#btn-close-settings-drawer').addEventListener('click', () => {
      void closeStudioDialog(drawer);
    });

    // Theme toggle
    qs<HTMLButtonElement>('#btn-theme-toggle').addEventListener('click', () => {
      const current = document.documentElement.dataset.theme;
      const next: ThemePreference = current === 'dark' ? 'light' : 'dark';
      saveThemePreference(next);
      this.applyTheme(next);
    });

    // Model & Mode controls
    qs<HTMLSelectElement>('#select-model').addEventListener('change', (e) => {
      this.config.model = (e.target as HTMLSelectElement).value;
      const meta = STUDIO_MODELS.find((m) => m.id === this.config.model);
      if (meta && !meta.supports8K && this.config.imageSize === '8K') {
        this.config.imageSize = '4K';
        showToast('4Kへ調整', 'info');
      }
      if (meta && !meta.supports512 && this.config.imageSize === '512') {
        this.config.imageSize = '1K';
      }
      this.persistConfigAndRefresh();
    });

    qs<HTMLSelectElement>('#select-mode-quick').addEventListener('change', (e) => {
      this.setTaskMode((e.target as HTMLSelectElement).value as StudioTaskMode);
    });

    qs<HTMLInputElement>('#input-layer-count').addEventListener('input', (e) => {
      this.config.layerCount = Number((e.target as HTMLInputElement).value);
      qs<HTMLOutputElement>('#output-layer-count').textContent = String(this.config.layerCount);
      saveStudioConfig(this.config);
    });

    qs<HTMLSelectElement>('#select-perception-preset').addEventListener('change', (e) => {
      this.config.perceptionPreset = (e.target as HTMLSelectElement).value as DensePerceptionPreset;
      saveStudioConfig(this.config);
    });

    qs<HTMLButtonElement>('#btn-open-mask-inline').addEventListener('click', () => {
      this.openMaskEditorForShared();
    });

    // Image Size radios (1K / 2K / 4K / 8K)
    qs<HTMLElement>('#size-selector-group').addEventListener('change', (e) => {
      const target = e.target as HTMLInputElement;
      if (target.name === 'imageSize') {
        this.config.imageSize = target.value as ImageSizeOption;
        if (this.config.imageSize === '8K') {
          this.config.apiVersion = 'v1beta';
          if (this.config.timeoutSeconds < 300) this.config.timeoutSeconds = 360;
        }
        this.persistConfigAndRefresh();
      }
    });

    const onRatioChange = (e: Event) => {
      this.config.aspectRatio = (e.target as HTMLSelectElement).value as AspectRatioOption;
      this.persistConfigAndRefresh();
    };
    qs<HTMLSelectElement>('#select-aspect-ratio-quick').addEventListener('change', onRatioChange);

    qs<HTMLSelectElement>('#select-mime-type').addEventListener('change', (e) => {
      const nextMime = (e.target as HTMLSelectElement).value as OutputMimeType;
      if (nextMime === 'image/jpeg' && this.config.background === 'transparent') {
        this.config.background = 'opaque';
        showToast('不透明へ切替', 'warn');
      }
      this.config.mimeType = nextMime;
      this.persistConfigAndRefresh();
    });

    qs<HTMLSelectElement>('#select-background').addEventListener('change', (e) => {
      const nextBg = (e.target as HTMLSelectElement).value as BackgroundMode;
      this.config.background = nextBg;
      if (nextBg === 'transparent') {
        this.config.mimeType = 'image/png';
        this.config.apiVersion = 'v1beta';
      }
      this.persistConfigAndRefresh();
    });

    qs<HTMLSelectElement>('#select-thinking').addEventListener('change', (e) => {
      this.config.thinkingLevel = (e.target as HTMLSelectElement).value as ThinkingLevelOption;
      this.persistConfigAndRefresh();
    });

    qs<HTMLInputElement>('#check-web-search').addEventListener('change', (e) => {
      this.config.enableWebSearch = (e.target as HTMLInputElement).checked;
      saveStudioConfig(this.config);
    });

    qs<HTMLInputElement>('#check-image-search').addEventListener('change', (e) => {
      this.config.enableImageSearch = (e.target as HTMLInputElement).checked;
      saveStudioConfig(this.config);
    });

    qs<HTMLInputElement>('#check-include-text').addEventListener('change', (e) => {
      this.config.includeTextModality = (e.target as HTMLInputElement).checked;
      saveStudioConfig(this.config);
    });

    qs<HTMLInputElement>('#composer-attach-global-refs').addEventListener('change', () => {
      this.persistDraft();
    });

    qs<HTMLInputElement>('#input-concurrency').addEventListener('input', (e) => {
      this.config.concurrency = Number((e.target as HTMLInputElement).value);
      qs<HTMLOutputElement>('#output-concurrency').textContent = String(this.config.concurrency);
      saveStudioConfig(this.config);
    });

    qs<HTMLSelectElement>('#select-service-tier').addEventListener('change', (e) => {
      this.config.serviceTier = (e.target as HTMLSelectElement).value as ServiceTierOption;
      saveStudioConfig(this.config);
    });

    qs<HTMLInputElement>('#input-seed').addEventListener('input', (e) => {
      const raw = (e.target as HTMLInputElement).value.trim();
      this.config.seed = /^\d+$/.test(raw) ? Number.parseInt(raw, 10) : null;
      saveStudioConfig(this.config);
    });

    qs<HTMLInputElement>('#check-auto-seed').addEventListener('change', (e) => {
      this.config.autoIncrementSeed = (e.target as HTMLInputElement).checked;
      saveStudioConfig(this.config);
    });

    // Reference Media Bank upload, drag-drop on composer card, and clipboard paste
    const refInput = qs<HTMLInputElement>('#input-ref-files');
    const dropzone = qs<HTMLElement>('#ref-dropzone');

    refInput.addEventListener('change', async () => {
      if (refInput.files && refInput.files.length > 0) {
        await this.addReferenceFiles(Array.from(refInput.files));
        refInput.value = '';
      }
    });

    dropzone.addEventListener('dragover', (e) => {
      e.preventDefault();
      dropzone.classList.add('is-dragover');
    });

    dropzone.addEventListener('dragleave', (e) => {
      if (!dropzone.contains(e.relatedTarget as Node | null)) {
        dropzone.classList.remove('is-dragover');
      }
    });

    dropzone.addEventListener('drop', async (e) => {
      e.preventDefault();
      dropzone.classList.remove('is-dragover');
      const files = Array.from(e.dataTransfer?.files ?? []).filter((f) => f.type.startsWith('image/'));
      if (files.length > 0) {
        await this.addReferenceFiles(files);
      }
    });

    window.addEventListener('paste', async (e) => {
      const activeTag = document.activeElement?.tagName;
      if (activeTag === 'INPUT' || activeTag === 'TEXTAREA') {
        const items = Array.from(e.clipboardData?.items ?? []);
        const imageFiles = items
          .filter((it) => it.type.startsWith('image/'))
          .map((it) => it.getAsFile())
          .filter((f): f is File => Boolean(f));
        if (imageFiles.length > 0) {
          await this.addReferenceFiles(imageFiles);
        }
        return;
      }
      const files = Array.from(e.clipboardData?.files ?? []).filter((f) => f.type.startsWith('image/'));
      if (files.length > 0) {
        await this.addReferenceFiles(files);
      }
    });

    qs<HTMLButtonElement>('#btn-clear-refs').addEventListener('click', () => {
      this.references = [];
      this.sharedMask = undefined;
      this.persistReferences();
      this.persistMask();
      this.renderReferenceBank();
      this.updateMatrixPreview();
      this.renderQueue();
    });

    // Prompt composer & matrix preview
    const composerPrompt = qs<HTMLTextAreaElement>('#composer-prompt');
    composerPrompt.addEventListener('input', () => {
      this.updateMatrixPreview();
      this.persistDraft();
    });
    composerPrompt.addEventListener('keydown', (e) => {
      if ((e.metaKey || e.ctrlKey) && e.key === 'Enter' && !e.isComposing) {
        e.preventDefault();
        this.enqueueFromComposer(false);
      }
    });

    qs<HTMLButtonElement>('#btn-add-to-queue').addEventListener('click', () => {
      this.enqueueFromComposer(false);
    });

    qs<HTMLFormElement>('#composer-form').addEventListener('submit', (e) => {
      e.preventDefault();
      this.enqueueFromComposer(true);
    });

    // Queue execution controls
    qs<HTMLInputElement>('#check-live').addEventListener('change', () => {
      this.updateExecutionMode();
      this.renderQueue();
    });
    this.updateExecutionMode();

    qs<HTMLButtonElement>('#btn-pause-batch').addEventListener('click', () => {
      const btn = qs<HTMLButtonElement>('#btn-pause-batch');
      if (this.batchEngine.isPaused) {
        this.batchEngine.resume();
        btn.textContent = '一時停止';
        showToast('再開', 'info');
      } else {
        this.batchEngine.pause();
        btn.textContent = '再開';
        showToast('一時停止', 'warn');
      }
    });

    qs<HTMLButtonElement>('#btn-cancel-batch').addEventListener('click', () => {
      this.batchEngine.cancel();
      showToast('停止中', 'warn');
    });

    qs<HTMLButtonElement>('#btn-retry-failed').addEventListener('click', () => {
      let count = 0;
      for (const item of this.queue) {
        if (item.status === 'failed' || item.status === 'cancelled') {
          item.status = 'queued';
          item.error = undefined;
          count++;
        }
      }
      this.persistQueue();
      this.renderQueue();
      if (count > 0) void this.startLiveBatch();
    });

    qs<HTMLButtonElement>('#btn-clear-queue').addEventListener('click', () => {
      if (this.batchEngine.isRunning) {
        showToast('実行中', 'warn');
        return;
      }
      this.queue = [];
      this.persistQueue();
      this.renderQueue();
      this.updateBadges();
      this.updateProgressUI({
        total: 0,
        completed: 0,
        failed: 0,
        running: 0,
        queued: 0,
        cancelled: 0,
        elapsedMs: 0,
        isRunning: false,
        isPaused: false,
      });
    });

    qs<HTMLButtonElement>('#btn-refresh-async-jobs').addEventListener('click', async () => {
      await this.handleRefreshAsyncJobs();
    });

    // Gallery handlers
    qs<HTMLInputElement>('#gallery-filter-input').addEventListener('input', (e) => {
      this.galleryFilter = (e.target as HTMLInputElement).value.trim().toLowerCase();
      this.renderGallery();
    });

    qs<HTMLButtonElement>('#btn-export-zip').addEventListener('click', async () => {
      const target = this.getFilteredGallery();
      if (target.length === 0) {
        showToast('画像なし', 'warn');
        return;
      }
      try {
        showToast('ZIP作成中', 'info');
        await exportGalleryAsZip(target, `nb3-batch-${new Date().toISOString().slice(0, 10)}.zip`);
        showToast('ZIP完了', 'ok');
      } catch (err) {
        showToast(String(err), 'error');
      }
    });

    qs<HTMLButtonElement>('#btn-clear-gallery').addEventListener('click', async () => {
      this.gallery = [];
      await clearGalleryRecords();
      this.renderGallery();
      this.updateBadges();
      showToast('削除完了', 'info');
    });

    this.bindApiSettingsDialog();
  }

  private bindApiSettingsDialog(): void {
    const dialog = qs<HTMLDialogElement>('#api-settings-dialog');
    const keyInput = qs<HTMLInputElement>('#input-api-key');
    const toggleVisBtn = qs<HTMLButtonElement>('#btn-toggle-key-visibility');
    const persistCheck = qs<HTMLInputElement>('#check-persist-key');
    const verifyBox = qs<HTMLElement>('#api-verify-result');

    const openModal = async () => {
      await this.closeDrawerIfOpen();
      keyInput.value = this.apiKey;
      keyInput.type = 'password';
      toggleVisBtn.setAttribute('aria-pressed', 'false');
      toggleVisBtn.textContent = '表示';
      persistCheck.checked = this.persistApiKey;
      qs<HTMLSelectElement>('#select-api-version').value = this.config.apiVersion;
      qs<HTMLInputElement>('#input-max-retries').value = String(this.config.maxRetries);
      qs<HTMLInputElement>('#check-store-interactions').checked = this.config.storeInteractions;
      verifyBox.hidden = true;

      for (const cat of HARM_CATEGORIES) {
        const sel = document.getElementById(`safety-${cat.key}`) as HTMLSelectElement | null;
        if (sel) sel.value = this.config.safetySettings[cat.key] ?? 'default';
      }
      dialog.showModal();
    };

    qs<HTMLButtonElement>('#btn-open-api-settings').addEventListener('click', () => void openModal());
    qs<HTMLButtonElement>('#btn-close-api-dialog').addEventListener('click', () => {
      void closeStudioDialog(dialog);
    });
    qs<HTMLButtonElement>('#btn-cancel-api-dialog').addEventListener('click', () => {
      void closeStudioDialog(dialog);
    });

    toggleVisBtn.addEventListener('click', () => {
      const showing = keyInput.type === 'text';
      keyInput.type = showing ? 'password' : 'text';
      toggleVisBtn.setAttribute('aria-pressed', showing ? 'false' : 'true');
      toggleVisBtn.textContent = showing ? '表示' : '隠す';
    });

    qs<HTMLButtonElement>('#btn-verify-api-key').addEventListener('click', async () => {
      const testKey = keyInput.value.trim();
      verifyBox.hidden = false;
      verifyBox.dataset.tone = 'info';
      verifyBox.textContent = '確認中...';
      const result = await verifyGeminiApiKey(testKey);
      this.apiKeyVerified = result.ok;
      verifyBox.dataset.tone = result.ok ? 'ok' : 'error';
      verifyBox.textContent = result.message;
      this.updateApiKeyPill();
    });

    qs<HTMLFormElement>('#api-settings-form').addEventListener('submit', (e) => {
      e.preventDefault();
      this.apiKey = keyInput.value.trim();
      this.persistApiKey = persistCheck.checked;
      saveApiKey(this.apiKey, this.persistApiKey);

      this.config.apiVersion = qs<HTMLSelectElement>('#select-api-version').value as 'v1beta' | 'v1';
      const retries = Number.parseInt(qs<HTMLInputElement>('#input-max-retries').value, 10);
      this.config.maxRetries = Number.isFinite(retries) ? Math.max(0, Math.min(5, retries)) : 2;
      this.config.storeInteractions = qs<HTMLInputElement>('#check-store-interactions').checked;

      for (const cat of HARM_CATEGORIES) {
        const sel = document.getElementById(`safety-${cat.key}`) as HTMLSelectElement | null;
        if (sel) {
          this.config.safetySettings[cat.key] = sel.value as SafetyThresholdOption;
        }
      }

      this.persistConfigAndRefresh();
      this.updateApiKeyPill();
      this.scheduleChecks(0);
      void closeStudioDialog(dialog);
    });
  }

  private setTaskMode(mode: StudioTaskMode): void {
    this.config.taskMode = mode;
    if (mode === 'transparent') {
      this.config.background = 'transparent';
      this.config.mimeType = 'image/png';
      this.config.apiVersion = 'v1beta';
    } else if (mode === 'layer_decompose') {
      this.config.background = 'auto';
      this.config.mimeType = 'image/png';
      this.config.thinkingLevel = 'high';
      this.config.apiVersion = 'v1beta';
    } else if (mode === 'dense_perception') {
      this.config.mimeType = 'image/png';
      this.config.thinkingLevel = 'high';
      this.config.apiVersion = 'v1beta';
    } else if (mode === 'svg_layering') {
      if (this.config.thinkingLevel === 'minimal') this.config.thinkingLevel = 'medium';
      this.config.apiVersion = 'v1beta';
    } else if (mode === 'upscale') {
      this.config.apiVersion = 'v1beta';
      if (this.config.imageSize === '1K' || this.config.imageSize === '512') {
        this.config.imageSize = '4K';
      }
    } else if (mode === 'hard_mask') {
      this.config.mimeType = 'image/png';
      this.config.apiVersion = 'v1beta';
    }
    this.persistConfigAndRefresh();
  }

  private persistConfigAndRefresh(): void {
    saveStudioConfig(this.config);
    this.syncControlsFromConfig();
    this.updateMatrixPreview();
    this.renderQueue();
  }

  private syncControlsFromConfig(): void {
    const modelMeta = STUDIO_MODELS.find((m) => m.id === this.config.model) ?? STUDIO_MODELS[0];

    qs<HTMLSelectElement>('#select-model').value = this.config.model;
    qs<HTMLSelectElement>('#select-mode-quick').value = this.config.taskMode;

    qs<HTMLElement>('#subpanel-layer-decompose').hidden = this.config.taskMode !== 'layer_decompose';
    qs<HTMLElement>('#subpanel-perception').hidden = this.config.taskMode !== 'dense_perception';
    qs<HTMLElement>('#composer-mask-bar').hidden = this.config.taskMode !== 'hard_mask';

    qs<HTMLInputElement>('#input-layer-count').value = String(this.config.layerCount);
    qs<HTMLOutputElement>('#output-layer-count').textContent = String(this.config.layerCount);
    qs<HTMLSelectElement>('#select-perception-preset').value = this.config.perceptionPreset;

    const pill512 = document.querySelector<HTMLElement>('[data-size-option="512"]');
    const pill8k = document.querySelector<HTMLElement>('[data-size-option="8K"]');
    if (pill512) pill512.hidden = !modelMeta.supports512;
    if (pill8k) pill8k.hidden = !modelMeta.supports8K;

    const sizeRadio = document.querySelector<HTMLInputElement>(
      `input[name="imageSize"][value="${this.config.imageSize}"]`,
    );
    if (sizeRadio) sizeRadio.checked = true;

    const ratioQuick = qs<HTMLSelectElement>('#select-aspect-ratio-quick');
    ratioQuick.value = this.config.aspectRatio;
    ratioQuick.hidden = this.config.taskMode === 'upscale';

    qs<HTMLSelectElement>('#select-mime-type').value = this.config.mimeType;
    qs<HTMLSelectElement>('#select-background').value = this.config.background;
    qs<HTMLSelectElement>('#select-thinking').value = this.config.thinkingLevel;

    const searchDisabled = this.config.taskMode === 'upscale' || this.config.taskMode === 'svg_layering';
    const webCb = qs<HTMLInputElement>('#check-web-search');
    const imgCb = qs<HTMLInputElement>('#check-image-search');
    webCb.checked = this.config.enableWebSearch;
    imgCb.checked = this.config.enableImageSearch;
    webCb.disabled = searchDisabled;
    imgCb.disabled = searchDisabled;

    qs<HTMLInputElement>('#check-include-text').checked = this.config.includeTextModality;
    qs<HTMLInputElement>('#input-concurrency').value = String(this.config.concurrency);
    qs<HTMLOutputElement>('#output-concurrency').textContent = String(this.config.concurrency);
    qs<HTMLSelectElement>('#select-service-tier').value = this.config.serviceTier;
    qs<HTMLInputElement>('#input-seed').value = this.config.seed !== null ? String(this.config.seed) : '';
    qs<HTMLInputElement>('#check-auto-seed').checked = this.config.autoIncrementSeed;
  }

  private updateApiKeyPill(): void {
    const dot = qs<HTMLElement>('#api-key-dot');
    const label = qs<HTMLElement>('#api-key-status-label');
    if (!this.apiKey) {
      dot.dataset.state = 'missing';
      label.textContent = 'API';
    } else if (this.apiKeyVerified) {
      dot.dataset.state = 'ok';
      label.textContent = 'OK';
    } else {
      dot.dataset.state = 'ok';
      label.textContent = 'API';
    }
  }

  private switchTab(tab: ActiveTab, persist = true): void {
    this.activeTab = tab;
    const titles: Record<ActiveTab, string> = {
      'live-queue': 'NB3',
      'async-batch': '履歴 | NB3',
      gallery: '出力 | NB3',
    };
    document.title = titles[this.activeTab];
    document.querySelectorAll<HTMLButtonElement>('[data-view-tab]').forEach((btn) => {
      const active = btn.dataset.viewTab === this.activeTab;
      btn.classList.toggle('is-active', active);
      btn.setAttribute('aria-pressed', active ? 'true' : 'false');
    });
    qs<HTMLElement>('#view-live-queue').hidden = this.activeTab !== 'live-queue';
    qs<HTMLElement>('#view-async-batch').hidden = this.activeTab !== 'async-batch';
    qs<HTMLElement>('#view-gallery').hidden = this.activeTab !== 'gallery';
    if (persist) this.persistDraft();
    if (tab === 'async-batch') this.scheduleChecks(0);
  }

  private updateBadges(): void {
    const qBadge = qs<HTMLElement>('#nav-queue-count');
    qBadge.textContent = String(this.queue.length);
    qBadge.hidden = this.queue.length === 0;

    const aBadge = qs<HTMLElement>('#nav-async-count');
    const pending = this.asyncJobs.filter(needsCheck).length;
    aBadge.textContent = String(pending);
    aBadge.hidden = !pending;

    const gBadge = qs<HTMLElement>('#nav-gallery-count');
    gBadge.textContent = String(this.gallery.length);
    gBadge.hidden = this.gallery.length === 0;

  }

  private async addReferenceFiles(files: File[]): Promise<void> {
    const remaining = 14 - this.references.length;
    if (remaining <= 0) {
      showToast('最大14枚', 'warn');
      return;
    }

    const slice = files.slice(0, remaining);
    let added = 0;
    for (const file of slice) {
      try {
        const asset = await fileToReferenceAsset(file);
        this.references.push(asset);
        added++;
        // Yield to keep 120Hz scrolling & touch feedback unblocked when adding multiple high-res photos
        await yieldToMain();
      } catch (err) {
        showToast(String(err), 'error');
      }
    }

    if (added > 0) {
      this.persistReferences();
      this.renderReferenceBank();
      this.updateMatrixPreview();
      this.renderQueue();
      showToast(`+${added}枚`, 'ok');
    }
  }

  private async addOutputToReferences(
    record: GalleryRecord,
    output: GeneratedMediaOutput,
  ): Promise<ReferenceAsset | null> {
    if (this.references.length >= 14) {
      showToast('最大14枚', 'warn');
      return null;
    }
    try {
      let dataBase64 = output.dataBase64;
      let dataUrl = output.dataUrl;
      let mimeType = output.mimeType;

      if (!dataBase64) {
        const res = await fetch(output.dataUrl);
        const blob = await res.blob();
        mimeType = blob.type || 'image/png';
        dataBase64 = await blobToBase64(blob);
        dataUrl = `data:${mimeType};base64,${dataBase64}`;
      }

      const dims = await measureImageDimensions(dataUrl);
      const asset: ReferenceAsset = {
        id: generateId('ref'),
        name: `${sanitizeFilename(record.title)}.${mimeToExtension(mimeType)}`,
        mimeType,
        dataBase64,
        width: dims.width || output.width,
        height: dims.height || output.height,
        sizeBytes: Math.round((dataBase64.length * 3) / 4),
        role: 'base_image',
        resolution: 'default',
        dataUrl,
      };
      this.references.push(asset);
      this.persistReferences();
      this.renderReferenceBank();
      showToast('参照追加', 'ok');
      return asset;
    } catch (err) {
      showToast(String(err), 'error');
      return null;
    }
  }

  private renderReferenceBank(): void {
    const stripWrap = qs<HTMLElement>('#ref-strip-wrap');
    const stripEl = qs<HTMLElement>('#ref-strip');
    const counter = qs<HTMLElement>('#ref-bank-counter');

    counter.textContent = `${this.references.length}`;
    counter.hidden = this.references.length === 0;

    if (this.references.length === 0) {
      stripWrap.hidden = true;
      stripEl.innerHTML = '';
      return;
    }

    stripWrap.hidden = false;
    stripEl.innerHTML = '';

    const roles: Array<{ value: ReferenceRole; label: string }> = [
      { value: 'reference', label: '参照' },
      { value: 'character', label: '人物' },
      { value: 'object', label: '物体' },
      { value: 'style', label: '画風' },
      { value: 'base_image', label: 'ベース' },
      { value: 'mask', label: 'マスク' },
    ];

    for (const asset of this.references) {
      const chip = document.createElement('div');
      chip.className = 'ref-chip';
      chip.innerHTML = `
        <div class="ref-chip-thumb">
          <img src="${asset.dataUrl}" alt="${escapeHtml(asset.name)}" title="${escapeHtml(asset.name)}" decoding="async" />
          <button type="button" class="ref-remove-btn" aria-label="削除">×</button>
        </div>
        <select class="ref-role-select" aria-label="ロール"></select>
      `;

      const sel = chip.querySelector<HTMLSelectElement>('.ref-role-select')!;
      for (const r of roles) {
        const opt = document.createElement('option');
        opt.value = r.value;
        opt.textContent = r.label;
        sel.appendChild(opt);
      }
      sel.value = asset.role;
      sel.addEventListener('change', () => {
        asset.role = sel.value as ReferenceRole;
        this.persistReferences();
      });

      chip.querySelector('.ref-remove-btn')?.addEventListener('click', () => {
        this.references = this.references.filter((r) => r.id !== asset.id);
        if (this.sharedMask?.baseAssetId === asset.id) {
          this.sharedMask = undefined;
          this.persistMask();
        }
        this.persistReferences();
        this.renderReferenceBank();
        this.updateMatrixPreview();
        this.renderQueue();
      });

      stripEl.appendChild(chip);
    }

    if (this.references.length < 14) {
      const addTile = document.createElement('label');
      addTile.className = 'ref-add-mini';
      addTile.htmlFor = 'input-ref-files';
      addTile.title = `あと${14 - this.references.length}枚`;
      addTile.textContent = '＋';
      stripEl.appendChild(addTile);
    }
  }

  private openMaskEditorForShared(preferredAssetId?: string): void {
    this.maskEditor.open(this.references, preferredAssetId, this.sharedMask, (mask) => {
      this.sharedMask = mask;
      this.persistMask();
      for (const item of this.queue) {
        const mode = item.overrides.taskMode ?? this.config.taskMode;
        if (mode === 'hard_mask' && !item.mask) {
          item.mask = mask;
        }
      }
      this.persistQueue();
      this.renderQueue();
    });
  }

  private updateMatrixPreview(): void {
    const promptText = qs<HTMLTextAreaElement>('#composer-prompt').value;
    const badge = qs<HTMLElement>('#matrix-preview-badge');

    if (this.config.taskMode === 'upscale' && !promptText.trim()) {
      const count = this.references.length;
      badge.hidden = count <= 1;
      badge.textContent = `×${count}`;
      return;
    }

    const { prompts, truncated, totalCombinations } = expandPromptMatrix(promptText);
    if (prompts.length <= 1) {
      badge.hidden = true;
    } else {
      badge.hidden = false;
      badge.textContent = truncated ? `×${prompts.length}/${totalCombinations}` : `×${prompts.length}`;
    }
  }

  private createQueueItem(partial: Partial<BatchQueueItem> & { title: string; prompt: string }): BatchQueueItem {
    return {
      id: generateId('job'),
      index: this.queue.length + 1,
      title: partial.title,
      prompt: partial.prompt,
      referenceIds: partial.referenceIds ?? [],
      useGlobalReferences: partial.useGlobalReferences ?? true,
      mask: partial.mask ?? (this.config.taskMode === 'hard_mask' ? this.sharedMask : undefined),
      overrides: partial.overrides ?? {},
      status: 'queued',
      attempts: 0,
    };
  }

  private get liveMode(): boolean {
    return qs<HTMLInputElement>('#check-live').checked;
  }

  private updateExecutionMode(): void {
    qs<HTMLButtonElement>('#btn-add-and-run').textContent = this.liveMode ? '即時実行' : 'バッチ送信';
    qs<HTMLElement>('#live-options').hidden = !this.liveMode;
    qs<HTMLElement>('#live-mime').hidden = !this.liveMode;
    qs<HTMLElement>('#batch-options').hidden = this.liveMode;
    qs<HTMLElement>('#api-live-options').hidden = !this.liveMode;
  }

  private runQueue(): void {
    if (this.liveMode) void this.startLiveBatch();
    else void this.handleSubmitAsyncBatch();
  }

  private enqueueFromComposer(runImmediately: boolean): void {
    if (this.submitting || this.batchEngine.isRunning) return;
    const promptEl = qs<HTMLTextAreaElement>('#composer-prompt');
    const rawPrompt = promptEl.value.trim();
    const attachGlobal = qs<HTMLInputElement>('#composer-attach-global-refs').checked;

    if (runImmediately && !rawPrompt && this.queue.some(item => item.status === 'queued')) {
      this.runQueue();
      return;
    }

    if (this.config.taskMode === 'upscale') {
      if (this.references.length === 0) {
        showToast('画像を追加', 'warn');
        return;
      }
      const item = this.createQueueItem({
        title: `Upscale ${this.config.imageSize}`,
        prompt: '',
        useGlobalReferences: true,
      });
      this.queue.push(item);
    } else {
      if (!rawPrompt && this.config.taskMode !== 'dense_perception') {
        showToast('プロンプト入力', 'warn');
        promptEl.focus();
        return;
      }

      const { prompts } = expandPromptMatrix(rawPrompt || 'Dense perception pass');
      const startNum = this.queue.length + 1;
      prompts.forEach((expanded, idx) => {
        this.queue.push(
          this.createQueueItem({
            title: `#${String(startNum + idx).padStart(2, '0')}`,
            prompt: expanded,
            useGlobalReferences: attachGlobal,
          }),
        );
      });
      promptEl.value = '';
      this.updateMatrixPreview();
      this.persistDraft();
    }

    this.persistQueue();
    this.renderQueue();
    this.updateBadges();

    if (runImmediately) this.runQueue();
  }

  private renderQueue(): void {
    const viewEl = qs<HTMLElement>('#view-live-queue');
    const section = qs<HTMLElement>('#queue-section');
    const list = qs<HTMLElement>('#batch-queue-list');
    const banner = qs<HTMLElement>('#queue-validation-banner');
    const retryBtn = qs<HTMLButtonElement>('#btn-retry-failed');
    const bar = qs<HTMLProgressElement>('#batch-progress-bar');

    viewEl.classList.toggle('has-queue', this.queue.length > 0);

    if (this.queue.length === 0) {
      section.hidden = true;
      list.innerHTML = '';
      banner.hidden = true;
      bar.hidden = true;
      return;
    }

    section.hidden = false;

    const hasFailures = this.queue.some((it) => it.status === 'failed' || it.status === 'cancelled');
    retryBtn.hidden = !this.liveMode || !hasFailures || this.batchEngine.isRunning;

    if (!this.batchEngine.isRunning) {
      const completed = this.queue.filter((it) => it.status === 'completed').length;
      const total = this.queue.length;
      qs<HTMLElement>('#queue-status-headline').textContent = `${total}件`;
      qs<HTMLElement>('#queue-stats-readout').textContent = completed > 0 ? `${completed}/${total}` : '';
      const pct = total > 0 ? Math.round((completed / total) * 100) : 0;
      bar.value = pct;
      bar.hidden = completed === 0;
    }

    const warningSet = new Set<string>();
    this.queue.forEach((item, idx) => {
      for (const issue of validateBatchItem(this.config, item, this.references, idx)) {
        warningSet.add(issue.message);
      }
    });

    if (warningSet.size > 0) {
      banner.hidden = false;
      banner.innerHTML = Array.from(warningSet)
        .slice(0, 2)
        .map((m) => `<div>• ${escapeHtml(m)}</div>`)
        .join('');
    } else {
      banner.hidden = true;
    }

    list.innerHTML = '';
    this.queue.forEach((item, idx) => {
      const eff = resolveEffectiveItemConfig(this.config, item, this.references, idx);
      const row = document.createElement('article');
      row.className = 'queue-row';
      row.dataset.status = item.status;

      const thumbOutput = item.result?.outputs[0];
      const thumbHtml = thumbOutput
        ? `<button type="button" class="queue-mini-thumb" data-action="inspect" aria-label="表示"><img src="${thumbOutput.dataUrl}" alt="" decoding="async" /></button>`
        : item.mask
          ? `<span class="queue-mini-thumb"><img src="${item.mask.maskDataUrl}" alt="" decoding="async" /></span>`
          : '';

      const specText = `${eff.imageSize} · ${eff.aspectRatio}${eff.resolvedReferences.length > 0 ? ` · ${eff.resolvedReferences.length}枚` : ''}`;

      row.innerHTML = `
        <div class="queue-row-main">
          <span class="queue-status-dot" data-status="${item.status}" title="${item.status}"></span>
          ${thumbHtml}
          ${
            eff.taskMode === 'upscale'
              ? `<span class="queue-prompt-static">${escapeHtml(item.title)}</span>`
              : `<input type="text" class="queue-prompt-inline" value="${escapeHtml(item.prompt)}" aria-label="プロンプト" />`
          }
          <span class="queue-spec-tag">${escapeHtml(specText)}</span>
          <div class="queue-row-actions">
            <button type="button" class="btn-icon btn-icon-xs" data-action="toggle-opt" aria-label="個別設定" title="個別設定">⋯</button>
            <button type="button" class="btn-icon btn-icon-xs" data-action="remove" aria-label="削除">×</button>
          </div>
        </div>
        ${item.error ? `<div class="queue-error-msg">${escapeHtml(item.error)}</div>` : ''}
        <div class="queue-row-options" hidden>
          <select class="mini-select" data-ov="size" aria-label="解像度">
            <option value="">${this.config.imageSize}</option>
            <option value="1K">1K</option>
            <option value="2K">2K</option>
            <option value="4K">4K</option>
            <option value="8K">8K</option>
          </select>
          <select class="mini-select" data-ov="ratio" aria-label="比率">
            <option value="">${this.config.aspectRatio}</option>
            ${ASPECT_RATIOS.map((r) => `<option value="${r.value}">${r.value}</option>`).join('')}
          </select>
          <select class="mini-select" data-ov="mode" aria-label="モード">
            <option value="">${this.config.taskMode}</option>
            ${TASK_MODES.map((m) => `<option value="${m.id}">${m.shortLabel}</option>`).join('')}
          </select>
          <label class="inline-check">
            <input type="checkbox" data-ov="globalRefs" ${item.useGlobalReferences ? 'checked' : ''} />
            <span>参照</span>
          </label>
          <button type="button" class="btn-ghost btn-sm" data-action="edit-mask">マスク</button>
          <button type="button" class="btn-ghost btn-sm" data-action="duplicate">複製</button>
        </div>
      `;

      const promptInput = row.querySelector<HTMLInputElement>('.queue-prompt-inline');
      promptInput?.addEventListener('change', () => {
        item.prompt = promptInput.value;
        this.persistQueue();
      });

      const optsPanel = row.querySelector<HTMLElement>('.queue-row-options')!;
      row.querySelector('[data-action="toggle-opt"]')?.addEventListener('click', () => {
        optsPanel.hidden = !optsPanel.hidden;
      });

      const sizeSel = row.querySelector<HTMLSelectElement>('[data-ov="size"]');
      if (sizeSel) {
        sizeSel.value = item.overrides.imageSize ?? '';
        sizeSel.addEventListener('change', () => {
          item.overrides.imageSize = (sizeSel.value || undefined) as ImageSizeOption | undefined;
          this.persistQueue();
          this.renderQueue();
        });
      }

      const ratioSel = row.querySelector<HTMLSelectElement>('[data-ov="ratio"]');
      if (ratioSel) {
        ratioSel.value = item.overrides.aspectRatio ?? '';
        ratioSel.addEventListener('change', () => {
          item.overrides.aspectRatio = (ratioSel.value || undefined) as AspectRatioOption | undefined;
          this.persistQueue();
          this.renderQueue();
        });
      }

      const modeSel = row.querySelector<HTMLSelectElement>('[data-ov="mode"]');
      if (modeSel) {
        modeSel.value = item.overrides.taskMode ?? '';
        modeSel.addEventListener('change', () => {
          item.overrides.taskMode = (modeSel.value || undefined) as StudioTaskMode | undefined;
          this.persistQueue();
          this.renderQueue();
        });
      }

      const globalRefsCb = row.querySelector<HTMLInputElement>('[data-ov="globalRefs"]');
      globalRefsCb?.addEventListener('change', () => {
        item.useGlobalReferences = globalRefsCb.checked;
        this.persistQueue();
        this.renderQueue();
      });

      row.querySelector('[data-action="edit-mask"]')?.addEventListener('click', () => {
        this.maskEditor.open(this.references, item.referenceIds[0], item.mask, (mask) => {
          item.mask = mask;
          item.overrides.taskMode = 'hard_mask';
          this.persistQueue();
          this.renderQueue();
        });
      });

      if (thumbOutput) {
        row.querySelector('[data-action="inspect"]')?.addEventListener('click', () => {
          const rec =
            this.gallery.find((g) => g.interactionId && g.interactionId === item.result?.interactionId) ??
            this.gallery.find((g) => g.title === item.title && g.prompt === item.prompt);
          if (rec) this.inspector.open(rec);
        });
      }

      row.querySelector('[data-action="duplicate"]')?.addEventListener('click', () => {
        const clone = this.createQueueItem({
          title: `${item.title} (2)`,
          prompt: item.prompt,
          referenceIds: [...item.referenceIds],
          useGlobalReferences: item.useGlobalReferences,
          mask: item.mask,
          overrides: { ...item.overrides },
        });
        this.queue.splice(idx + 1, 0, clone);
        this.persistQueue();
        this.renderQueue();
        this.updateBadges();
      });

      row.querySelector('[data-action="remove"]')?.addEventListener('click', () => {
        if (item.status === 'running') return;
        this.queue = this.queue.filter((q) => q.id !== item.id);
        this.persistQueue();
        this.renderQueue();
        this.updateBadges();
      });

      list.appendChild(row);
    });
  }

  private updateProgressUI(stats: BatchRunStats): void {
    const bar = qs<HTMLProgressElement>('#batch-progress-bar');
    const headline = qs<HTMLElement>('#queue-status-headline');
    const readout = qs<HTMLElement>('#queue-stats-readout');

    const done = stats.completed + stats.failed + stats.cancelled;
    const pct = stats.total > 0 ? Math.round((done / stats.total) * 100) : 0;
    bar.value = pct;
    bar.hidden = !stats.isRunning && done === 0;

    if (stats.isRunning) {
      headline.textContent = stats.isPaused ? '一時停止' : '実行中';
    } else if (stats.total > 0 && done === stats.total) {
      headline.textContent = stats.failed > 0 ? `完了 (エラー${stats.failed})` : '完了';
    } else {
      headline.textContent = `${stats.total}件`;
    }

    readout.textContent = `${stats.completed}/${stats.total}${stats.elapsedMs > 0 ? ` · ${formatDuration(stats.elapsedMs)}` : ''}`;

    qs<HTMLButtonElement>('#btn-add-and-run').disabled = stats.isRunning;
    qs<HTMLInputElement>('#check-live').disabled = stats.isRunning;
    qs<HTMLButtonElement>('#btn-pause-batch').hidden = !stats.isRunning;
    qs<HTMLButtonElement>('#btn-cancel-batch').hidden = !stats.isRunning;
  }

  private async startLiveBatch(): Promise<void> {
    if (this.queue.length === 0) {
      showToast('キュー空', 'warn');
      return;
    }

    if (!this.apiKey) {
      showToast('API Key未設定', 'warn');
      qs<HTMLButtonElement>('#btn-open-api-settings').click();
      return;
    }

    const errors: string[] = [];
    this.queue.forEach((item, idx) => {
      if (item.status === 'completed') return;
      for (const issue of validateBatchItem(this.config, item, this.references, idx)) {
        if (issue.level === 'error') errors.push(`#${idx + 1}: ${issue.message}`);
      }
    });
    if (errors.length > 0) {
      showToast(errors[0], 'error');
      return;
    }

    showToast(`実行開始 (${this.config.imageSize})`, 'info');
    await this.wakeLock.acquire();

    try {
      await this.batchEngine.run(this.apiKey, this.config, this.queue, this.references, {
        onItemUpdate: (item) => {
          if (item.status === 'completed' && item.result) {
            const orderIdx = this.queue.indexOf(item);
            const eff = resolveEffectiveItemConfig(this.config, item, this.references, orderIdx);
            const galRecord: GalleryRecord = {
              id: generateId('gal'),
              createdAt: item.result.completedAt,
              title: item.title,
              prompt: item.prompt || `(${eff.taskMode})`,
              model: eff.model,
              taskMode: eff.taskMode,
              imageSize: eff.imageSize,
              aspectRatio: eff.aspectRatio,
              background: eff.background,
              interactionId: item.result.interactionId,
              outputs: item.result.outputs,
              baseReferenceDataUrl: eff.resolvedReferences[0]?.dataUrl,
              textOutput: item.result.textOutput,
              thoughtSummary: item.result.thoughtSummary,
              searchQueries: item.result.searchQueries,
              searchSuggestionsHtml: item.result.searchSuggestionsHtml,
              citations: item.result.citations,
              usage: item.result.usage,
              durationMs: item.result.durationMs,
              rawRequest: item.result.rawRequest,
              sourceEngine: 'live-batch',
            };
            this.gallery.unshift(galRecord);
            void saveGalleryRecord(galRecord);
            this.renderGallery();
            this.updateBadges();
          }
          this.persistQueue();
          this.renderQueue();
        },
        onProgress: (stats) => {
          this.updateProgressUI(stats);
        },
        onComplete: (stats) => {
          this.persistQueue();
          this.updateProgressUI(stats);
          this.renderQueue();
          if (stats.completed > 0) {
            showToast(
              stats.failed > 0 ? `完了 ${stats.completed} / 失敗 ${stats.failed}` : `完了 (${stats.completed}件)`,
              stats.failed > 0 ? 'warn' : 'ok',
            );
          }
        },
      });
    } finally {
      await this.wakeLock.release();
    }
  }

  private async handleSubmitAsyncBatch(): Promise<void> {
    if (this.submitting || this.batchEngine.isRunning) return;
    if (!this.apiKey) {
      qs<HTMLButtonElement>('#btn-open-api-settings').click();
      return;
    }
    const items = this.queue.filter(item => item.status === 'queued');
    if (!items.length) return;
    for (const [i, item] of items.entries()) {
      const error = validateBatchItem(this.config, item, this.references, i).find(v => v.level === 'error');
      if (error) return showToast(error.message, 'error');
      if (item.overrides.previousInteractionId) {
        return showToast('追加編集には設定で即時実行を選択してください', 'warn');
      }
    }

    const displayName = qs<HTMLInputElement>('#input-async-display-name');
    const transport = qs<HTMLSelectElement>('#select-async-transport').value as 'auto' | 'inline' | 'file';
    const submit = qs<HTMLButtonElement>('#btn-add-and-run');
    this.submitting = true;
    submit.disabled = true;
    submit.textContent = '送信中…';
    qs<HTMLElement>('#queue-section').inert = true;
    qs<HTMLInputElement>('#check-live').disabled = true;
    try {
      const job = await submitAsyncBatchJob(
        this.apiKey, displayName.value, structuredClone(this.config), items, [...this.references], transport,
      );
      this.asyncJobs = [job, ...this.asyncJobs.filter(other => other.name !== job.name)];
      this.persistJobs();
      this.queue = this.queue.filter(item => !items.includes(item));
      this.persistQueue();
      this.renderQueue();
      this.updateBadges();
      displayName.value = '';
      this.switchTab('async-batch');
    } catch (error) {
      const message = error instanceof TypeError ? '送信状況不明。再送前に同期してください'
        : error instanceof Error ? error.message : String(error);
      showToast(message, 'error');
    } finally {
      this.submitting = false;
      submit.disabled = false;
      qs<HTMLElement>('#queue-section').inert = false;
      qs<HTMLInputElement>('#check-live').disabled = false;
      this.updateExecutionMode();
    }
  }

  private persistJobs(): void {
    if (!saveAsyncBatchJobs(this.asyncJobs)) showToast('履歴を保存できません。空き容量を確認してください', 'error');
    this.renderAsyncJobs();
    this.updateBadges();
  }

  private scheduleChecks(delay = 30_000): void {
    window.clearTimeout(this.pollTimer);
    if (!this.ready || !this.apiKey || !this.asyncJobs.some(needsCheck)) return;
    this.pollTimer = window.setTimeout(async () => {
      for (const job of this.asyncJobs.filter(needsCheck)) await this.checkJob(job.name);
      this.scheduleChecks();
    }, delay);
  }

  private async checkJob(name: string, manual = false): Promise<void> {
    const job = this.asyncJobs.find(item => item.name === name);
    if (!job || this.checking.has(name) || job.importedToGallery) return;
    if (!this.apiKey) {
      if (manual) qs<HTMLButtonElement>('#btn-open-api-settings').click();
      return;
    }
    this.checking.add(name);
    try {
      const updated = await checkBatch(this.apiKey, job, async records => {
        // Keep images available for download even when local storage is full.
        const ids = new Set(records.map(record => record.id));
        this.gallery = [...records, ...this.gallery.filter(record => !ids.has(record.id))];
        this.renderGallery();
        this.updateBadges();
        await saveBatchResults(records);
      }, manual);
      this.asyncJobs = this.asyncJobs.map(item => item.name === name ? updated : item);
      if (manual && updated.importedToGallery) this.switchTab('gallery');
    } finally {
      this.checking.delete(name);
      this.persistJobs();
    }
  }

  private async handleRefreshAsyncJobs(): Promise<void> {
    if (!this.apiKey) {
      qs<HTMLButtonElement>('#btn-open-api-settings').click();
      return;
    }
    const refresh = qs<HTMLButtonElement>('#btn-refresh-async-jobs');
    refresh.disabled = true;
    try {
      const remote = await listAsyncBatchJobs(this.apiKey);
      this.asyncJobs = mergeBatchList(this.asyncJobs, remote);
      this.persistJobs();
    } catch (err) {
      showToast(err instanceof Error ? err.message : String(err), 'error');
    } finally {
      refresh.disabled = false;
      this.scheduleChecks(0);
    }
  }

  private renderAsyncJobs(): void {
    const list = qs<HTMLElement>('#async-jobs-list');
    list.replaceChildren();
    const labels: Record<string, string> = {
      JOB_STATE_PENDING: '待機中', JOB_STATE_UNSPECIFIED: '待機中',
      JOB_STATE_RUNNING: '処理中', JOB_STATE_SUCCEEDED: '未取得',
      JOB_STATE_CANCELLED: 'キャンセル済み', JOB_STATE_EXPIRED: '期限切れ', JOB_STATE_FAILED: '失敗',
    };
    for (const job of this.asyncJobs) {
      const card = document.createElement('article');
      card.className = 'async-job-card';
      const active = isActive(job);
      const succeeded = job.state === 'JOB_STATE_SUCCEEDED';
      const status = job.importedToGallery ? (job.errorMessage ? '要確認' : '出力済み') : job.manualRetry && job.errorMessage ? '取得失敗'
        : labels[job.state] ?? '状態不明';
      const tone = job.errorMessage ? 'failed' : job.importedToGallery ? 'completed'
        : active || succeeded ? 'running' : job.state === 'JOB_STATE_FAILED' ? 'failed' : 'cancelled';
      const count = job.importedCount != null && job.requestCount && job.importedCount < job.requestCount
        ? `${job.importedCount}/${job.requestCount}` : job.requestCount;
      const canImport = !job.importedToGallery && (succeeded || (active && job.manualRetry));
      card.innerHTML = `
        <div class="async-job-info">
          <div class="queue-item-head">
            <span class="async-job-title">${escapeHtml(job.displayName)}</span>
            <span class="status-pill" data-status="${tone}">${status}</span>
            ${count ? `<span class="async-job-sub">${count}件</span>` : ''}
          </div>
          ${job.errorMessage ? `<span class="queue-error-msg">${escapeHtml(job.errorMessage)}</span>` : ''}
        </div>
        <div class="async-job-actions">
          ${canImport ? `<button type="button" class="btn-primary btn-sm" data-job-action="import">${job.errorMessage ? '再取得' : '取得'}</button>` : ''}
          ${active ? '<button type="button" class="btn-ghost btn-sm" data-job-action="cancel">停止</button>'
            : '<button type="button" class="btn-ghost btn-sm" data-job-action="delete" aria-label="削除">×</button>'}
        </div>
      `;
      card.querySelector('[data-job-action="import"]')?.addEventListener('click', async () => {
        await this.checkJob(job.name, true);
        this.scheduleChecks();
      });
      card.querySelector('[data-job-action="cancel"]')?.addEventListener('click', async () => {
        try {
          await cancelAsyncBatchJob(this.apiKey, job.name);
          await this.checkJob(job.name, true);
          this.scheduleChecks();
        } catch (err) {
          showToast(String(err), 'error');
        }
      });
      card.querySelector('[data-job-action="delete"]')?.addEventListener('click', async () => {
        if (this.checking.has(job.name)) return;
        try {
          if (this.apiKey) await deleteAsyncBatchJob(this.apiKey, job.name);
          this.asyncJobs = this.asyncJobs.filter(item => item.name !== job.name);
          this.persistJobs();
        } catch (err) {
          showToast(String(err), 'error');
        }
      });
      list.appendChild(card);
    }
  }

  private getFilteredGallery(): GalleryRecord[] {
    if (!this.galleryFilter) return this.gallery;
    return this.gallery.filter((g) => {
      const hay = `${g.title} ${g.prompt} ${g.imageSize} ${g.taskMode} ${g.model}`.toLowerCase();
      return hay.includes(this.galleryFilter);
    });
  }

  private renderGallery(): void {
    const grid = qs<HTMLElement>('#gallery-grid');
    const items = this.getFilteredGallery();

    qs<HTMLElement>('.gallery-toolbar').hidden = !this.gallery.length;
    if (items.length === 0) {
      grid.innerHTML = `<div class="empty-whisper">画像なし</div>`;
      return;
    }

    grid.innerHTML = '';
    for (const rec of items) {
      const primary = rec.outputs[0];
      if (!primary) continue;

      const card = document.createElement('article');
      card.className = 'gallery-card';
      const is8K = rec.imageSize === '8K';
      const hasAlpha = rec.background === 'transparent' || primary.isSvg;

      card.innerHTML = `
        <button type="button" class="gallery-media-btn${hasAlpha ? ' has-alpha' : ''}" aria-label="${escapeHtml(rec.title)}">
          <img src="${primary.dataUrl}" alt="${escapeHtml(rec.title)}" loading="lazy" decoding="async" />
          <div class="gallery-overlay-badges">
            <span class="gal-badge${is8K ? ' gal-badge-8k' : ''}">${escapeHtml(rec.imageSize)}</span>
          </div>
        </button>
        <div class="gallery-card-bar">
          <span class="gallery-card-title">${escapeHtml(rec.title)}</span>
          <div class="gallery-card-actions">
            <button type="button" class="btn-ghost btn-sm" data-gal-action="download">保存</button>
            <button type="button" class="btn-ghost btn-sm" data-gal-action="delete" aria-label="削除">×</button>
          </div>
        </div>
      `;

      card.querySelector('.gallery-media-btn')?.addEventListener('click', () => {
        this.inspector.open(rec);
      });

      card.querySelector('[data-gal-action="download"]')?.addEventListener('click', () => {
        const ext = mimeToExtension(primary.mimeType);
        downloadDataUrl(primary.dataUrl, `${sanitizeFilename(rec.title)}-${rec.imageSize}.${ext}`);
      });

      card.querySelector('[data-gal-action="delete"]')?.addEventListener('click', async () => {
        this.gallery = this.gallery.filter((g) => g.id !== rec.id);
        await deleteGalleryRecord(rec.id);
        this.renderGallery();
        this.updateBadges();
      });

      grid.appendChild(card);
    }
  }
}

new NanoBanana3StudioApp();
