/**
 * Minimal DXF (ASCII) outline reader for part shapes.
 * Reads LWPOLYLINE (with bulges), POLYLINE/VERTEX, CIRCLE, ELLIPSE (full) and chains of LINE/ARC entities, and
 * returns the largest closed outline in part coordinates (mm, Y down, origin at the top-left of its box).
 * Arcs are split into segments of at most 5°.
 */
import { ShapeSpec, bounds, isSimplePolygon, polygonArea, Pt } from './shapes';

export interface DxfOutline {
  shape: ShapeSpec;
  length: number;
  width: number;
  /** Informational messages (e.g. ignored entities). */
  notes: string[];
}

type Pair = [number, string];

function pairs(text: string): Pair[] {
  const lines = text.split(/\r?\n/);
  const out: Pair[] = [];
  for (let i = 0; i + 1 < lines.length; i += 2) {
    const code = parseInt(lines[i].trim(), 10);
    if (isNaN(code)) continue;
    out.push([code, lines[i + 1].trim()]);
  }
  return out;
}

const STEP = (5 * Math.PI) / 180;

function arcPoints(cx: number, cy: number, r: number, a0: number, a1: number): Pt[] {
  // counter-clockwise from a0 to a1 (radians), end point excluded
  let sweep = a1 - a0;
  while (sweep <= 0) sweep += 2 * Math.PI;
  const n = Math.max(1, Math.ceil(sweep / STEP));
  const pts: Pt[] = [];
  for (let i = 0; i < n; i++) {
    const a = a0 + (sweep * i) / n;
    pts.push([cx + r * Math.cos(a), cy + r * Math.sin(a)]);
  }
  return pts;
}

/** Points of a polyline edge from p to q with bulge b (b = tan(θ/4), positive = counter-clockwise), q excluded. */
function bulgeEdge(p: Pt, q: Pt, b: number): Pt[] {
  if (Math.abs(b) < 1e-9) return [p];
  const theta = 4 * Math.atan(b);
  const dx = q[0] - p[0], dy = q[1] - p[1];
  const c = Math.hypot(dx, dy);
  if (c < 1e-12) return [p];
  const r = c / (2 * Math.sin(Math.abs(theta) / 2));
  const mx = (p[0] + q[0]) / 2, my = (p[1] + q[1]) / 2;
  const d = Math.sqrt(Math.max(0, r * r - (c / 2) * (c / 2)));
  // centre lies to the left of p->q for a counter-clockwise arc smaller than 180°
  const sgn = (b > 0 ? 1 : -1) * (Math.abs(theta) > Math.PI ? -1 : 1);
  const cx = mx - (sgn * d * dy) / c, cy = my + (sgn * d * dx) / c;
  const a0 = Math.atan2(p[1] - cy, p[0] - cx), a1 = Math.atan2(q[1] - cy, q[0] - cx);
  if (b > 0) return arcPoints(cx, cy, r, a0, a1);
  // clockwise: walk the counter-clockwise arc from q to p and reverse it
  const back = arcPoints(cx, cy, r, a1, a0);
  back.push([p[0], p[1]]); // [q … p]
  back.reverse(); // [p … q]
  back.pop(); // q excluded
  return back;
}

interface Edge { a: Pt; b: Pt; pts: Pt[] } // pts from a (included) to b (excluded)

