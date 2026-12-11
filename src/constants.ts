import type {
  AspectRatioOption,
  DensePerceptionPreset,
  HarmCategoryKey,
  ImageSizeOption,
  NanoBananaModel,
  StudioConfig,
  StudioTaskMode,
} from './types';

export interface ModelMetadata {
  id: NanoBananaModel;
  name: string;
  badge: string;
  tier: string;
  maxSize: ImageSizeOption;
  supports8K: boolean;
  supportsAlpha: boolean;
  supportsUpscaleTask: boolean;
  supportsSvgLayering: boolean;
  supportsHardMask: boolean;
  supportsVideoRef: boolean;
  supports512: boolean;
  maxReferences: number;
  description: string;
}

export const STUDIO_MODELS: ModelMetadata[] = [
  {
    id: 'gemini-nano-banana-3',
    name: 'Nano Banana 3',
    badge: 'FLAGSHIP 8K',
    tier: 'Paid Tier',
    maxSize: '8K',
    supports8K: true,
    supportsAlpha: true,
    supportsUpscaleTask: true,
    supportsSvgLayering: true,
    supportsHardMask: true,
    supportsVideoRef: false,
    supports512: false,
    maxReferences: 14,
    description:
      '最高精細モデル（1K/2K/4K/8K・透過PNG・レイヤー分解・ハードマスク・ダイレクトアップスケール・レイヤーSVG・高密度視覚認識・最大14枚参照）',
  },
  {
    id: 'gemini-nano-banana-2.1',
    name: 'Nano Banana 2.1',
    badge: 'HIGH EFFICIENCY',
    tier: 'Standard / Paid',
    maxSize: '4K',
    supports8K: false,
    supportsAlpha: false,
    supportsUpscaleTask: false,
    supportsSvgLayering: false,
    supportsHardMask: false,
    supportsVideoRef: true,
    supports512: false,
    maxReferences: 14,
    description:
      '高効率生成・対話編集モデル（最大4K・最大14枚参照・動画/YouTube参照対応・Google画像検索グラウンディング）',
  },
  {
    id: 'gemini-3-pro-image',
    name: 'Nano Banana Pro',
    badge: 'PRO 4K',
    tier: 'Paid Tier',
    maxSize: '4K',
    supports8K: false,
    supportsAlpha: false,
    supportsUpscaleTask: false,
    supportsSvgLayering: false,
    supportsHardMask: false,
    supportsVideoRef: false,
    supports512: false,
    maxReferences: 14,
    description: '高品位プロフェッショナル生成・編集モデル（最大4K・高忠実度5枚/最大14枚参照）',
  },
  {
    id: 'gemini-3.1-flash-lite-image',
    name: 'Nano Banana 2 Lite',
    badge: 'ULTRA FAST',
    tier: 'Standard',
    maxSize: '4K',
    supports8K: false,
    supportsAlpha: false,
    supportsUpscaleTask: false,
    supportsSvgLayering: false,
    supportsHardMask: false,
    supportsVideoRef: true,
    supports512: true,
    maxReferences: 14,
    description: '超高速・低コスト量産向け（512px〜4K・大量プロトタイピングに最適）',
  },
];

export interface TaskModeMeta {
  id: StudioTaskMode;
  label: string;
  shortLabel: string;
  badge: string;
  description: string;
  requiresV1Beta: boolean;
  iconPath: string;
}

