/** Numeric evaluators are callable and retain Java's Fn.eval API. */
export interface Fn {
  (x: number, y: number, z: number): number;
  eval(x: number, y: number, z: number): number;
}
export interface Parsed { diff: Fn; rhs: Fn; relation: '' | '=' | '<' | '>'; }
export class ParseException extends Error {
  constructor(message: string) { super(message); this.name = 'ParseException'; }
}

const functions = new Set('sin cos tan asin acos atan sinh cosh tanh sqrt cbrt abs exp ln log floor ceil round sign mod min max atan2 pow noise hash'.split(' '));
const names: Record<string, string> = { pi: 'Math.PI', tau: '(Math.PI*2)', e: 'Math.E', x: 'x', y: 'y', z: 'z' };
const letter = (c: string) => !!c && /\p{L}/u.test(c);
const digit = (c: string) => !!c && /\p{Nd}/u.test(c);

// Unsigned high half of a 32x32 product, computed without rounding a 64-bit double.
function mulHigh(a: number, b: number): number {
  const al = a & 65535, ah = a >>> 16, bl = b & 65535, bh = b >>> 16;
  const middle = ah * bl + (al * bl >>> 16);
  return (ah * bh + Math.floor(middle / 65536) + Math.floor(((middle & 65535) + al * bh) / 65536)) >>> 0;
}
function longLow(n: number): number {
  return n >= 9223372036854775808 ? 0xffffffff : n <= -9223372036854775808 ? 0 : Math.trunc(n) >>> 0;
}
function longHigh(n: number): number {
  return n >= 9223372036854775808 ? 0x7fffffff : n <= -9223372036854775808 ? 0x80000000 : Math.floor(Math.trunc(n) / 4294967296) >>> 0;
}

/** Java long arithmetic, including narrowing casts, logical shifts and overflow. */
export function hash01(x: number, y: number, z: number): number {
  const a = 374761393, b = 668265263, c = 2147483647, d = 1274126177;
  const xl = longLow(x), yl = longLow(y), zl = longLow(z);
  const low = (Math.imul(xl, a) >>> 0) + (Math.imul(yl, b) >>> 0) + (Math.imul(zl, c) >>> 0) + d;
  let lo = low >>> 0;
  let hi = (mulHigh(xl, a) + Math.imul(longHigh(x), a) + mulHigh(yl, b) + Math.imul(longHigh(y), b)
    + mulHigh(zl, c) + Math.imul(longHigh(z), c) + Math.floor(low / 4294967296)) >>> 0;
  lo = (lo ^ (lo >>> 13 | hi << 19)) >>> 0;
  hi = (hi ^ hi >>> 13) >>> 0;
  hi = (mulHigh(lo, d) + Math.imul(hi, d)) >>> 0;
  lo = Math.imul(lo, d) >>> 0;
  return ((lo ^ (lo >>> 16 | hi << 16)) & 0xffffff) / 0x1000000;
}

export function valueNoise(x: number, y: number, z: number): number {
  if (!Number.isFinite(x) || !Number.isFinite(y) || !Number.isFinite(z)) return NaN;
  const fx = Math.floor(x), fy = Math.floor(y), fz = Math.floor(z);
  let tx = x - fx, ty = y - fy, tz = z - fz;
  tx = tx * tx * (3 - 2 * tx); ty = ty * ty * (3 - 2 * ty); tz = tz * tz * (3 - 2 * tz);
  let sum = 0;
  for (let i = 0; i < 2; i++) for (let j = 0; j < 2; j++) for (let k = 0; k < 2; k++) {
    const w = (i === 0 ? 1 - tx : tx) * (j === 0 ? 1 - ty : ty) * (k === 0 ? 1 - tz : tz);
    sum += w * hash01(fx + i, fy + j, fz + k);
  }
  return sum * 2 - 1;
}

function compile(code: string): Fn {
  // Only parser-produced tokens enter this function; user text is never interpolated.
  const fn = new Function('noise', 'hash', `return (x,y,z)=>(${code});`)(valueNoise, hash01) as Fn;
  fn.eval = fn;
  return fn;
}

export function parse(src: string, dependentIsZ = false): Parsed {
  const t = src.toLowerCase().replace(/[−–]/g, '-').replace(/[×·]/g, '*').replace(/÷/g, '/')
    .replace(/≤/g, '<=').replace(/≥/g, '>=').replace(/π/g, 'pi').replace(/²/g, '^2').replace(/³/g, '^3')
    .replace(/\[/g, '(').replace(/\]/g, ')').replace(/ /g, '');
  if (!t.trim()) throw new ParseException('empty');
  const cut = t.search(/[=<>]/);
  const lhs = cut < 0 ? dependentIsZ ? 'z' : 'y' : new Parser(t.slice(0, cut)).whole();
  const rhs = new Parser(cut < 0 ? t : t.slice(cut + (t[cut + 1] === '=' ? 2 : 1))).whole();
  return { diff: compile(`(${lhs})-(${rhs})`), rhs: compile(rhs), relation: cut < 0 ? '' : t[cut] as Parsed['relation'] };
}