export function parseDxfOutline(text: string): DxfOutline {
  const P = pairs(text);
  const loops: Pt[][] = [];
  const edges: Edge[] = [];
  const notes: string[] = [];
  const ignored = new Map<string, number>();
  // find ENTITIES section
  let i = 0;
  const start = P.findIndex((p, k) => p[0] === 2 && p[1] === 'ENTITIES' && k > 0 && P[k - 1][0] === 0);
  i = start >= 0 ? start + 1 : 0;
  while (i < P.length) {
    if (P[i][0] !== 0) { i++; continue; }
    const type = P[i][1];
    if (type === 'ENDSEC' || type === 'EOF') break;
    let j = i + 1;
    const body: Pair[] = [];
    while (j < P.length && P[j][0] !== 0) body.push(P[j++]);
    const num = (code: number, dflt = 0) => { const f = body.find((p) => p[0] === code); return f ? parseFloat(f[1]) : dflt; };
    if (type === 'LWPOLYLINE') {
      const flags = num(70);
      const vs: { p: Pt; b: number }[] = [];
      for (const [c, v] of body) {
        if (c === 10) vs.push({ p: [parseFloat(v), 0], b: 0 });
        else if (c === 20 && vs.length) vs[vs.length - 1].p[1] = parseFloat(v);
        else if (c === 42 && vs.length) vs[vs.length - 1].b = parseFloat(v);
      }
      const closed = (flags & 1) === 1 || (vs.length > 2 && dist(vs[0].p, vs[vs.length - 1].p) < 1e-6);
      if (vs.length > 1 && dist(vs[0].p, vs[vs.length - 1].p) < 1e-6) vs.pop();
      if (closed && vs.length >= 2) {
        const pts: Pt[] = [];
        vs.forEach((v, k) => pts.push(...bulgeEdge(v.p, vs[(k + 1) % vs.length].p, v.b)));
        loops.push(pts);
      } else for (let k = 0; k + 1 < vs.length; k++) edges.push({ a: vs[k].p, b: vs[k + 1].p, pts: bulgeEdge(vs[k].p, vs[k + 1].p, vs[k].b) });
      i = j;
      continue;
    }
    if (type === 'POLYLINE') {
      const flags = num(70);
      const vs: { p: Pt; b: number }[] = [];
      let k = j;
      while (k < P.length && !(P[k][0] === 0 && P[k][1] === 'SEQEND')) {
        if (P[k][0] === 0 && P[k][1] === 'VERTEX') {
          let m = k + 1;
          const vb: Pair[] = [];
          while (m < P.length && P[m][0] !== 0) vb.push(P[m++]);
          const g = (c: number) => { const f = vb.find((p) => p[0] === c); return f ? parseFloat(f[1]) : 0; };
          vs.push({ p: [g(10), g(20)], b: g(42) });
          k = m;
        } else k++;
      }
      if (vs.length > 1 && dist(vs[0].p, vs[vs.length - 1].p) < 1e-6) vs.pop();
      if ((flags & 1) === 1 && vs.length >= 2) {
        const pts: Pt[] = [];
        vs.forEach((v, n) => pts.push(...bulgeEdge(v.p, vs[(n + 1) % vs.length].p, v.b)));
        loops.push(pts);
      } else for (let n = 0; n + 1 < vs.length; n++) edges.push({ a: vs[n].p, b: vs[n + 1].p, pts: bulgeEdge(vs[n].p, vs[n + 1].p, vs[n].b) });
      i = k + 1;
      continue;
    }
    if (type === 'CIRCLE') {
      loops.push(arcPoints(num(10), num(20), num(40), 0, 2 * Math.PI));
    } else if (type === 'ELLIPSE') {
      const cx = num(10), cy = num(20), mx = num(11), my = num(21), ratio = num(40, 1);
      const s0 = num(41, 0), s1 = num(42, 2 * Math.PI);
      if (Math.abs(s1 - s0 - 2 * Math.PI) < 1e-6 || Math.abs(s1 - s0) < 1e-9) {
        const a = Math.hypot(mx, my), rot = Math.atan2(my, mx);
        const pts: Pt[] = [];
        for (let n = 0; n < 72; n++) {
          const t = (n * 2 * Math.PI) / 72;
          const x = a * Math.cos(t), y = a * ratio * Math.sin(t);
          pts.push([cx + x * Math.cos(rot) - y * Math.sin(rot), cy + x * Math.sin(rot) + y * Math.cos(rot)]);
        }
        loops.push(pts);
      } else ignored.set('partial ELLIPSE', (ignored.get('partial ELLIPSE') || 0) + 1);
    } else if (type === 'LINE') {
      const a: Pt = [num(10), num(20)], b: Pt = [num(11), num(21)];
      if (dist(a, b) > 1e-9) edges.push({ a, b, pts: [a] });
    } else if (type === 'ARC') {
      const cx = num(10), cy = num(20), r = num(40);
      const a0 = (num(50) * Math.PI) / 180, a1 = (num(51) * Math.PI) / 180;
      const pts = arcPoints(cx, cy, r, a0, a1);
      edges.push({ a: pts[0], b: [cx + r * Math.cos(a1), cy + r * Math.sin(a1)], pts });
    } else if (!['POINT', 'TEXT', 'MTEXT', 'DIMENSION', 'INSERT', 'HATCH', 'SOLID', 'ATTRIB', 'VIEWPORT'].includes(type)) {
      ignored.set(type, (ignored.get(type) || 0) + 1);
    }
    i = j;
  }
  loops.push(...chain(edges, notes));
  ignored.forEach((n, t) => notes.push(`${n} ${t} entit${n === 1 ? 'y' : 'ies'} ignored.`));
  const valid = loops.filter((l) => l.length >= 3 && polygonArea(l) > 1e-6);
  if (!valid.length) throw new Error('No closed outline found in the DXF file (use a closed polyline, a circle, or lines/arcs that form a loop).');
  valid.sort((a, b) => polygonArea(b) - polygonArea(a));
  if (valid.length > 1) notes.push(`${valid.length - 1} smaller closed outline(s) (holes or other parts) ignored; the largest outline is used.`);
  const outer = simplify(valid[0]);
  if (!isSimplePolygon(outer)) throw new Error('The outline in the DXF file crosses itself.');
  const b = bounds(outer);
  // DXF Y points up; parts use Y down with the origin at the top-left of the box.
  const pts = outer.map((p) => [round3(p[0] - b.x), round3(b.y + b.h - p[1])] as [number, number]);
  return { shape: { type: 'custom', points: pts }, length: round1(b.w), width: round1(b.h), notes };
}

