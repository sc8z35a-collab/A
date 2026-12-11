import { PERCEPTION_PRESETS } from '../constants';
import type {
  AspectRatioOption,
  BackgroundMode,
  BatchQueueItem,
  ImageSizeOption,
  OutputMimeType,
  ReferenceAsset,
  StudioConfig,
  StudioTaskMode,
  ThinkingLevelOption,
  ValidationIssue,
} from '../types';
import { sanitizeLabels } from '../utils/promptMatrix';

export interface EffectiveItemConfig {
  model: string;
  apiVersion: 'v1beta' | 'v1';
  taskMode: StudioTaskMode;
  imageSize: ImageSizeOption;
  aspectRatio: AspectRatioOption;
  background: BackgroundMode;
  mimeType: OutputMimeType;
  thinkingLevel: ThinkingLevelOption;
  seed: number | null;
  previousInteractionId?: string;
  resolvedReferences: ReferenceAsset[];
}

export function resolveReferencesForItem(
  item: BatchQueueItem,
  allReferences: ReferenceAsset[],
): ReferenceAsset[] {
  const byId = new Map(allReferences.map((r) => [r.id, r]));
  const picked: ReferenceAsset[] = [];
  const seen = new Set<string>();

  for (const id of item.referenceIds) {
    const asset = byId.get(id);
    if (asset && !seen.has(asset.id)) {
      picked.push(asset);
      seen.add(asset.id);
    }
  }

  if (item.useGlobalReferences) {
    for (const asset of allReferences) {
      if (!seen.has(asset.id)) {
        picked.push(asset);
        seen.add(asset.id);
      }
    }
  }

  return picked.slice(0, 14);
}

export function resolveEffectiveItemConfig(
  config: StudioConfig,
  item: BatchQueueItem,
  allReferences: ReferenceAsset[],
  orderIndex: number,
): EffectiveItemConfig {
  const taskMode = item.overrides.taskMode ?? config.taskMode;
  let imageSize = item.overrides.imageSize ?? config.imageSize;
  let aspectRatio = item.overrides.aspectRatio ?? config.aspectRatio;
  let background = item.overrides.background ?? config.background;
  let mimeType = item.overrides.mimeType ?? config.mimeType;
  let thinkingLevel = config.thinkingLevel;

  // Enforce Nano Banana 3 spec rules per task mode
  if (config.model === 'gemini-nano-banana-3' && imageSize === '512') {
    imageSize = '1K';
  }

  if (taskMode === 'transparent') {
    background = 'transparent';
    mimeType = 'image/png';
  } else if (taskMode === 'layer_decompose') {
    // Official NB3 spec: leave background "auto" so Layer 0 stays opaque and Layers 1..N are transparent RGBA PNGs
    background = 'auto';
    mimeType = 'image/png';
    thinkingLevel = 'high';
  } else if (taskMode === 'dense_perception') {
    mimeType = 'image/png';
  } else if (taskMode === 'svg_layering') {
    // Official NB3 spec: svg_layering requires thinking_level "medium" or "high"
    if (thinkingLevel === 'minimal') {
      thinkingLevel = 'medium';
    }
  } else if (taskMode === 'upscale') {
    aspectRatio = 'auto';
    if (imageSize === '512' || imageSize === '1K') {
      imageSize = '4K';
    }
  }

  // Official NB3 spec: transparent background + image/jpeg returns 400 INVALID_ARGUMENT
  if (background === 'transparent') {
    mimeType = 'image/png';
  }

  const requiresV1Beta =
    config.apiVersion === 'v1beta' ||
    imageSize === '8K' ||
    mimeType === 'image/png' ||
    background !== 'auto' ||
    taskMode === 'transparent' ||
    taskMode === 'upscale' ||
    taskMode === 'svg_layering' ||
    taskMode === 'hard_mask' ||
    taskMode === 'layer_decompose' ||
    taskMode === 'dense_perception' ||
    Boolean(item.mask);

  const seed =
    item.overrides.seed !== undefined
      ? item.overrides.seed
      : config.seed !== null
        ? config.autoIncrementSeed
          ? config.seed + orderIndex
          : config.seed
        : null;

  const previousInteractionId =
    taskMode === 'svg_layering' || taskMode === 'upscale'
      ? undefined
      : item.overrides.previousInteractionId;

  return {
    model: config.model,
    apiVersion: requiresV1Beta ? 'v1beta' : 'v1',
    taskMode,
    imageSize,
    aspectRatio,
    background,
    mimeType,
    thinkingLevel,
    seed,
    previousInteractionId,
    resolvedReferences: resolveReferencesForItem(item, allReferences),
  };
}

