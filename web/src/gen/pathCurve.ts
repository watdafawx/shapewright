// Catmull-Rom curve through clicked points and the stops along it (port of PathCurve.java).

const SAMPLES = 64;

type V3 = [number, number, number];
/** x, y, z, then the horizontal heading dx, dz */
export type Stop = [number, number, number, number, number];

function catmullRom(p0: V3, p1: V3, p2: V3, p3: V3, t: number): V3 {
  const t2 = t * t, t3 = t2 * t;
  const r: V3 = [0, 0, 0];
  for (let a = 0; a < 3; a++) {
    r[a] = 0.5 * (2 * p1[a] + (-p0[a] + p2[a]) * t + (2 * p0[a] - 5 * p1[a] + 4 * p2[a] - p3[a]) * t2
      + (-p0[a] + 3 * p1[a] - 3 * p2[a] + p3[a]) * t3);
  }
  return r;
}

function direction(samples: V3[], i: number): [number, number] {
  const a = samples[Math.max(0, i - 1)], b = samples[Math.min(samples.length - 1, i + 1)];
  return [b[0] - a[0], b[2] - a[2]];
}

function dist2(a: V3, b: V3 | Stop): number {
  const dx = a[0] - b[0], dy = a[1] - b[1], dz = a[2] - b[2];
  return dx * dx + dy * dy + dz * dz;
}

/**
 * Stops every `spacing` blocks along the curve (measured along it), starting at the first point and ending on the
 * last. With two points this is a straight line.
 */
export function pathStops(points: V3[], spacing: number): Stop[] {
  const out: Stop[] = [];
  if (points.length === 0) return out;
  if (points.length === 1) {
    const p = points[0];
    out.push([p[0], p[1], p[2], 0, 0]);
    return out;
  }
  const samples: V3[] = [];
  for (let seg = 0; seg < points.length - 1; seg++) {
    const p0 = points[Math.max(0, seg - 1)], p1 = points[seg], p2 = points[seg + 1];
    const p3 = points[Math.min(points.length - 1, seg + 2)];
    for (let i = 0; i < SAMPLES; i++) samples.push(catmullRom(p0, p1, p2, p3, i / SAMPLES));
  }
  samples.push([...points[points.length - 1]] as V3);

  let next = 0, walked = 0;
  const first = samples[0], dir0 = direction(samples, 0);
  out.push([first[0], first[1], first[2], dir0[0], dir0[1]]);
  next += spacing;
  for (let i = 1; i < samples.length; i++) {
    const a = samples[i - 1], s = samples[i];
    const step = Math.sqrt(dist2(a, s));
    while (step > 0 && walked + step + 1e-6 >= next) {
      const f = Math.min(1, (next - walked) / step);
      const dir = direction(samples, i);
      out.push([a[0] + (s[0] - a[0]) * f, a[1] + (s[1] - a[1]) * f, a[2] + (s[2] - a[2]) * f, dir[0], dir[1]]);
      next += spacing;
    }
    walked += step;
  }
  const last = samples[samples.length - 1];
  const lastStop = out[out.length - 1];
  if (dist2(last, lastStop) > 0.25) {
    const dir = direction(samples, samples.length - 1);
    out.push([last[0], last[1], last[2], dir[0], dir[1]]);
  }
  return out;
}
