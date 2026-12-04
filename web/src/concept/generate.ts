/**
 * Prompt -> spec, with a repair loop: when the model's answer cannot be built, it is shown the list of problems
 * and asked again (up to `maxRepairs` times). Pure: the model call is injected, so tests use a fake model.
 */

import type { ChatMessage, ContentBlock, ImageMediaType } from './claude';
import { measureText } from './measure';
import { compareText, critiqueText, repairMessage, requestMessage } from './prompt';
import { issueText, parseConcept, type ConceptSpec, type Issue, type ParseOptions } from './spec';

export interface ImageInput { mediaType: ImageMediaType; base64: string }

export interface GenerateOptions {
  prompt: string;
  image?: ImageInput | null;
  /** one model call: the whole conversation so far -> the model's reply text */
  ask: (messages: ChatMessage[]) => Promise<string>;
  parse?: ParseOptions;
  maxRepairs?: number;
  /** progress for the UI: "Asking the model", "Fixing 2 problems", ... */
  onStatus?: (message: string) => void;
}

export interface GenerateResult {
  spec: ConceptSpec | null;
  /** problems in the final answer (fixes that were applied, or why it failed) */
  issues: Issue[];
  /** model calls made */
  rounds: number;
  /** the conversation, for follow-up requests */
  messages: ChatMessage[];
  /** the model's last reply, as text */
  lastReply: string;
}

function userContent(prompt: string, image: ImageInput | null | undefined): string | ContentBlock[] {
  const text = requestMessage(prompt, !!image);
  if (!image) return text;
  return [{ type: 'image', source: { type: 'base64', media_type: image.mediaType, data: image.base64 } }, { type: 'text', text }];
}

/** Problems worth sending back to the model: everything fatal, or any fix that changed something visible. */
function repairable(issues: readonly Issue[]): boolean {
  return issues.some((i) => i.fatal);
}

export async function generateConcept(o: GenerateOptions): Promise<GenerateResult> {
  const maxRepairs = o.maxRepairs ?? 2;
  const messages: ChatMessage[] = [{ role: 'user', content: userContent(o.prompt, o.image) }];
  let rounds = 0;
  let reply = '';
  let result: { spec: ConceptSpec | null; issues: Issue[] } = { spec: null, issues: [] };
  for (;;) {
    o.onStatus?.(rounds === 0 ? 'Asking the model…' : `Asking the model to fix ${result.issues.filter((i) => i.fatal).length} problem(s)…`);
    reply = await o.ask(messages);
    rounds++;
    messages.push({ role: 'assistant', content: reply });
    result = parseConcept(reply, o.parse);
    if (result.spec && !repairable(result.issues)) break;
    if (rounds > maxRepairs) break;
    messages.push({ role: 'user', content: repairMessage(issueText(result.issues)) });
  }
  return { spec: result.spec, issues: result.issues, rounds, messages, lastReply: reply };
}

/** A follow-up on an existing build ("make the tower taller"): the model sees its own last spec and the request. */
export async function reviseConcept(o: Omit<GenerateOptions, 'image' | 'prompt'> & { previous: GenerateResult; instruction: string }): Promise<GenerateResult> {
  const maxRepairs = o.maxRepairs ?? 2;
  const messages: ChatMessage[] = [...o.previous.messages, { role: 'user', content: `Change the build: ${o.instruction.trim()}\nSend the complete updated JSON spec (JSON only).` }];
  let rounds = 0;
  let reply = '';
  let result: { spec: ConceptSpec | null; issues: Issue[] } = { spec: null, issues: [] };
  for (;;) {
    o.onStatus?.(rounds === 0 ? 'Asking the model…' : 'Asking the model to fix problems…');
    reply = await o.ask(messages);
    rounds++;
    messages.push({ role: 'assistant', content: reply });
    result = parseConcept(reply, o.parse);
    if (result.spec && !repairable(result.issues)) break;
    if (rounds > maxRepairs) break;
    messages.push({ role: 'user', content: repairMessage(issueText(result.issues)) });
  }
  return { spec: result.spec, issues: result.issues, rounds, messages, lastReply: reply };
}

