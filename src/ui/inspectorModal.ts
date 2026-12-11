import type { GalleryRecord, GeneratedMediaOutput } from '../types';
import {
  applyAlphaThresholdCleanup,
  downloadDataUrl,
  formatDuration,
  mimeToExtension,
  parseSvgLayerGroups,
  sanitizeFilename,
} from '../utils/imageUtils';
import { closeStudioDialog, escapeHtml, qs, showToast } from './dom';

export interface InspectorCallbacks {
  onUseAsReference: (record: GalleryRecord, output: GeneratedMediaOutput) => Promise<void>;
  onSendToMaskEditor: (record: GalleryRecord, output: GeneratedMediaOutput) => Promise<void>;
  onQueueFollowUpEdit: (record: GalleryRecord, followUpPrompt: string) => void;
  onUpdateRecordOutput: (record: GalleryRecord) => Promise<void>;
}

/**
 * High-graphics 8K Optical Loupe Inspector Modal:
 * - 50%–400% smooth zoom & drag pan
 * - Before / After split-curtain comparison slider
 * - Checkerboard / Dark / Light backdrop switcher + live Alpha <16 cleanup
 * - Multi-layer strip & editable SVG <g>/<text> visibility toggles
 * - Multi-turn follow-up edit via previous_interaction_id
 * - Thought summary, Google Search grounding citations, token telemetry & raw JSON
 */
export class OpticalInspectorModal {
  private dialog: HTMLDialogElement;
  private titleEl: HTMLElement;
  private badgesEl: HTMLElement;
  private stageEl: HTMLElement;
  private panSurface: HTMLElement;
  private compareOverlay: HTMLElement;
  private compareBeforeWrap: HTMLElement;
  private compareBeforeImg: HTMLImageElement;
  private compareDivider: HTMLElement;
  private compareSlider: HTMLInputElement;
  private compareBtn: HTMLButtonElement;
  private alphaCleanBtn: HTMLButtonElement;
  private layerStrip: HTMLElement;
  private zoomLabel: HTMLElement;
  private promptEl: HTMLElement;
  private followUpBlock: HTMLElement;
  private followUpInput: HTMLTextAreaElement;
  private svgLayersBlock: HTMLElement;
  private svgLayersList: HTMLElement;
  private textBlock: HTMLElement;
  private textOutputEl: HTMLElement;
  private thoughtBlock: HTMLElement;
  private thoughtOutputEl: HTMLElement;
  private groundingBlock: HTMLElement;
  private groundingContentEl: HTMLElement;
  private telemetryEl: HTMLElement;
  private rawJsonEl: HTMLElement;

  private currentRecord: GalleryRecord | null = null;
  private activeOutputIdx = 0;
  private zoom = 1;
  private panX = 0;
  private panY = 0;
  private isPanning = false;
  private panStart = { x: 0, y: 0 };
  private activePointers = new Map<number, { x: number; y: number }>();
  private pinchStartDist = 0;
  private pinchStartZoom = 1;
  private lastTapTime = 0;
  private transformRaf = 0;
  private callbacks: InspectorCallbacks;

  constructor(callbacks: InspectorCallbacks) {
    this.callbacks = callbacks;
    this.dialog = qs<HTMLDialogElement>('#inspector-dialog');
    this.titleEl = qs<HTMLElement>('#inspector-title');
    this.badgesEl = qs<HTMLElement>('#inspector-badges');
    this.stageEl = qs<HTMLElement>('#inspector-canvas-stage');
    this.panSurface = qs<HTMLElement>('#inspector-pan-surface');
    this.compareOverlay = qs<HTMLElement>('#inspector-compare-overlay');
    this.compareBeforeWrap = qs<HTMLElement>('#compare-before-wrap');
    this.compareBeforeImg = qs<HTMLImageElement>('#compare-before-img');
    this.compareDivider = qs<HTMLElement>('#compare-divider');
    this.compareSlider = qs<HTMLInputElement>('#compare-slider');
    this.compareBtn = qs<HTMLButtonElement>('#btn-inspector-compare');
    this.alphaCleanBtn = qs<HTMLButtonElement>('#btn-inspector-alpha-clean');
    this.layerStrip = qs<HTMLElement>('#inspector-layer-strip');
    this.zoomLabel = qs<HTMLElement>('#inspector-zoom-label');
    this.promptEl = qs<HTMLElement>('#inspector-prompt');
    this.followUpBlock = qs<HTMLElement>('#inspector-followup-block');
    this.followUpInput = qs<HTMLTextAreaElement>('#inspector-followup-input');
    this.svgLayersBlock = qs<HTMLElement>('#inspector-svg-layers-block');
    this.svgLayersList = qs<HTMLElement>('#inspector-svg-layers');
    this.textBlock = qs<HTMLElement>('#inspector-text-block');
    this.textOutputEl = qs<HTMLElement>('#inspector-text-output');
    this.thoughtBlock = qs<HTMLElement>('#inspector-thought-block');
    this.thoughtOutputEl = qs<HTMLElement>('#inspector-thought-output');
    this.groundingBlock = qs<HTMLElement>('#inspector-grounding-block');
    this.groundingContentEl = qs<HTMLElement>('#inspector-grounding-content');
    this.telemetryEl = qs<HTMLElement>('#inspector-telemetry');
    this.rawJsonEl = qs<HTMLElement>('#inspector-raw-json');

    this.bindEvents();
  }