export const TASK_MODES: TaskModeMeta[] = [
  {
    id: 'generate',
    label: '通常生成・参照編集',
    shortLabel: '生成 / 編集',
    badge: 'T2I / I2I',
    description: 'テキスト生成・最大14枚の参考画像合成・マルチターン編集・Google検索グラウンディング',
    requiresV1Beta: false,
    iconPath: 'M12 3l2.6 5.4L20 11l-5.4 2.6L12 19l-2.6-5.4L4 11l5.4-2.6L12 3z',
  },
  {
    id: 'transparent',
    label: 'ネイティブ透過PNG',
    shortLabel: '透過PNG',
    badge: 'RGBA',
    description: 'アルファチャンネル付き透過PNG生成（background="transparent" + 自動境界クリーンアップ）',
    requiresV1Beta: true,
    iconPath: 'M4 4h4v4H4V4zm8 0h4v4h-4V4zM8 8h4v4H8V8zm8 0h4v4h-4V8zM4 12h4v4H4v-4zm8 0h4v4h-4v-4zM8 16h4v4H8v-4zm8 0h4v4h-4v-4z',
  },
  {
    id: 'upscale',
    label: 'ダイレクトアップスケール',
    shortLabel: 'アップスケール',
    badge: '2K / 4K / 8K',
    description: '内容を変えず最大8Kへ直接高解像度化（task="upscale"・画像のみ入力・複数枚一括対応）',
    requiresV1Beta: true,
    iconPath: 'M15 3h6v6M9 21H3v-6M21 3l-7 7M3 21l7-7',
  },
  {
    id: 'svg_layering',
    label: 'レイヤーSVG生成',
    shortLabel: 'レイヤーSVG',
    badge: 'VECTOR',
    description: '編集可能な<text>/<g>構造化SVGとPNGプレビューを同時出力（task="svg_layering"）',
    requiresV1Beta: true,
    iconPath: 'M12 2L2 7l10 5 10-5-10-5zM2 17l10 5 10-5M2 12l10 5 10-5',
  },
  {
    id: 'hard_mask',
    label: 'ハードマスク精密編集',
    shortLabel: 'マスク編集',
    badge: 'INPAINT',
    description: '内蔵マスクペインタで白(>127)編集・黒保持の完全ピクセル保護編集（image_metadata）',
    requiresV1Beta: true,
    iconPath: 'M3 5a2 2 0 012-2h14a2 2 0 012 2v14a2 2 0 01-2 2H5a2 2 0 01-2-2V5zm9 3a4 4 0 100 8 4 4 0 000-8z',
  },
  {
    id: 'layer_decompose',
    label: 'マルチレイヤー分解',
    shortLabel: 'レイヤー分解',
    badge: '3–6 LAYERS',
    description: '1枚の画像やシーンを背景＋透過前景の3〜6層フルキャンバスPNGへ一括分解',
    requiresV1Beta: true,
    iconPath: 'M4 6h16M4 12h16M4 18h16',
  },
  {
    id: 'dense_perception',
    label: '高密度視覚認識マップ',
    shortLabel: '視覚認識',
    badge: 'SEG / DEPTH',
    description: 'インスタンスセグメンテーション・距離深度マップ・3D法線マップをロスレスPNG出力',
    requiresV1Beta: true,
    iconPath: 'M2 12s3.5-7 10-7 10 7 10 7-3.5 7-10 7-10-7-10-7zm10-3a3 3 0 100 6 3 3 0 000-6z',
  },
];

export const ASPECT_RATIOS: Array<{ value: AspectRatioOption; label: string; group: 'standard' | 'cinema' | 'pano' }> = [
  { value: 'auto', label: 'Auto (入力基準)', group: 'standard' },
  { value: '1:1', label: '1:1 Square', group: 'standard' },
  { value: '16:9', label: '16:9 Wide', group: 'standard' },
  { value: '9:16', label: '9:16 Vertical', group: 'standard' },
  { value: '3:2', label: '3:2 35mm Film', group: 'standard' },
  { value: '2:3', label: '2:3 Portrait', group: 'standard' },
  { value: '4:3', label: '4:3 Medium', group: 'standard' },
  { value: '3:4', label: '3:4 Editorial', group: 'standard' },
  { value: '4:5', label: '4:5 Print', group: 'cinema' },
  { value: '5:4', label: '5:4 Large Format', group: 'cinema' },
  { value: '21:9', label: '21:9 Anamorphic', group: 'cinema' },
  { value: '4:1', label: '4:1 Banner', group: 'pano' },
  { value: '1:4', label: '1:4 Tall Strip', group: 'pano' },
  { value: '8:1', label: '8:1 Ultra Pano', group: 'pano' },
  { value: '1:8', label: '1:8 Ultra Tall', group: 'pano' },
];

