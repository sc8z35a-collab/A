import { getResolutionSpec } from '../constants';
import type { AspectRatioOption, ImageSizeOption, StudioTaskMode } from '../types';

/**
 * Renders a high-graphics optical camera viewfinder blueprint depicting the exact selected
 * aspect ratio, 1K–8K pixel dimensions, megapixels, and estimated token budget.
 */
export function renderOpticalViewfinder(
  container: HTMLElement,
  mpTag: HTMLElement,
  aspectRatio: AspectRatioOption,
  imageSize: ImageSizeOption,
  taskMode: StudioTaskMode,
): void {
  const effectiveRatio: Exclude<AspectRatioOption, 'auto'> = aspectRatio === 'auto' ? '16:9' : aspectRatio;
  const spec = getResolutionSpec(effectiveRatio, imageSize);
  const megapixels = ((spec.width * spec.height) / 1_000_000).toFixed(1);

  mpTag.textContent = `${megapixels} MP`;

  // Compute proportional viewfinder frame within 260x106 viewport
  const maxW = 244;
  const maxH = 98;
  const ratioVal = spec.width / spec.height;
  let frameW = maxW;
  let frameH = frameW / ratioVal;
  if (frameH > maxH) {
    frameH = maxH;
    frameW = frameH * ratioVal;
  }
  frameW = Math.max(24, Math.round(frameW));
  frameH = Math.max(20, Math.round(frameH));

  const x = Math.round((276 - frameW) / 2);
  const y = Math.round((114 - frameH) / 2);
  const thirdW = frameW / 3;
  const thirdH = frameH / 3;
  const bracket = Math.min(11, Math.round(Math.min(frameW, frameH) * 0.24));

  const is8K = imageSize === '8K';
  const strokeAccent = is8K ? 'var(--accent)' : 'var(--ink-2)';
  const modeNote =
    taskMode === 'upscale'
      ? 'AUTO-RATIO UPSCALE'
      : aspectRatio === 'auto'
        ? 'AUTO (INPUT MATCH)'
        : effectiveRatio;

  container.innerHTML = `
    <div class="viewfinder-svg-wrap">
      <svg viewBox="0 0 276 114" width="276" height="114" role="img" aria-label="出力画角 ${modeNote}、解像度 ${spec.width} × ${spec.height}">
        <defs>
          <pattern id="vf-checker" width="8" height="8" patternUnits="userSpaceOnUse">
            <rect width="4" height="4" fill="currentColor" opacity="0.06"/>
            <rect x="4" y="4" width="4" height="4" fill="currentColor" opacity="0.06"/>
          </pattern>
        </defs>
        <!-- Outer optical reticle frame -->
        <rect x="4" y="4" width="268" height="106" rx="6" fill="none" stroke="var(--line-subtle)" stroke-dasharray="2 4"/>

        <!-- Active image frame -->
        <rect
          x="${x}" y="${y}" width="${frameW}" height="${frameH}"
          fill="${taskMode === 'transparent' ? 'url(#vf-checker)' : 'var(--surface-2)'}"
          stroke="${strokeAccent}"
          stroke-width="${is8K ? '1.6' : '1.2'}"
        />

        <!-- Rule-of-thirds optical hairlines -->
        <line x1="${x + thirdW}" y1="${y}" x2="${x + thirdW}" y2="${y + frameH}" stroke="var(--line-subtle)" stroke-width="0.75"/>
        <line x1="${x + thirdW * 2}" y1="${y}" x2="${x + thirdW * 2}" y2="${y + frameH}" stroke="var(--line-subtle)" stroke-width="0.75"/>
        <line x1="${x}" y1="${y + thirdH}" x2="${x + frameW}" y2="${y + thirdH}" stroke="var(--line-subtle)" stroke-width="0.75"/>
        <line x1="${x}" y1="${y + thirdH * 2}" x2="${x + frameW}" y2="${y + thirdH * 2}" stroke="var(--line-subtle)" stroke-width="0.75"/>

        <!-- Precision corner crop brackets -->
        <path d="M ${x - 4} ${y + bracket} V ${y - 4} H ${x + bracket}" fill="none" stroke="var(--accent)" stroke-width="1.6"/>
        <path d="M ${x + frameW - bracket} ${y - 4} H ${x + frameW + 4} V ${y + bracket}" fill="none" stroke="var(--accent)" stroke-width="1.6"/>
        <path d="M ${x - 4} ${y + frameH - bracket} V ${y + frameH + 4} H ${x + bracket}" fill="none" stroke="var(--accent)" stroke-width="1.6"/>
        <path d="M ${x + frameW - bracket} ${y + frameH + 4} H ${x + frameW + 4} V ${y + frameH - bracket}" fill="none" stroke="var(--accent)" stroke-width="1.6"/>

        <!-- Center crosshair -->
        <circle cx="138" cy="57" r="2.2" fill="none" stroke="var(--accent)" stroke-width="1"/>
        <text x="138" y="60.5" text-anchor="middle" fill="var(--ink-1)" font-family="var(--font-mono)" font-size="9.5" font-weight="600" opacity="0.92">
          ${imageSize} · ${modeNote}
        </text>
      </svg>
    </div>
    <div class="viewfinder-readout-row">
      <span>${spec.width.toLocaleString()} × ${spec.height.toLocaleString()} px</span>
      <span>≈ ${spec.estTokens.toLocaleString()} img tokens</span>
    </div>
  `;
}
