import type { AspectRatioOption, ImageSizeOption, StudioTaskMode } from '../types';

export interface ParsedBatchImportItem {
  title: string;
  prompt: string;
  imageSize?: ImageSizeOption;
  aspectRatio?: AspectRatioOption;
  taskMode?: StudioTaskMode;
  seed?: number | null;
}

const VALID_SIZES = new Set<ImageSizeOption>(['512', '1K', '2K', '4K', '8K']);
const VALID_RATIOS = new Set<AspectRatioOption>([
  'auto',
  '1:1',
  '16:9',
  '9:16',
  '4:3',
  '3:4',
  '3:2',
  '2:3',
  '4:5',
  '5:4',
  '21:9',
  '4:1',
  '1:4',
  '8:1',
  '1:8',
]);
const VALID_MODES = new Set<StudioTaskMode>([
  'generate',
  'transparent',
  'upscale',
  'svg_layering',
  'hard_mask',
  'layer_decompose',
  'dense_perception',
]);

/**
 * Expands Cartesian prompt matrices using `{a, b, c}` or `{a | b | c}` syntax.
 * Example: `A {cyberpunk, art-deco} {cat, owl}` -> 4 prompts.
 */
export function expandPromptMatrix(template: string, maxCombinations = 200): {
  prompts: string[];
  truncated: boolean;
  totalCombinations: number;
} {
  const cleaned = template.trim();
  if (!cleaned) {
    return { prompts: [], truncated: false, totalCombinations: 0 };
  }

  const tokenRegex = /\{([^{}]+)\}/g;
  const segments: Array<string[]> = [];
  let lastIndex = 0;
  let match: RegExpExecArray | null;

  while ((match = tokenRegex.exec(cleaned)) !== null) {
    if (match.index > lastIndex) {
      segments.push([cleaned.slice(lastIndex, match.index)]);
    }
    const rawOptions = match[1];
    const separator = rawOptions.includes('|') ? '|' : /[,、]/;
    const options = rawOptions
      .split(separator)
      .map((s) => s.trim())
      .filter(Boolean);
    segments.push(options.length > 0 ? options : [match[0]]);
    lastIndex = match.index + match[0].length;
  }

  if (lastIndex < cleaned.length) {
    segments.push([cleaned.slice(lastIndex)]);
  }

  if (segments.length === 0) {
    return { prompts: [cleaned], truncated: false, totalCombinations: 1 };
  }

  const totalCombinations = segments.reduce((acc, group) => acc * group.length, 1);
  let results: string[] = [''];
  let truncated = false;

  for (const group of segments) {
    const next: string[] = [];
    for (const prefix of results) {
      for (const option of group) {
        if (next.length >= maxCombinations) {
          truncated = true;
          break;
        }
        next.push(prefix + option);
      }
      if (truncated) break;
    }
    results = next;
    if (truncated) break;
  }

  return {
    prompts: results.map((p) => p.replace(/\s{2,}/g, ' ').trim()),
    truncated: truncated || totalCombinations > maxCombinations,
    totalCombinations,
  };
}

function parseCsvLine(line: string, delimiter: string): string[] {
  const out: string[] = [];
  let current = '';
  let inQuotes = false;

  for (let i = 0; i < line.length; i++) {
    const ch = line[i];
    if (inQuotes) {
      if (ch === '"' && line[i + 1] === '"') {
        current += '"';
        i++;
      } else if (ch === '"') {
        inQuotes = false;
      } else {
        current += ch;
      }
    } else if (ch === '"') {
      inQuotes = true;
    } else if (ch === delimiter) {
      out.push(current.trim());
      current = '';
    } else {
      current += ch;
    }
  }
  out.push(current.trim());
  return out;
}

function normalizeImportObject(raw: Record<string, unknown>, idx: number): ParsedBatchImportItem | null {
  // Support Gemini Batch API JSONL format: { key, request: { contents: [{ parts: [{ text }] }] } }
  let prompt = '';
  let title = '';

  if (typeof raw.prompt === 'string') {
    prompt = raw.prompt;
  } else if (typeof raw.input === 'string') {
    prompt = raw.input;
  } else if (typeof raw.text === 'string') {
    prompt = raw.text;
  } else if (raw.request && typeof raw.request === 'object') {
    const req = raw.request as Record<string, unknown>;
    const contents = Array.isArray(req.contents) ? req.contents : [];
    const textParts: string[] = [];
    for (const c of contents) {
      if (c && typeof c === 'object' && Array.isArray((c as Record<string, unknown>).parts)) {
        for (const p of (c as Record<string, unknown>).parts as Array<Record<string, unknown>>) {
          if (typeof p?.text === 'string') textParts.push(p.text);
        }
      }
    }
    prompt = textParts.join('\n').trim();
  }

  if (!prompt.trim()) return null;

  if (typeof raw.title === 'string' && raw.title.trim()) {
    title = raw.title.trim();
  } else if (typeof raw.key === 'string' && raw.key.trim()) {
    title = raw.key.trim();
  } else {
    title = `Shot ${String(idx + 1).padStart(2, '0')}`;
  }

  const sizeCandidate = String(raw.imageSize ?? raw.image_size ?? raw.size ?? '').toUpperCase() as ImageSizeOption;
  const ratioCandidate = String(raw.aspectRatio ?? raw.aspect_ratio ?? raw.ratio ?? '') as AspectRatioOption;
  const modeCandidate = String(raw.taskMode ?? raw.task_mode ?? raw.mode ?? '') as StudioTaskMode;
  const seedRaw = raw.seed;
  const seed =
    typeof seedRaw === 'number' && Number.isFinite(seedRaw)
      ? Math.trunc(seedRaw)
      : typeof seedRaw === 'string' && /^\d+$/.test(seedRaw.trim())
        ? Number.parseInt(seedRaw.trim(), 10)
        : undefined;

  return {
    title,
    prompt: prompt.trim(),
    imageSize: VALID_SIZES.has(sizeCandidate) ? sizeCandidate : undefined,
    aspectRatio: VALID_RATIOS.has(ratioCandidate) ? ratioCandidate : undefined,
    taskMode: VALID_MODES.has(modeCandidate) ? modeCandidate : undefined,
    seed,
  };
}

