import type { AsyncBatchJobRecord, GalleryRecord } from '../types';
import {
  BatchReadError,
  MissingBatchOutputError,
  getAsyncBatchJobRaw,
  importAsyncBatchJobResults,
  mergeBatchJob,
  needsCheck,
} from './asyncBatchApi';

export async function checkBatch(
  apiKey: string,
  local: AsyncBatchJobRecord,
  save: (records: GalleryRecord[]) => Promise<void>,
  manual = false,
): Promise<AsyncBatchJobRecord> {
  if (local.importedToGallery || (!manual && !needsCheck(local))) return local;
  let job: AsyncBatchJobRecord = { ...local, manualRetry: false, errorMessage: undefined };
  try {
    const { record, raw } = await getAsyncBatchJobRaw(apiKey, local.name);
    job = mergeBatchJob(job, record);
    if (job.state !== 'JOB_STATE_SUCCEEDED') return job;

    const { records, errors } = await importAsyncBatchJobResults(apiKey, job, raw);
    if (!records.length) {
      return { ...job, errorMessage: errors[0] ?? '画像なし', manualRetry: true };
    }
    try {
      await save(records);
    } catch {
      return { ...job, errorMessage: '保存失敗。空き容量を確認してください', manualRetry: true };
    }
    return { ...job, importedToGallery: true, importedCount: records.length, errorMessage: errors[0] };
  } catch (error) {
    if (error instanceof MissingBatchOutputError) {
      const checks = (job.missingOutputChecks ?? 0) + 1;
      return { ...job, missingOutputChecks: checks, manualRetry: checks >= 3, errorMessage: error.message };
    }
    const retry = error instanceof BatchReadError ? error.retryable
      : error instanceof TypeError || (error instanceof Error && error.name === 'TimeoutError');
    return {
      ...job,
      manualRetry: !retry,
      errorMessage: error instanceof Error ? error.message : '取得失敗',
    };
  }
}
