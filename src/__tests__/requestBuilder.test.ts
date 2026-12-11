import { describe, expect, it } from 'vitest';
import {
  buildAsyncBatchEntry,
  buildBatchJsonlString,
  buildInteractionPayload,
  generateStudioCodeSnippets,
  validateBatchItem,
} from '../api/requestBuilder';
import { DEFAULT_STUDIO_CONFIG } from '../constants';
import type { BatchQueueItem, ReferenceAsset, StudioConfig } from '../types';

function makeRef(overrides: Partial<ReferenceAsset> = {}): ReferenceAsset {
  return {
    id: 'ref_1',
    name: 'sample.png',
    mimeType: 'image/png',
    dataBase64: 'iVBORw0KGgo=',
    width: 2048,
    height: 1152,
    sizeBytes: 1024,
    role: 'reference',
    resolution: 'default',
    dataUrl: 'data:image/png;base64,iVBORw0KGgo=',
    ...overrides,
  };
}

function makeItem(overrides: Partial<BatchQueueItem> = {}): BatchQueueItem {
  return {
    id: 'job_1',
    index: 1,
    title: 'Shot 01',
    prompt: 'A minimalist cedar pavilion by a misty lake at golden hour',
    referenceIds: [],
    useGlobalReferences: true,
    overrides: {},
    status: 'queued',
    attempts: 0,
    ...overrides,
  };
}

