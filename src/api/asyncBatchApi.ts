import type {
  AsyncBatchJobRecord,
  BatchQueueItem,
  GalleryRecord,
  GeneratedMediaOutput,
  ReferenceAsset,
  StudioConfig,
} from '../types';
import { generateId, measureImageDimensions } from '../utils/imageUtils';
import { buildAsyncBatchEntry, buildBatchJsonlString, resolveEffectiveItemConfig } from './requestBuilder';

const BASE_URL = 'https://generativelanguage.googleapis.com';
const INLINE_SAFE_LIMIT_BYTES = 18 * 1024 * 1024; // 18MB threshold below 20MB inline limit

type JsonObject = Record<string, unknown>;

function object(value: unknown): JsonObject {
  return value && typeof value === 'object' && !Array.isArray(value) ? value as JsonObject : {};
}

export function batchState(state: string): string {
  return state.replace(/^BATCH_STATE_/, 'JOB_STATE_');
}

export function isActive(job: AsyncBatchJobRecord): boolean {
  return ['JOB_STATE_PENDING', 'JOB_STATE_RUNNING', 'JOB_STATE_UNSPECIFIED'].includes(batchState(job.state));
}

export function needsCheck(job: AsyncBatchJobRecord): boolean {
  return !!job.name && !job.importedToGallery && !job.manualRetry &&
    (isActive(job) || batchState(job.state) === 'JOB_STATE_SUCCEEDED');
}

function batchOutput(raw: JsonObject) {
  const outputs = [raw.response, object(raw.response).output, object(raw.metadata).output, raw.output, raw.dest];
  let file: string | undefined;
  let inline: unknown[] = [];
  for (const value of outputs) {
    const out = object(value);
    const name = out.responsesFile ?? out.responses_file ?? out.fileName ?? out.file_name;
    if (!file && typeof name === 'string' && name) file = name;
    const wrapper = out.inlinedResponses ?? out.inlined_responses;
    const list = Array.isArray(wrapper) ? wrapper : object(wrapper).inlinedResponses ?? object(wrapper).inlined_responses;
    if (!inline.length && Array.isArray(list)) inline = list;
  }
  return { file, inline };
}