  private bindEvents(): void {
    qs<HTMLButtonElement>('#btn-close-inspector').addEventListener('click', () => {
      void closeStudioDialog(this.dialog);
    });

    qs<HTMLButtonElement>('#btn-inspector-zoom-in').addEventListener('click', () => {
      this.setZoom(Math.min(4, this.zoom + 0.5));
    });
    qs<HTMLButtonElement>('#btn-inspector-zoom-out').addEventListener('click', () => {
      this.setZoom(Math.max(0.5, this.zoom - 0.5));
    });
    qs<HTMLButtonElement>('#btn-inspector-zoom-reset').addEventListener('click', () => {
      this.resetTransform();
    });

    this.stageEl.addEventListener(
      'wheel',
      (e) => {
        if (!this.compareOverlay.hidden) return;
        e.preventDefault();
        const delta = e.deltaY < 0 ? 0.25 : -0.25;
        this.setZoom(Math.max(0.5, Math.min(4, this.zoom + delta)));
      },
      { passive: false },
    );

    // Multi-touch 120Hz pinch-to-zoom, pan, and double-tap zoom
    this.stageEl.addEventListener('pointerdown', (e) => {
      if (!this.compareOverlay.hidden) return;
      this.stageEl.setPointerCapture?.(e.pointerId);
      this.activePointers.set(e.pointerId, { x: e.clientX, y: e.clientY });

      if (this.activePointers.size === 2) {
        this.isPanning = false;
        const pts = Array.from(this.activePointers.values());
        this.pinchStartDist = Math.hypot(pts[1].x - pts[0].x, pts[1].y - pts[0].y) || 1;
        this.pinchStartZoom = this.zoom;
        this.panSurface.style.willChange = 'transform';
        return;
      }

      if (this.activePointers.size === 1) {
        const now = Date.now();
        if (now - this.lastTapTime < 280) {
          this.lastTapTime = 0;
          if (this.zoom > 1.05) {
            this.resetTransform();
          } else {
            this.setZoom(2.25);
          }
          return;
        }
        this.lastTapTime = now;

        if (this.zoom > 1) {
          this.isPanning = true;
          this.panStart = { x: e.clientX - this.panX, y: e.clientY - this.panY };
          this.panSurface.style.willChange = 'transform';
        }
      }
    });

    this.stageEl.addEventListener('pointermove', (e) => {
      if (!this.activePointers.has(e.pointerId)) return;
      this.activePointers.set(e.pointerId, { x: e.clientX, y: e.clientY });

      if (this.activePointers.size === 2 && this.pinchStartDist > 0) {
        const pts = Array.from(this.activePointers.values());
        const dist = Math.hypot(pts[1].x - pts[0].x, pts[1].y - pts[0].y);
        const next = Math.max(0.5, Math.min(4, this.pinchStartZoom * (dist / this.pinchStartDist)));
        this.setZoom(next);
        return;
      }

      if (this.isPanning && this.activePointers.size === 1) {
        this.panX = e.clientX - this.panStart.x;
        this.panY = e.clientY - this.panStart.y;
        this.applyTransform();
      }
    });

    const releasePointer = (e: PointerEvent) => {
      this.activePointers.delete(e.pointerId);
      if (this.activePointers.size < 2) this.pinchStartDist = 0;
      if (this.activePointers.size === 0) {
        this.isPanning = false;
        this.panSurface.style.willChange = '';
      }
    };

    this.stageEl.addEventListener('pointerup', releasePointer);
    this.stageEl.addEventListener('pointercancel', releasePointer);

    // Backdrop & compare mode switcher
    this.dialog.querySelectorAll<HTMLButtonElement>('[data-backdrop]').forEach((btn) => {
      btn.addEventListener('click', () => {
        const mode = btn.dataset.backdrop || 'checker';
        this.dialog.querySelectorAll<HTMLButtonElement>('[data-backdrop]').forEach((b) => {
          b.classList.toggle('is-active', b === btn);
        });
        if (mode === 'compare') {
          this.resetTransform();
          this.compareOverlay.hidden = false;
          this.updateCompareSplit(Number(this.compareSlider.value));
        } else {
          this.compareOverlay.hidden = true;
          this.stageEl.dataset.backdrop = mode;
        }
      });
    });

    this.compareSlider.addEventListener('input', () => {
      this.updateCompareSplit(Number(this.compareSlider.value));
    });

    qs<HTMLButtonElement>('#btn-inspector-download').addEventListener('click', () => {
      const output = this.getActiveOutput();
      if (!this.currentRecord || !output) return;
      const ext = mimeToExtension(output.mimeType);
      const filename = `${sanitizeFilename(this.currentRecord.title)}-${this.currentRecord.imageSize}.${ext}`;
      downloadDataUrl(output.dataUrl, filename);
      showToast(`${filename} をダウンロードしました。`, 'ok');
    });

    this.alphaCleanBtn.addEventListener('click', async () => {
      const output = this.getActiveOutput();
      if (!this.currentRecord || !output || output.isSvg) return;
      try {
        const res = await applyAlphaThresholdCleanup(output.dataUrl, 16);
        output.dataUrl = res.dataUrl;
        output.dataBase64 = res.dataBase64;
        await this.callbacks.onUpdateRecordOutput(this.currentRecord);
        this.renderActiveOutput();
        showToast(`アルファノイズ除去完了（${res.cleanedPixels.toLocaleString()} px をクリーンアップ）`, 'ok');
      } catch (err) {
        showToast(`透過クリーンアップに失敗: ${String(err)}`, 'error');
      }
    });

    qs<HTMLButtonElement>('#btn-inspector-use-as-ref').addEventListener('click', async () => {
      const output = this.getActiveOutput();
      if (!this.currentRecord || !output) return;
      await this.callbacks.onUseAsReference(this.currentRecord, output);
    });

    qs<HTMLButtonElement>('#btn-inspector-send-mask').addEventListener('click', async () => {
      const output = this.getActiveOutput();
      if (!this.currentRecord || !output) return;
      await closeStudioDialog(this.dialog);
      await this.callbacks.onSendToMaskEditor(this.currentRecord, output);
    });

    qs<HTMLFormElement>('#inspector-followup-form').addEventListener('submit', (e) => {
      e.preventDefault();
      if (!this.currentRecord) return;
      const text = this.followUpInput.value.trim();
      if (!text) {
        showToast('追加の編集指示を入力してください。', 'warn');
        return;
      }
      this.callbacks.onQueueFollowUpEdit(this.currentRecord, text);
      this.followUpInput.value = '';
      void closeStudioDialog(this.dialog);
    });
  }

