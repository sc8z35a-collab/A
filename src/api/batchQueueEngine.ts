import type {
  BatchQueueItem,
  ReferenceAsset,
  StudioConfig,
} from '../types';
import { executeInteractionItem, GeminiRequestError } from './geminiClient';

export interface BatchRunCallbacks {
  onItemUpdate: (item: BatchQueueItem) => void;
  onProgress: (stats: BatchRunStats) => void;
  onComplete: (stats: BatchRunStats) => void;
}

export interface BatchRunStats {
  total: number;
  completed: number;
  failed: number;
  running: number;
  queued: number;
  cancelled: number;
  elapsedMs: number;
  isRunning: boolean;
  isPaused: boolean;
}

function sleep(ms: number, signal?: AbortSignal): Promise<void> {
  return new Promise((resolve, reject) => {
    if (signal?.aborted) {
      reject(new DOMException('Aborted', 'AbortError'));
      return;
    }
    const timer = setTimeout(resolve, ms);
    signal?.addEventListener(
      'abort',
      () => {
        clearTimeout(timer);
        reject(new DOMException('Aborted', 'AbortError'));
      },
      { once: true },
    );
  });
}

export class LiveBatchQueueEngine {
  private abortController: AbortController | null = null;
  private paused = false;
  private running = false;
  private pauseResolvers: Array<() => void> = [];

  get isRunning(): boolean {
    return this.running;
  }

  get isPaused(): boolean {
    return this.paused;
  }

  pause(): void {
    if (!this.running) return;
    this.paused = true;
  }

  resume(): void {
    if (!this.running) return;
    this.paused = false;
    const resolvers = this.pauseResolvers.splice(0);
    resolvers.forEach((r) => r());
  }

  cancel(): void {
    this.paused = false;
    const resolvers = this.pauseResolvers.splice(0);
    resolvers.forEach((r) => r());
    this.abortController?.abort();
  }

  private async waitIfPaused(signal: AbortSignal): Promise<void> {
    while (this.paused && !signal.aborted) {
      await new Promise<void>((resolve) => {
        this.pauseResolvers.push(resolve);
      });
    }
  }

  async run(
    apiKey: string,
    config: StudioConfig,
    items: BatchQueueItem[],
    allReferences: ReferenceAsset[],
    callbacks: BatchRunCallbacks,
    customExecutor?: (
      item: BatchQueueItem,
      orderIndex: number,
      signal: AbortSignal,
    ) => Promise<BatchQueueItem['result']>,
  ): Promise<BatchRunStats> {
    if (this.running) {
      throw new Error('バッチ処理はすでに実行中です。');
    }

    this.running = true;
    this.paused = false;
    this.abortController = new AbortController();
    const signal = this.abortController.signal;
    const startTime = performance.now();

    const targets = items.filter((item) => item.status !== 'completed');
    const concurrency = Math.max(1, Math.min(8, config.concurrency || 3));
    const maxRetries = Math.max(0, Math.min(5, config.maxRetries ?? 2));

    const computeStats = (): BatchRunStats => {
      let completed = 0;
      let failed = 0;
      let running = 0;
      let queued = 0;
      let cancelled = 0;
      for (const it of items) {
        if (it.status === 'completed') completed++;
        else if (it.status === 'failed') failed++;
        else if (it.status === 'running' || it.status === 'retrying') running++;
        else if (it.status === 'cancelled') cancelled++;
        else queued++;
      }
      return {
        total: items.length,
        completed,
        failed,
        running,
        queued,
        cancelled,
        elapsedMs: Math.round(performance.now() - startTime),
        isRunning: this.running,
        isPaused: this.paused,
      };
    };

    let cursor = 0;

    const worker = async () => {
      while (!signal.aborted) {
        await this.waitIfPaused(signal);
        if (signal.aborted) break;

        const nextIdx = cursor++;
        if (nextIdx >= targets.length) break;

        const item = targets[nextIdx];
        const orderIndex = items.indexOf(item);
        item.status = 'running';
        item.error = undefined;
        item.startedAt = Date.now();
        callbacks.onItemUpdate(item);
        callbacks.onProgress(computeStats());

        let attempt = 0;
        let succeeded = false;

        while (attempt <= maxRetries && !signal.aborted) {
          attempt++;
          item.attempts = attempt;
          try {
            const result = customExecutor
              ? await customExecutor(item, orderIndex, signal)
              : await executeInteractionItem(apiKey, config, item, allReferences, orderIndex, signal);

            if (signal.aborted) {
              item.status = 'cancelled';
              item.error = 'キャンセルされました';
              break;
            }

            item.result = result;
            item.status = 'completed';
            item.error = undefined;
            succeeded = true;
            break;
          } catch (err) {
            if (signal.aborted) {
              item.status = 'cancelled';
              item.error = 'キャンセルされました';
              break;
            }

            const retryable = err instanceof GeminiRequestError ? err.retryable : false;
            if (retryable && attempt <= maxRetries) {
              item.status = 'retrying';
              item.error = `再試行中 (${attempt}/${maxRetries}): ${err instanceof Error ? err.message : String(err)}`;
              callbacks.onItemUpdate(item);
              callbacks.onProgress(computeStats());
              const backoffMs = Math.min(18000, 1800 * Math.pow(2, attempt - 1)) + Math.random() * 600;
              try {
                await sleep(backoffMs, signal);
              } catch {
                item.status = 'cancelled';
                item.error = 'キャンセルされました';
                break;
              }
              item.status = 'running';
              callbacks.onItemUpdate(item);
            } else {
              item.status = 'failed';
              item.error = err instanceof Error ? err.message : String(err);
              break;
            }
          }
        }

        if (!succeeded && item.status === 'running') {
          item.status = signal.aborted ? 'cancelled' : 'failed';
        }

        callbacks.onItemUpdate(item);
        callbacks.onProgress(computeStats());
      }
    };

    try {
      const workers = Array.from({ length: Math.min(concurrency, Math.max(1, targets.length)) }, () => worker());
      await Promise.all(workers);

      if (signal.aborted) {
        for (const it of targets) {
          if (it.status === 'queued' || it.status === 'running' || it.status === 'retrying') {
            it.status = 'cancelled';
            it.error = 'バッチ停止によりキャンセル';
            callbacks.onItemUpdate(it);
          }
        }
      }
    } finally {
      this.running = false;
      this.paused = false;
      this.abortController = null;
    }

    const finalStats = computeStats();
    callbacks.onComplete(finalStats);
    return finalStats;
  }
}