export function normalizeBatchRecord(raw: JsonObject, fallbackModel = ''): AsyncBatchJobRecord {
  if (typeof raw.name !== 'string' || !raw.name.trim()) throw new Error('ジョブIDなし。再送前に同期してください');
  const meta = object(raw.metadata ?? raw);
  const error = raw.error ?? meta.error;
  const { file, inline } = batchOutput(raw);
  let state = batchState(String(meta.state ?? raw.state ?? 'JOB_STATE_PENDING'));
  if (!['JOB_STATE_CANCELLED', 'JOB_STATE_EXPIRED', 'JOB_STATE_FAILED'].includes(state)) {
    if (error) state = 'JOB_STATE_FAILED';
    else if (raw.done) state = 'JOB_STATE_SUCCEEDED';
  }
  const stats = object(meta.batchStats ?? meta.batch_stats);
  return {
    name: raw.name,
    displayName: String(meta.displayName ?? meta.display_name ?? raw.name),
    model: String(meta.model ?? fallbackModel).replace(/^models\//, ''),
    state,
    createTime: typeof meta.createTime === 'string' ? meta.createTime : undefined,
    updateTime: typeof meta.updateTime === 'string' ? meta.updateTime : undefined,
    endTime: typeof meta.endTime === 'string' ? meta.endTime : undefined,
    requestCount: stats.requestCount != null ? Number(stats.requestCount) : undefined,
    failedCount: stats.failedRequestCount != null ? Number(stats.failedRequestCount) : undefined,
    destFileName: file,
    hasInlinedResponses: inline.length > 0,
    errorMessage: error ? String(object(error).message ?? object(error).status ?? '処理失敗') : undefined,
  };
}

export function mergeBatchJob(local: AsyncBatchJobRecord, remote: AsyncBatchJobRecord): AsyncBatchJobRecord {
  if (local.name !== remote.name) throw new Error('ジョブIDが一致しません');
  if (local.importedToGallery || (local.state === 'JOB_STATE_SUCCEEDED' && isActive(remote))) return local;
  const manualRetry = local.manualRetry && (isActive(remote) || remote.state === 'JOB_STATE_SUCCEEDED');
  return {
    ...local, ...remote, manualRetry,
    displayName: remote.displayName === remote.name ? local.displayName : remote.displayName,
    model: remote.model || local.model,
    requestCount: remote.requestCount ?? local.requestCount,
    failedCount: remote.failedCount ?? local.failedCount,
    destFileName: remote.destFileName ?? local.destFileName,
    createTime: remote.createTime ?? local.createTime,
    errorMessage: remote.errorMessage ?? (manualRetry ? local.errorMessage : undefined),
  };
}

// The latest list page is not a complete inventory. Keep locally submitted jobs and import flags.
export function mergeBatchList(local: AsyncBatchJobRecord[], remote: AsyncBatchJobRecord[]): AsyncBatchJobRecord[] {
  const saved = new Map(local.map(job => [job.name, job]));
  const merged = new Map<string, AsyncBatchJobRecord>();
  for (const job of remote) {
    const old = saved.get(job.name);
    merged.set(job.name, old ? mergeBatchJob(old, job) : { ...job, manualRetry: job.state === 'JOB_STATE_SUCCEEDED' });
  }
  for (const job of local) if (!merged.has(job.name)) merged.set(job.name, job);
  return [...merged.values()];
}

export class MissingBatchOutputError extends Error {}

export class BatchReadError extends Error {
  retryable: boolean;
  constructor(message: string, status: number) {
    super(message);
    this.retryable = status === 408 || status === 429 || status >= 500;
  }
}

/**
 * Uploads a JSONL string via the Gemini Files API resumable upload protocol directly from the browser.
 */
async function uploadJsonlViaFilesApi(
  apiKey: string,
  jsonlContent: string,
  displayName: string,
): Promise<string> {
  const blob = new Blob([jsonlContent], { type: 'application/jsonl' });
  const numBytes = blob.size;

  const startRes = await fetch(`${BASE_URL}/upload/v1beta/files`, {
    method: 'POST',
    headers: {
      'x-goog-api-key': apiKey,
      'X-Goog-Upload-Protocol': 'resumable',
      'X-Goog-Upload-Command': 'start',
      'X-Goog-Upload-Header-Content-Length': String(numBytes),
      'X-Goog-Upload-Header-Content-Type': 'application/jsonl',
      'Content-Type': 'application/json',
    },
    body: JSON.stringify({ file: { display_name: displayName } }),
  });

  if (!startRes.ok) {
    const text = await startRes.text();
    throw new Error(`Files APIアップロード開始エラー (${startRes.status}): ${text}`);
  }

  const uploadUrl = startRes.headers.get('x-goog-upload-url');
  if (!uploadUrl) {
    throw new Error('Files APIからアップロードURLが返却されませんでした。');
  }

  const finalizeRes = await fetch(uploadUrl, {
    method: 'POST',
    headers: {
      'X-Goog-Upload-Offset': '0',
      'X-Goog-Upload-Command': 'upload, finalize',
      'Content-Type': 'application/jsonl',
    },
    body: blob,
  });

  if (!finalizeRes.ok) {
    const text = await finalizeRes.text();
    throw new Error(`Files APIファイル転送エラー (${finalizeRes.status}): ${text}`);
  }

  const uploaded = (await finalizeRes.json()) as { file?: { name?: string } };
  const fileName = uploaded.file?.name;
  if (!fileName) {
    throw new Error('Files APIのレスポンスにfile.nameが含まれていません。');
  }
  return fileName;
}

/**
 * Submits an official Gemini Async Batch API job (`models/{model}:batchGenerateContent`).
 * Supports automatic inline vs JSONL File API selection based on payload size.
 */
export async function submitAsyncBatchJob(
  apiKey: string,
  displayName: string,
  config: StudioConfig,
  items: BatchQueueItem[],
  allReferences: ReferenceAsset[],
  transportMode: 'auto' | 'inline' | 'file' = 'auto',
): Promise<AsyncBatchJobRecord> {
  const key = apiKey.trim();
  if (!key) throw new Error('APIキーを入力してください');
  if (items.length === 0) throw new Error('バッチキューに最低1件のアイテムが必要です。');

  const safeDisplayName = displayName.trim() || new Date().toLocaleString('ja-JP', {
    month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', second: '2-digit',
  });
  const jsonl = buildBatchJsonlString(config, items, allReferences);
  const byteSize = new Blob([jsonl]).size;

  const useFileUpload =
    transportMode === 'file' || (transportMode === 'auto' && byteSize > INLINE_SAFE_LIMIT_BYTES);

  let inputConfig: Record<string, unknown>;

  if (useFileUpload) {
    const uploadedFileName = await uploadJsonlViaFilesApi(key, jsonl, safeDisplayName);
    inputConfig = { file_name: uploadedFileName };
  } else {
    const requests = items.map((item, idx) => {
      const entry = buildAsyncBatchEntry(config, item, allReferences, idx);
      return {
        request: entry.request,
        metadata: { key: entry.key },
      };
    });
    inputConfig = { requests: { requests } };
  }

  const modelId = config.model.replace(/^models\//, '');
  const res = await fetch(`${BASE_URL}/v1beta/models/${encodeURIComponent(modelId)}:batchGenerateContent`, {
    method: 'POST',
    headers: {
      'x-goog-api-key': key,
      'Content-Type': 'application/json',
    },
    body: JSON.stringify({
      batch: {
        display_name: safeDisplayName,
        input_config: inputConfig,
      },
    }),
  });

  const data = (await res.json().catch(() => ({}))) as Record<string, unknown>;
  if (!res.ok) {
    const msg = (data.error as { message?: string } | undefined)?.message || `HTTP ${res.status}`;
    throw new Error(`送信エラー: ${msg}`);
  }

  const record = normalizeBatchRecord(data, modelId);
  record.requestCount ??= items.length;
  if (record.displayName === record.name) record.displayName = safeDisplayName;
  record.settings = items.map((item, i) => {
    const { imageSize, taskMode, background, aspectRatio } = resolveEffectiveItemConfig(config, item, allReferences, i);
    return { imageSize, taskMode, background, aspectRatio };
  });
  return record;
}

export async function listAsyncBatchJobs(apiKey: string): Promise<AsyncBatchJobRecord[]> {
  const key = apiKey.trim();
  if (!key) throw new Error('APIキーが必要です。');

  const jobs: AsyncBatchJobRecord[] = [];
  const tokens = new Set<string>();
  let token = '';
  do {
    const page = token ? `&pageToken=${encodeURIComponent(token)}` : '';
    const res = await fetch(`${BASE_URL}/v1beta/batches?pageSize=25${page}`, {
      headers: { 'x-goog-api-key': key },
      signal: AbortSignal.timeout(120_000),
    });
    const data = await res.json() as JsonObject;
    if (!res.ok) throw new Error(`同期エラー: ${object(data.error).message ?? res.status}`);
    const operations = (data.operations ?? data.batches ?? []) as JsonObject[];
    for (const op of operations) jobs.push(normalizeBatchRecord(op));
    token = String(data.nextPageToken ?? '');
    if (tokens.has(token)) break;
    tokens.add(token);
  } while (token);
  return jobs;
}

export async function getAsyncBatchJobRaw(
  apiKey: string,
  jobName: string,
): Promise<{ record: AsyncBatchJobRecord; raw: Record<string, unknown> }> {
  const key = apiKey.trim();
  const cleanName = jobName.replace(/^\//, '');
  if (!key) throw new Error('APIキーを入力してください');
  const res = await fetch(`${BASE_URL}/v1beta/${cleanName}`, {
    signal: AbortSignal.timeout(360_000),
    headers: { 'x-goog-api-key': key },
  });
  const data = (await res.json().catch(() => ({}))) as Record<string, unknown>;
  if (!res.ok) {
    const msg = (data.error as { message?: string } | undefined)?.message || `HTTP ${res.status}`;
    throw new BatchReadError(`状態確認エラー: ${msg}`, res.status);
  }
  return { record: normalizeBatchRecord(data), raw: data };
}

export async function cancelAsyncBatchJob(apiKey: string, jobName: string): Promise<void> {
  const cleanName = jobName.replace(/^\//, '');
  const res = await fetch(`${BASE_URL}/v1beta/${cleanName}:cancel`, {
    method: 'POST',
    headers: { 'x-goog-api-key': apiKey.trim() },
  });
  if (!res.ok) {
    const text = await res.text();
    throw new Error(`ジョブキャンセル失敗 (${res.status}): ${text}`);
  }
}

export async function deleteAsyncBatchJob(apiKey: string, jobName: string): Promise<void> {
  const cleanName = jobName.replace(/^\//, '');
  const res = await fetch(`${BASE_URL}/v1beta/${cleanName}`, {
    method: 'DELETE',
    headers: { 'x-goog-api-key': apiKey.trim() },
  });
  if (!res.ok) {
    const text = await res.text();
    throw new Error(`ジョブ削除失敗 (${res.status}): ${text}`);
  }
}

async function decodeGenerateContentCandidateToRecord(
  entryKey: string,
  responseObj: Record<string, unknown>,
  job: AsyncBatchJobRecord,
): Promise<GalleryRecord | null> {
  const candidates = Array.isArray(responseObj.candidates)
    ? (responseObj.candidates as Array<Record<string, unknown>>)
    : [];
  const firstCandidate = candidates[0];
  const content = firstCandidate?.content as Record<string, unknown> | undefined;
  const parts = Array.isArray(content?.parts) ? (content.parts as Array<Record<string, unknown>>) : [];

  const outputs: GeneratedMediaOutput[] = [];
  const textChunks: string[] = [];

  for (const part of parts) {
    if (part.thought === true) continue;
    if (typeof part.text === 'string' && part.text.trim()) {
      textChunks.push(part.text.trim());
    }
    const inlineData = (part.inlineData ?? part.inline_data) as Record<string, unknown> | undefined;
    if (inlineData && typeof inlineData.data === 'string' && inlineData.data.length > 0) {
      const mimeType = String(inlineData.mimeType ?? inlineData.mime_type ?? 'image/png');
      if (!mimeType.startsWith('image/')) continue;
      const dataUrl = `data:${mimeType};base64,${inlineData.data}`;
      const dims = await measureImageDimensions(dataUrl);
      if (!dims.width || !dims.height) continue;
      outputs.push({
        id: generateId('out'),
        mimeType,
        dataBase64: inlineData.data,
        dataUrl,
        width: dims.width,
        height: dims.height,
        isSvg: mimeType.includes('svg'),
      });
    }
  }

  if (outputs.length === 0) return null;

  const settings = job.settings?.[Number(entryKey.split('-')[0]) - 1] ?? job.settings?.[0];
  const pixels = outputs[0].width * outputs[0].height;
  const inferredSize = pixels > 32_000_000 ? '8K' : pixels > 8_000_000 ? '4K' : pixels > 2_000_000 ? '2K' : '1K';
  return {
    id: `batch:${job.name}:${entryKey}`,
    createdAt: new Date().toISOString(),
    title: `${job.displayName} · ${entryKey.replace(/^(\d+)-.*/, '$1')}`,
    prompt: '',
    model: job.model || 'gemini-nano-banana-3',
    taskMode: settings?.taskMode ?? 'generate',
    imageSize: settings?.imageSize ?? inferredSize,
    aspectRatio: settings?.aspectRatio ?? 'auto',
    background: settings?.background ?? 'auto',
    outputs,
    textOutput: textChunks.join('\n'),
    thoughtSummary: '',
    searchQueries: [],
    searchSuggestionsHtml: [],
    citations: [],
    durationMs: 0,
    rawRequest: { batchJob: job.name, key: entryKey },
    sourceEngine: 'async-batch-api',
  };
}

/** Parse large JSONL downloads incrementally, keeping only one line of raw text at a time. */
async function* readLines(response: Response) {
  if (!response.body) return;
  const reader = response.body.pipeThrough(new TextDecoderStream()).getReader();
  let buffer = '';
  try {
    while (true) {
      const { done, value } = await reader.read();
      if (done) break;
      const lines = (buffer + value).split('\n');
      buffer = lines.pop() ?? '';
      for (const line of lines) if (line.trim()) yield line;
    }
    if (buffer.trim()) yield buffer;
  } finally {
    reader.releaseLock();
  }
}

export async function importAsyncBatchJobResults(
  apiKey: string,
  record: AsyncBatchJobRecord,
  raw: JsonObject,
): Promise<{ records: GalleryRecord[]; errors: string[] }> {
  if (record.state !== 'JOB_STATE_SUCCEEDED') throw new Error('未完了');
  const records: GalleryRecord[] = [];
  const errors: string[] = [];
  const readEntry = async (value: unknown, index: number) => {
    const item = object(value);
    const key = String(item.key ?? object(item.metadata).key ?? `item-${index}`);
    const error = object(item.error);
    if (item.error || item.message) {
      errors.push(`${key}: ${error.message ?? error.status ?? item.message ?? '処理失敗'}`);
      return;
    }
    const response = object(item.response ?? item);
    const gallery = await decodeGenerateContentCandidateToRecord(key, response, record);
    if (gallery) {
      records.push(gallery);
    } else {
      const first = Array.isArray(response.candidates) ? object(response.candidates[0]) : {};
      const reason = object(response.promptFeedback).blockReason ?? first.finishMessage ?? first.finishReason;
      errors.push(`${key}: 画像なし${reason ? ` (${reason})` : ''}`);
    }
  };

  const { inline } = batchOutput(raw);
  if (inline.length > 0) {
    for (const [i, item] of inline.entries()) await readEntry(item, i + 1);
  } else if (record.destFileName) {
    const file = record.destFileName.replace(/^\/?(files\/)?/, '');
    const dl = await fetch(`${BASE_URL}/download/v1beta/files/${file}:download?alt=media`, {
      headers: { 'x-goog-api-key': apiKey.trim() },
      signal: AbortSignal.timeout(480_000),
    });
    if (!dl.ok) throw new BatchReadError(`結果取得エラー (${dl.status})`, dl.status);
    let index = 0;
    for await (const line of readLines(dl)) {
      index++;
      try {
        await readEntry(JSON.parse(line), index);
      } catch {
        errors.push(`#${index}: 結果を読み取れません`);
      }
    }
  } else if (!record.failedCount) {
    throw new MissingBatchOutputError('結果が見つかりません');
  }
  const missing = (record.requestCount ?? 0) - records.length - errors.length;
  if (missing > 0 || (record.failedCount ?? 0) > errors.length) {
    errors.push(`${Math.max(missing, record.failedCount ?? 0)}件の結果なし`);
  }
  if (!records.length && !errors.length) errors.push('画像なし');
  return { records, errors };
}