function chain(edges: Edge[], notes: string[]): Pt[][] {
  const loops: Pt[][] = [];
  const left = edges.slice();
  const tol = 1e-3;
  while (left.length) {
    const first = left.shift()!;
    const pts: Pt[] = first.pts.slice();
    const head = first.a;
    let tail = first.b;
    let closed = dist(head, tail) < tol;
    while (!closed) {
      let k = left.findIndex((e) => dist(e.a, tail) < tol);
      let e: Edge | undefined;
      if (k >= 0) e = left.splice(k, 1)[0];
      else {
        k = left.findIndex((x) => dist(x.b, tail) < tol);
        if (k < 0) break;
        const r = left.splice(k, 1)[0];
        // reverse the edge
        const rp = r.pts.concat([r.b]).reverse();
        rp.pop();
        e = { a: r.b, b: r.a, pts: rp };
      }
      pts.push(...e.pts);
      tail = e.b;
      closed = dist(head, tail) < tol;
    }
    if (closed && pts.length >= 3) loops.push(pts);
    else if (pts.length > 1) notes.push('An open chain of lines/arcs was ignored.');
  }
  return loops;
}

/** Drop repeated and collinear points. */
function simplify(pts: Pt[]): Pt[] {
  let out: Pt[] = [];
  for (const p of pts) if (!out.length || dist(out[out.length - 1], p) > 1e-6) out.push(p);
  if (out.length > 1 && dist(out[0], out[out.length - 1]) < 1e-6) out.pop();
  let changed = true;
  while (changed && out.length > 3) {
    changed = false;
    const next: Pt[] = [];
    for (let i = 0; i < out.length; i++) {
      const a = out[(i - 1 + out.length) % out.length], p = out[i], c = out[(i + 1) % out.length];
      const cross = (p[0] - a[0]) * (c[1] - a[1]) - (p[1] - a[1]) * (c[0] - a[0]);
      if (Math.abs(cross) < 1e-9 * Math.max(1, dist(a, c) ** 2)) { changed = true; continue; }
      next.push(p);
    }
    out = next;
  }
  return out;
}

function dist(a: Pt, b: Pt) {
  return Math.hypot(a[0] - b[0], a[1] - b[1]);
}
function round1(v: number) {
  return Math.round(v * 10) / 10;
}
function round3(v: number) {
  return Math.round(v * 1000) / 1000;
}
