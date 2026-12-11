import type {
  AsyncBatchJobRecord,
  BatchQueueItem,
  GalleryRecord,
  GeneratedMediaOutput,
  ReferenceAsset,
  StudioConfig,
} from '../types';
import { generateId, measureImageDimensions } from '../utils/imageUtils';
import { buildAsyncBatchEntry, buildBatchJsonlString } from './requestBuilder';

const BASE_URL = 'https://generativelanguage.googleapis.com';
const INLINE_SAFE_LIMIT_BYTES = 18 * 1024 * 1024; // 18MB threshold below 20MB inline limit

function normalizeBatchRecord(raw: Record<string, unknown>, fallbackModel = ''): AsyncBatchJobRecord {
  const metadata = (raw.metadata as Record<string, unknown> | undefined) ?? raw;
  const dest = (raw.dest ?? metadata.output ?? (raw.response as Record<string, unknown> | undefined)) as
    | Record<string, unknown>
    | undefined;
  const errorObj = raw.error as Record<string, unknown> | undefined;

  const state = String(
    metadata.state ?? raw.state ?? (raw.done ? 'JOB_STATE_SUCCEEDED' : 'JOB_STATE_PENDING'),
  );

  const destFileName =
    typeof dest?.responsesFile === 'string'
      ? dest.responsesFile
      : typeof dest?.fileName === 'string'
        ? dest.fileName
        : typeof dest?.file_name === 'string'
          ? dest.file_name
          : undefined;

  const hasInlinedResponses = Boolean(
    dest?.inlinedResponses ||
      dest?.inlined_responses ||
      (raw.response as Record<string, unknown> | undefined)?.inlinedResponses,
  );

  const batchStats = metadata.batchStats as Record<string, unknown> | undefined;
  const requestCount =
    typeof batchStats?.requestCount === 'string' || typeof batchStats?.requestCount === 'number'
      ? Number(batchStats.requestCount)
      : undefined;

  return {
    name: String(raw.name ?? ''),
    displayName: String(metadata.displayName ?? metadata.display_name ?? raw.name ?? 'Batch Job'),
    model: String(metadata.model ?? fallbackModel).replace(/^models\//, ''),
    state,
    createTime: typeof metadata.createTime === 'string' ? metadata.createTime : undefined,
    updateTime: typeof metadata.updateTime === 'string' ? metadata.updateTime : undefined,
    endTime: typeof metadata.endTime === 'string' ? metadata.endTime : undefined,
    requestCount,
    destFileName,
    hasInlinedResponses,
    errorMessage: errorObj ? String(errorObj.message ?? JSON.stringify(errorObj)) : undefined,
  };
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
  if (!key) throw new Error('Gemini Studio APIキーを入力してください。');
  if (items.length === 0) throw new Error('バッチキューに最低1件のアイテムが必要です。');

  const safeDisplayName = displayName.trim() || `nb3-batch-${new Date().toISOString().slice(0, 16)}`;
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
    throw new Error(`Async Batch API送信エラー: ${msg}`);
  }

  const record = normalizeBatchRecord(data, modelId);
  record.requestCount = record.requestCount ?? items.length;
  return record;
}

export async function listAsyncBatchJobs(apiKey: string): Promise<AsyncBatchJobRecord[]> {
  const key = apiKey.trim();
  if (!key) throw new Error('APIキーが必要です。');

  const res = await fetch(`${BASE_URL}/v1beta/batches?pageSize=25`, {
    headers: { 'x-goog-api-key': key },
  });
  const data = (await res.json().catch(() => ({}))) as Record<string, unknown>;
  if (!res.ok) {
    const msg = (data.error as { message?: string } | undefined)?.message || `HTTP ${res.status}`;
    throw new Error(`バッチ一覧の取得に失敗: ${msg}`);
  }

  const operations = (data.operations ?? data.batches ?? []) as Array<Record<string, unknown>>;
  return operations.map((op) => normalizeBatchRecord(op));
}

