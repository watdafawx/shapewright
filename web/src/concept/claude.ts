/**
 * Minimal Anthropic Messages API client for the browser. The user's own API key stays in their browser and goes
 * only to api.anthropic.com. Pure apart from `fetch`, which can be injected for tests.
 */

export interface ModelChoice { id: string; label: string; hint: string }

export const MODELS: readonly ModelChoice[] = [
  { id: 'claude-sonnet-5-5', label: 'Sonnet 5.5', hint: 'Best balance: good designs at a moderate price' },
  { id: 'claude-haiku-5-5', label: 'Haiku 5.5', hint: 'Cheapest and fastest; designs are simpler' },
  { id: 'claude-opus-5-5', label: 'Opus 5.5', hint: 'Best designs; the most expensive by far' },
];
export const DEFAULT_MODEL = MODELS[0].id;

/** US dollars per million tokens: input, output; cache reads cost 5% of input, cache writes (5 min) 125% of it. */
export const PRICES: Record<string, { input: number; output: number }> = {
  'claude-sonnet-5-5': { input: 2, output: 10 },
  'claude-haiku-5-5': { input: 0.1, output: 0.5 }, // prompts over 100K tokens cost more; builds stay far below that
  'claude-opus-5-5': { input: 4, output: 20 },
};
const CACHE_READ = 0.05, CACHE_WRITE = 1.25;

export interface Usage { calls: number; inputTokens: number; outputTokens: number; cacheReadTokens: number; cacheWriteTokens: number; dollars: number }
export const emptyUsage = (): Usage => ({ calls: 0, inputTokens: 0, outputTokens: 0, cacheReadTokens: 0, cacheWriteTokens: 0, dollars: 0 });

/** Cost of one reply, in dollars (0 for a model with no known price). */
export function costOf(model: string, r: Pick<ClaudeReply, 'inputTokens' | 'outputTokens' | 'cacheReadTokens' | 'cacheWriteTokens'>): number {
  const p = PRICES[model];
  if (!p) return 0;
  return (r.inputTokens * p.input + r.cacheReadTokens * p.input * CACHE_READ + r.cacheWriteTokens * p.input * CACHE_WRITE + r.outputTokens * p.output) / 1e6;
}

export function addUsage(u: Usage, model: string, r: ClaudeReply): void {
  u.calls++; u.inputTokens += r.inputTokens; u.outputTokens += r.outputTokens; u.cacheReadTokens += r.cacheReadTokens; u.cacheWriteTokens += r.cacheWriteTokens;
  u.dollars += costOf(model, r);
}

export function formatDollars(d: number): string {
  if (d <= 0) return '$0';
  return `$${d.toFixed(d < 0.1 ? 3 : 2)}`;
}

export type ImageMediaType = 'image/png' | 'image/jpeg' | 'image/webp' | 'image/gif';
export type ContentBlock =
  | { type: 'text'; text: string }
  | { type: 'image'; source: { type: 'base64'; media_type: ImageMediaType; data: string } };
export interface ChatMessage { role: 'user' | 'assistant'; content: string | ContentBlock[] }

export interface ClaudeOptions {
  apiKey: string;
  model: string;
  system: string;
  messages: ChatMessage[];
  maxTokens?: number;
  signal?: AbortSignal;
  fetchImpl?: typeof fetch;
}

export interface ClaudeReply {
  text: string;
  inputTokens: number;
  outputTokens: number;
  cacheReadTokens: number;
  cacheWriteTokens: number;
  stopReason: string;
}

export class ClaudeError extends Error {
  constructor(message: string, readonly status: number) { super(message); this.name = 'ClaudeError'; }
}

const ENDPOINT = 'https://api.anthropic.com/v1/messages';

function describeFailure(status: number, body: string): string {
  let detail = '';
  try {
    const j = JSON.parse(body) as { error?: { message?: string } };
    detail = j.error?.message ?? '';
  } catch { detail = body.slice(0, 200); }
  if (status === 401) return 'The API key was rejected. Check that it is a valid Anthropic API key.';
  if (status === 403) return `Access denied${detail ? `: ${detail}` : ''}.`;
  if (status === 404) return `Model not found${detail ? `: ${detail}` : ''}.`;
  if (status === 413) return 'The request was too large (try a smaller image).';
  if (status === 429) return 'Rate limited or out of credit. Wait a moment, or check your Anthropic usage limits.';
  if (status >= 500) return `Anthropic is having trouble (${status}). Try again.`;
  return `Request failed (${status})${detail ? `: ${detail}` : ''}.`;
}

export async function callClaude(o: ClaudeOptions): Promise<ClaudeReply> {
  const f = o.fetchImpl ?? fetch;
  let res: Response;
  try {
    res = await f(ENDPOINT, {
      method: 'POST',
      signal: o.signal,
      headers: {
        'content-type': 'application/json',
        'x-api-key': o.apiKey.trim(),
        'anthropic-version': '2023-06-01',
        // required for calls straight from a web page; the key is the user's own and stays in their browser
        'anthropic-dangerous-direct-browser-access': 'true',
      },
      body: JSON.stringify({
        model: o.model,
        max_tokens: o.maxTokens ?? 8000,
        // the system prompt is identical for every request, so it is cached
        system: [{ type: 'text', text: o.system, cache_control: { type: 'ephemeral' } }],
        messages: o.messages,
      }),
    });
  } catch (e) {
    if (e instanceof DOMException && e.name === 'AbortError') throw e;
    throw new ClaudeError('Could not reach api.anthropic.com. Check your connection and any ad or privacy blocker.', 0);
  }
  const raw = await res.text();
  if (!res.ok) throw new ClaudeError(describeFailure(res.status, raw), res.status);
  let j: { content?: { type: string; text?: string }[]; usage?: { input_tokens?: number; output_tokens?: number; cache_read_input_tokens?: number; cache_creation_input_tokens?: number }; stop_reason?: string };
  try { j = JSON.parse(raw); } catch { throw new ClaudeError('The reply was not valid JSON.', res.status); }
  const text = (j.content ?? []).filter((b) => b.type === 'text').map((b) => b.text ?? '').join('');
  return {
    text,
    inputTokens: j.usage?.input_tokens ?? 0,
    outputTokens: j.usage?.output_tokens ?? 0,
    cacheReadTokens: j.usage?.cache_read_input_tokens ?? 0,
    cacheWriteTokens: j.usage?.cache_creation_input_tokens ?? 0,
    stopReason: j.stop_reason ?? '',
  };
}
