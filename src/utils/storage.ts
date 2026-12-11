import type { AsyncBatchJobRecord, GalleryRecord, StudioConfig } from '../types';
import { DEFAULT_STUDIO_CONFIG } from '../constants';

const DB_NAME = 'nb3_batch_studio_v1';
const DB_VERSION = 1;
const STORE_GALLERY = 'gallery';

const KEY_API_LOCAL = 'nb3_studio_api_key';
const KEY_API_SESSION = 'nb3_studio_api_key_session';
const KEY_PERSIST_PREF = 'nb3_studio_persist_key';
const KEY_CONFIG = 'nb3_studio_config_v1';
const KEY_THEME = 'nb3_studio_theme';
const KEY_ASYNC_JOBS = 'nb3_studio_async_jobs_v1';

export type ThemePreference = 'system' | 'dark' | 'light';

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
    };
    req.onsuccess = () => resolve(req.result);
    req.onerror = () => reject(req.error ?? new Error('Failed to open IndexedDB'));
  });
}

export async function saveGalleryRecord(record: GalleryRecord): Promise<void> {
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
    const persistInLocal = localStorage.getItem(KEY_PERSIST_PREF) === 'true';
    const localKey = localStorage.getItem(KEY_API_LOCAL) || '';
    const sessionKey = sessionStorage.getItem(KEY_API_SESSION) || '';
    return {
      apiKey: localKey || sessionKey,
      persistInLocal,
    };
  } catch {
    return { apiKey: '', persistInLocal: false };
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
