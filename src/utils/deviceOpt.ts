/**
 * Flagship Android 17 / Xiaomi HyperOS 4 / POCO F7 (120Hz P3 AMOLED) runtime optimizations:
 * - Main-thread yielding via scheduler.yield() (keeps 120Hz INP butter-smooth)
 * - Persistent storage protection (navigator.storage.persist) against HyperOS aggressive cache reclamation
 * - Screen Wake Lock during active 8K batch execution
 * - Native Fullscreen API with navigationUI: 'hide' and graceful CSS immersive fallback
 * - VisualViewport keyboard & orientation height sync
 * - Dynamic <meta name="theme-color"> for edge-to-edge Android 17 system bars
 */

interface SchedulerLike {
  yield?: () => Promise<void>;
}

interface WakeLockSentinelLike {
  released: boolean;
  release: () => Promise<void>;
  addEventListener: (type: string, listener: () => void) => void;
}

interface WakeLockLike {
  request: (type: 'screen') => Promise<WakeLockSentinelLike>;
}

/**
 * Yields back to the browser event loop so 120Hz touch input & rendering remain responsive
 * while ingesting multi-megabyte reference images or updating large queues.
 */
export async function yieldToMain(): Promise<void> {
  const sched = (globalThis as { scheduler?: SchedulerLike }).scheduler;
  if (sched && typeof sched.yield === 'function') {
    await sched.yield();
    return;
  }
  await new Promise<void>((resolve) => setTimeout(resolve, 0));
}

/**
 * Requests durable IndexedDB persistence so Android 17 / HyperOS 4 does not evict
 * batch queues, attached reference images, or 8K gallery assets under storage pressure.
 */
export async function requestPersistentStorage(): Promise<boolean> {
  try {
    if (navigator.storage && typeof navigator.storage.persist === 'function') {
      const already =
        typeof navigator.storage.persisted === 'function'
          ? await navigator.storage.persisted()
          : false;
      if (already) return true;
      return await navigator.storage.persist();
    }
  } catch {
    // Ignore restricted contexts
  }
  return false;
}

/**
 * Keeps the screen awake during active 8K batch runs so HyperOS 4 does not suspend
 * foreground network sockets while high-resolution image requests are in flight.
 */
export class ScreenWakeLockController {
  private sentinel: WakeLockSentinelLike | null = null;
  private active = false;

  constructor() {
    document.addEventListener('visibilitychange', () => {
      if (document.visibilityState === 'visible' && this.active && !this.sentinel) {
        void this.acquireInternal();
      }
    });
  }

  async acquire(): Promise<void> {
    this.active = true;
    await this.acquireInternal();
  }

  async release(): Promise<void> {
    this.active = false;
    const current = this.sentinel;
    this.sentinel = null;
    if (current && !current.released) {
      try {
        await current.release();
      } catch {
        // Ignore release errors
      }
    }
  }

  private async acquireInternal(): Promise<void> {
    try {
      const nav = navigator as Navigator & { wakeLock?: WakeLockLike };
      if (!nav.wakeLock || typeof nav.wakeLock.request !== 'function') return;
      const lock = await nav.wakeLock.request('screen');
      this.sentinel = lock;
      lock.addEventListener('release', () => {
        if (this.sentinel === lock) this.sentinel = null;
      });
    } catch {
      // Silently ignore when blocked by low battery or browser policy
    }
  }
}

/**
 * Native Fullscreen toggle (navigationUI: 'hide' for Android 17 / HyperOS 4)
 * with graceful CSS immersive fallback if the browser blocks Fullscreen API.
 */
export class FullscreenController {
  private fallbackActive = false;
  private onChange: (isFullscreen: boolean) => void;

  constructor(onChange: (isFullscreen: boolean) => void) {
    this.onChange = onChange;
    document.addEventListener('fullscreenchange', () => {
      this.syncState();
    });
    document.addEventListener('webkitfullscreenchange', () => {
      this.syncState();
    });
  }

  isFullscreen(): boolean {
    const doc = document as Document & { webkitFullscreenElement?: Element | null };
    return Boolean(document.fullscreenElement || doc.webkitFullscreenElement || this.fallbackActive);
  }

  async toggle(): Promise<boolean> {
    const doc = document as Document & {
      webkitFullscreenElement?: Element | null;
      webkitExitFullscreen?: () => Promise<void> | void;
    };
    const root = document.documentElement as HTMLElement & {
      webkitRequestFullscreen?: () => Promise<void> | void;
    };

    if (document.fullscreenElement || doc.webkitFullscreenElement) {
      try {
        if (document.exitFullscreen) {
          await document.exitFullscreen();
        } else if (doc.webkitExitFullscreen) {
          await doc.webkitExitFullscreen();
        }
      } catch {
        // Fall through
      }
      this.fallbackActive = false;
      this.syncState();
      return false;
    }

    if (this.fallbackActive) {
      this.fallbackActive = false;
      this.syncState();
      return false;
    }

    try {
      if (typeof root.requestFullscreen === 'function') {
        await root.requestFullscreen({ navigationUI: 'hide' });
        if (document.fullscreenElement || doc.webkitFullscreenElement) {
          this.syncState();
          return true;
        }
      } else if (typeof root.webkitRequestFullscreen === 'function') {
        await root.webkitRequestFullscreen();
        if (document.fullscreenElement || doc.webkitFullscreenElement) {
          this.syncState();
          return true;
        }
      }
    } catch {
      // Fall back to CSS immersive mode when browser/WebView blocks native Fullscreen API
    }

    this.fallbackActive = true;
    this.syncState();
    return true;
  }

  private syncState(): void {
    const active = this.isFullscreen();
    document.documentElement.classList.toggle('is-fullscreen', active);
    this.onChange(active);
  }
}

/**
 * Syncs VisualViewport height and virtual-keyboard inset to CSS custom properties
 * (--vvh and --kb-inset) with rAF throttling for smooth 120Hz orientation & IME transitions.
 */
export function initVisualViewportSync(): void {
  const vv = window.visualViewport;
  if (!vv) return;

  let rafId = 0;
  const apply = () => {
    rafId = 0;
    const height = Math.round(vv.height);
    const kbInset = Math.max(0, Math.round(window.innerHeight - vv.height - vv.offsetTop));
    const rootStyle = document.documentElement.style;
    rootStyle.setProperty('--vvh', `${height}px`);
    rootStyle.setProperty('--kb-inset', `${kbInset}px`);
    document.documentElement.classList.toggle('is-kb-open', kbInset > 100);
  };

  const schedule = () => {
    if (!rafId) rafId = requestAnimationFrame(apply);
  };

  apply();
  vv.addEventListener('resize', schedule, { passive: true });
  vv.addEventListener('scroll', schedule, { passive: true });
  window.addEventListener('orientationchange', schedule, { passive: true });
}

/**
 * Updates <meta name="theme-color"> so Android 17 / HyperOS 4 edge-to-edge status
 * and navigation bars blend seamlessly with Dark OLED or Light studio themes.
 */
export function updateThemeColorMeta(effectiveTheme: 'dark' | 'light'): void {
  const color = effectiveTheme === 'dark' ? '#050608' : '#f4f1ea';
  let meta = document.querySelector<HTMLMetaElement>('meta[name="theme-color"]');
  if (!meta) {
    meta = document.createElement('meta');
    meta.name = 'theme-color';
    document.head.appendChild(meta);
  }
  meta.content = color;
}