export function validateBatchItem(
  config: StudioConfig,
  item: BatchQueueItem,
  allReferences: ReferenceAsset[],
  orderIndex = 0,
): ValidationIssue[] {
  const issues: ValidationIssue[] = [];
  const eff = resolveEffectiveItemConfig(config, item, allReferences, orderIndex);
  const refs = eff.resolvedReferences;

  if (eff.taskMode === 'upscale') {
    if (refs.length === 0) {
      issues.push({
        level: 'error',
        message: 'ダイレクトアップスケールには最低1枚の入力画像が必要です。',
      });
    }
    if (eff.imageSize === '8K') {
      const tooSmall = refs.find((r) => Math.max(r.width, r.height) > 0 && Math.max(r.width, r.height) < 1536);
      if (tooSmall) {
        issues.push({
          level: 'warning',
          message: `8Kアップスケールは2K以上の入力画像が推奨されます（現在: ${tooSmall.name} ${tooSmall.width}×${tooSmall.height}）。`,
        });
      }
    }
  } else if (!item.prompt.trim() && eff.taskMode !== 'dense_perception') {
    issues.push({
      level: 'error',
      message: 'プロンプトが空です。テキストを入力してください。',
    });
  }

  if (eff.taskMode === 'hard_mask') {
    if (!item.mask) {
      issues.push({
        level: 'error',
        message: 'ハードマスク編集には内蔵マスクエディタで作成したマスクが必要です。',
      });
    }
  }

  if (eff.taskMode === 'dense_perception' && refs.length === 0) {
    issues.push({
      level: 'error',
      message: '視覚認識マップ生成には対象となる参考画像の添付が必要です。',
    });
  }

  if (eff.imageSize === '8K' && config.model !== 'gemini-nano-banana-3') {
    issues.push({
      level: 'warning',
      message: `8K解像度は gemini-nano-banana-3 専用です（現在のモデル: ${config.model}）。`,
    });
  }

  if (
    (eff.taskMode === 'upscale' ||
      eff.taskMode === 'svg_layering' ||
      eff.taskMode === 'transparent' ||
      eff.taskMode === 'hard_mask') &&
    config.model !== 'gemini-nano-banana-3'
  ) {
    issues.push({
      level: 'warning',
      message: `この専用機能は Nano Banana 3 (gemini-nano-banana-3) でフルサポートされます。`,
    });
  }

  if (allReferences.length > 14) {
    issues.push({
      level: 'warning',
      message: 'Nano Banana 3の1リクエストあたりの参照画像上限は14枚です。先頭14枚が使用されます。',
    });
  }

  if (eff.imageSize === '8K' && config.timeoutSeconds < 300) {
    issues.push({
      level: 'info',
      message: '8K生成には300秒以上のタイムアウト設定を推奨します。',
    });
  }

  return issues;
}

function buildEffectivePromptText(config: StudioConfig, item: BatchQueueItem, taskMode: StudioTaskMode): string {
  const userPrompt = item.prompt.trim();

  if (taskMode === 'layer_decompose') {
    const count = Math.min(6, Math.max(3, config.layerCount || 4));
    const guidance = `Decompose into ${count} registered full-canvas PNG layers (Layer 0 opaque background, Layers 1-${count - 1} transparent RGBA foreground layers). Do not crop, zoom, or re-center any layer so all layers align pixel-for-pixel.`;
    if (!userPrompt) return guidance;
    if (/layer|レイヤー|full-canvas/i.test(userPrompt)) return userPrompt;
    return `${userPrompt}\n\n${guidance}`;
  }

  if (taskMode === 'dense_perception') {
    const preset = PERCEPTION_PRESETS[config.perceptionPreset] ?? PERCEPTION_PRESETS.segmentation;
    return userPrompt ? `${preset.promptPrefix}\n\nAdditional guidance: ${userPrompt}` : preset.promptPrefix;
  }

  return userPrompt;
}

export interface BuiltInteractionRequest {
  apiVersion: 'v1beta' | 'v1';
  payload: Record<string, unknown>;
  effective: EffectiveItemConfig;
}

/**
 * Builds a 100% spec-compliant Interactions API payload for Nano Banana 3 (v1beta / v1).
 */