  open(record: GalleryRecord): void {
    this.currentRecord = record;
    this.activeOutputIdx = 0;
    this.resetTransform();
    this.compareOverlay.hidden = true;
    this.stageEl.dataset.backdrop = record.background === 'transparent' ? 'checker' : 'dark';

    // Sync active backdrop chip
    this.dialog.querySelectorAll<HTMLButtonElement>('[data-backdrop]').forEach((b) => {
      b.classList.toggle('is-active', b.dataset.backdrop === this.stageEl.dataset.backdrop);
    });

    this.titleEl.textContent = record.title;
    this.promptEl.textContent = record.prompt;

    const badges: string[] = [
      record.model,
      record.imageSize,
      record.aspectRatio === 'auto' ? 'AUTO RATIO' : record.aspectRatio,
      record.taskMode.toUpperCase(),
    ];
    if (record.isDemo) badges.unshift('DEMO SHOWCASE');
    this.badgesEl.innerHTML = badges
      .map((b) => `<span class="mono-tag">${escapeHtml(b)}</span>`)
      .join('');

    // Before/After comparison availability
    this.compareSlider.value = '50';
    this.updateCompareSplit(50);
    if (record.baseReferenceDataUrl) {
      this.compareBtn.hidden = false;
      this.compareBeforeImg.src = record.baseReferenceDataUrl;
    } else {
      this.compareBtn.hidden = true;
      this.compareBeforeImg.removeAttribute('src');
    }

    // Multi-turn follow-up block
    this.followUpBlock.hidden = !record.interactionId && !record.isDemo;

    // Layer strip when multiple outputs exist (Layer Decomposition / Layered SVG + PNG)
    if (record.outputs.length > 1) {
      this.layerStrip.hidden = false;
      this.renderLayerStrip();
    } else {
      this.layerStrip.hidden = true;
      this.layerStrip.innerHTML = '';
    }

    // Text output
    if (record.textOutput.trim()) {
      this.textBlock.hidden = false;
      this.textOutputEl.textContent = record.textOutput;
    } else {
      this.textBlock.hidden = true;
    }

    // Thought summary
    if (record.thoughtSummary.trim()) {
      this.thoughtBlock.hidden = false;
      this.thoughtOutputEl.textContent = record.thoughtSummary;
    } else {
      this.thoughtBlock.hidden = true;
    }

    // Search grounding citations & suggestions
    if (
      record.searchQueries.length > 0 ||
      record.citations.length > 0 ||
      record.searchSuggestionsHtml.length > 0
    ) {
      this.groundingBlock.hidden = false;
      this.renderGrounding(record);
    } else {
      this.groundingBlock.hidden = true;
    }

    // Telemetry
    const active = this.getActiveOutput();
    const dimText =
      active && active.width > 0 ? `${active.width.toLocaleString()} × ${active.height.toLocaleString()} px` : 'Vector / Auto';
    const rows: Array<[string, string]> = [
      ['Resolution', dimText],
      ['Format', active?.mimeType ?? '—'],
      ['Engine', record.sourceEngine],
      ['Duration', record.durationMs > 0 ? formatDuration(record.durationMs) : '—'],
      ['Interaction ID', record.interactionId ?? '—'],
    ];
    if (record.usage?.totalTokens) {
      rows.push([
        'Tokens',
        `In ${record.usage.inputTokens ?? 0} / Out ${record.usage.outputTokens ?? 0} / Total ${record.usage.totalTokens}`,
      ]);
    }
    this.telemetryEl.innerHTML = rows
      .map(([k, v]) => `<dt>${escapeHtml(k)}</dt><dd>${escapeHtml(v)}</dd>`)
      .join('');

    this.rawJsonEl.textContent = JSON.stringify(record.rawRequest, null, 2);

    this.renderActiveOutput();
    this.dialog.showModal();
  }