/**
 * Parses bulk prompts from JSON, JSONL, CSV/TSV, or plain line-separated text.
 */
export function parseBulkPrompts(rawText: string): ParsedBatchImportItem[] {
  const trimmed = rawText.trim();
  if (!trimmed) return [];

  // 1. JSON array
  if (trimmed.startsWith('[')) {
    try {
      const parsed = JSON.parse(trimmed);
      if (Array.isArray(parsed)) {
        const items: ParsedBatchImportItem[] = [];
        parsed.forEach((entry, idx) => {
          if (typeof entry === 'string' && entry.trim()) {
            items.push({ title: `Shot ${String(idx + 1).padStart(2, '0')}`, prompt: entry.trim() });
          } else if (entry && typeof entry === 'object') {
            const norm = normalizeImportObject(entry as Record<string, unknown>, idx);
            if (norm) items.push(norm);
          }
        });
        if (items.length > 0) return items;
      }
    } catch {
      // Fall through to line parsers
    }
  }

  const lines = trimmed
    .split(/\r?\n/)
    .map((l) => l.trim())
    .filter((l) => l.length > 0 && !l.startsWith('#'));

  if (lines.length === 0) return [];

  // 2. JSONL
  if (lines.every((l) => l.startsWith('{') && l.endsWith('}'))) {
    const items: ParsedBatchImportItem[] = [];
    let allParsed = true;
    lines.forEach((line, idx) => {
      try {
        const obj = JSON.parse(line) as Record<string, unknown>;
        const norm = normalizeImportObject(obj, idx);
        if (norm) items.push(norm);
      } catch {
        allParsed = false;
      }
    });
    if (allParsed && items.length > 0) return items;
  }

  // 3. CSV / TSV with recognizable header
  const firstLineLower = lines[0].toLowerCase();
  const hasTab = lines[0].includes('\t');
  const delimiter = hasTab ? '\t' : ',';
  const headerCols = parseCsvLine(firstLineLower, delimiter);
  const promptColIdx = headerCols.findIndex((c) => c === 'prompt' || c === 'input' || c === 'text');

  if (promptColIdx !== -1 && lines.length >= 2) {
    const titleColIdx = headerCols.findIndex((c) => c === 'title' || c === 'key' || c === 'name');
    const sizeColIdx = headerCols.findIndex((c) => c === 'size' || c === 'image_size' || c === 'imagesize');
    const ratioColIdx = headerCols.findIndex((c) => c === 'ratio' || c === 'aspect_ratio' || c === 'aspectratio');
    const modeColIdx = headerCols.findIndex((c) => c === 'mode' || c === 'task_mode' || c === 'taskmode');
    const seedColIdx = headerCols.findIndex((c) => c === 'seed');

    const items: ParsedBatchImportItem[] = [];
    for (let i = 1; i < lines.length; i++) {
      const cols = parseCsvLine(lines[i], delimiter);
      const prompt = cols[promptColIdx]?.trim();
      if (!prompt) continue;

      const obj: Record<string, unknown> = {
        prompt,
        title: titleColIdx >= 0 ? cols[titleColIdx] : undefined,
        imageSize: sizeColIdx >= 0 ? cols[sizeColIdx] : undefined,
        aspectRatio: ratioColIdx >= 0 ? cols[ratioColIdx] : undefined,
        taskMode: modeColIdx >= 0 ? cols[modeColIdx] : undefined,
        seed: seedColIdx >= 0 ? cols[seedColIdx] : undefined,
      };
      const norm = normalizeImportObject(obj, items.length);
      if (norm) items.push(norm);
    }
    if (items.length > 0) return items;
  }

  // 4. Plain lines (supports optional `Title :: Prompt` shorthand)
  return lines.map((line, idx) => {
    const sepIdx = line.indexOf('::');
    if (sepIdx > 0 && sepIdx < 48) {
      const title = line.slice(0, sepIdx).trim();
      const prompt = line.slice(sepIdx + 2).trim();
      if (title && prompt) {
        return { title, prompt };
      }
    }
    return {
      title: `Shot ${String(idx + 1).padStart(2, '0')}`,
      prompt: line,
    };
  });
}

/**
 * Validates and sanitizes Interactions API custom labels.
 * Keys must start with a letter, contain only lowercase letters/digits/_/-, and be <= 63 chars.
 */
export function sanitizeLabels(
  entries: Array<{ key: string; value: string }>,
): Record<string, string> | undefined {
  const result: Record<string, string> = {};
  for (const entry of entries) {
    const cleanKey = entry.key
      .trim()
      .toLowerCase()
      .replace(/[^a-z0-9_-]+/g, '_')
      .slice(0, 63);
    if (!cleanKey || !/^[a-z]/.test(cleanKey)) continue;
    const cleanValue = entry.value
      .trim()
      .toLowerCase()
      .replace(/[^a-z0-9_-]+/g, '_')
      .slice(0, 63);
    result[cleanKey] = cleanValue;
  }
  return Object.keys(result).length > 0 ? result : undefined;
}