export interface ResolutionSpec {
  width: number;
  height: number;
  estTokens: number;
}

/**
 * Exact 1K / 2K / 4K dimensions from official Gemini Nano Banana docs,
 * plus 8K dimensions aligned with Nano Banana 3 (e.g. 16:9 -> 10880x6120).
 */
export const RESOLUTION_TABLE: Record<
  Exclude<AspectRatioOption, 'auto'>,
  Record<ImageSizeOption, ResolutionSpec>
> = {
  '1:1': {
    '512': { width: 512, height: 512, estTokens: 747 },
    '1K': { width: 1024, height: 1024, estTokens: 1120 },
    '2K': { width: 2048, height: 2048, estTokens: 1680 },
    '4K': { width: 4096, height: 4096, estTokens: 2520 },
    '8K': { width: 8192, height: 8192, estTokens: 4480 },
  },
  '16:9': {
    '512': { width: 688, height: 384, estTokens: 747 },
    '1K': { width: 1376, height: 768, estTokens: 1120 },
    '2K': { width: 2752, height: 1536, estTokens: 1680 },
    '4K': { width: 5504, height: 3072, estTokens: 2520 },
    '8K': { width: 10880, height: 6120, estTokens: 4480 },
  },
  '9:16': {
    '512': { width: 384, height: 688, estTokens: 747 },
    '1K': { width: 768, height: 1376, estTokens: 1120 },
    '2K': { width: 1536, height: 2752, estTokens: 1680 },
    '4K': { width: 3072, height: 5504, estTokens: 2520 },
    '8K': { width: 6120, height: 10880, estTokens: 4480 },
  },
  '3:2': {
    '512': { width: 632, height: 424, estTokens: 747 },
    '1K': { width: 1264, height: 848, estTokens: 1120 },
    '2K': { width: 2528, height: 1696, estTokens: 1680 },
    '4K': { width: 5056, height: 3392, estTokens: 2520 },
    '8K': { width: 10112, height: 6784, estTokens: 4480 },
  },
  '2:3': {
    '512': { width: 424, height: 632, estTokens: 747 },
    '1K': { width: 848, height: 1264, estTokens: 1120 },
    '2K': { width: 1696, height: 2528, estTokens: 1680 },
    '4K': { width: 3392, height: 5056, estTokens: 2520 },
    '8K': { width: 6784, height: 10112, estTokens: 4480 },
  },
  '4:3': {
    '512': { width: 600, height: 448, estTokens: 747 },
    '1K': { width: 1200, height: 896, estTokens: 1120 },
    '2K': { width: 2400, height: 1792, estTokens: 1680 },
    '4K': { width: 4800, height: 3584, estTokens: 2520 },
    '8K': { width: 9600, height: 7168, estTokens: 4480 },
  },
  '3:4': {
    '512': { width: 448, height: 600, estTokens: 747 },
    '1K': { width: 896, height: 1200, estTokens: 1120 },
    '2K': { width: 1792, height: 2400, estTokens: 1680 },
    '4K': { width: 3584, height: 4800, estTokens: 2520 },
    '8K': { width: 7168, height: 9600, estTokens: 4480 },
  },
  '4:5': {
    '512': { width: 464, height: 576, estTokens: 747 },
    '1K': { width: 928, height: 1152, estTokens: 1120 },
    '2K': { width: 1856, height: 2304, estTokens: 1680 },
    '4K': { width: 3712, height: 4608, estTokens: 2520 },
    '8K': { width: 7424, height: 9216, estTokens: 4480 },
  },
  '5:4': {
    '512': { width: 576, height: 464, estTokens: 747 },
    '1K': { width: 1152, height: 928, estTokens: 1120 },
    '2K': { width: 2304, height: 1856, estTokens: 1680 },
    '4K': { width: 4608, height: 3712, estTokens: 2520 },
    '8K': { width: 9216, height: 7424, estTokens: 4480 },
  },
  '21:9': {
    '512': { width: 792, height: 336, estTokens: 747 },
    '1K': { width: 1584, height: 672, estTokens: 1120 },
    '2K': { width: 3168, height: 1344, estTokens: 1680 },
    '4K': { width: 6336, height: 2688, estTokens: 2520 },
    '8K': { width: 12672, height: 5376, estTokens: 4480 },
  },
  '4:1': {
    '512': { width: 1024, height: 256, estTokens: 747 },
    '1K': { width: 2048, height: 512, estTokens: 1120 },
    '2K': { width: 4096, height: 1024, estTokens: 1680 },
    '4K': { width: 8192, height: 2048, estTokens: 2520 },
    '8K': { width: 16384, height: 4096, estTokens: 4480 },
  },
  '1:4': {
    '512': { width: 256, height: 1024, estTokens: 747 },
    '1K': { width: 512, height: 2048, estTokens: 1120 },
    '2K': { width: 1024, height: 4096, estTokens: 1680 },
    '4K': { width: 2048, height: 8192, estTokens: 2520 },
    '8K': { width: 4096, height: 16384, estTokens: 4480 },
  },
  '8:1': {
    '512': { width: 1536, height: 192, estTokens: 747 },
    '1K': { width: 3072, height: 384, estTokens: 1120 },
    '2K': { width: 6144, height: 768, estTokens: 1680 },
    '4K': { width: 12288, height: 1536, estTokens: 2520 },
    '8K': { width: 24576, height: 3072, estTokens: 4480 },
  },
  '1:8': {
    '512': { width: 192, height: 1536, estTokens: 747 },
    '1K': { width: 384, height: 3072, estTokens: 1120 },
    '2K': { width: 768, height: 6144, estTokens: 1680 },
    '4K': { width: 1536, height: 12288, estTokens: 2520 },
    '8K': { width: 3072, height: 24576, estTokens: 4480 },
  },
};

