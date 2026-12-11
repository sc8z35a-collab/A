import type {
  AsyncBatchJobRecord,
  BatchQueueItem,
  GalleryRecord,
  MaskData,
  ReferenceAsset,
  StudioConfig,
} from '../types';
import { DEFAULT_STUDIO_CONFIG } from '../constants';

const DB_NAME = 'nb3_batch_studio_v1';
const DB_VERSION = 2;
const STORE_GALLERY = 'gallery';
const STORE_WORKSPACE = 'workspace';

const WORKSPACE_KEY_QUEUE = 'batch_queue';
const WORKSPACE_KEY_REFS = 'references';
const WORKSPACE_KEY_MASK = 'shared_mask';

const KEY_API_LOCAL = 'nb3_studio_api_key';
const KEY_API_SESSION = 'nb3_studio_api_key_session';
const KEY_PERSIST_PREF = 'nb3_studio_persist_key';
const KEY_CONFIG = 'nb3_studio_config_v1';
const KEY_THEME = 'nb3_studio_theme';
const KEY_ASYNC_JOBS = 'nb3_studio_async_jobs_v1';
const KEY_DRAFT = 'nb3_studio_draft_v1';
const KEY_QUEUE_FALLBACK = 'nb3_studio_queue_fallback_v1';
const KEY_GALLERY_INIT = 'nb3_studio_gallery_init_v1';

export type ThemePreference = 'system' | 'dark' | 'light';
export type StoredActiveTab = 'live-queue' | 'async-batch' | 'gallery';

export interface WorkspaceDraft {
  prompt: string;
  attachGlobalRefs: boolean;
  activeTab: StoredActiveTab;
}

const DEFAULT_DRAFT: WorkspaceDraft = {
  prompt: '',
  attachGlobalRefs: true,
  activeTab: 'live-queue',
};

// Serialize workspace IndexedDB writes so concurrent batch callbacks never overwrite newer snapshots out of order.
let workspaceWriteChain: Promise<void> = Promise.resolve();

function enqueueWorkspaceWrite(task: () => Promise<void>): Promise<void> {
  workspaceWriteChain = workspaceWriteChain.then(task, task).catch(() => {
    // Non-fatal fallback in restricted storage environments
  });
  return workspaceWriteChain;
}

function openDb(): Promise<IDBDatabase> {
  return new Promise((resolve, reject) => {
    if (typeof indexedDB === 'undefined') {
      reject(new Error('IndexedDB is unavailable'));
      return;
    }
    const req = indexedDB.open(DB_NAME, DB_VERSION);
    req.onupgradeneeded = () => {
      const db = req.result;
      if (!db.objectStoreNames.contains(STORE_GALLERY)) {
        const store = db.createObjectStore(STORE_GALLERY, { keyPath: 'id' });
        store.createIndex('createdAt', 'createdAt', { unique: false });
      }
      if (!db.objectStoreNames.contains(STORE_WORKSPACE)) {
        db.createObjectStore(STORE_WORKSPACE);
      }
    };
    req.onsuccess = () => resolve(req.result);
    req.onerror = () => reject(req.error ?? new Error('Failed to open IndexedDB'));
  });
}

async function putWorkspaceValue<T>(key: string, value: T | undefined): Promise<void> {
  const db = await openDb();
  try {
    await new Promise<void>((resolve, reject) => {
      const tx = db.transaction(STORE_WORKSPACE, 'readwrite');
      const store = tx.objectStore(STORE_WORKSPACE);
      if (value === undefined) {
        store.delete(key);
      } else {
        store.put(value, key);
      }
      tx.oncomplete = () => resolve();
      tx.onerror = () => reject(tx.error);
    });
  } finally {
    db.close();
  }
}

async function getWorkspaceValue<T>(key: string): Promise<T | undefined> {
  try {
    const db = await openDb();
    try {
      return await new Promise<T | undefined>((resolve, reject) => {
        const tx = db.transaction(STORE_WORKSPACE, 'readonly');
        const req = tx.objectStore(STORE_WORKSPACE).get(key);
        req.onsuccess = () => resolve(req.result as T | undefined);
        req.onerror = () => reject(req.error);
      });
    } finally {
      db.close();
    }
  } catch {
    return undefined;
  }
}

/**
 * Normalizes restored queue items after a tab close or reload.
 * Any in-flight 'running' or 'retrying' item is cleanly returned to 'queued' so the user can resume without stuck spinners.
 */
export function normalizeRestoredQueue(items: BatchQueueItem[]): BatchQueueItem[] {
  return items.map((item, idx) => {
    const wasInFlight = item.status === 'running' || item.status === 'retrying';
    return {
      ...item,
      index: idx,
      status: wasInFlight ? 'queued' : item.status,
      startedAt: undefined,
    };
  });
}