export function buildInteractionPayload(
  config: StudioConfig,
  item: BatchQueueItem,
  allReferences: ReferenceAsset[],
  orderIndex = 0,
): BuiltInteractionRequest {
  const eff = resolveEffectiveItemConfig(config, item, allReferences, orderIndex);
  const contentBlocks: Array<Record<string, unknown>> = [];

  // 1. Hard Mask mode: attach base_image + matching-dimension PNG mask with image_metadata annotations
  if (eff.taskMode === 'hard_mask' && item.mask) {
    const baseAsset =
      allReferences.find((r) => r.id === item.mask?.baseAssetId) ?? eff.resolvedReferences[0];

    if (baseAsset) {
      const baseBlock: Record<string, unknown> = {
        type: 'image',
        mime_type: baseAsset.mimeType,
        data: baseAsset.dataBase64,
        annotations: [{ type: 'image_metadata', reference_type: 'base_image' }],
      };
      if (baseAsset.resolution !== 'default') {
        baseBlock.resolution = baseAsset.resolution;
      }
      contentBlocks.push(baseBlock);
    }

    contentBlocks.push({
      type: 'image',
      mime_type: 'image/png',
      data: item.mask.maskBase64,
      annotations: [{ type: 'image_metadata', reference_type: 'mask' }],
    });

    // Attach any additional non-base references (up to 12 more)
    for (const ref of eff.resolvedReferences) {
      if (baseAsset && ref.id === baseAsset.id) continue;
      if (contentBlocks.length >= 14) break;
      const block: Record<string, unknown> = {
        type: 'image',
        mime_type: ref.mimeType,
        data: ref.dataBase64,
      };
      if (ref.resolution !== 'default') block.resolution = ref.resolution;
      contentBlocks.push(block);
    }
  } else {
    // Standard / Transparent / Upscale / SVG / Layer Decompose / Perception image inputs
    for (const ref of eff.resolvedReferences.slice(0, 14)) {
      const block: Record<string, unknown> = {
        type: 'image',
        mime_type: ref.mimeType,
        data: ref.dataBase64,
      };
      if (ref.resolution !== 'default') {
        block.resolution = ref.resolution;
      }
      if (ref.role === 'base_image' || ref.role === 'mask') {
        block.annotations = [{ type: 'image_metadata', reference_type: ref.role }];
      }
      contentBlocks.push(block);
    }
  }

  // Optional video / YouTube reference (for Nano Banana 2.1 / 3.1 Flash Lite)
  if (
    config.videoReferenceUri.trim() &&
    eff.taskMode !== 'upscale' &&
    eff.taskMode !== 'svg_layering'
  ) {
    contentBlocks.push({
      type: 'video',
      uri: config.videoReferenceUri.trim(),
      mime_type: 'video/mp4',
    });
  }

  // Prompt text (strictly omitted for direct upscale per Nano Banana 3 spec!)
  if (eff.taskMode !== 'upscale') {
    const promptText = buildEffectivePromptText(config, item, eff.taskMode);
    if (promptText) {
      contentBlocks.push({
        type: 'text',
        text: promptText,
      });
    }
  }

  // Build response_format
  const imageResponseFormat: Record<string, unknown> = {
    type: 'image',
    image_size: eff.imageSize,
  };

  if (eff.taskMode !== 'upscale' && eff.aspectRatio !== 'auto') {
    imageResponseFormat.aspect_ratio = eff.aspectRatio;
  }

  if (eff.apiVersion === 'v1beta') {
    imageResponseFormat.mime_type = eff.mimeType;
    if (eff.background !== 'auto' || eff.taskMode === 'transparent') {
      imageResponseFormat.background = eff.background;
    }
  } else if (eff.mimeType === 'image/jpeg') {
    imageResponseFormat.mime_type = 'image/jpeg';
  }

  // Build generation_config (NEVER include max_output_tokens on Nano Banana models!)
  const generationConfig: Record<string, unknown> = {};
  if (eff.taskMode !== 'upscale') {
    generationConfig.thinking_level = eff.thinkingLevel;
    generationConfig.thinking_summaries = config.thinkingSummaries;
  }
  if (eff.seed !== null && Number.isFinite(eff.seed)) {
    generationConfig.seed = Math.trunc(eff.seed);
  }
  if (config.temperature !== null && Number.isFinite(config.temperature)) {
    generationConfig.temperature = config.temperature;
  }
  if (config.topP !== null && Number.isFinite(config.topP)) {
    generationConfig.top_p = config.topP;
  }

  const imageConfig: Record<string, unknown> = {};
  if (eff.taskMode === 'upscale') {
    imageConfig.task = 'upscale';
  } else if (eff.taskMode === 'svg_layering') {
    imageConfig.task = 'svg_layering';
  }
  if (config.personGeneration !== 'default') {
    imageConfig.person_generation = config.personGeneration;
  }
  if (config.prominentPeople !== 'default') {
    imageConfig.prominent_people = config.prominentPeople;
  }
  if (Object.keys(imageConfig).length > 0) {
    generationConfig.image_config = imageConfig;
  }

  // Build top-level payload
  const payload: Record<string, unknown> = {
    model: eff.model,
    input:
      contentBlocks.length === 1 && contentBlocks[0].type === 'text'
        ? contentBlocks[0].text
        : contentBlocks,
    response_modalities:
      eff.taskMode === 'upscale' || !config.includeTextModality ? ['image'] : ['text', 'image'],
    response_format: imageResponseFormat,
  };

  if (Object.keys(generationConfig).length > 0) {
    payload.generation_config = generationConfig;
  }

  if (config.systemInstruction.trim() && eff.taskMode !== 'upscale') {
    payload.system_instruction = config.systemInstruction.trim();
  }

  if (eff.previousInteractionId) {
    payload.previous_interaction_id = eff.previousInteractionId;
  }

  // Google Search & Image Search grounding (omitted in upscale / svg_layering per NB3 spec)
  if (eff.taskMode !== 'upscale' && eff.taskMode !== 'svg_layering') {
    const searchTypes: string[] = [];
    if (config.enableWebSearch) searchTypes.push('web_search');
    if (config.enableImageSearch) searchTypes.push('image_search');
    if (searchTypes.length > 0) {
      payload.tools = [
        {
          type: 'google_search',
          search_types: searchTypes,
        },
      ];
    }
  }

  if (config.serviceTier !== 'standard') {
    payload.service_tier = config.serviceTier;
  }

  if (!config.storeInteractions) {
    payload.store = false;
  }

  // Safety settings
  const safetySettings = Object.entries(config.safetySettings)
    .filter(([, threshold]) => threshold !== 'default')
    .map(([type, threshold]) => ({ type, threshold }));
  if (safetySettings.length > 0) {
    payload.safety_settings = safetySettings;
  }

  const sanitizedLabels = sanitizeLabels(config.labels);
  if (sanitizedLabels) {
    payload.labels = sanitizedLabels;
  }

  return {
    apiVersion: eff.apiVersion,
    payload,
    effective: eff,
  };
}