export function getResolutionSpec(aspectRatio: AspectRatioOption, imageSize: ImageSizeOption): ResolutionSpec {
  const ratio = aspectRatio === 'auto' ? '16:9' : aspectRatio;
  return RESOLUTION_TABLE[ratio][imageSize];
}

export const PERCEPTION_PRESETS: Record<
  DensePerceptionPreset,
  { label: string; promptPrefix: string; description: string }
> = {
  segmentation: {
    label: '高密度インスタンスセグメンテーション',
    description: '各オブジェクトを固有のフラットな識別カラーで精密ピクセル分割',
    promptPrefix:
      'Generate a pixel-aligned dense instance segmentation map of the reference image. Assign a distinct, uniform, high-contrast flat RGB color to every individual object instance with crisp pixel boundaries and pure black background. Do not alter camera framing, perspective, or crop.',
  },
  depth: {
    label: '単眼メトリック深度マップ (Depth)',
    description: 'カメラからの相対距離を滑らかな深度カラーグラデーションで可視化',
    promptPrefix:
      'Generate a pixel-aligned steerable monocular metric depth map of the reference image using a smooth perceptual depth colormap (bright warm near, deep dark far). Preserve exact geometric edges, silhouettes, and framing without cropping or re-centering.',
  },
  normals: {
    label: '3Dサーフェス法線マップ (Surface Normals)',
    description: 'XYZ法線ベクトルを標準RGB空間へ厳密エンコード',
    promptPrefix:
      'Generate a pixel-aligned 3D surface normal map of the reference image encoded in standard tangent-space RGB (R=X, G=Y, B=Z facing camera). Maintain exact pixel alignment with fine micro-surface geometry and zero cropping.',
  },
};

