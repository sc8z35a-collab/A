import amberSculptureUrl from '../assets/sample-amber-sculpture.jpg';
import pavilion8kUrl from '../assets/sample-pavilion-8k.jpg';
import heroOpticsUrl from '../assets/studio-hero-optics.jpg';
import type { GalleryRecord, ReferenceAsset } from '../types';
import { generateId, urlToReferenceAsset } from '../utils/imageUtils';

const DEMO_SVG_POSTER = `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 900 1200" width="900" height="1200">
  <g id="layer-backdrop" data-name="Layer 0 — Obsidian Paper Backdrop">
    <rect width="900" height="1200" fill="#101216"/>
    <circle cx="450" cy="490" r="320" fill="#1b1f27"/>
  </g>
  <g id="layer-aperture-rings" data-name="Layer 1 — Optical Aperture Geometry">
    <circle cx="450" cy="490" r="265" fill="none" stroke="#e5b95c" stroke-width="4" opacity="0.85"/>
    <circle cx="450" cy="490" r="198" fill="none" stroke="#e5b95c" stroke-width="1.8" stroke-dasharray="10 10" opacity="0.55"/>
    <polygon points="450,255 654,372 654,608 450,725 246,608 246,372" fill="none" stroke="#f2f1ec" stroke-width="2.5" opacity="0.72"/>
    <circle cx="450" cy="490" r="88" fill="#e5b95c" opacity="0.92"/>
    <circle cx="450" cy="490" r="38" fill="#101216"/>
  </g>
  <g id="layer-editorial-grid" data-name="Layer 2 — Swiss Hairline Marks">
    <line x1="72" y1="860" x2="828" y2="860" stroke="#e5b95c" stroke-width="2"/>
    <line x1="72" y1="1080" x2="828" y2="1080" stroke="#ffffff" stroke-width="1" opacity="0.22"/>
    <rect x="72" y="72" width="144" height="28" rx="4" fill="#e5b95c"/>
  </g>
  <text id="layer-badge-text" x="144" y="91" text-anchor="middle" fill="#101216" font-family="sans-serif" font-size="14" font-weight="700" letter-spacing="2">8K · v1beta</text>
  <text id="layer-headline" x="72" y="968" fill="#f5f3ed" font-family="sans-serif" font-size="82" font-weight="800" letter-spacing="4">OPTICS</text>
  <text id="layer-subhead" x="72" y="1044" fill="#e5b95c" font-family="sans-serif" font-size="52" font-weight="600" letter-spacing="8">TOKYO 2026</text>
  <text id="layer-caption" x="72" y="1132" fill="#a8adb8" font-family="monospace" font-size="20" letter-spacing="2">NANO BANANA 3 · EDITABLE LAYERED SVG OUTPUT</text>
</svg>`;

function encodeUtf8ToBase64(text: string): string {
  const bytes = new TextEncoder().encode(text);
  let binary = '';
  for (let i = 0; i < bytes.length; i++) {
    binary += String.fromCharCode(bytes[i]);
  }
  return btoa(binary);
}

/**
 * Loads bespoke studio showcase artworks as ReferenceAssets so users can immediately try
 * multi-image reference composition, 8K upscale, and hard-mask painting.
 */
export async function loadSampleReferenceAssets(): Promise<ReferenceAsset[]> {
  const samples = [
    { url: pavilion8kUrl, name: 'pavilion-golden-hour.jpg', role: 'base_image' as const },
    { url: amberSculptureUrl, name: 'amber-compass-prism.jpg', role: 'object' as const },
    { url: heroOpticsUrl, name: 'cinema-lens-titanium.jpg', role: 'style' as const },
  ];
  const loaded = await Promise.all(
    samples.map((s) => urlToReferenceAsset(s.url, s.name, s.role)),
  );
  return loaded;
}

/**
 * Creates a museum-grade interactive demo gallery (8K architecture, studio amber sculpture,
 * cinema lens optics, and an editable multi-layer SVG vector poster) to showcase every Inspector capability.
 */