  private getActiveOutput(): GeneratedMediaOutput | null {
    if (!this.currentRecord) return null;
    return this.currentRecord.outputs[this.activeOutputIdx] ?? this.currentRecord.outputs[0] ?? null;
  }

  private renderLayerStrip(): void {
    if (!this.currentRecord) return;
    this.layerStrip.innerHTML = '';
    this.currentRecord.outputs.forEach((out, idx) => {
      const btn = document.createElement('button');
      btn.type = 'button';
      btn.className = `layer-thumb-btn${idx === this.activeOutputIdx ? ' is-active' : ''}`;
      btn.innerHTML = `
        <img src="${out.dataUrl}" alt="${escapeHtml(out.layerLabel ?? `Output ${idx + 1}`)}" />
        <span>${escapeHtml(out.layerLabel ?? `Layer ${idx} (${out.mimeType})`)}</span>
      `;
      btn.addEventListener('click', () => {
        this.activeOutputIdx = idx;
        this.renderLayerStrip();
        this.renderActiveOutput();
      });
      this.layerStrip.appendChild(btn);
    });
  }

  private renderActiveOutput(): void {
    const out = this.getActiveOutput();
    if (!out) return;

    this.panSurface.innerHTML = '';
    this.alphaCleanBtn.hidden = out.isSvg || !out.mimeType.includes('png');

    if (out.isSvg && out.svgMarkup) {
      // Safely parse SVG via DOMParser & strip script/event handlers before injecting interactive SVG preview
      const parser = new DOMParser();
      const svgDoc = parser.parseFromString(out.svgMarkup, 'image/svg+xml');
      const svgEl = svgDoc.querySelector('svg');
      if (svgEl) {
        svgEl.querySelectorAll('script, foreignObject').forEach((n) => n.remove());
        svgEl.querySelectorAll('*').forEach((el) => {
          for (const attr of Array.from(el.attributes)) {
            if (attr.name.toLowerCase().startsWith('on')) {
              el.removeAttribute(attr.name);
            }
          }
        });
        const imported = document.importNode(svgEl, true);
        imported.style.maxWidth = '100%';
        imported.style.maxHeight = '64dvh';
        this.panSurface.appendChild(imported);

        // Populate SVG <g> / <text> layer toggle inspector
        const layers = parseSvgLayerGroups(out.svgMarkup);
        if (layers.length > 0) {
          this.svgLayersBlock.hidden = false;
          this.svgLayersList.innerHTML = '';
          layers.forEach((layer) => {
            const li = document.createElement('li');
            li.className = 'svg-layer-row';
            const label = document.createElement('label');
            label.className = 'inline-check';
            const cb = document.createElement('input');
            cb.type = 'checkbox';
            cb.checked = true;
            cb.addEventListener('change', () => {
              const target = imported.children[layer.index] as SVGElement | undefined;
              if (target) target.style.display = cb.checked ? '' : 'none';
            });
            const span = document.createElement('span');
            span.textContent = layer.label;
            label.append(cb, span);
            const tag = document.createElement('code');
            tag.textContent = `<${layer.tag}>`;
            li.append(label, tag);
            this.svgLayersList.appendChild(li);
          });
        } else {
          this.svgLayersBlock.hidden = true;
        }
        return;
      }
    }

    this.svgLayersBlock.hidden = true;
    const img = document.createElement('img');
    img.src = out.dataUrl;
    img.alt = this.currentRecord?.title ?? 'Generated Nano Banana 3 output';
    this.panSurface.appendChild(img);
  }

