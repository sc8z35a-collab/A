import { beforeEach, describe, expect, it } from 'vitest';
import type { BatchQueueItem } from '../types';
import {
  loadBatchQueue,
  loadSavedApiKey,
  loadWorkspaceDraft,
  normalizeRestoredQueue,
  saveApiKey,
  saveBatchQueue,
  saveWorkspaceDraft,
} from '../utils/storage';

function createMockStorage(): Storage {
  const map = new Map<string, string>();
  return {
    get length() {
      return map.size;
    },
    clear() {
      map.clear();
    },
    getItem(key: string) {
      return map.has(key) ? (map.get(key) ?? null) : null;
    },
    key(index: number) {
      return Array.from(map.keys())[index] ?? null;
    },
    removeItem(key: string) {
      map.delete(key);
    },
    setItem(key: string, value: string) {
      map.set(key, String(value));
    },
  };
}

describe('storage persistence across tab close', () => {
  beforeEach(() => {
    Object.defineProperty(globalThis, 'localStorage', {
      value: createMockStorage(),
      configurable: true,
      writable: true,
    });
    Object.defineProperty(globalThis, 'sessionStorage', {
      value: createMockStorage(),
      configurable: true,
      writable: true,
    });
  });

  it('normalizes interrupted running/retrying queue items back to queued on restore', () => {
    const items: BatchQueueItem[] = [
      {
        id: 'job-1',
        index: 1,
        title: '#01',
        prompt: '8K architectural pavilion',
        referenceIds: [],
        useGlobalReferences: true,
        overrides: { imageSize: '8K' },
        status: 'running',
        attempts: 1,
        startedAt: 1700000000000,
      },
      {
        id: 'job-2',
        index: 2,
        title: '#02',
        prompt: 'Transparent brass compass',
        referenceIds: [],
        useGlobalReferences: true,
        overrides: { taskMode: 'transparent' },
        status: 'retrying',
        attempts: 2,
        startedAt: 1700000001000,
      },
      {
        id: 'job-3',
        index: 3,
        title: '#03',
        prompt: 'Completed item',
        referenceIds: [],
        useGlobalReferences: true,
        overrides: {},
        status: 'completed',
        attempts: 1,
      },
    ];

    const restored = normalizeRestoredQueue(items);
    expect(restored[0].status).toBe('queued');
    expect(restored[0].startedAt).toBeUndefined();
    expect(restored[0].overrides.imageSize).toBe('8K');
    expect(restored[1].status).toBe('queued');
    expect(restored[2].status).toBe('completed');
  });

  it('persists and restores batch queue items even without IndexedDB (sync fallback)', async () => {
    const items: BatchQueueItem[] = [
      {
        id: 'job-a',
        index: 0,
        title: '#01',
        prompt: 'Minimalist Tokyo tower at dawn',
        referenceIds: ['ref-1'],
        useGlobalReferences: true,
        overrides: { imageSize: '8K', aspectRatio: '16:9' },
        status: 'queued',
        attempts: 0,
      },
    ];

    await saveBatchQueue(items);
    const loaded = await loadBatchQueue();

    expect(loaded).toHaveLength(1);
    expect(loaded[0].prompt).toBe('Minimalist Tokyo tower at dawn');
    expect(loaded[0].overrides).toEqual({ imageSize: '8K', aspectRatio: '16:9' });
    expect(loaded[0].referenceIds).toEqual(['ref-1']);
  });

  it('persists prompt draft, attachGlobalRefs, and activeTab across reloads', () => {
    saveWorkspaceDraft({
      prompt: 'Ultra-detailed {cedar, stone} interior',
      attachGlobalRefs: false,
      activeTab: 'gallery',
    });

    const loaded = loadWorkspaceDraft();
    expect(loaded).toEqual({
      prompt: 'Ultra-detailed {cedar, stone} interior',
      attachGlobalRefs: false,
      activeTab: 'gallery',
    });
  });

  it('defaults API key persistence to local storage so keys survive tab closure', () => {
    expect(loadSavedApiKey().persistInLocal).toBe(true);
    saveApiKey('AIzaSyTESTKEY1234', true);
    // Simulate new tab (clear sessionStorage, keep localStorage)
    sessionStorage.clear();
    const restored = loadSavedApiKey();
    expect(restored.apiKey).toBe('AIzaSyTESTKEY1234');
    expect(restored.persistInLocal).toBe(true);
  });
});