/**
 * Synchronously mirrors lightweight queue metadata (without bulky base64 media payloads) to localStorage
 * as an instant backup on abrupt tab closure, while IndexedDB stores the full payload including results and masks.
 */
export function saveBatchQueueLightSync(items: BatchQueueItem[]): void {
  try {
    const light = items.map((item) => ({
      id: item.id,
      index: item.index,
      title: item.title,
      prompt: item.prompt,
      referenceIds: item.referenceIds,
      useGlobalReferences: item.useGlobalReferences,
      overrides: item.overrides,
      status: item.status === 'running' || item.status === 'retrying' ? 'queued' : item.status,
      attempts: item.attempts,
      error: item.error,
      isDemo: item.isDemo,
    }));
    localStorage.setItem(KEY_QUEUE_FALLBACK, JSON.stringify(light));
  } catch {
    // Ignore quota errors
  }
}

export function saveBatchQueue(items: BatchQueueItem[]): Promise<void> {
  saveBatchQueueLightSync(items);
  const snapshot = items.map((item) => ({ ...item }));
  return enqueueWorkspaceWrite(() => putWorkspaceValue(WORKSPACE_KEY_QUEUE, snapshot));
}

export async function loadBatchQueue(): Promise<BatchQueueItem[]> {
  const stored = await getWorkspaceValue<BatchQueueItem[]>(WORKSPACE_KEY_QUEUE);
  if (Array.isArray(stored)) {
    return normalizeRestoredQueue(stored);
  }
  try {
    const fallbackRaw = localStorage.getItem(KEY_QUEUE_FALLBACK);
    if (!fallbackRaw) return [];
    const parsed = JSON.parse(fallbackRaw);
    if (Array.isArray(parsed)) {
      return normalizeRestoredQueue(parsed as BatchQueueItem[]);
    }
  } catch {
    // Ignore parse errors
  }
  return [];
}

export function saveReferences(refs: ReferenceAsset[]): Promise<void> {
  const snapshot = refs.map((r) => ({ ...r }));
  return enqueueWorkspaceWrite(() => putWorkspaceValue(WORKSPACE_KEY_REFS, snapshot));
}

export async function loadReferences(): Promise<ReferenceAsset[]> {
  const stored = await getWorkspaceValue<ReferenceAsset[]>(WORKSPACE_KEY_REFS);
  return Array.isArray(stored) ? stored : [];
}

export function saveSharedMask(mask: MaskData | undefined): Promise<void> {
  const snapshot = mask ? { ...mask } : undefined;
  return enqueueWorkspaceWrite(() => putWorkspaceValue(WORKSPACE_KEY_MASK, snapshot));
}

export async function loadSharedMask(): Promise<MaskData | undefined> {
  return getWorkspaceValue<MaskData>(WORKSPACE_KEY_MASK);
}

export function loadWorkspaceDraft(): WorkspaceDraft {
  try {
    const raw = localStorage.getItem(KEY_DRAFT);
    if (!raw) return { ...DEFAULT_DRAFT };
    const parsed = JSON.parse(raw) as Partial<WorkspaceDraft>;
    const activeTab: StoredActiveTab =
      parsed.activeTab === 'live-queue' ||
      parsed.activeTab === 'async-batch' ||
      parsed.activeTab === 'gallery'
        ? parsed.activeTab
        : 'live-queue';
    return {
      prompt: typeof parsed.prompt === 'string' ? parsed.prompt : '',
      attachGlobalRefs:
        typeof parsed.attachGlobalRefs === 'boolean' ? parsed.attachGlobalRefs : true,
      activeTab,
    };
  } catch {
    return { ...DEFAULT_DRAFT };
  }
}

export function saveWorkspaceDraft(draft: WorkspaceDraft): void {
  try {
    localStorage.setItem(KEY_DRAFT, JSON.stringify(draft));
  } catch {
    // Ignore storage errors
  }
}

export function hasInitializedGallery(): boolean {
  try {
    return localStorage.getItem(KEY_GALLERY_INIT) === 'true';
  } catch {
    return false;
  }
}

export function markGalleryInitialized(): void {
  try {
    localStorage.setItem(KEY_GALLERY_INIT, 'true');
  } catch {
    // Ignore storage errors
  }
}

export async function saveGalleryRecord(record: GalleryRecord): Promise<void> {
  markGalleryInitialized();
  try {
    const db = await openDb();
    await new Promise<void>((resolve, reject) => {
      const tx = db.transaction(STORE_GALLERY, 'readwrite');
      tx.objectStore(STORE_GALLERY).put(record);
      tx.oncomplete = () => resolve();
      tx.onerror = () => reject(tx.error);
    });
    db.close();
  } catch {
    // Non-fatal fallback in restricted environments
  }
}

