import type { GalleryRecord, ReferenceAsset, ReferenceRole } from '../types';

export function generateId(prefix = 'nb3'): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return `${prefix}_${crypto.randomUUID().slice(0, 12)}`;
  }
  return `${prefix}_${Date.now().toString(36)}_${Math.random().toString(36).slice(2, 8)}`;
}

export function formatBytes(bytes: number): string {
  if (!Number.isFinite(bytes) || bytes < 1024) return `${Math.max(0, Math.round(bytes))} B`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
  return `${(bytes / (1024 * 1024)).toFixed(2)} MB`;
}

export function formatDuration(ms: number): string {
  if (ms < 1000) return `${Math.round(ms)}ms`;
  const sec = ms / 1000;
  if (sec < 60) return `${sec.toFixed(1)}s`;
  const min = Math.floor(sec / 60);
  const rem = Math.round(sec % 60);
  return `${min}m ${rem}s`;
}

export function base64ToBlob(base64: string, mimeType: string): Blob {
  const binary = atob(base64);
  const len = binary.length;
  const bytes = new Uint8Array(len);
  for (let i = 0; i < len; i++) {
    bytes[i] = binary.charCodeAt(i);
  }
  return new Blob([bytes], { type: mimeType });
}

export function blobToBase64(blob: Blob): Promise<string> {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => {
      const result = String(reader.result ?? '');
      const commaIdx = result.indexOf(',');
      resolve(commaIdx >= 0 ? result.slice(commaIdx + 1) : result);
    };
    reader.onerror = () => reject(reader.error ?? new Error('Failed to read file'));
    reader.readAsDataURL(blob);
  });
}

export function measureImageDimensions(dataUrl: string): Promise<{ width: number; height: number }> {
  return new Promise((resolve) => {
    const img = new Image();
    img.onload = () => resolve({ width: img.naturalWidth || 0, height: img.naturalHeight || 0 });
    img.onerror = () => resolve({ width: 0, height: 0 });
    img.src = dataUrl;
  });
}

/**
 * Converts a user-uploaded File into a ReferenceAsset.
 * Automatically normalizes unsupported MIME types (e.g., BMP/TIFF) to PNG via canvas when needed.
 */
export async function fileToReferenceAsset(
  file: File,
  role: ReferenceRole = 'reference',
): Promise<ReferenceAsset> {
  const allowedMimes = new Set(['image/png', 'image/jpeg', 'image/webp', 'image/gif', 'image/heic', 'image/heif']);
  let mimeType = file.type || 'image/png';
  let dataBase64: string;
  let dataUrl: string;

  if (!allowedMimes.has(mimeType)) {
    // Convert exotic image format into lossless PNG
    const tempUrl = URL.createObjectURL(file);
    try {
      const dims = await measureImageDimensions(tempUrl);
      const canvas = document.createElement('canvas');
      canvas.width = dims.width || 1024;
      canvas.height = dims.height || 1024;
      const ctx = canvas.getContext('2d');
      const img = new Image();
      await new Promise<void>((res, rej) => {
        img.onload = () => res();
        img.onerror = () => rej(new Error('Image load failed'));
        img.src = tempUrl;
      });
      ctx?.drawImage(img, 0, 0);
      dataUrl = canvas.toDataURL('image/png');
      dataBase64 = dataUrl.slice(dataUrl.indexOf(',') + 1);
      mimeType = 'image/png';
    } finally {
      URL.revokeObjectURL(tempUrl);
    }
  } else {
    dataBase64 = await blobToBase64(file);
    dataUrl = `data:${mimeType};base64,${dataBase64}`;
  }

  const { width, height } = await measureImageDimensions(dataUrl);

  return {
    id: generateId('ref'),
    name: file.name,
    mimeType,
    dataBase64,
    width,
    height,
    sizeBytes: file.size,
    role,
    resolution: 'default',
    dataUrl,
  };
}

export async function urlToReferenceAsset(
  url: string,
  name: string,
  role: ReferenceRole = 'reference',
): Promise<ReferenceAsset> {
  const response = await fetch(url);
  if (!response.ok) {
    throw new Error(`サンプル画像の読み込みに失敗しました: ${response.status}`);
  }
  const blob = await response.blob();
  const mimeType = blob.type || 'image/jpeg';
  const dataBase64 = await blobToBase64(blob);
  const dataUrl = `data:${mimeType};base64,${dataBase64}`;
  const { width, height } = await measureImageDimensions(dataUrl);
  return {
    id: generateId('ref'),
    name,
    mimeType,
    dataBase64,
    width,
    height,
    sizeBytes: blob.size,
    role,
    resolution: 'default',
    dataUrl,
  };
}

/**
 * Implements the official Nano Banana 3 alpha cleanup recommendation:
 * zeros out sparse near-transparent noise pixels where `alpha < threshold` (default 16).
 */
