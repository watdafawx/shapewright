// Concept mode: describe a build in words (or paste a reference image), a model writes a concept spec, the tool builds
// it with the shape generators, palette and detail passes. The spec stays editable as JSON; changes rebuild.

import { addUsage, callClaude, DEFAULT_MODEL, emptyUsage, formatDollars, MODELS, type ChatMessage, type ImageMediaType, type Usage } from '../concept/claude';
import { generateConcept, refineConcept, reviseConcept, type GenerateResult, type ImageInput } from '../concept/generate';
import { systemPrompt } from '../concept/prompt';
import { issueText, parseConcept, type ConceptSpec } from '../concept/spec';
import type { BlockGrid } from '../gen/types';
import { getBlock } from '../palette';
import type { OpResult } from '../worker/docProtocol';
import type { DocClient } from './docClient';
import { sendToGameButton } from './game';
import { clear, download, h, icon, lsGet, lsSet, safeFileName, toast } from './dom';
import { helpLine } from './form';
import { frameOf } from './frames';
import type { Viewport } from './viewport';

export interface ConceptDeps {
  docs: DocClient;
  viewport: Viewport;
  sendToTools(grid: BlockGrid, name: string): void;
}

const KEY_KEY = 'shapewright.concept.key';
const MODEL_KEY = 'shapewright.concept.model';
const ROUNDS_KEY = 'shapewright.concept.rounds';
const TOTAL_KEY = 'shapewright.concept.totalDollars';
const PROMPT_KEY = 'shapewright.concept.prompt';
const MAX_IMAGE_SIDE = 1280;

const isBlock = (id: string): boolean => !!getBlock(id.includes('[') ? id.slice(0, id.indexOf('[')) : id);

/** Downscale an image file to at most MAX_IMAGE_SIDE and return it as base64 (JPEG keeps requests small). */
async function loadImage(file: File): Promise<{ input: ImageInput; url: string }> {
  const bmp = await createImageBitmap(file);
  const k = Math.min(1, MAX_IMAGE_SIDE / Math.max(bmp.width, bmp.height));
  const w = Math.max(1, Math.round(bmp.width * k)), hgt = Math.max(1, Math.round(bmp.height * k));
  const canvas = document.createElement('canvas');
  canvas.width = w; canvas.height = hgt;
  const ctx = canvas.getContext('2d');
  if (!ctx) throw new Error('No canvas support');
  ctx.fillStyle = '#fff'; ctx.fillRect(0, 0, w, hgt);
  ctx.drawImage(bmp, 0, 0, w, hgt);
  bmp.close();
  const url = canvas.toDataURL('image/jpeg', 0.88);
  const mediaType: ImageMediaType = 'image/jpeg';
  return { input: { mediaType, base64: url.slice(url.indexOf(',') + 1) }, url };
}

export class ConceptMode {
  readonly left = h('div', { class: 'mode-pane' });
  readonly right = h('div', { class: 'mode-pane' });

  private keyInput = h('input', { class: 'input', type: 'password', autocomplete: 'off', spellcheck: 'false', placeholder: 'sk-ant-…', 'aria-label': 'Anthropic API key' });
  private modelSel = h('select', { class: 'input', 'aria-label': 'Model' }, MODELS.map((m) => h('option', { value: m.id, title: m.hint }, m.label)));
  private promptBox = h('textarea', { class: 'input', rows: 5, placeholder: 'A Deep Space Nine style space station: a docking ring around a central tower…', 'aria-label': 'What to build' });
  private roundsSel = h('select', { class: 'input', 'aria-label': 'Look-and-fix rounds' }, [0, 1, 2, 3].map((n) => h('option', { value: String(n), title: 'Rounds where the model looks at its own build next to the reference and fixes it' }, n === 0 ? 'Off' : `${n} round${n === 1 ? '' : 's'}`)));
  private imageInput = h('input', { type: 'file', accept: 'image/*', hidden: true });
  private imageInfo = h('div', { class: 'concept-image', hidden: true });
  private reviseBox = h('input', { class: 'input', type: 'text', placeholder: 'Change it: make the tower taller, use more blue…', 'aria-label': 'Change request' });
  private status = h('p', { class: 'muted small', role: 'status' });
  private problems = h('div', { class: 'problems', role: 'alert', hidden: true });
  private specBox = h('textarea', { class: 'input mono', rows: 22, spellcheck: 'false', 'aria-label': 'Concept spec JSON' });
  private nameInput = h('input', { class: 'input', type: 'text', maxlength: 60, spellcheck: 'false', 'aria-label': 'File name', value: 'shapewright-concept' });
  private info = h('p', { class: 'muted small' });
  private costLine = h('p', { class: 'cost-line small', role: 'status' });
  private runUsage: Usage = emptyUsage();
  private totalDollars = Number(lsGet(TOTAL_KEY)) || 0;
  private buttons: HTMLButtonElement[] = [];
  private genBtn: HTMLButtonElement;
  private reviseBtn: HTMLButtonElement;

