/**
 * Headless Concept run: prompt (+ reference image) -> model -> spec -> build -> look-and-fix, no browser.
 *
 *   npx vite-node scripts/concept-run.ts -- --prompt "a lantern house" --image ref.jpg --out ../tmp/run1 [--model claude-sonnet-5-5] [--rounds 2]
 *
 * The API key is read from %USERPROFILE%\.shapewright\anthropic.key (or ANTHROPIC_API_KEY). It is never printed.
 * Writes sheet-round0.png ... , spec.json and a cost summary into --out.
 */

import { mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { homedir } from 'node:os';
import { extname, join } from 'node:path';
import { addUsage, callClaude, DEFAULT_MODEL, emptyUsage, formatDollars, type ImageMediaType } from '../src/concept/claude';
import { buildConcept } from '../src/concept/build';
import { generateConcept, refineConcept, type ImageInput } from '../src/concept/generate';
import { systemPrompt } from '../src/concept/prompt';
import type { ConceptSpec } from '../src/concept/spec';
import { encodePng, renderSheet, renderView } from '../src/concept/softrender';
import { getBlock, setBlocks, type BlockInfo } from '../src/palette';
import { viewOf } from '../src/worker/docops';

const arg = (name: string, fallback = ''): string => {
  const i = process.argv.indexOf(`--${name}`);
  return i >= 0 && process.argv[i + 1] ? process.argv[i + 1] : fallback;
};

function apiKey(): string {
  if (process.env.ANTHROPIC_API_KEY) return process.env.ANTHROPIC_API_KEY.trim();
  return readFileSync(join(homedir(), '.shapewright', 'anthropic.key'), 'utf8').trim();
}

const MEDIA: Record<string, ImageMediaType> = { '.png': 'image/png', '.jpg': 'image/jpeg', '.jpeg': 'image/jpeg', '.webp': 'image/webp', '.gif': 'image/gif' };

async function one(tag: string, out: string, o: { prompt: string; image: ImageInput | null; model: string; rounds: number }) {
  mkdirSync(out, { recursive: true });
  const key = apiKey();
  const usage = emptyUsage();
  const isBlock = (id: string): boolean => !!getBlock(id.includes('[') ? id.slice(0, id.indexOf('[')) : id);
  const system = systemPrompt();
  const log = (m: string): void => console.log(`[${tag}] ${m}`);
  const ask = async (messages: Parameters<typeof callClaude>[0]['messages']): Promise<string> => {
    const r = await callClaude({ apiKey: key, model: o.model, system, messages });
    addUsage(usage, o.model, r);
    return r.text;
  };
  const { prompt, image, rounds } = o;
  const g = await generateConcept({ prompt, image, ask, parse: { isBlock } });
  if (!g.spec) { log('no usable spec'); return { usage, iso: null, summary: 'no spec' }; }
  let sheetN = 0;
  const render = async (spec: ConceptSpec): Promise<ImageInput> => {
    const grid = buildConcept(spec).grid;
    const png = encodePng(renderSheet(viewOf(grid).mesh));
    writeFileSync(join(out, `sheet-${sheetN++}.png`), png);
    return { mediaType: 'image/png', base64: Buffer.from(png).toString('base64') };
  };
  let spec = g.spec;
  let steps: string[] = [];
  if (image && rounds > 0) {
    const r = await refineConcept({ request: prompt, reference: image, start: spec, rounds, render, ask, parse: { isBlock } });
    spec = r.spec; steps = r.log;
  } else await render(spec);
  const final = buildConcept(spec).grid;
  const mesh = viewOf(final).mesh;
  writeFileSync(join(out, 'spec.json'), JSON.stringify(spec, null, 2));
  writeFileSync(join(out, 'final.png'), encodePng(renderSheet(mesh)));
  const summary = `${final.size.join('x')}, ${steps.join('; ') || 'no fix rounds'}`;
  log(`done: ${summary}; ${formatDollars(usage.dollars)}`);
  return { usage, iso: renderView(mesh, 'iso', 400), summary };
}

async function main(): Promise<void> {
  setBlocks(JSON.parse(readFileSync(join(__dirname, '..', 'public', 'blocks', 'blocks.json'), 'utf8')) as BlockInfo[]);
  const out = arg('out', 'concept-out');
  const runs = Math.max(1, Number(arg('runs', '1')));
  const o = { prompt: arg('prompt'), model: arg('model', DEFAULT_MODEL), rounds: Number(arg('rounds', '2')), image: null as ImageInput | null };
  const imagePath = arg('image');
  if (imagePath) {
    const media = MEDIA[extname(imagePath).toLowerCase()];
    if (!media) throw new Error(`Unsupported image type: ${imagePath}`);
    o.image = { mediaType: media, base64: readFileSync(imagePath).toString('base64') };
  }
  console.log(`model ${o.model}, ${o.image ? 'with' : 'no'} reference, ${o.rounds} fix round(s), ${runs} run(s)`);
  const results = await Promise.all(Array.from({ length: runs }, (_, i) => one(`run${i + 1}`, runs > 1 ? join(out, `run${i + 1}`) : out, o)));
  const total = emptyUsage();
  for (const r of results) { total.calls += r.usage.calls; total.dollars += r.usage.dollars; }
  const isos = results.filter((r) => r.iso).map((r) => r.iso!);
  if (runs > 1 && isos.length) {
    const cell = 400, w = isos.length * cell;
    const data = new Uint8Array(w * cell * 4);
    isos.forEach((im, i) => { for (let y = 0; y < cell; y++) data.set(im.data.subarray(y * cell * 4, (y + 1) * cell * 4), (y * w + i * cell) * 4); });
    writeFileSync(join(out, 'compare.png'), encodePng({ width: w, height: cell, data }));
  }
  console.log(`total ${formatDollars(total.dollars)} for ${total.calls} calls`);
  console.log(`output: ${out}`);
}

main().catch((e: Error) => { console.error(`FAILED: ${e.message}`); process.exit(1); });