export async function applyAlphaThresholdCleanup(
  dataUrl: string,
  threshold = 16,
): Promise<{ dataUrl: string; dataBase64: string; cleanedPixels: number }> {
  const img = new Image();
  await new Promise<void>((resolve, reject) => {
    img.onload = () => resolve();
    img.onerror = () => reject(new Error('PNGの読み込みに失敗しました'));
    img.src = dataUrl;
  });

  const canvas = document.createElement('canvas');
  canvas.width = img.naturalWidth;
  canvas.height = img.naturalHeight;
  const ctx = canvas.getContext('2d');
  if (!ctx) throw new Error('Canvas 2D context unavailable');

  ctx.drawImage(img, 0, 0);
  const imageData = ctx.getImageData(0, 0, canvas.width, canvas.height);
  const pixels = imageData.data;
  let cleanedPixels = 0;

  for (let i = 3; i < pixels.length; i += 4) {
    if (pixels[i] > 0 && pixels[i] < threshold) {
      pixels[i] = 0;
      pixels[i - 1] = 0;
      pixels[i - 2] = 0;
      pixels[i - 3] = 0;
      cleanedPixels++;
    }
  }

  ctx.putImageData(imageData, 0, 0);
  const nextDataUrl = canvas.toDataURL('image/png');
  return {
    dataUrl: nextDataUrl,
    dataBase64: nextDataUrl.slice(nextDataUrl.indexOf(',') + 1),
    cleanedPixels,
  };
}

export interface SvgLayerSummary {
  index: number;
  tag: string;
  id: string;
  label: string;
}

/**
 * Safely parses `image/svg+xml` text using DOMParser to extract editable `<g>` and `<text>` layers.
 */
export function parseSvgLayerGroups(svgMarkup: string): SvgLayerSummary[] {
  try {
    const parser = new DOMParser();
    const doc = parser.parseFromString(svgMarkup, 'image/svg+xml');
    const svg = doc.querySelector('svg');
    if (!svg) return [];

    const layers: SvgLayerSummary[] = [];
    Array.from(svg.children).forEach((el, idx) => {
      const tag = el.tagName.toLowerCase();
      if (tag === 'defs' || tag === 'style' || tag === 'title' || tag === 'desc') return;
      const id = el.getAttribute('id') || `layer-${idx + 1}`;
      const label =
        el.getAttribute('inkscape:label') ||
        el.getAttribute('data-name') ||
        el.getAttribute('aria-label') ||
        (tag === 'text' ? `Text: ${(el.textContent || '').trim().slice(0, 28)}` : `${tag.toUpperCase()} #${idx + 1}`);
      layers.push({ index: idx, tag, id, label });
    });
    return layers;
  } catch {
    return [];
  }
}

export function decodeBase64Utf8(base64: string): string {
  const binary = atob(base64);
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) {
    bytes[i] = binary.charCodeAt(i);
  }
  return new TextDecoder('utf-8').decode(bytes);
}

export function mimeToExtension(mimeType: string): string {
  if (mimeType.includes('svg')) return 'svg';
  if (mimeType.includes('png')) return 'png';
  if (mimeType.includes('webp')) return 'webp';
  return 'jpg';
}

export function sanitizeFilename(name: string): string {
  return (
    name
      .trim()
      .replace(/[<>:"/\\|?*\x00-\x1f]/g, '-')
      .replace(/\s+/g, '-')
      .replace(/-+/g, '-')
      .slice(0, 64) || 'nb3-output'
  );
}

export function downloadBlob(blob: Blob, filename: string): void {
  const url = URL.createObjectURL(blob);
  const a = document.createElement('a');
  a.href = url;
  a.download = filename;
  document.body.appendChild(a);
  a.click();
  a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}

export function downloadDataUrl(dataUrl: string, filename: string): void {
  const a = document.createElement('a');
  a.href = dataUrl;
  a.download = filename;
  document.body.appendChild(a);
  a.click();
  a.remove();
}

/**
 * Bundles multiple generated studio gallery records into a downloadable ZIP archive
 * containing full-res images/SVGs plus a JSON metadata manifest.
 */
export async function exportGalleryAsZip(
  records: GalleryRecord[],
  archiveName = 'nano-banana-3-batch-export.zip',
): Promise<void> {
  const { default: JSZip } = await import('jszip');
  const zip = new JSZip();
  const manifest: Array<Record<string, unknown>> = [];

  for (let i = 0; i < records.length; i++) {
    const rec = records[i];
    const prefix = `${String(i + 1).padStart(3, '0')}-${sanitizeFilename(rec.title)}`;
    const files: string[] = [];

    for (let j = 0; j < rec.outputs.length; j++) {
      const out = rec.outputs[j];
      const ext = mimeToExtension(out.mimeType);
      const suffix = rec.outputs.length > 1 ? `-layer${j}` : '';
      const fileName = `${prefix}${suffix}.${ext}`;
      files.push(fileName);

      if (out.isSvg && out.svgMarkup) {
        zip.file(fileName, out.svgMarkup);
      } else if (out.dataBase64) {
        zip.file(fileName, out.dataBase64, { base64: true });
      } else if (out.dataUrl.startsWith('data:')) {
        const b64 = out.dataUrl.slice(out.dataUrl.indexOf(',') + 1);
        zip.file(fileName, b64, { base64: true });
      } else {
        const res = await fetch(out.dataUrl);
        const buf = await res.arrayBuffer();
        zip.file(fileName, buf);
      }
    }

    manifest.push({
      id: rec.id,
      title: rec.title,
      prompt: rec.prompt,
      model: rec.model,
      taskMode: rec.taskMode,
      imageSize: rec.imageSize,
      aspectRatio: rec.aspectRatio,
      background: rec.background,
      interactionId: rec.interactionId,
      createdAt: rec.createdAt,
      durationMs: rec.durationMs,
      usage: rec.usage,
      files,
    });
  }

  zip.file('manifest.json', JSON.stringify(manifest, null, 2));
  const blob = await zip.generateAsync({ type: 'blob' });
  downloadBlob(blob, archiveName);
}
