import type { MaskData, ReferenceAsset } from '../types';
import { closeStudioDialog, qs, showToast } from './dom';

type MaskTool = 'brush' | 'eraser' | 'rect';

/**
 * Interactive Hard-Mask Canvas Painter tailored for Nano Banana 3 `image_metadata` masks:
 * - Preserves exact base_image pixel dimensions
 * - Exports strict lossless binary PNG (`#FFFFFF` > 127 = edit, `#000000` = preserve)
 * - Supports brush, eraser, rectangle fill, undo stack, invert, and clear
 */
export class HardMaskEditorModal {
  private dialog: HTMLDialogElement;
  private baseSelect: HTMLSelectElement;
  private previewCanvas: HTMLCanvasElement;
  private previewCtx: CanvasRenderingContext2D;
  private maskCanvas: HTMLCanvasElement;
  private maskCtx: CanvasRenderingContext2D;
  private emptyNotice: HTMLElement;
  private dimsReadout: HTMLElement;
  private brushSlider: HTMLInputElement;
  private brushOutput: HTMLOutputElement;

  private assets: ReferenceAsset[] = [];
  private activeAsset: ReferenceAsset | null = null;
  private loadedImg: HTMLImageElement | null = null;
  private activeTool: MaskTool = 'brush';
  private brushSize = 48;
  private isDrawing = false;
  private lastPoint: { x: number; y: number } | null = null;
  private rectStart: { x: number; y: number } | null = null;
  private rectCurrent: { x: number; y: number } | null = null;
  private undoStack: ImageData[] = [];
  private onSaveCallback: ((mask: MaskData) => void) | null = null;

  constructor() {
    this.dialog = qs<HTMLDialogElement>('#mask-dialog');
    this.baseSelect = qs<HTMLSelectElement>('#select-mask-base');
    this.previewCanvas = qs<HTMLCanvasElement>('#mask-preview-canvas');
    const pCtx = this.previewCanvas.getContext('2d');
    if (!pCtx) throw new Error('2D context unavailable');
    this.previewCtx = pCtx;

    this.maskCanvas = document.createElement('canvas');
    const mCtx = this.maskCanvas.getContext('2d');
    if (!mCtx) throw new Error('Offscreen 2D context unavailable');
    this.maskCtx = mCtx;

    this.emptyNotice = qs<HTMLElement>('#mask-empty-notice');
    this.dimsReadout = qs<HTMLElement>('#mask-dimensions-readout');
    this.brushSlider = qs<HTMLInputElement>('#input-mask-brush');
    this.brushOutput = qs<HTMLOutputElement>('#output-mask-brush');

    this.bindEvents();
  }

  private bindEvents(): void {
    qs<HTMLButtonElement>('#btn-close-mask-dialog').addEventListener('click', () => {
      void closeStudioDialog(this.dialog);
    });
    qs<HTMLButtonElement>('#btn-mask-cancel').addEventListener('click', () => {
      void closeStudioDialog(this.dialog);
    });

    this.baseSelect.addEventListener('change', () => {
      const selected = this.assets.find((a) => a.id === this.baseSelect.value);
      if (selected) void this.loadBaseAsset(selected);
    });

    this.brushSlider.addEventListener('input', () => {
      this.brushSize = Number(this.brushSlider.value);
      this.brushOutput.textContent = `${this.brushSize}px`;
    });

    this.dialog.querySelectorAll<HTMLButtonElement>('[data-mask-tool]').forEach((btn) => {
      btn.addEventListener('click', () => {
        this.activeTool = (btn.dataset.maskTool as MaskTool) || 'brush';
        this.dialog.querySelectorAll<HTMLButtonElement>('[data-mask-tool]').forEach((b) => {
          b.classList.toggle('is-active', b === btn);
        });
      });
    });

    qs<HTMLButtonElement>('#btn-mask-undo').addEventListener('click', () => this.undo());
    qs<HTMLButtonElement>('#btn-mask-invert').addEventListener('click', () => this.invertMask());
    qs<HTMLButtonElement>('#btn-mask-clear').addEventListener('click', () => this.clearMask());
    qs<HTMLButtonElement>('#btn-mask-save').addEventListener('click', () => this.handleSave());

    // Pointer drawing on canvas
    this.previewCanvas.addEventListener('pointerdown', (e) => this.onPointerDown(e));
    this.previewCanvas.addEventListener('pointermove', (e) => this.onPointerMove(e));
    window.addEventListener('pointerup', () => this.onPointerUp());
  }