class Parser {
  private pos = 0;
  constructor(private readonly s: string) {}
  private at(c: string): boolean { return this.s[this.pos] === c; }
  whole(): string {
    const f = this.expr();
    if (this.pos !== this.s.length) throw new ParseException(`unexpected '${this.s[this.pos]}'`);
    return f;
  }
  private expr(): string {
    let a = this.term();
    while (this.at('+') || this.at('-')) { const op = this.s[this.pos++]; a = `(${a}${op}${this.term()})`; }
    return a;
  }
  private startsPrimary(): boolean {
    const c = this.s[this.pos];
    return letter(c) || digit(c) || c === '.' || c === '(' || c === '|';
  }
  private term(): string {
    let a = this.unary();
    while (true) {
      if (this.at('*') || this.at('/')) { const op = this.s[this.pos++]; a = `(${a}${op}${this.unary()})`; }
      else if (this.startsPrimary() && !this.at('|')) a = `(${a}*${this.power()})`;
      else return a;
    }
  }
  private unary(): string {
    if (this.at('-')) { this.pos++; return `(-${this.unary()})`; }
    if (this.at('+')) { this.pos++; return this.unary(); }
    return this.power();
  }
  private power(): string {
    const base = this.primary();
    if (!this.at('^')) return base;
    this.pos++;
    return `Math.pow(${base},${this.unary()})`;
  }
  private primary(): string {
    if (this.pos >= this.s.length) throw new ParseException('unexpected end');
    const c = this.s[this.pos];
    if (digit(c) || c === '.') return this.number();
    if (c === '(' || c === '|') {
      this.pos++;
      const f = this.expr(), close = c === '(' ? ')' : '|';
      if (!this.at(close)) throw new ParseException(`missing ${close}`);
      this.pos++;
      return c === '|' ? `Math.abs(${f})` : f;
    }
    if (letter(c)) return this.word();
    throw new ParseException(`unexpected '${c}'`);
  }
  private number(): string {
    const start = this.pos;
    while (digit(this.s[this.pos]) || this.at('.')) this.pos++;
    if (this.at('e') && (digit(this.s[this.pos + 1]) || (['-', '+'].includes(this.s[this.pos + 1]) && digit(this.s[this.pos + 2])))) {
      this.pos += 2;
      while (digit(this.s[this.pos])) this.pos++;
    }
    const v = Number(this.s.slice(start, this.pos));
    if (Number.isNaN(v)) throw new ParseException('bad number');
    return String(v);
  }
  private word(): string {
    let end = this.pos;
    while (letter(this.s[end])) end++;
    if (this.s.startsWith('atan2', this.pos)) { this.pos += 5; return this.function('atan2'); }
    const run = this.s.slice(this.pos, end);
    for (let n = run.length; n >= 1; n--) {
      const name = run.slice(0, n);
      if (functions.has(name)) { this.pos += n; return this.function(name); }
      if (Object.hasOwn(names, name)) { this.pos += n; return names[name]; }
    }
    throw new ParseException(`unknown '${run}'`);
  }
  private function(name: string): string {
    const args: string[] = [];
    if (this.at('(')) {
      this.pos++; args.push(this.expr());
      while (this.at(',')) { this.pos++; args.push(this.expr()); }
      if (!this.at(')')) throw new ParseException('missing )');
      this.pos++;
    } else {
      if (!this.startsPrimary() && !this.at('-')) throw new ParseException(`${name} needs a value`);
      args.push(this.at('-') ? this.unary() : this.power());
    }
    const two = ['mod', 'atan2', 'pow'].includes(name), variadic = name === 'min' || name === 'max';
    if (name === 'noise' ? args.length > 3 : !variadic && args.length !== (two ? 2 : 1))
      throw new ParseException(`${name} has the wrong number of values`);
    const a = args[0], b = args[1];
    switch (name) {
      case 'noise': return `noise(${a},${b ?? '0'},${args[2] ?? '0'})`;
      case 'hash': return `hash(Math.floor(${a}),0,0)`;
      case 'round': return `Math.floor(${a}+0.5)`;
      case 'mod': return `(((${a}%${b})+${b})%${b})`;
      default: return `Math.${name === 'ln' ? 'log' : name === 'log' ? 'log10' : name}(${args.join(',')})`;
    }
  }
}

export const Expr = { parse, ParseException };