/**
 * Redacts large base64 payloads for clean JSON inspection in the UI.
 */
export function redactPayloadForInspector(payload: Record<string, unknown>): Record<string, unknown> {
  const clone = structuredClone(payload);
  if (Array.isArray(clone.input)) {
    clone.input = clone.input.map((block: Record<string, unknown>) => {
      if (block && typeof block === 'object' && typeof block.data === 'string' && block.data.length > 96) {
        return {
          ...block,
          data: `<base64 ${Math.round((block.data.length * 3) / 4 / 1024)} KB omitted>`,
        };
      }
      return block;
    });
  }
  return clone;
}

const HARM_CATEGORY_TO_GENERATE_CONTENT: Record<string, string> = {
  hate_speech: 'HARM_CATEGORY_HATE_SPEECH',
  dangerous_content: 'HARM_CATEGORY_DANGEROUS_CONTENT',
  harassment: 'HARM_CATEGORY_HARASSMENT',
  sexually_explicit: 'HARM_CATEGORY_SEXUALLY_EXPLICIT',
  civic_integrity: 'HARM_CATEGORY_CIVIC_INTEGRITY',
  image_hate: 'HARM_CATEGORY_IMAGE_HATE',
  image_dangerous_content: 'HARM_CATEGORY_IMAGE_DANGEROUS_CONTENT',
  image_harassment: 'HARM_CATEGORY_IMAGE_HARASSMENT',
  image_sexually_explicit: 'HARM_CATEGORY_IMAGE_SEXUALLY_EXPLICIT',
};

const THRESHOLD_TO_GENERATE_CONTENT: Record<string, string> = {
  block_low_and_above: 'BLOCK_LOW_AND_ABOVE',
  block_medium_and_above: 'BLOCK_MEDIUM_AND_ABOVE',
  block_only_high: 'BLOCK_ONLY_HIGH',
  block_none: 'BLOCK_NONE',
  off: 'OFF',
};