  open(
    assets: ReferenceAsset[],
    initialAssetId: string | undefined,
    existingMask: MaskData | undefined,
    onSave: (mask: MaskData) => void,
  ): void {
    this.assets = assets;
    this.onSaveCallback = onSave;
    this.undoStack = [];

    this.baseSelect.innerHTML = '';
    for (const a of assets) {
      const opt = document.createElement('option');
      opt.value = a.id;
      opt.textContent = `${a.name} (${a.width}×${a.height})`;
      this.baseSelect.appendChild(opt);
    }

    if (assets.length === 0) {
      this.activeAsset = null;
      this.loadedImg = null;
      this.previewCanvas.hidden = true;
      this.emptyNotice.hidden = false;
      this.dimsReadout.textContent = 'ベース画像なし';
      this.dialog.showModal();
      return;
    }

    this.previewCanvas.hidden = false;
    this.emptyNotice.hidden = true;

    const target =
      assets.find((a) => a.id === (existingMask?.baseAssetId ?? initialAssetId)) ?? assets[0];
    this.baseSelect.value = target.id;
    void this.loadBaseAsset(target, existingMask?.baseAssetId === target.id ? existingMask : undefined);
    this.dialog.showModal();
  }

  private async loadBaseAsset(asset: ReferenceAsset, existingMask?: MaskData): Promise<void> {
    this.activeAsset = asset;
    const img = new Image();
    await new Promise<void>((resolve, reject) => {
      img.onload = () => resolve();
      img.onerror = () => reject(new Error('画像読み込み失敗'));
      img.src = asset.dataUrl;
    });

    this.loadedImg = img;
    const w = img.naturalWidth || asset.width || 1024;
    const h = img.naturalHeight || asset.height || 1024;

    this.previewCanvas.width = w;
    this.previewCanvas.height = h;
    this.maskCanvas.width = w;
    this.maskCanvas.height = h;

    // Initialize solid black (preserve everything)
    this.maskCtx.fillStyle = '#000000';
    this.maskCtx.fillRect(0, 0, w, h);

    if (existingMask?.maskDataUrl) {
      const maskImg = new Image();
      await new Promise<void>((resolve) => {
        maskImg.onload = () => resolve();
        maskImg.onerror = () => resolve();
        maskImg.src = existingMask.maskDataUrl;
      });
      this.maskCtx.drawImage(maskImg, 0, 0, w, h);
    }

    this.undoStack = [];
    this.dimsReadout.textContent = `EXACT MATCH: ${w} × ${h} px (Lossless Binary PNG)`;
    this.renderComposite();
  }

  private pushUndo(): void {
    if (!this.activeAsset) return;
    const snapshot = this.maskCtx.getImageData(0, 0, this.maskCanvas.width, this.maskCanvas.height);
    this.undoStack.push(snapshot);
    if (this.undoStack.length > 20) this.undoStack.shift();
  }

  private undo(): void {
    const prev = this.undoStack.pop();
    if (!prev) return;
    this.maskCtx.putImageData(prev, 0, 0);
    this.renderComposite();
  }

  private clearMask(): void {
    if (!this.activeAsset) return;
    this.pushUndo();
    this.maskCtx.fillStyle = '#000000';
    this.maskCtx.fillRect(0, 0, this.maskCanvas.width, this.maskCanvas.height);
    this.renderComposite();
  }

  private invertMask(): void {
    if (!this.activeAsset) return;
    this.pushUndo();
    const imgData = this.maskCtx.getImageData(0, 0, this.maskCanvas.width, this.maskCanvas.height);
    const d = imgData.data;
    for (let i = 0; i < d.length; i += 4) {
      const next = d[i] > 127 ? 0 : 255;
      d[i] = next;
      d[i + 1] = next;
      d[i + 2] = next;
      d[i + 3] = 255;
    }
    this.maskCtx.putImageData(imgData, 0, 0);
    this.renderComposite();
  }

  private getCanvasCoords(e: PointerEvent): { x: number; y: number } {
    const rect = this.previewCanvas.getBoundingClientRect();
    const scaleX = this.previewCanvas.width / rect.width;
    const scaleY = this.previewCanvas.height / rect.height;
    return {
      x: (e.clientX - rect.left) * scaleX,
      y: (e.clientY - rect.top) * scaleY,
    };
  }

  private onPointerDown(e: PointerEvent): void {
    if (!this.activeAsset) return;
    e.preventDefault();
    this.previewCanvas.setPointerCapture(e.pointerId);
    this.pushUndo();
    this.isDrawing = true;
    const pt = this.getCanvasCoords(e);

    if (this.activeTool === 'rect') {
      this.rectStart = pt;
      this.rectCurrent = pt;
      this.renderComposite();
    } else {
      this.lastPoint = pt;
      this.drawStroke(pt, pt);
      this.renderComposite();
    }
  }

  private onPointerMove(e: PointerEvent): void {
    if (!this.isDrawing || !this.activeAsset) return;
    const pt = this.getCanvasCoords(e);

    if (this.activeTool === 'rect') {
      this.rectCurrent = pt;
      this.renderComposite();
    } else if (this.lastPoint) {
      this.drawStroke(this.lastPoint, pt);
      this.lastPoint = pt;
      this.renderComposite();
    }
  }