export const HARM_CATEGORIES: Array<{ key: HarmCategoryKey; label: string; group: 'image' | 'text' }> = [
  { key: 'image_hate', label: 'Image: Hate', group: 'image' },
  { key: 'image_dangerous_content', label: 'Image: Dangerous', group: 'image' },
  { key: 'image_harassment', label: 'Image: Harassment', group: 'image' },
  { key: 'image_sexually_explicit', label: 'Image: Sexually Explicit', group: 'image' },
  { key: 'hate_speech', label: 'Text: Hate Speech', group: 'text' },
  { key: 'dangerous_content', label: 'Text: Dangerous', group: 'text' },
  { key: 'harassment', label: 'Text: Harassment', group: 'text' },
  { key: 'sexually_explicit', label: 'Text: Sexually Explicit', group: 'text' },
  { key: 'civic_integrity', label: 'Text: Civic Integrity', group: 'text' },
];

export const PROMPT_TEMPLATES: Array<{
  title: string;
  mode: StudioTaskMode;
  size: ImageSizeOption;
  ratio: AspectRatioOption;
  prompt: string;
}> = [
  {
    title: '8K 建築エディトリアル (Matrix)',
    mode: 'generate',
    size: '8K',
    ratio: '16:9',
    prompt:
      'Ultra-detailed 8K architectural photograph of a minimalist {charred cedar, travertine stone, brushed concrete} pavilion overlooking a {misty alpine lake, tranquil bamboo canyon} at {golden hour, blue twilight}, Hasselblad medium-format optics, razor-sharp micro-textures',
  },
  {
    title: '透過PNG プロダクトアイコン量産',
    mode: 'transparent',
    size: '2K',
    ratio: '1:1',
    prompt:
      'Studio macro render of an ornate {brass astrolabe, amber crystal vial, titanium mechanical watch movement}, crisp isolated edges, zero drop shadow, clean specular highlights',
  },
  {
    title: 'レイヤーSVG ポスター (編集可能)',
    mode: 'svg_layering',
    size: '2K',
    ratio: '3:4',
    prompt:
      'Minimalist Swiss-Japanese exhibition poster titled "OPTICS TOKYO 2026" featuring geometric {cinema aperture blades, architectural grid}, crisp vector typography, bold amber and charcoal palette',
  },
  {
    title: 'マルチレイヤー分解 (4層フルキャンバス)',
    mode: 'layer_decompose',
    size: '4K',
    ratio: '16:9',
    prompt:
      'Decompose the attached reference scene into 4 registered full-canvas layers: Layer 0 opaque distant sky and mountains, Layer 1 mid-ground lake and pavilion, Layer 2 foreground pine branches, Layer 3 atmospheric mist and warm lantern glow. Do not crop or re-center.',
  },
];

export const DEFAULT_STUDIO_CONFIG: StudioConfig = {
  model: 'gemini-nano-banana-3',
  apiVersion: 'v1beta',
  taskMode: 'generate',
  perceptionPreset: 'segmentation',
  layerCount: 4,
  imageSize: '8K',
  aspectRatio: '16:9',
  background: 'auto',
  mimeType: 'image/png',
  includeTextModality: true,
  thinkingLevel: 'medium',
  thinkingSummaries: 'auto',
  enableWebSearch: false,
  enableImageSearch: false,
  serviceTier: 'standard',
  storeInteractions: true,
  personGeneration: 'default',
  prominentPeople: 'default',
  seed: null,
  autoIncrementSeed: false,
  temperature: null,
  topP: null,
  systemInstruction: '',
  videoReferenceUri: '',
  timeoutSeconds: 360,
  concurrency: 3,
  maxRetries: 2,
  alphaCleanupThreshold: 16,
  safetySettings: {
    image_hate: 'default',
    image_dangerous_content: 'default',
    image_harassment: 'default',
    image_sexually_explicit: 'default',
    hate_speech: 'default',
    dangerous_content: 'default',
    harassment: 'default',
    sexually_explicit: 'default',
    civic_integrity: 'default',
  },
  labels: [],
};