export function buildDemoGalleryRecords(): GalleryRecord[] {
  const now = Date.now();
  const svgBase64 = encodeUtf8ToBase64(DEMO_SVG_POSTER);
  const svgDataUrl = `data:image/svg+xml;base64,${svgBase64}`;

  return [
    {
      id: generateId('demo'),
      createdAt: new Date(now).toISOString(),
      title: 'Kyoto Alpine Pavilion — 8K Editorial Master',
      prompt:
        'Architectural editorial photograph of a serene contemporary Japanese minimalist glass and charred cedar pavilion cantilevered over a still misty alpine mirror lake at golden hour, Hasselblad medium format optics, 8K print detail',
      model: 'gemini-nano-banana-3',
      taskMode: 'generate',
      imageSize: '8K',
      aspectRatio: '16:9',
      background: 'opaque',
      interactionId: 'demo_int_nb3_8k_pavilion',
      outputs: [
        {
          id: generateId('out'),
          mimeType: 'image/png',
          dataBase64: '',
          dataUrl: pavilion8kUrl,
          width: 10880,
          height: 6120,
          isSvg: false,
          layerLabel: '8K Master PNG (10880×6120)',
        },
      ],
      baseReferenceDataUrl: heroOpticsUrl,
      textOutput:
        'Generated 8K (10880×6120) architectural master with balanced warm cedar interior lantern luminance against cool alpine mist.',
      thoughtSummary:
        '1. Establish cantilevered cedar and glass geometry along lower-right rule-of-thirds intersection.\n2. Balance golden hour backlighting across granite ridge with specular mirror reflections.\n3. Render high-frequency wood grain, shoji lattice, and shoreline pebbles cleanly for 8K magnification.',
      searchQueries: ['Japanese charred cedar lakeside pavilion architecture', 'Hasselblad golden hour color grading'],
      searchSuggestionsHtml: [],
      citations: [
        { title: 'Gemini Nano Banana 3 — 8K Image Generation', url: 'https://aistudio.google.com/docs/image-generation' },
      ],
      usage: { inputTokens: 642, outputTokens: 4480, thoughtTokens: 318, totalTokens: 5440 },
      durationMs: 28400,
      rawRequest: {
        model: 'gemini-nano-banana-3',
        input: 'Architectural editorial photograph of a serene Japanese minimalist glass and charred cedar pavilion...',
        response_modalities: ['text', 'image'],
        generation_config: { thinking_level: 'high', thinking_summaries: 'auto' },
        response_format: {
          type: 'image',
          aspect_ratio: '16:9',
          image_size: '8K',
          mime_type: 'image/png',
          background: 'opaque',
        },
      },
      isDemo: true,
      sourceEngine: 'demo',
    },
    {
      id: generateId('demo'),
      createdAt: new Date(now - 1000).toISOString(),
      title: 'Amber Botanical Astrolabe — Studio Macro',
      prompt:
        'Luxury studio product macro photography of an intricate sculptural compass and botanical prism crafted from hand-blown golden amber glass and satin brushed brass, crisp edges, refractive caustics',
      model: 'gemini-nano-banana-3',
      taskMode: 'transparent',
      imageSize: '4K',
      aspectRatio: '1:1',
      background: 'transparent',
      interactionId: 'demo_int_nb3_amber_macro',
      outputs: [
        {
          id: generateId('out'),
          mimeType: 'image/png',
          dataBase64: '',
          dataUrl: amberSculptureUrl,
          width: 4096,
          height: 4096,
          isSvg: false,
          layerLabel: '4K Studio Object PNG',
        },
      ],
      textOutput:
        'Rendered high-detail brass gimbal rings and botanical amber crystal facets with clean silhouette separation.',
      thoughtSummary:
        'Prioritized fine compass engraving, metallic anisotropy on brass gears, and warm internal caustics through translucent amber crystal.',
      searchQueries: [],
      searchSuggestionsHtml: [],
      citations: [],
      usage: { inputTokens: 410, outputTokens: 2520, thoughtTokens: 240, totalTokens: 3170 },
      durationMs: 16900,
      rawRequest: {
        model: 'gemini-nano-banana-3',
        input: 'Luxury studio product macro photography of an intricate sculptural compass and botanical prism...',
        response_modalities: ['text', 'image'],
        generation_config: { thinking_level: 'medium' },
        response_format: {
          type: 'image',
          aspect_ratio: '1:1',
          image_size: '4K',
          mime_type: 'image/png',
          background: 'transparent',
        },
      },
      isDemo: true,
      sourceEngine: 'demo',
    },
    {
      id: generateId('demo'),
      createdAt: new Date(now - 2000).toISOString(),
      title: 'OPTICS TOKYO 2026 — Editable Layered SVG',
      prompt:
        'Minimalist Swiss-Japanese exhibition poster titled "OPTICS TOKYO 2026" featuring geometric cinema aperture blades, editable vector text and structured <g> groups, amber and charcoal palette',
      model: 'gemini-nano-banana-3',
      taskMode: 'svg_layering',
      imageSize: '2K',
      aspectRatio: '3:4',
      background: 'opaque',
      interactionId: 'demo_int_nb3_layered_svg',
      outputs: [
        {
          id: generateId('out'),
          mimeType: 'image/svg+xml',
          dataBase64: svgBase64,
          dataUrl: svgDataUrl,
          width: 900,
          height: 1200,
          isSvg: true,
          svgMarkup: DEMO_SVG_POSTER,
          layerLabel: 'Layered SVG (Vector · 7 Layers)',
        },
        {
          id: generateId('out'),
          mimeType: 'image/jpeg',
          dataBase64: '',
          dataUrl: heroOpticsUrl,
          width: 2752,
          height: 1536,
          isSvg: false,
          layerLabel: 'Companion Studio Visual',
        },
      ],
      textOutput:
        'Output contains an editable layered SVG (`image/svg+xml`) with toggleable `<g>` and `<text>` nodes plus companion raster preview.',
      thoughtSummary:
        'Constructed hierarchical SVG layers: backdrop, concentric aperture rings, Swiss hairline grid, and editable typography nodes.',
      searchQueries: [],
      searchSuggestionsHtml: [],
      citations: [],
      usage: { inputTokens: 320, outputTokens: 1680, thoughtTokens: 195, totalTokens: 2195 },
      durationMs: 12300,
      rawRequest: {
        model: 'gemini-nano-banana-3',
        input: 'Minimalist Swiss-Japanese exhibition poster titled "OPTICS TOKYO 2026"...',
        response_modalities: ['text', 'image'],
        generation_config: {
          image_config: { task: 'svg_layering' },
          thinking_level: 'medium',
        },
        response_format: {
          type: 'image',
          aspect_ratio: '3:4',
          image_size: '2K',
          mime_type: 'image/png',
        },
      },
      isDemo: true,
      sourceEngine: 'demo',
    },
  ];
}