/**
 * Builds a single JSONL / inline request entry for the official Gemini Async Batch API
 * (`POST /v1beta/models/{model}:batchGenerateContent`).
 */
export function buildAsyncBatchEntry(
  config: StudioConfig,
  item: BatchQueueItem,
  allReferences: ReferenceAsset[],
  orderIndex: number,
): { key: string; request: Record<string, unknown> } {
  const eff = resolveEffectiveItemConfig(config, item, allReferences, orderIndex);
  const parts: Array<Record<string, unknown>> = [];

  // Attach reference images (and base + mask for hard_mask)
  if (eff.taskMode === 'hard_mask' && item.mask) {
    const baseAsset =
      allReferences.find((r) => r.id === item.mask?.baseAssetId) ?? eff.resolvedReferences[0];
    if (baseAsset) {
      parts.push({
        inlineData: { mimeType: baseAsset.mimeType, data: baseAsset.dataBase64 },
      });
    }
    parts.push({
      inlineData: { mimeType: 'image/png', data: item.mask.maskBase64 },
    });
  } else {
    for (const ref of eff.resolvedReferences.slice(0, 14)) {
      parts.push({
        inlineData: { mimeType: ref.mimeType, data: ref.dataBase64 },
      });
    }
  }

  if (eff.taskMode !== 'upscale') {
    const promptText = buildEffectivePromptText(config, item, eff.taskMode);
    if (promptText) {
      parts.push({ text: promptText });
    }
  }

  const imageConfig: Record<string, unknown> = {
    imageSize: eff.imageSize,
  };
  if (eff.taskMode !== 'upscale' && eff.aspectRatio !== 'auto') {
    imageConfig.aspectRatio = eff.aspectRatio;
  }
  if (eff.background !== 'auto') {
    imageConfig.background = eff.background.toUpperCase();
  }
  if (eff.taskMode === 'upscale') {
    imageConfig.task = 'UPSCALE';
  } else if (eff.taskMode === 'svg_layering') {
    imageConfig.task = 'SVG_LAYERING';
  }
  if (config.personGeneration !== 'default') {
    imageConfig.personGeneration = config.personGeneration.toUpperCase();
  }
  if (config.prominentPeople !== 'default') {
    imageConfig.prominentPeople = config.prominentPeople.toUpperCase();
  }

  const generationConfig: Record<string, unknown> = {
    responseModalities:
      eff.taskMode === 'upscale' || !config.includeTextModality ? ['IMAGE'] : ['TEXT', 'IMAGE'],
    imageConfig,
  };

  if (eff.taskMode !== 'upscale') {
    generationConfig.thinkingConfig = {
      thinkingLevel: eff.thinkingLevel.toUpperCase(),
      includeThoughts: config.thinkingSummaries === 'auto',
    };
  }
  if (eff.seed !== null) {
    generationConfig.seed = Math.trunc(eff.seed);
  }

  const request: Record<string, unknown> = {
    contents: [{ role: 'user', parts }],
    generationConfig,
  };

  if (config.systemInstruction.trim() && eff.taskMode !== 'upscale') {
    request.systemInstruction = { parts: [{ text: config.systemInstruction.trim() }] };
  }

  if (eff.taskMode !== 'upscale' && eff.taskMode !== 'svg_layering') {
    if (config.enableWebSearch || config.enableImageSearch) {
      const searchTypes: Record<string, Record<string, never>> = {};
      if (config.enableWebSearch) searchTypes.webSearch = {};
      if (config.enableImageSearch) searchTypes.imageSearch = {};
      request.tools = [{ googleSearch: { searchTypes } }];
    }
  }

  const safetySettings = Object.entries(config.safetySettings)
    .filter(([, threshold]) => threshold !== 'default')
    .map(([category, threshold]) => ({
      category: HARM_CATEGORY_TO_GENERATE_CONTENT[category] ?? category,
      threshold: THRESHOLD_TO_GENERATE_CONTENT[threshold] ?? threshold,
    }));
  if (safetySettings.length > 0) {
    request.safetySettings = safetySettings;
  }

  const key = `${String(orderIndex + 1).padStart(3, '0')}-${item.id}`;
  return { key, request };
}

export function buildBatchJsonlString(
  config: StudioConfig,
  items: BatchQueueItem[],
  allReferences: ReferenceAsset[],
): string {
  return items
    .map((item, idx) => JSON.stringify(buildAsyncBatchEntry(config, item, allReferences, idx)))
    .join('\n');
}