describe('Nano Banana 3 Interactions v1beta Request Builder', () => {
  it('builds 8K v1beta request and strictly omits max_output_tokens', () => {
    const config: StudioConfig = {
      ...structuredClone(DEFAULT_STUDIO_CONFIG),
      model: 'gemini-nano-banana-3',
      imageSize: '8K',
      aspectRatio: '16:9',
      mimeType: 'image/png',
      thinkingLevel: 'high',
    };

    const built = buildInteractionPayload(config, makeItem(), [], 0);
    expect(built.apiVersion).toBe('v1beta');
    expect(built.payload.model).toBe('gemini-nano-banana-3');
    expect(built.payload.response_format).toEqual({
      type: 'image',
      image_size: '8K',
      aspect_ratio: '16:9',
      mime_type: 'image/png',
    });
    const genCfg = built.payload.generation_config as Record<string, unknown>;
    expect(genCfg.thinking_level).toBe('high');
    expect(genCfg.max_output_tokens).toBeUndefined();
  });

  it('enforces image/png when transparent background is selected to prevent 400 errors', () => {
    const config: StudioConfig = {
      ...structuredClone(DEFAULT_STUDIO_CONFIG),
      taskMode: 'transparent',
      background: 'transparent',
      mimeType: 'image/jpeg',
    };
    const built = buildInteractionPayload(config, makeItem(), [], 0);
    const rf = built.payload.response_format as Record<string, unknown>;
    expect(built.apiVersion).toBe('v1beta');
    expect(rf.background).toBe('transparent');
    expect(rf.mime_type).toBe('image/png');
  });

  it('builds direct upscale request as image-only without text prompt, aspect_ratio, or tools', () => {
    const config: StudioConfig = {
      ...structuredClone(DEFAULT_STUDIO_CONFIG),
      taskMode: 'upscale',
      imageSize: '8K',
      aspectRatio: '16:9',
      enableWebSearch: true,
    };
    const ref = makeRef({ width: 2560, height: 1440 });
    const built = buildInteractionPayload(config, makeItem({ prompt: 'Should be omitted' }), [ref], 0);

    expect(built.apiVersion).toBe('v1beta');
    expect(built.payload.tools).toBeUndefined();
    expect(built.payload.response_modalities).toEqual(['image']);
    const rf = built.payload.response_format as Record<string, unknown>;
    expect(rf.aspect_ratio).toBeUndefined();
    expect(rf.image_size).toBe('8K');
    const genCfg = built.payload.generation_config as Record<string, unknown>;
    expect((genCfg.image_config as Record<string, unknown>).task).toBe('upscale');
    const inputs = built.payload.input as Array<Record<string, unknown>>;
    expect(inputs).toHaveLength(1);
    expect(inputs[0].type).toBe('image');
  });

  it('enforces single-turn, no tools, and medium+ thinking on svg_layering', () => {
    const config: StudioConfig = {
      ...structuredClone(DEFAULT_STUDIO_CONFIG),
      taskMode: 'svg_layering',
      thinkingLevel: 'minimal',
      enableWebSearch: true,
    };
    const item = makeItem({ overrides: { previousInteractionId: 'prev_123' } });
    const built = buildInteractionPayload(config, item, [], 0);

    expect(built.payload.previous_interaction_id).toBeUndefined();
    expect(built.payload.tools).toBeUndefined();
    const genCfg = built.payload.generation_config as Record<string, unknown>;
    expect(genCfg.thinking_level).toBe('medium');
    expect((genCfg.image_config as Record<string, unknown>).task).toBe('svg_layering');
  });

  it('tags base_image and mask with image_metadata annotations in hard_mask mode', () => {
    const config: StudioConfig = {
      ...structuredClone(DEFAULT_STUDIO_CONFIG),
      taskMode: 'hard_mask',
    };
    const ref = makeRef({ id: 'base_1' });
    const item = makeItem({
      mask: {
        baseAssetId: 'base_1',
        maskBase64: 'MASK_PNG_B64',
        maskDataUrl: 'data:image/png;base64,MASK_PNG_B64',
        width: 2048,
        height: 1152,
      },
    });

    const built = buildInteractionPayload(config, item, [ref], 0);
    const inputs = built.payload.input as Array<Record<string, unknown>>;
    expect(inputs[0].annotations).toEqual([{ type: 'image_metadata', reference_type: 'base_image' }]);
    expect(inputs[1].annotations).toEqual([{ type: 'image_metadata', reference_type: 'mask' }]);
    expect(inputs[1].mime_type).toBe('image/png');
    expect(inputs[2].type).toBe('text');
  });

  it('configures layer decomposition with background auto, png, and high thinking', () => {
    const config: StudioConfig = {
      ...structuredClone(DEFAULT_STUDIO_CONFIG),
      taskMode: 'layer_decompose',
      background: 'transparent',
      thinkingLevel: 'minimal',
      layerCount: 5,
    };
    const built = buildInteractionPayload(config, makeItem(), [makeRef()], 0);
    const rf = built.payload.response_format as Record<string, unknown>;
    expect(rf.background).toBeUndefined(); // left auto/unset per NB3 layer decomposition spec
    expect(rf.mime_type).toBe('image/png');
    const genCfg = built.payload.generation_config as Record<string, unknown>;
    expect(genCfg.thinking_level).toBe('high');
  });

  it('supports Google Web + Image Search grounding and auto-incrementing batch seeds', () => {
    const config: StudioConfig = {
      ...structuredClone(DEFAULT_STUDIO_CONFIG),
      enableWebSearch: true,
      enableImageSearch: true,
      seed: 1000,
      autoIncrementSeed: true,
    };
    const built = buildInteractionPayload(config, makeItem(), [], 4);
    expect(built.payload.tools).toEqual([
      { type: 'google_search', search_types: ['web_search', 'image_search'] },
    ]);
    expect((built.payload.generation_config as Record<string, unknown>).seed).toBe(1004);
  });

  it('validates upscale requirements and warns when input is under 2K for 8K target', () => {
    const config: StudioConfig = {
      ...structuredClone(DEFAULT_STUDIO_CONFIG),
      taskMode: 'upscale',
      imageSize: '8K',
    };
    const noImgIssues = validateBatchItem(config, makeItem(), []);
    expect(noImgIssues.some((i) => i.level === 'error')).toBe(true);

    const smallImgIssues = validateBatchItem(config, makeItem(), [makeRef({ width: 512, height: 512 })]);
    expect(smallImgIssues.some((i) => i.level === 'warning')).toBe(true);
  });

  it('builds valid Gemini Async Batch API JSONL entries and SDK code snippets', () => {
    const config: StudioConfig = {
      ...structuredClone(DEFAULT_STUDIO_CONFIG),
      imageSize: '8K',
      aspectRatio: '16:9',
    };
    const items = [makeItem({ id: 'a', prompt: 'Prompt A' }), makeItem({ id: 'b', prompt: 'Prompt B' })];
    const entry = buildAsyncBatchEntry(config, items[0], [makeRef()], 0);
    expect(entry.key).toBe('001-a');
    const genCfg = (entry.request.generationConfig as Record<string, unknown>);
    expect((genCfg.imageConfig as Record<string, unknown>).imageSize).toBe('8K');

    const jsonl = buildBatchJsonlString(config, items, []);
    expect(jsonl.split('\n')).toHaveLength(2);

    const snippets = generateStudioCodeSnippets(config, items, []);
    expect(snippets.typescript).toContain('gemini-nano-banana-3');
    expect(snippets.python).toContain('v1beta');
    expect(snippets.curl).toContain('Api-Revision: 2026-05-20');
  });
});