  private image: ImageInput | null = null;
  private last: GenerateResult | null = null;
  private result: OpResult | null = null;
  private spec: ConceptSpec | null = null;
  private busy = false;
  private active = false;
  private runId = 0;
  private editTimer = 0;
  private abort: AbortController | null = null;

  constructor(private deps: ConceptDeps) {
    this.keyInput.value = lsGet(KEY_KEY) ?? '';
    this.showCost();
    const savedModel = lsGet(MODEL_KEY);
    this.modelSel.value = MODELS.some((m) => m.id === savedModel) ? savedModel! : DEFAULT_MODEL;
    this.promptBox.value = lsGet(PROMPT_KEY) ?? '';
    this.roundsSel.value = lsGet(ROUNDS_KEY) ?? '2';
    this.roundsSel.addEventListener('change', () => lsSet(ROUNDS_KEY, this.roundsSel.value));
    this.keyInput.addEventListener('change', () => lsSet(KEY_KEY, this.keyInput.value.trim()));
    this.modelSel.addEventListener('change', () => lsSet(MODEL_KEY, this.modelSel.value));
    this.promptBox.addEventListener('input', () => lsSet(PROMPT_KEY, this.promptBox.value));

    const pick = h('button', { class: 'btn', type: 'button', onClick: () => this.imageInput.click() }, icon('upload', 14), h('span', null, 'Reference image'));
    this.imageInput.addEventListener('change', () => { const f = this.imageInput.files?.[0]; if (f) void this.setImage(f); this.imageInput.value = ''; });

    this.genBtn = h('button', { class: 'btn primary', type: 'button', onClick: () => void this.generate() }, icon('wand', 14), h('span', null, 'Generate'));
    this.reviseBtn = h('button', { class: 'btn', type: 'button', disabled: true, onClick: () => void this.revise() }, icon('arrowRight', 14), h('span', null, 'Apply change'));
    this.reviseBox.addEventListener('keydown', (e) => { if (e.key === 'Enter') { e.preventDefault(); void this.revise(); } });

    this.left.append(
      h('section', { class: 'section' }, h('h2', { class: 'section-title' }, 'Concept'), h('div', { class: 'pad-x stack' },
        this.problems,
        h('label', { class: 'prm' }, h('span', { class: 'plabel' }, 'Anthropic API key'), this.keyInput),
        helpLine('The key stays in this browser and is sent only to api.anthropic.com. Each build costs a few cents.'),
        h('label', { class: 'prm' }, h('span', { class: 'plabel' }, 'Model'), this.modelSel),
        h('label', { class: 'prm' }, h('span', { class: 'plabel' }, 'What to build'), this.promptBox),
        h('label', { class: 'prm' }, h('span', { class: 'plabel' }, 'Look and fix'), this.roundsSel),
        h('div', { class: 'btn-row' }, pick), this.imageInfo, this.imageInput,
        h('div', { class: 'btn-row' }, this.genBtn),
        this.status,
        this.costLine,
        h('label', { class: 'prm' }, h('span', { class: 'plabel' }, 'Then change it'), this.reviseBox),
        h('div', { class: 'btn-row' }, this.reviseBtn),
        helpLine('The model writes a spec made of shapes, parts, a block palette and detail passes. If the spec has errors, the model is asked to fix them.'))),
    );

    const btn = (label: string, ic: string, fn: () => void | Promise<void>, primary = false): HTMLButtonElement => {
      const b = h('button', { class: `btn export-btn${primary ? ' primary' : ''}`, type: 'button' }, icon(ic, 14), h('span', null, label));
      b.addEventListener('click', async () => {
        b.disabled = true;
        try { await fn(); } catch (e) { toast(`Failed: ${(e as Error).message}`, 'error', 6000); }
        b.disabled = false;
      });
      this.buttons.push(b);
      return b;
    };
    this.specBox.addEventListener('input', () => this.scheduleEdit());
    this.right.append(h('div', { class: 'pane-pad' },
      h('h3', { class: 'sub first' }, 'Spec'),
      this.specBox,
      helpLine('Edit the JSON by hand and the build updates. The model sees its own last spec when you ask for a change.'),
      h('h3', { class: 'sub' }, 'Export'),
      h('label', { class: 'prm' }, h('span', { class: 'plabel' }, 'File name'), this.nameInput),
      h('div', { class: 'btn-grid' }, btn('Structure .nbt', 'download', () => this.exportAs('nbt'), true), btn('Litematic', 'download', () => this.exportAs('litematic'))),
      sendToGameButton(async () => {
        if (!this.result) { toast('Nothing to send yet', 'info'); return null; }
        const name = safeFileName(this.nameInput.value || 'shapewright-concept');
        return { name, bytes: (await this.deps.docs.export(this.result.grid, 'nbt', name)).bytes };
      }),
      btn('Open in Tools', 'arrowRight', () => this.send()),
      this.info));
  }