export function generateStudioCodeSnippets(
  config: StudioConfig,
  items: BatchQueueItem[],
  allReferences: ReferenceAsset[],
): { typescript: string; python: string; curl: string; jsonl: string } {
  const sampleItem: BatchQueueItem = items[0] ?? {
    id: 'sample_1',
    index: 0,
    title: 'Sample 8K Shot',
    prompt: 'Architectural editorial photo of a minimalist Japanese pavilion at golden hour',
    referenceIds: [],
    useGlobalReferences: true,
    overrides: {},
    status: 'queued',
    attempts: 0,
  };

  const built = buildInteractionPayload(config, sampleItem, allReferences, 0);
  const cleanPayload = redactPayloadForInspector(built.payload);
  const payloadJson = JSON.stringify(cleanPayload, null, 2);

  const jsonl = items.length > 0
    ? items
        .map((it, idx) => {
          const entry = buildAsyncBatchEntry(config, it, allReferences, idx);
          const safeEntry = structuredClone(entry);
          const contents = (safeEntry.request.contents as Array<{ parts: Array<Record<string, unknown>> }>) ?? [];
          for (const c of contents) {
            for (const p of c.parts) {
              if (p.inlineData && typeof (p.inlineData as Record<string, unknown>).data === 'string') {
                (p.inlineData as Record<string, unknown>).data = '<BASE64_IMAGE_DATA>';
              }
            }
          }
          return JSON.stringify(safeEntry);
        })
        .join('\n')
    : JSON.stringify(buildAsyncBatchEntry(config, sampleItem, [], 0));

  const typescript = `import { writeFileSync } from "node:fs";
import { GoogleGenAI } from "@google/genai";

// Nano Banana 3 (${config.model}) — v1beta Interactions API
const ai = new GoogleGenAI({
  apiKey: process.env.GEMINI_API_KEY,
  httpOptions: { apiVersion: "${built.apiVersion}", timeout: ${Math.max(300, config.timeoutSeconds) * 1000} },
});

const prompts = ${JSON.stringify(
    (items.length > 0 ? items : [sampleItem]).map((i) => i.prompt),
    null,
    2,
  )};

async function runBatch() {
  for (let i = 0; i < prompts.length; i++) {
    const request = ${payloadJson};
    if (typeof request.input === "string") {
      request.input = prompts[i];
    }
    const interaction = await ai.interactions.create(request as never);
    let idx = 0;
    for (const step of interaction.steps ?? []) {
      if (step.type !== "model_output") continue;
      for (const block of step.content ?? []) {
        if (block.type === "image" && block.data) {
          const ext = String(block.mime_type ?? "").includes("svg") ? "svg" : String(block.mime_type ?? "").includes("jpeg") ? "jpg" : "png";
          writeFileSync(\`output-\${i + 1}-\${++idx}.\${ext}\`, Buffer.from(block.data, "base64"));
        }
      }
    }
    console.log(\`Completed #\${i + 1}: \${interaction.id}\`);
  }
}

runBatch().catch(console.error);`;

  const python = `import base64
import os
from google import genai

# Nano Banana 3 (${config.model}) — v1beta Interactions API
client = genai.Client(
    api_key=os.environ["GEMINI_API_KEY"],
    http_options={"api_version": "${built.apiVersion}", "timeout": ${Math.max(300, config.timeoutSeconds) * 1000}},
)

payload = ${payloadJson
    .replace(/\btrue\b/g, 'True')
    .replace(/\bfalse\b/g, 'False')
    .replace(/\bnull\b/g, 'None')}

interaction = client.interactions.create(**payload)
print("Interaction ID:", interaction.id)

for step in interaction.steps:
    if step.type == "model_output":
        for idx, block in enumerate(step.content):
            if block.type == "image" and block.data:
                ext = "svg" if "svg" in (block.mime_type or "") else ("jpg" if "jpeg" in (block.mime_type or "") else "png")
                with open(f"nb3_output_{idx}.{ext}", "wb") as f:
                    f.write(base64.b64decode(block.data))`;

  const curl = `curl -sS -X POST \\
  "https://generativelanguage.googleapis.com/${built.apiVersion}/interactions" \\
  -H "x-goog-api-key: $GEMINI_API_KEY" \\
  -H "Content-Type: application/json" \\
  -H "Api-Revision: 2026-05-20" \\
  -d '${JSON.stringify(cleanPayload, null, 2)}'`;

  return { typescript, python, curl, jsonl };
}
