export type NanoBananaModel =
  | 'gemini-nano-banana-3'
  | 'gemini-nano-banana-2.1'
  | 'gemini-3-pro-image'
  | 'gemini-3.1-flash-lite-image'
  | (string & {});

export type StudioTaskMode =
  | 'generate'
  | 'transparent'
  | 'upscale'
  | 'svg_layering'
  | 'hard_mask'
  | 'layer_decompose'
  | 'dense_perception';

export type DensePerceptionPreset = 'segmentation' | 'depth' | 'normals';

export type ImageSizeOption = '512' | '1K' | '2K' | '4K' | '8K';

export type AspectRatioOption =
  | 'auto'
  | '1:1'
  | '16:9'
  | '9:16'
  | '4:3'
  | '3:4'
  | '3:2'
  | '2:3'
  | '4:5'
  | '5:4'
  | '21:9'
  | '4:1'
  | '1:4'
  | '8:1'
  | '1:8';

export type BackgroundMode = 'auto' | 'opaque' | 'transparent';

export type OutputMimeType = 'image/png' | 'image/jpeg';

export type ThinkingLevelOption = 'minimal' | 'medium' | 'high';

export type ThinkingSummariesOption = 'auto' | 'none';

export type ServiceTierOption = 'standard' | 'flex' | 'priority';

export type PersonGenerationOption = 'default' | 'allow_all' | 'allow_adult' | 'allow_none';

export type ProminentPeopleOption = 'default' | 'allow' | 'block';

export type ReferenceRole = 'reference' | 'character' | 'object' | 'style' | 'base_image' | 'mask';

export type MediaResolutionOption = 'default' | 'low' | 'medium' | 'high';

export type SafetyThresholdOption =
  | 'default'
  | 'block_low_and_above'
  | 'block_medium_and_above'
  | 'block_only_high'
  | 'block_none'
  | 'off';

export type HarmCategoryKey =
  | 'image_hate'
  | 'image_dangerous_content'
  | 'image_harassment'
  | 'image_sexually_explicit'
  | 'hate_speech'
  | 'dangerous_content'
  | 'harassment'
  | 'sexually_explicit'
  | 'civic_integrity';

export interface ReferenceAsset {
  id: string;
  name: string;
  mimeType: string;
  dataBase64: string;
  width: number;
  height: number;
  sizeBytes: number;
  role: ReferenceRole;
  resolution: MediaResolutionOption;
  /** Optional preview URL or data URL for fast rendering */
  dataUrl: string;
}

export interface MaskData {
  baseAssetId: string;
  maskBase64: string;
  maskDataUrl: string;
  width: number;
  height: number;
}

export interface StudioConfig {
  model: NanoBananaModel;
  apiVersion: 'v1beta' | 'v1';
  taskMode: StudioTaskMode;
  perceptionPreset: DensePerceptionPreset;
  layerCount: number;
  imageSize: ImageSizeOption;
  aspectRatio: AspectRatioOption;
  background: BackgroundMode;
  mimeType: OutputMimeType;
  includeTextModality: boolean;
  thinkingLevel: ThinkingLevelOption;
  thinkingSummaries: ThinkingSummariesOption;
  enableWebSearch: boolean;
  enableImageSearch: boolean;
  serviceTier: ServiceTierOption;
  storeInteractions: boolean;
  personGeneration: PersonGenerationOption;
  prominentPeople: ProminentPeopleOption;
  seed: number | null;
  autoIncrementSeed: boolean;
  temperature: number | null;
  topP: number | null;
  systemInstruction: string;
  videoReferenceUri: string;
  timeoutSeconds: number;
  concurrency: number;
  maxRetries: number;
  alphaCleanupThreshold: number;
  safetySettings: Record<HarmCategoryKey, SafetyThresholdOption>;
  labels: Array<{ key: string; value: string }>;
}

export type BatchItemStatus =
  | 'queued'
  | 'running'
  | 'retrying'
  | 'completed'
  | 'failed'
  | 'cancelled';

export interface BatchItemOverride {
  taskMode?: StudioTaskMode;
  imageSize?: ImageSizeOption;
  aspectRatio?: AspectRatioOption;
  background?: BackgroundMode;
  mimeType?: OutputMimeType;
  seed?: number | null;
  previousInteractionId?: string;
}

export interface GeneratedMediaOutput {
  id: string;
  mimeType: string;
  dataBase64: string;
  dataUrl: string;
  width: number;
  height: number;
  isSvg: boolean;
  svgMarkup?: string;
  layerLabel?: string;
}

export interface SearchCitation {
  title?: string;
  url?: string;
}

export interface BatchItemResult {
  interactionId?: string;
  outputs: GeneratedMediaOutput[];
  textOutput: string;
  thoughtSummary: string;
  searchQueries: string[];
  searchSuggestionsHtml: string[];
  citations: SearchCitation[];
  usage?: {
    inputTokens?: number;
    outputTokens?: number;
    thoughtTokens?: number;
    totalTokens?: number;
  };
  durationMs: number;
  completedAt: string;
  rawRequest: Record<string, unknown>;
  rawResponseSummary?: Record<string, unknown>;
}

export interface BatchQueueItem {
  id: string;
  index: number;
  title: string;
  prompt: string;
  referenceIds: string[];
  useGlobalReferences: boolean;
  mask?: MaskData;
  overrides: BatchItemOverride;
  status: BatchItemStatus;
  attempts: number;
  error?: string;
  startedAt?: number;
  result?: BatchItemResult;
  isDemo?: boolean;
}

export interface GalleryRecord {
  id: string;
  createdAt: string;
  title: string;
  prompt: string;
  model: string;
  taskMode: StudioTaskMode;
  imageSize: ImageSizeOption;
  aspectRatio: AspectRatioOption;
  background: BackgroundMode;
  interactionId?: string;
  outputs: GeneratedMediaOutput[];
  baseReferenceDataUrl?: string;
  textOutput: string;
  thoughtSummary: string;
  searchQueries: string[];
  searchSuggestionsHtml: string[];
  citations: SearchCitation[];
  usage?: BatchItemResult['usage'];
  durationMs: number;
  rawRequest: Record<string, unknown>;
  isDemo?: boolean;
  sourceEngine: 'live-batch' | 'async-batch-api' | 'demo';
}

export type AsyncBatchJobState =
  | 'JOB_STATE_UNSPECIFIED'
  | 'JOB_STATE_PENDING'
  | 'JOB_STATE_RUNNING'
  | 'JOB_STATE_SUCCEEDED'
  | 'JOB_STATE_FAILED'
  | 'JOB_STATE_CANCELLED'
  | 'JOB_STATE_EXPIRED'
  | string;

export interface AsyncBatchJobRecord {
  name: string;
  displayName: string;
  model: string;
  state: AsyncBatchJobState;
  createTime?: string;
  updateTime?: string;
  endTime?: string;
  requestCount?: number;
  destFileName?: string;
  hasInlinedResponses?: boolean;
  errorMessage?: string;
  importedToGallery?: boolean;
  manualRetry?: boolean;
  missingOutputChecks?: number;
  importedCount?: number;
  failedCount?: number;
  settings?: Pick<StudioConfig, 'imageSize' | 'taskMode' | 'aspectRatio' | 'background'>[];
}

export interface ValidationIssue {
  level: 'error' | 'warning' | 'info';
  message: string;
}
