import { GoogleGenAI } from '@google/genai';
import type {
  BatchItemResult,
  BatchQueueItem,
  GeneratedMediaOutput,
  ReferenceAsset,
  SearchCitation,
  StudioConfig,
} from '../types';
import {
  applyAlphaThresholdCleanup,
  decodeBase64Utf8,
  generateId,
  measureImageDimensions,
} from '../utils/imageUtils';
import { buildInteractionPayload, redactPayloadForInspector } from './requestBuilder';

export interface ApiKeyCheckResult {
  ok: boolean;
  message: string;
  hasNanoBanana3: boolean;
  availableImageModels: string[];
}

/**
 * Verifies a Google AI Studio API key non-destructively via the Models endpoint.
 */
export async function verifyGeminiApiKey(apiKey: string): Promise<ApiKeyCheckResult> {
  const trimmed = apiKey.trim();
  if (!trimmed) {
    return {
      ok: false,
      message: 'APIキーを入力してください。',
      hasNanoBanana3: false,
      availableImageModels: [],
    };
  }

  try {
    const res = await fetch(
      'https://generativelanguage.googleapis.com/v1beta/models?pageSize=100',
      {
        method: 'GET',
        headers: {
          'x-goog-api-key': trimmed,
        },
      },
    );

    if (!res.ok) {
      const errBody = await res.json().catch(() => ({}));
      const detail =
        (errBody as { error?: { message?: string } })?.error?.message || `HTTP ${res.status}`;
      return {
        ok: false,
        message: `認証エラー: ${detail}`,
        hasNanoBanana3: false,
        availableImageModels: [],
      };
    }

    const data = (await res.json()) as { models?: Array<{ name?: string }> };
    const names = (data.models ?? [])
      .map((m) => String(m.name ?? '').replace(/^models\//, ''))
      .filter(Boolean);

    const imageModels = names.filter((n) => /nano-banana|image/i.test(n));
    const hasNanoBanana3 = names.some((n) => n === 'gemini-nano-banana-3');

    return {
      ok: true,
      message: hasNanoBanana3
        ? 'APIキー接続確認OK — Nano Banana 3 (gemini-nano-banana-3) 利用可能'
        : `APIキー接続確認OK（${names.length}モデル検出 — 8K/NB3実行にはPaid Tierキーが必要です）`,
      hasNanoBanana3,
      availableImageModels: imageModels,
    };
  } catch (err) {
    return {
      ok: false,
      message: `ネットワークエラー: ${err instanceof Error ? err.message : String(err)}`,
      hasNanoBanana3: false,
      availableImageModels: [],
    };
  }
}

export class GeminiRequestError extends Error {
  status?: number;
  retryable: boolean;

  constructor(message: string, status?: number, retryable = false) {
    super(message);
    this.name = 'GeminiRequestError';
    this.status = status;
    this.retryable = retryable;
  }
}

function classifyError(err: unknown): GeminiRequestError {
  if (err instanceof GeminiRequestError) return err;
  const anyErr = err as { status?: number; code?: number; message?: string };
  const status = typeof anyErr?.status === 'number' ? anyErr.status : typeof anyErr?.code === 'number' ? anyErr.code : undefined;
  const message = anyErr?.message || (err instanceof Error ? err.message : String(err));
  const retryable =
    status === 429 ||
    status === 500 ||
    status === 502 ||
    status === 503 ||
    status === 504 ||
    /rate limit|quota|resource_exhausted|overloaded|timeout|network|fetch/i.test(message);
  return new GeminiRequestError(message, status, retryable);
}

/**
 * Parses an Interactions API response object into rich media outputs, thoughts, search grounding citations, and usage stats.
 */
export async function parseInteractionResponse(
  interaction: Record<string, unknown>,
  rawRequest: Record<string, unknown>,
  durationMs: number,
  alphaCleanupThreshold: number,
  isTransparentMode: boolean,
  isLayerMode: boolean,
): Promise<BatchItemResult> {
  const outputs: GeneratedMediaOutput[] = [];
  const textChunks: string[] = [];
  const thoughtChunks: string[] = [];
  const searchQueries: string[] = [];
  const searchSuggestionsHtml: string[] = [];
  const citations: SearchCitation[] = [];

  const steps = Array.isArray(interaction.steps) ? (interaction.steps as Array<Record<string, unknown>>) : [];

  for (const step of steps) {
    const stepType = String(step.type ?? '');

    if (stepType === 'thought') {
      if (typeof step.summary === 'string' && step.summary.trim()) {
        thoughtChunks.push(step.summary.trim());
      } else if (Array.isArray(step.summary)) {
        for (const s of step.summary as Array<Record<string, unknown>>) {
          if (typeof s?.text === 'string' && s.text.trim()) {
            thoughtChunks.push(s.text.trim());
          }
        }
      }
      continue;
    }

    if (stepType === 'google_search_call') {
      const args = step.arguments as Record<string, unknown> | undefined;
      if (args && Array.isArray(args.queries)) {
        for (const q of args.queries) {
          if (typeof q === 'string') searchQueries.push(q);
        }
      }
      continue;
    }

    if (stepType === 'google_search_result') {
      if (typeof step.search_suggestions === 'string' && step.search_suggestions.trim()) {
        searchSuggestionsHtml.push(step.search_suggestions);
      }
      if (Array.isArray(step.result)) {
        for (const r of step.result as Array<Record<string, unknown>>) {
          if (typeof r?.url === 'string') {
            citations.push({
              title: typeof r.title === 'string' ? r.title : r.url,
              url: r.url,
            });
          }
        }
      }
      continue;
    }

    if (stepType === 'model_output' && Array.isArray(step.content)) {
      for (const block of step.content as Array<Record<string, unknown>>) {
        const blockType = String(block.type ?? '');
        if (blockType === 'text' && typeof block.text === 'string') {
          textChunks.push(block.text);
          if (Array.isArray(block.annotations)) {
            for (const ann of block.annotations as Array<Record<string, unknown>>) {
              if (ann.type === 'url_citation' && typeof ann.url === 'string') {
                citations.push({
                  title: typeof ann.title === 'string' ? ann.title : ann.url,
                  url: ann.url,
                });
              }
            }
          }
        } else if (blockType === 'image' && typeof block.data === 'string' && block.data.length > 0) {
          const mimeType = String(block.mime_type || 'image/png');
          const isSvg = mimeType.includes('svg');
          let dataBase64 = block.data;
          let dataUrl = `data:${mimeType};base64,${dataBase64}`;
          let svgMarkup: string | undefined;

          if (isSvg) {
            try {
              svgMarkup = decodeBase64Utf8(dataBase64);
            } catch {
              svgMarkup = undefined;
            }
          } else if (isTransparentMode && mimeType.includes('png') && alphaCleanupThreshold > 0) {
            try {
              const cleaned = await applyAlphaThresholdCleanup(dataUrl, alphaCleanupThreshold);
              dataUrl = cleaned.dataUrl;
              dataBase64 = cleaned.dataBase64;
            } catch {
              // Keep original output if canvas unavailable
            }
          }

          const dims = isSvg ? { width: 0, height: 0 } : await measureImageDimensions(dataUrl);
          const layerIdx = outputs.length;
          const layerLabel = isSvg
            ? 'Layered SVG (Vector)'
            : isLayerMode
              ? layerIdx === 0
                ? 'Layer 0 — Base / Background'
                : `Layer ${layerIdx} — Foreground RGBA`
              : undefined;

          outputs.push({
            id: generateId('out'),
            mimeType,
            dataBase64,
            dataUrl,
            width: dims.width,
            height: dims.height,
            isSvg,
            svgMarkup,
            layerLabel,
          });
        }
      }
    }
  }

  // Fallback for SDK convenience property output_image if steps didn't yield images
  if (outputs.length === 0 && interaction.output_image && typeof interaction.output_image === 'object') {
    const oi = interaction.output_image as Record<string, unknown>;
    if (typeof oi.data === 'string' && oi.data.length > 0) {
      const mimeType = String(oi.mime_type || 'image/png');
      const dataUrl = `data:${mimeType};base64,${oi.data}`;
      const dims = await measureImageDimensions(dataUrl);
      outputs.push({
        id: generateId('out'),
        mimeType,
        dataBase64: oi.data,
        dataUrl,
        width: dims.width,
        height: dims.height,
        isSvg: mimeType.includes('svg'),
      });
    }
  }

  const rawUsage = interaction.usage as Record<string, unknown> | undefined;
  const usage = rawUsage
    ? {
        inputTokens: typeof rawUsage.total_input_tokens === 'number' ? rawUsage.total_input_tokens : undefined,
        outputTokens: typeof rawUsage.total_output_tokens === 'number' ? rawUsage.total_output_tokens : undefined,
        thoughtTokens:
          typeof rawUsage.total_thought_tokens === 'number' ? rawUsage.total_thought_tokens : undefined,
        totalTokens: typeof rawUsage.total_tokens === 'number' ? rawUsage.total_tokens : undefined,
      }
    : undefined;

  return {
    interactionId: typeof interaction.id === 'string' ? interaction.id : undefined,
    outputs,
    textOutput: textChunks.join('\n').trim(),
    thoughtSummary: thoughtChunks.join('\n\n').trim(),
    searchQueries: Array.from(new Set(searchQueries)),
    searchSuggestionsHtml,
    citations,
    usage,
    durationMs,
    completedAt: new Date().toISOString(),
    rawRequest: redactPayloadForInspector(rawRequest),
    rawResponseSummary: {
      id: interaction.id,
      status: interaction.status,
      model: interaction.model,
      outputCount: outputs.length,
      usage,
    },
  };
}

/**
 * Executes a single Nano Banana 3 batch item via the official @google/genai Interactions API.
 */
export async function executeInteractionItem(
  apiKey: string,
  config: StudioConfig,
  item: BatchQueueItem,
  allReferences: ReferenceAsset[],
  orderIndex: number,
  signal?: AbortSignal,
): Promise<BatchItemResult> {
  const trimmedKey = apiKey.trim();
  if (!trimmedKey) {
    throw new GeminiRequestError('Gemini Studio APIキーが設定されていません。', 401, false);
  }

  const built = buildInteractionPayload(config, item, allReferences, orderIndex);
  const timeoutMs = Math.max(60, config.timeoutSeconds) * 1000;
  const started = performance.now();

  const ai = new GoogleGenAI({
    apiKey: trimmedKey,
    httpOptions: {
      apiVersion: built.apiVersion,
      timeout: timeoutMs,
    },
  });

  if (signal?.aborted) {
    throw new GeminiRequestError('ユーザーによりキャンセルされました。', undefined, false);
  }

  try {
    const createPromise = ai.interactions.create(built.payload as never, {
      signal,
      timeoutMs,
    } as never);

    const interaction = (await createPromise) as unknown as Record<string, unknown>;
    const durationMs = Math.round(performance.now() - started);

    const parsed = await parseInteractionResponse(
      interaction,
      built.payload,
      durationMs,
      config.alphaCleanupThreshold,
      built.effective.taskMode === 'transparent',
      built.effective.taskMode === 'layer_decompose',
    );

    if (parsed.outputs.length === 0 && !parsed.textOutput) {
      throw new GeminiRequestError(
        'モデルから画像が返却されませんでした（安全性フィルタまたはプロンプト内容をご確認ください）。',
        undefined,
        false,
      );
    }

    return parsed;
  } catch (err) {
    if (signal?.aborted) {
      throw new GeminiRequestError('ユーザーによりキャンセルされました。', undefined, false);
    }
    throw classifyError(err);
  }
}
