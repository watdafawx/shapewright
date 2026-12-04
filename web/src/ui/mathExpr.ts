// Tiny safe calculator for number fields: + - * / % ^ and parentheses, unary minus, decimals. No eval, no Function.
// Anything else (letters, other symbols, division by zero, overflow) is invalid and returns null.

const MAX_LEN = 200;
const MAX_DEPTH = 32;

export function evalMath(input: string): number | null {
  const s = input.replace(/×/g, '*').replace(/÷/g, '/').replace(/−/g, '-').trim();
  if (s === '' || s.length > MAX_LEN) return null;
  let i = 0;
  let depth = 0;
  const ws = (): void => { while (i < s.length && (s[i] === ' ' || s[i] === '\t')) i++; };
  const fail = (): never => { throw new SyntaxError('bad expression'); };

  const number = (): number => {
    const m = /^(?:\d+\.?\d*|\.\d+)(?:[eE][+-]?\d+)?/.exec(s.slice(i));
    if (!m) return fail();
    i += m[0].length;
    return Number(m[0]);
  };
  const atom = (): number => {
    ws();
    if (s[i] === '(') {
      if (++depth > MAX_DEPTH) fail();
      i++;
      const v = expr();
      ws();
      if (s[i] !== ')') fail();
      i++; depth--;
      return v;
    }
    return number();
  };
  const unary = (): number => {
    ws();
    if (s[i] === '-') { i++; if (++depth > MAX_DEPTH) fail(); const v = -unary(); depth--; return v; }
    if (s[i] === '+') { i++; if (++depth > MAX_DEPTH) fail(); const v = unary(); depth--; return v; }
    return power();
  };
  const power = (): number => {
    const base = atom();
    ws();
    if (s[i] === '^') { i++; if (++depth > MAX_DEPTH) fail(); const e = unary(); depth--; return Math.pow(base, e); }
    return base;
  };
  const term = (): number => {
    let v = unary();
    for (;;) {
      ws();
      const c = s[i];
      if (c === '*') { i++; v *= unary(); }
      else if (c === '/') { i++; v /= unary(); }
      else if (c === '%') { i++; v %= unary(); }
      else return v;
    }
  };
  function expr(): number {
    let v = term();
    for (;;) {
      ws();
      const c = s[i];
      if (c === '+') { i++; v += term(); }
      else if (c === '-') { i++; v -= term(); }
      else return v;
    }
  }

  try {
    const v = expr();
    ws();
    if (i !== s.length) return null;
    return Number.isFinite(v) ? v : null;
  } catch (e) {
    if (e instanceof SyntaxError) return null;
    throw e;
  }
}

/** Scrub arithmetic: `px` of horizontal drag at 4 px per step; shift = x10, alt = x0.1 (only when decimals are allowed). */
export function scrubDelta(px: number, step: number, mods: { shift: boolean; alt: boolean }, integer: boolean): number {
  const mult = mods.shift ? 10 : mods.alt && !integer ? 0.1 : 1;
  return (px / 4) * step * mult;
}
