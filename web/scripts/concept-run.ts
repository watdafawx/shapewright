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
import { encodePng, renderSheet } from '../src/concept/softrender';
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

async function main(): Promise<void> {
  setBlocks(JSON.parse(readFileSync(join(__dirname, "..", "public", "blocks", "blocks.json"), "utf8")) as BlockInfo[]);
  const prompt = arg('prompt');
  const imagePath = arg('image');
  const out = arg('out', 'concept-out');
  const model = arg('model', DEFAULT_MODEL);
  const rounds = Number(arg('rounds', '2'));
  mkdirSync(out, { recursive: true });
  const key = apiKey();
  const usage = emptyUsage();
  const isBlock = (id: string): boolean => !!getBlock(id.includes('[') ? id.slice(0, id.indexOf('[')) : id);
  const system = systemPrompt();
  const ask = async (messages: Parameters<typeof callClaude>[0]['messages']): Promise<string> => {
    const r = await callClaude({ apiKey: key, model, system, messages });
    addUsage(usage, model, r);
    console.log(`  call ${usage.calls}: ${r.inputTokens} in (${r.cacheReadTokens} cached), ${r.outputTokens} out, running ${formatDollars(usage.dollars)}`);
    return r.text;
  };

  let image: ImageInput | null = null;
  if (imagePath) {
    const media = MEDIA[extname(imagePath).toLowerCase()];
    if (!media) throw new Error(`Unsupported image type: ${imagePath}`);
    image = { mediaType: media, base64: readFileSync(imagePath).toString('base64') };
  }

  console.log(`model ${model}, ${image ? 'with' : 'no'} reference, ${rounds} fix round(s)`);
  const g = await generateConcept({ prompt, image, ask, parse: { isBlock }, onStatus: (m) => console.log(m) });
  if (!g.spec) { console.error('No usable spec:', g.issues); process.exit(1); }
  let sheetN = 0;
  const render = async (spec: ConceptSpec): Promise<ImageInput> => {
    const grid = buildConcept(spec).grid;
    const png = encodePng(renderSheet(viewOf(grid).mesh));
    writeFileSync(join(out, `sheet-${sheetN++}.png`), png);
    return { mediaType: 'image/png', base64: Buffer.from(png).toString('base64') };
  };
  let spec = g.spec;
  let log: string[] = [];
  if (image && rounds > 0) {
    const r = await refineConcept({ request: prompt, reference: image, start: spec, rounds, render, ask, parse: { isBlock }, onStatus: (m) => console.log(m) });
    spec = r.spec; log = r.log;
  } else await render(spec);
  const final = buildConcept(spec).grid;
  writeFileSync(join(out, 'spec.json'), JSON.stringify(spec, null, 2));
  writeFileSync(join(out, 'final.png'), encodePng(renderSheet(viewOf(final).mesh)));
  console.log(`done: ${final.size.join('x')}, ${log.join('; ') || 'no fix rounds'}`);
  console.log(`cost ${formatDollars(usage.dollars)} for ${usage.calls} calls (${usage.inputTokens + usage.cacheReadTokens + usage.cacheWriteTokens} in, ${usage.outputTokens} out)`);
  console.log(`output: ${out}`);
}

main().catch((e: Error) => { console.error(`FAILED: ${e.message}`); process.exit(1); });