export async function getAsyncBatchJobRaw(
  apiKey: string,
  jobName: string,
): Promise<{ record: AsyncBatchJobRecord; raw: Record<string, unknown> }> {
  const key = apiKey.trim();
  const cleanName = jobName.replace(/^\//, '');
  const res = await fetch(`${BASE_URL}/v1beta/${cleanName}`, {
    headers: { 'x-goog-api-key': key },
  });
  const data = (await res.json().catch(() => ({}))) as Record<string, unknown>;
  if (!res.ok) {
    const msg = (data.error as { message?: string } | undefined)?.message || `HTTP ${res.status}`;
    throw new Error(`ジョブ状態取得エラー: ${msg}`);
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
    if (typeof part.text === 'string' && part.text.trim()) {
      textChunks.push(part.text.trim());
    }
    const inlineData = (part.inlineData ?? part.inline_data) as Record<string, unknown> | undefined;
    if (inlineData && typeof inlineData.data === 'string' && inlineData.data.length > 0) {
      const mimeType = String(inlineData.mimeType ?? inlineData.mime_type ?? 'image/png');
      const dataUrl = `data:${mimeType};base64,${inlineData.data}`;
      const dims = await measureImageDimensions(dataUrl);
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

  return {
    id: generateId('gal'),
    createdAt: new Date().toISOString(),
    title: `${job.displayName} — ${entryKey}`,
    prompt: textChunks[0] || `Batch API Result (${entryKey})`,
    model: job.model || 'gemini-nano-banana-3',
    taskMode: 'generate',
    imageSize: '4K',
    aspectRatio: 'auto',
    background: 'auto',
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

/**
 * Retrieves completed results from an Async Batch API job (inline responses OR result JSONL file)
 * and decodes them into Studio Gallery records.
 */
export async function importAsyncBatchJobResults(
  apiKey: string,
  jobName: string,
): Promise<{ job: AsyncBatchJobRecord; records: GalleryRecord[]; errors: string[] }> {
  const { record, raw } = await getAsyncBatchJobRaw(apiKey, jobName);
  const records: GalleryRecord[] = [];
  const errors: string[] = [];

  if (record.state !== 'JOB_STATE_SUCCEEDED') {
    throw new Error(`ジョブはまだ完了していません（現在状態: ${record.state}）。`);
  }

  // Case 1: Inlined responses
  const responseContainer = (raw.response ?? raw.dest ?? {}) as Record<string, unknown>;
  const inlinedWrapper = (responseContainer.inlinedResponses ?? responseContainer.inlined_responses) as
    | Record<string, unknown>
    | Array<Record<string, unknown>>
    | undefined;

  const inlinedList: Array<Record<string, unknown>> = Array.isArray(inlinedWrapper)
    ? inlinedWrapper
    : Array.isArray(inlinedWrapper?.inlinedResponses)
      ? (inlinedWrapper.inlinedResponses as Array<Record<string, unknown>>)
      : [];

  if (inlinedList.length > 0) {
    for (let i = 0; i < inlinedList.length; i++) {
      const item = inlinedList[i];
      const key = String((item.metadata as Record<string, unknown> | undefined)?.key ?? `item-${i + 1}`);
      if (item.error) {
        errors.push(`${key}: ${JSON.stringify(item.error)}`);
        continue;
      }
      if (item.response && typeof item.response === 'object') {
        const gal = await decodeGenerateContentCandidateToRecord(
          key,
          item.response as Record<string, unknown>,
          record,
        );
        if (gal) records.push(gal);
      }
    }
    return { job: record, records, errors };
  }

  // Case 2: JSONL output file
  if (record.destFileName) {
    const cleanFile = record.destFileName.replace(/^\//, '');
    const dlRes = await fetch(`${BASE_URL}/download/v1beta/${cleanFile}:download?alt=media`, {
      headers: { 'x-goog-api-key': apiKey.trim() },
    });
    if (!dlRes.ok) {
      throw new Error(`結果JSONLファイルのダウンロードに失敗しました (${dlRes.status})`);
    }
    const text = await dlRes.text();
    const lines = text.split(/\r?\n/).filter((l) => l.trim().length > 0);

    for (let i = 0; i < lines.length; i++) {
      try {
        const parsed = JSON.parse(lines[i]) as Record<string, unknown>;
        const key = String(parsed.key ?? `line-${i + 1}`);
        if (parsed.error) {
          errors.push(`${key}: ${JSON.stringify(parsed.error)}`);
          continue;
        }
        if (parsed.response && typeof parsed.response === 'object') {
          const gal = await decodeGenerateContentCandidateToRecord(
            key,
            parsed.response as Record<string, unknown>,
            record,
          );
          if (gal) records.push(gal);
        }
      } catch (e) {
        errors.push(`Line ${i + 1} parse error: ${String(e)}`);
      }
    }
    return { job: record, records, errors };
  }

  throw new Error('完了ジョブから結果データが見つかりませんでした。');
}