  private onPointerUp(): void {
    if (!this.isDrawing) return;
    if (this.activeTool === 'rect' && this.rectStart && this.rectCurrent) {
      const x = Math.min(this.rectStart.x, this.rectCurrent.x);
      const y = Math.min(this.rectStart.y, this.rectCurrent.y);
      const w = Math.abs(this.rectCurrent.x - this.rectStart.x);
      const h = Math.abs(this.rectCurrent.y - this.rectStart.y);
      this.maskCtx.fillStyle = '#ffffff';
      this.maskCtx.fillRect(x, y, w, h);
    }
    this.isDrawing = false;
    this.lastPoint = null;
    this.rectStart = null;
    this.rectCurrent = null;
    this.renderComposite();
  }

  private drawStroke(from: { x: number; y: number }, to: { x: number; y: number }): void {
    const scaleFactor = Math.max(1, this.maskCanvas.width / 1024);
    const radius = this.brushSize * scaleFactor;
    this.maskCtx.save();
    this.maskCtx.strokeStyle = this.activeTool === 'eraser' ? '#000000' : '#ffffff';
    this.maskCtx.lineWidth = radius;
    this.maskCtx.lineCap = 'round';
    this.maskCtx.lineJoin = 'round';
    this.maskCtx.beginPath();
    this.maskCtx.moveTo(from.x, from.y);
    this.maskCtx.lineTo(to.x, to.y);
    this.maskCtx.stroke();
    this.maskCtx.restore();
  }

  private renderComposite(): void {
    if (!this.loadedImg) return;
    const w = this.previewCanvas.width;
    const h = this.previewCanvas.height;

    this.previewCtx.clearRect(0, 0, w, h);
    this.previewCtx.drawImage(this.loadedImg, 0, 0, w, h);

    // Tint white mask pixels in high-visibility optical amber
    const maskData = this.maskCtx.getImageData(0, 0, w, h);
    const overlayCanvas = document.createElement('canvas');
    overlayCanvas.width = w;
    overlayCanvas.height = h;
    const oCtx = overlayCanvas.getContext('2d');
    if (oCtx) {
      const tinted = oCtx.createImageData(w, h);
      const src = maskData.data;
      const dst = tinted.data;
      for (let i = 0; i < src.length; i += 4) {
        if (src[i] > 127) {
          dst[i] = 236;
          dst[i + 1] = 178;
          dst[i + 2] = 66;
          dst[i + 3] = 148;
        }
      }
      oCtx.putImageData(tinted, 0, 0);
      this.previewCtx.drawImage(overlayCanvas, 0, 0);
    }

    // Active rectangle rubber-band preview
    if (this.activeTool === 'rect' && this.rectStart && this.rectCurrent) {
      const x = Math.min(this.rectStart.x, this.rectCurrent.x);
      const y = Math.min(this.rectStart.y, this.rectCurrent.y);
      const rw = Math.abs(this.rectCurrent.x - this.rectStart.x);
      const rh = Math.abs(this.rectCurrent.y - this.rectStart.y);
      this.previewCtx.save();
      this.previewCtx.fillStyle = 'rgba(236, 178, 66, 0.35)';
      this.previewCtx.strokeStyle = '#f2c15a';
      this.previewCtx.lineWidth = Math.max(2, w / 420);
      this.previewCtx.fillRect(x, y, rw, rh);
      this.previewCtx.strokeRect(x, y, rw, rh);
      this.previewCtx.restore();
    }
  }

  private handleSave(): void {
    if (!this.activeAsset) {
      showToast('先に参考画像バンクへベース画像を追加してください。', 'warn');
      return;
    }

    // Binarize mask strictly to 0 or 255 (exact Nano Banana 3 hard-mask spec)
    const w = this.maskCanvas.width;
    const h = this.maskCanvas.height;
    const imgData = this.maskCtx.getImageData(0, 0, w, h);
    const d = imgData.data;
    let paintedCount = 0;
    for (let i = 0; i < d.length; i += 4) {
      const isEdit = d[i] > 127;
      if (isEdit) paintedCount++;
      const v = isEdit ? 255 : 0;
      d[i] = v;
      d[i + 1] = v;
      d[i + 2] = v;
      d[i + 3] = 255;
    }
    this.maskCtx.putImageData(imgData, 0, 0);

    if (paintedCount === 0) {
      showToast('編集領域（白）を1箇所以上ペイントしてください。', 'warn');
      return;
    }

    const maskDataUrl = this.maskCanvas.toDataURL('image/png');
    const maskBase64 = maskDataUrl.slice(maskDataUrl.indexOf(',') + 1);

    this.onSaveCallback?.({
      baseAssetId: this.activeAsset.id,
      maskBase64,
      maskDataUrl,
      width: w,
      height: h,
    });

    showToast(`ハードマスクを保存しました (${w}×${h} Lossless PNG)`, 'ok');
    void closeStudioDialog(this.dialog);
  }
}
