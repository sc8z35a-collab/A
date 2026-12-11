import { describe, expect, it, vi } from 'vitest';
import { yieldToMain } from '../utils/deviceOpt';

describe('deviceOpt — 120Hz scheduler.yield() & runtime helpers', () => {
  it('uses scheduler.yield() when available on modern Android 17 / Chromium', async () => {
    const yieldSpy = vi.fn().mockResolvedValue(undefined);
    const original = (globalThis as { scheduler?: unknown }).scheduler;
    Object.defineProperty(globalThis, 'scheduler', {
      value: { yield: yieldSpy },
      configurable: true,
      writable: true,
    });
    try {
      await yieldToMain();
      expect(yieldSpy).toHaveBeenCalledTimes(1);
    } finally {
      Object.defineProperty(globalThis, 'scheduler', {
        value: original,
        configurable: true,
        writable: true,
      });
    }
  });

  it('falls back cleanly when scheduler.yield() is unavailable', async () => {
    const original = (globalThis as { scheduler?: unknown }).scheduler;
    Object.defineProperty(globalThis, 'scheduler', {
      value: undefined,
      configurable: true,
      writable: true,
    });
    try {
      await expect(yieldToMain()).resolves.toBeUndefined();
    } finally {
      Object.defineProperty(globalThis, 'scheduler', {
        value: original,
        configurable: true,
        writable: true,
      });
    }
  });
});