  // ---------------------------------------------------------------------------------------------- input

  private async setImage(file: File): Promise<void> {
    try {
      const { input, url } = await loadImage(file);
      this.image = input;
      clear(this.imageInfo);
      this.imageInfo.hidden = false;
      this.imageInfo.append(
        h('img', { src: url, alt: 'Reference image', style: 'max-width:100%;max-height:140px;border-radius:6px' }),
        h('button', { class: 'btn', type: 'button', onClick: () => { this.image = null; this.imageInfo.hidden = true; clear(this.imageInfo); } }, icon('trash', 14), h('span', null, 'Remove image')));
    } catch (e) { toast(`Could not read that image: ${(e as Error).message}`, 'error', 5000); }
  }

  private setBusy(b: boolean): void {
    this.busy = b;
    this.genBtn.disabled = b;
    this.reviseBtn.disabled = b || !this.last;
  }

  private showProblems(title: string, lines: string[]): void {
    clear(this.problems);
    this.problems.hidden = lines.length === 0;
    if (lines.length) this.problems.append(h('strong', null, title), h('ul', null, lines.map((x) => h('li', null, x))));
  }

  private ask = (messages: ChatMessage[]): Promise<string> => {
    const apiKey = this.keyInput.value.trim();
    if (!apiKey) throw new Error('Paste your Anthropic API key first');
    lsSet(KEY_KEY, apiKey);
    return callClaude({ apiKey, model: this.modelSel.value, system: systemPrompt(), messages, signal: this.abort?.signal }).then((r) => {
      const model = this.modelSel.value;
      addUsage(this.runUsage, model, r);
      this.totalDollars += (this.runUsage.dollars - this.lastRunDollars);
      this.lastRunDollars = this.runUsage.dollars;
      lsSet(TOTAL_KEY, String(this.totalDollars));
      this.showCost();
      this.info.textContent = `Last call: ${r.inputTokens.toLocaleString()} in (${r.cacheReadTokens.toLocaleString()} cached), ${r.outputTokens.toLocaleString()} out.`;
      return r.text;
    });
  };

  // ---------------------------------------------------------------------------------------------- generate

  private async generate(): Promise<void> {
    const prompt = this.promptBox.value.trim();
    if (!prompt && !this.image) { toast('Describe what to build or add a reference image', 'info'); return; }
    await this.run(() => generateConcept({ prompt, image: this.image, ask: this.ask, parse: { isBlock }, onStatus: (m) => { this.status.textContent = m; } }));
  }

  private async revise(): Promise<void> {
    const instruction = this.reviseBox.value.trim();
    if (!instruction || !this.last) return;
    const previous = this.last;
    await this.run(() => reviseConcept({ previous, instruction, ask: this.ask, parse: { isBlock }, onStatus: (m) => { this.status.textContent = m; } }));
    this.reviseBox.value = '';
  }

  private lastRunDollars = 0;

  private showCost(): void {
    const u = this.runUsage;
    this.costLine.textContent = u.calls === 0 ? `All builds so far: ${formatDollars(this.totalDollars)}`
      : `This build: ${formatDollars(u.dollars)} (${u.calls} call${u.calls === 1 ? '' : 's'}, ${(u.inputTokens + u.cacheReadTokens + u.cacheWriteTokens).toLocaleString()} in, ${u.outputTokens.toLocaleString()} out) · All builds: ${formatDollars(this.totalDollars)}`;
  }

  private async run(go: () => Promise<GenerateResult>): Promise<void> {
    if (this.busy) return;
    this.runUsage = emptyUsage();
    this.lastRunDollars = 0;
    this.abort = new AbortController();
    this.setBusy(true);
    this.showProblems('', []);
    try {
      const r = await go();
      if (!r.spec) {
        this.showProblems('The model\'s answer could not be used:', issueText(r.issues).split('\n').filter(Boolean));
        this.status.textContent = `Failed after ${r.rounds} attempt(s).`;
        return;
      }
      this.last = r;
      this.spec = r.spec;
      this.specBox.value = JSON.stringify(r.spec, null, 2);
      const fixes = r.issues.filter((i) => !i.fatal);
      if (fixes.length) this.showProblems('Adjusted automatically:', fixes.map((i) => `${i.path}: ${i.message}`));
      this.status.textContent = `Done in ${r.rounds} model call${r.rounds === 1 ? '' : 's'}.`;
      if (r.spec.name) this.nameInput.value = safeFileName(r.spec.name);
      await this.build(true);
      await this.refine(r);
    } catch (e) {
      const err = e as Error;
      if (err.name !== 'AbortError') { this.status.textContent = ''; this.showProblems('Could not ask the model:', [err.message]); }
    } finally {
      this.abort = null;
      this.setBusy(false);
    }
  }