export async function loadGalleryRecords(): Promise<GalleryRecord[]> {
  try {
    const db = await openDb();
    const records = await new Promise<GalleryRecord[]>((resolve, reject) => {
      const tx = db.transaction(STORE_GALLERY, 'readonly');
      const req = tx.objectStore(STORE_GALLERY).getAll();
      req.onsuccess = () => resolve((req.result as GalleryRecord[]) || []);
      req.onerror = () => reject(req.error);
    });
    db.close();
    return records.sort((a, b) => b.createdAt.localeCompare(a.createdAt));
  } catch {
    return [];
  }
}

export async function deleteGalleryRecord(id: string): Promise<void> {
  markGalleryInitialized();
  try {
    const db = await openDb();
    await new Promise<void>((resolve, reject) => {
      const tx = db.transaction(STORE_GALLERY, 'readwrite');
      tx.objectStore(STORE_GALLERY).delete(id);
      tx.oncomplete = () => resolve();
      tx.onerror = () => reject(tx.error);
    });
    db.close();
  } catch {
    // Ignore storage errors
  }
}

export async function clearGalleryRecords(): Promise<void> {
  markGalleryInitialized();
  try {
    const db = await openDb();
    await new Promise<void>((resolve, reject) => {
      const tx = db.transaction(STORE_GALLERY, 'readwrite');
      tx.objectStore(STORE_GALLERY).clear();
      tx.oncomplete = () => resolve();
      tx.onerror = () => reject(tx.error);
    });
    db.close();
  } catch {
    // Ignore storage errors
  }
}

export function loadSavedApiKey(): { apiKey: string; persistInLocal: boolean } {
  try {
    // Persist across tab closes by default unless the user explicitly disables local persistence.
    const persistPref = localStorage.getItem(KEY_PERSIST_PREF);
    const persistInLocal = persistPref !== 'false';
    const localKey = localStorage.getItem(KEY_API_LOCAL) || '';
    const sessionKey = sessionStorage.getItem(KEY_API_SESSION) || '';
    return {
      apiKey: localKey || sessionKey,
      persistInLocal,
    };
  } catch {
    return { apiKey: '', persistInLocal: true };
  }
}

export function saveApiKey(apiKey: string, persistInLocal: boolean): void {
  try {
    const trimmed = apiKey.trim();
    localStorage.setItem(KEY_PERSIST_PREF, persistInLocal ? 'true' : 'false');
    if (!trimmed) {
      localStorage.removeItem(KEY_API_LOCAL);
      sessionStorage.removeItem(KEY_API_SESSION);
      return;
    }
    if (persistInLocal) {
      localStorage.setItem(KEY_API_LOCAL, trimmed);
      sessionStorage.removeItem(KEY_API_SESSION);
    } else {
      sessionStorage.setItem(KEY_API_SESSION, trimmed);
      localStorage.removeItem(KEY_API_LOCAL);
    }
  } catch {
    // Ignore storage quota errors
  }
}

export function loadStudioConfig(): StudioConfig {
  try {
    const raw = localStorage.getItem(KEY_CONFIG);
    if (!raw) return structuredClone(DEFAULT_STUDIO_CONFIG);
    const parsed = JSON.parse(raw) as Partial<StudioConfig>;
    return {
      ...structuredClone(DEFAULT_STUDIO_CONFIG),
      ...parsed,
      safetySettings: {
        ...DEFAULT_STUDIO_CONFIG.safetySettings,
        ...(parsed.safetySettings ?? {}),
      },
      labels: Array.isArray(parsed.labels) ? parsed.labels : [],
    };
  } catch {
    return structuredClone(DEFAULT_STUDIO_CONFIG);
  }
}

export function saveStudioConfig(config: StudioConfig): void {
  try {
    localStorage.setItem(KEY_CONFIG, JSON.stringify(config));
  } catch {
    // Ignore storage errors
  }
}

export function loadThemePreference(): ThemePreference {
  try {
    const val = localStorage.getItem(KEY_THEME);
    if (val === 'dark' || val === 'light' || val === 'system') return val;
  } catch {
    // Ignore
  }
  return 'dark';
}

export function saveThemePreference(theme: ThemePreference): void {
  try {
    localStorage.setItem(KEY_THEME, theme);
  } catch {
    // Ignore
  }
}

export function loadAsyncBatchJobs(): AsyncBatchJobRecord[] {
  try {
    const raw = localStorage.getItem(KEY_ASYNC_JOBS);
    if (!raw) return [];
    const parsed = JSON.parse(raw);
    return Array.isArray(parsed) ? (parsed as AsyncBatchJobRecord[]) : [];
  } catch {
    return [];
  }
}

export function saveAsyncBatchJobs(jobs: AsyncBatchJobRecord[]): void {
  try {
    localStorage.setItem(KEY_ASYNC_JOBS, JSON.stringify(jobs.slice(0, 50)));
  } catch {
    // Ignore
  }
}