// ------------------------------------------------------------------------------------------------ look-and-fix

export interface RefineOptions {
  /** the original words (may be empty when only an image was given) */
  request: string;
  reference: ImageInput;
  start: ConceptSpec;
  /** how many critique rounds to run (each is up to 2 model calls plus a comparison) */
  rounds?: number;
  /** build and photograph a spec from several angles */
  render: (spec: ConceptSpec) => Promise<ImageInput>;
  ask: (messages: ChatMessage[]) => Promise<string>;
  parse?: ParseOptions;
  onStatus?: (message: string) => void;
  /** called whenever the best spec changes, so the UI can show it at once */
  onBest?: (spec: ConceptSpec, round: number) => void;
}

export interface RefineResult { spec: ConceptSpec; log: string[]; improved: number }

const img = (i: ImageInput): ContentBlock => ({ type: 'image', source: { type: 'base64', media_type: i.mediaType, data: i.base64 } });

export async function refineConcept(o: RefineOptions): Promise<RefineResult> {
  const rounds = o.rounds ?? 2;
  const log: string[] = [];
  let best = o.start;
  let bestImg = await o.render(best);
  let improved = 0;
  for (let r = 1; r <= rounds; r++) {
    o.onStatus?.(`Round ${r} of ${rounds}: looking at the build…`);
    const critique: ContentBlock[] = [
      { type: 'text', text: 'REFERENCE:' }, img(o.reference),
      { type: 'text', text: 'CURRENT BUILD:' }, img(bestImg),
      { type: 'text', text: critiqueText(JSON.stringify(best), measureText(best), o.request) },
    ];
    const g = await generateConcept2([{ role: 'user', content: critique }], o);
    if (!g.spec) { log.push(`round ${r}: no usable answer`); continue; }
    const cand = g.spec;
    o.onStatus?.(`Round ${r} of ${rounds}: comparing…`);
    const candImg = await o.render(cand);
    // alternate which build is "A" so a bias toward the first image cannot always win
    const candIsB = r % 2 === 1;
    const cmp: ContentBlock[] = [
      { type: 'text', text: compareText(o.request) }, img(o.reference),
      { type: 'text', text: 'Build A:' }, img(candIsB ? bestImg : candImg),
      { type: 'text', text: 'Build B:' }, img(candIsB ? candImg : bestImg),
    ];
    const verdict = (await o.ask([{ role: 'user', content: cmp }])).trim().toUpperCase();
    const pickedB = /^B\b|^B$/.test(verdict) || (!/^A\b|^A$/.test(verdict) && /\bB\b/.test(verdict));
    const candWins = candIsB ? pickedB : !pickedB;
    log.push(`round ${r}: ${candWins ? 'better, kept' : 'not better, discarded'}`);
    if (candWins) { best = cand; bestImg = candImg; improved++; o.onBest?.(best, r); }
  }
  return { spec: best, log, improved };
}

/** Like generateConcept, from an arbitrary starting conversation. */
async function generateConcept2(start: ChatMessage[], o: RefineOptions): Promise<GenerateResult> {
  const messages = [...start];
  const maxRepairs = 1;
  let rounds = 0;
  let reply = '';
  let result: { spec: ConceptSpec | null; issues: Issue[] } = { spec: null, issues: [] };
  for (;;) {
    reply = await o.ask(messages);
    rounds++;
    messages.push({ role: 'assistant', content: reply });
    result = parseConcept(reply, o.parse);
    if (result.spec && !repairable(result.issues)) break;
    if (rounds > maxRepairs) break;
    messages.push({ role: 'user', content: repairMessage(issueText(result.issues)) });
  }
  return { spec: result.spec, issues: result.issues, rounds, messages, lastReply: reply };
}