  private renderGrounding(record: GalleryRecord): void {
    this.groundingContentEl.innerHTML = '';

    if (record.searchQueries.length > 0) {
      const qDiv = document.createElement('div');
      qDiv.className = 'meta-text-box';
      qDiv.textContent = `Queries: ${record.searchQueries.join(' · ')}`;
      this.groundingContentEl.appendChild(qDiv);
    }

    if (record.citations.length > 0) {
      const ul = document.createElement('ul');
      ul.className = 'svg-layer-list';
      for (const c of record.citations) {
        if (!c.url) continue;
        try {
          const parsedUrl = new URL(c.url);
          if (parsedUrl.protocol !== 'https:' && parsedUrl.protocol !== 'http:') continue;
          const li = document.createElement('li');
          li.className = 'svg-layer-row';
          const a = document.createElement('a');
          a.href = parsedUrl.toString();
          a.target = '_blank';
          a.rel = 'noopener noreferrer';
          a.textContent = c.title || parsedUrl.hostname;
          li.appendChild(a);
          ul.appendChild(li);
        } catch {
          // Skip invalid URLs
        }
      }
      this.groundingContentEl.appendChild(ul);
    }

    // Safely render Google Search grounding suggestions inside a sandboxed iframe when returned
    if (record.searchSuggestionsHtml.length > 0) {
      const iframe = document.createElement('iframe');
      iframe.title = 'Google Search grounding suggestions';
      iframe.setAttribute('sandbox', 'allow-popups allow-popups-to-escape-sandbox');
      iframe.style.width = '100%';
      iframe.style.height = '68px';
      iframe.style.border = '1px solid var(--line-subtle)';
      iframe.style.borderRadius = '8px';
      iframe.style.marginTop = '8px';
      iframe.srcdoc = `<!doctype html><html><body style="margin:6px;background:transparent;font-family:sans-serif;">${record.searchSuggestionsHtml.join('')}</body></html>`;
      this.groundingContentEl.appendChild(iframe);
    }
  }

  private updateCompareSplit(percent: number): void {
    const rightInset = Math.max(0, Math.min(100, 100 - percent));
    this.compareBeforeWrap.style.clipPath = `inset(0 ${rightInset}% 0 0)`;
    this.compareDivider.style.insetInlineStart = `${percent}%`;
  }

  private setZoom(nextZoom: number): void {
    this.zoom = Number(nextZoom.toFixed(2));
    if (this.zoom <= 1) {
      this.panX = 0;
      this.panY = 0;
    }
    this.zoomLabel.textContent = `${Math.round(this.zoom * 100)}%`;
    this.applyTransform();
  }

  private resetTransform(): void {
    this.zoom = 1;
    this.panX = 0;
    this.panY = 0;
    this.zoomLabel.textContent = '100%';
    this.applyTransform();
  }

  private applyTransform(): void {
    if (this.transformRaf) return;
    this.transformRaf = requestAnimationFrame(() => {
      this.transformRaf = 0;
      this.panSurface.style.transform = `translate3d(${this.panX}px, ${this.panY}px, 0) scale(${this.zoom})`;
    });
  }
}