  /** Look-and-fix: only with a reference image (that is what the build is compared against). */
  private async refine(r: GenerateResult): Promise<void> {
    const rounds = Number(this.roundsSel.value) || 0;
    if (!rounds || !this.image || !r.spec) return;
    const render = async (spec: ConceptSpec): Promise<ImageInput> => {
      const res = await this.deps.docs.run({ k: 'concept', spec, view: true }, 'concept-render');
      if (!res?.view) throw new Error('Could not render the build');
      this.deps.viewport.show(frameOf(res.view));
      return this.deps.viewport.captureSheet(['iso', 'front', 'right', 'top']);
    };
    const out = await refineConcept({
      request: this.promptBox.value.trim(), reference: this.image, start: r.spec, rounds, render, ask: this.ask, parse: { isBlock },
      onStatus: (m) => { this.status.textContent = m; },
      onBest: (spec) => { this.spec = spec; this.specBox.value = JSON.stringify(spec, null, 2); },
    });
    this.spec = out.spec;
    this.specBox.value = JSON.stringify(out.spec, null, 2);
    this.last = { ...r, spec: out.spec, messages: [r.messages[0], { role: 'assistant', content: JSON.stringify(out.spec) }] };
    await this.build(true);
    this.status.textContent = `Done. ${out.improved} of ${rounds} fix round${rounds === 1 ? '' : 's'} improved the build (${out.log.join('; ')}).`;
  }

  // ---------------------------------------------------------------------------------------------- build + edit

  private scheduleEdit(): void {
    if (this.editTimer) window.clearTimeout(this.editTimer);
    this.editTimer = window.setTimeout(() => { this.editTimer = 0; void this.applyEdit(); }, 500);
  }

  private async applyEdit(): Promise<void> {
    let raw: unknown;
    try { raw = JSON.parse(this.specBox.value); } catch (e) { this.showProblems('The JSON is not valid yet:', [(e as Error).message]); return; }
    const { spec, issues } = parseConcept(raw, { isBlock });
    if (!spec) { this.showProblems('The spec cannot be built:', issueText(issues).split('\n').filter(Boolean)); return; }
    this.spec = spec;
    this.showProblems('Adjusted automatically:', issues.filter((i) => !i.fatal).map((i) => `${i.path}: ${i.message}`));
    await this.build(false);
  }

  private async build(fit: boolean): Promise<void> {
    if (!this.spec || !this.active) return;
    const id = ++this.runId;
    try {
      const r = await this.deps.docs.run({ k: 'concept', spec: this.spec, view: true }, 'concept');
      if (!r || id !== this.runId) return;
      this.result = r;
      this.status.textContent = r.message;
      if (r.view) {
        this.deps.viewport.show(frameOf(r.view));
        if (fit) this.deps.viewport.view.fitToContent();
      }
    } catch (e) {
      this.showProblems('Could not build:', [(e as Error).message]);
    }
  }

  // ---------------------------------------------------------------------------------------------- actions

  private async exportAs(format: 'nbt' | 'litematic'): Promise<void> {
    if (!this.result) { toast('Generate a build first', 'info'); return; }
    const name = safeFileName(this.nameInput.value || 'shapewright-concept');
    const r = await this.deps.docs.export(this.result.grid, format, name);
    download(`${name}.${format}`, r.bytes as Uint8Array<ArrayBuffer>);
    toast(`${format === 'nbt' ? 'Structure' : 'Litematic'} saved (${r.blocks.toLocaleString()} blocks)`, 'ok');
  }

  private async send(): Promise<void> {
    if (!this.result) { toast('Generate a build first', 'info'); return; }
    this.deps.sendToTools(this.result.grid, safeFileName(this.nameInput.value || 'shapewright-concept'));
  }

  // ---------------------------------------------------------------------------------------------- mode API

  setHistoryListener(_fn: () => void): void { /* no undo here: the spec JSON is the history */ }
  get canUndo(): boolean { return false; }
  get canRedo(): boolean { return false; }
  undo(): void {}
  redo(): void {}

  activate(): void {
    this.active = true;
    if (this.spec) void this.build(true);
  }
  deactivate(): void { this.active = false; this.abort?.abort(); }
}
