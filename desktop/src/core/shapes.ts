/**
 * Part shapes (any outline), shared by solvers, verifier, diagrams and reports.
 *
 * A 2D part keeps `length` × `width` as its bounding box (X × Y); the shape describes the outline inside it.
 * Local coordinates: origin at the top-left of the bounding box, X to the right, Y downwards (as in diagrams).
 * Curves are approximated by polygons that CONTAIN the true curve (circumscribed), so a clearance check on the
 * polygon is never weaker than on the real outline. Areas are exact.
 *
 * A 1D part (bar/profile) may have angled ("mitre") end cuts; see miterGeometry().
 */
import { PartDemand } from './types';

export type ShapeSpec =
  | { type: 'rect' }
  /** Triangle with its base along the bottom edge; apex at `apex` × length from the left (0 = right angle at the left). */
  | { type: 'triangle'; apex: number }
  /** Bottom edge = length; top edge of length `top` starting `offset` mm from the left. */
  | { type: 'trapezoid'; top: number; offset: number }
  /** Top edge from `offset` to length, bottom edge from 0 to length − offset. */
  | { type: 'parallelogram'; offset: number }
  | { type: 'circle' }
  | { type: 'ellipse' }
  /** Regular polygon with `sides` corners inscribed in the length × width ellipse, flat bottom. */
  | { type: 'polygon'; sides: number }
  /** Rectangle with a circular arch on top; `rise` = arch height (≤ length / 2; length / 2 = semicircle). */
  | { type: 'arch'; rise: number }
  /** Rectangle with a rectangular notch (`cutLength` × `cutWidth`) removed at the top-right corner. */
  | { type: 'lshape'; cutLength: number; cutWidth: number }
  /** Any simple polygon; points in mm (any origin; normalised to the bounding box). */
  | { type: 'custom'; points: Array<[number, number]> }
  /** 1D only: end-cut angles in degrees between the cut and the bar axis (90 = square cut). */
  | { type: 'miter'; left: number; right: number };

export type ShapeType = ShapeSpec['type'];
export type Pt = [number, number];
export type Angle = 0 | 90 | 180 | 270;

export const SHAPE_LABELS: Record<ShapeType, string> = {
  rect: 'Rectangle',
  triangle: 'Triangle',
  trapezoid: 'Trapezoid',
  parallelogram: 'Parallelogram',
  circle: 'Circle',
  ellipse: 'Ellipse / oval',
  polygon: 'Regular polygon',
  arch: 'Arched (window)',
  lshape: 'L-shape',
  custom: 'Custom outline',
  miter: 'Mitre ends',
};

export const SHAPES_2D: ShapeType[] = ['rect', 'triangle', 'trapezoid', 'parallelogram', 'circle', 'ellipse', 'polygon', 'arch', 'lshape', 'custom'];

export function shapeOf(p: { shape?: ShapeSpec | null }): ShapeSpec {
  return p.shape || { type: 'rect' };
}

export function isRectShape(s: ShapeSpec | null | undefined): boolean {
  return !s || s.type === 'rect' || (s.type === 'miter' && s.left === 90 && s.right === 90);
}

const CURVE_SEGMENTS = 48;

/** Circumscribed polygon of an ellipse centred in the L × W box (edges touch the box at the 4 axis points). */
function ellipsePoly(L: number, W: number, n = CURVE_SEGMENTS): Pt[] {
  const k = 1 / Math.cos(Math.PI / n);
  const pts: Pt[] = [];
  for (let i = 0; i < n; i++) {
    const a = ((i + 0.5) * 2 * Math.PI) / n;
    pts.push([clamp(L / 2 + (L / 2) * k * Math.cos(a), 0, L), clamp(W / 2 + (W / 2) * k * Math.sin(a), 0, W)]);
  }
  return pts;
}

function clamp(v: number, lo: number, hi: number) {
  return Math.max(lo, Math.min(hi, v));
}

/** Arch geometry: chord = L, rise h ≤ L/2. Returns circle radius and centre y (local coords). */
function archCircle(L: number, h: number) {
  const R = (L * L) / 4 / (2 * h) + h / 2;
  return { R, cy: R }; // centre at (L/2, R) so the top of the arc is y = 0
}

/** Outline polygon in local coordinates (angle 0), counter-clockwise or clockwise, no repeated last point. */
export function shapePolygon(shape: ShapeSpec, L: number, W: number): Pt[] {
  switch (shape.type) {
    case 'triangle': {
      const ax = clamp(shape.apex, 0, 1) * L;
      return [[ax, 0], [L, W], [0, W]];
    }
    case 'trapezoid': {
      const o = clamp(shape.offset, 0, L), t = clamp(shape.top, 0, L - o);
      return t > 0 ? [[o, 0], [o + t, 0], [L, W], [0, W]] : [[o, 0], [L, W], [0, W]];
    }
    case 'parallelogram': {
      const o = clamp(shape.offset, 0, L);
      return [[o, 0], [L, 0], [L - o, W], [0, W]];
    }
    case 'circle':
    case 'ellipse':
      return ellipsePoly(L, W);
    case 'polygon': {
      const n = Math.max(3, Math.min(64, Math.round(shape.sides)));
      // regular polygon with a flat bottom edge, scaled to fill the box exactly
      const raw: Pt[] = [];
      for (let i = 0; i < n; i++) {
        const a = Math.PI / 2 + Math.PI / n + (2 * Math.PI * i) / n;
        raw.push([Math.cos(a), Math.sin(a)]);
      }
      return fitToBox(raw, L, W);
    }
    case 'arch': {
      const h = clamp(shape.rise, 0, Math.min(L / 2, W));
      if (h <= 0) return [[0, 0], [L, 0], [L, W], [0, W]];
      const { R, cy } = archCircle(L, h);
      const half = Math.asin(clamp(L / 2 / R, -1, 1)); // half the arc angle
      const n = Math.max(8, Math.round((CURVE_SEGMENTS * half) / Math.PI));
      const k = 1 / Math.cos(half / n);
      const pts: Pt[] = [[L, W], [0, W], [0, h]];
      // arc from the left spring point to the right one, circumscribed between the end points
      for (let i = 0; i < n; i++) {
        const a = -half + ((i + 0.5) * 2 * half) / n; // angle from the vertical
        pts.push([clamp(L / 2 + R * k * Math.sin(a), 0, L), clamp(cy - R * k * Math.cos(a), 0, W)]);
      }
      pts.push([L, h]);
      return pts;
    }
    case 'lshape': {
      const cl = clamp(shape.cutLength, 0, L), cw = clamp(shape.cutWidth, 0, W);
      return [[0, 0], [L - cl, 0], [L - cl, cw], [L, cw], [L, W], [0, W]];
    }
    case 'custom':
      return fitToBox(shape.points.map((p) => [p[0], p[1]] as Pt), L, W);
    default:
      return [[0, 0], [L, 0], [L, W], [0, W]];
  }
}

/** Translate (and for regular polygons scale) points so their extents are exactly [0,L] × [0,W]. */
function fitToBox(pts: Pt[], L: number, W: number): Pt[] {
  const b = bounds(pts);
  const sx = b.w > 0 ? L / b.w : 1, sy = b.h > 0 ? W / b.h : 1;
  return pts.map((p) => [(p[0] - b.x) * sx, (p[1] - b.y) * sy] as Pt);
}

export function bounds(pts: Pt[]) {
  let x0 = Infinity, y0 = Infinity, x1 = -Infinity, y1 = -Infinity;
  for (const p of pts) {
    if (p[0] < x0) x0 = p[0];
    if (p[1] < y0) y0 = p[1];
    if (p[0] > x1) x1 = p[0];
    if (p[1] > y1) y1 = p[1];
  }
  return { x: x0, y: y0, w: x1 - x0, h: y1 - y0 };
}

export function polygonArea(pts: Pt[]): number {
  let a = 0;
  for (let i = 0; i < pts.length; i++) {
    const p = pts[i], q = pts[(i + 1) % pts.length];
    a += p[0] * q[1] - q[0] * p[1];
  }
  return Math.abs(a) / 2;
}

/** Exact area of a 2D part (mm²). */
export function shapeArea(shape: ShapeSpec, L: number, W: number): number {
  switch (shape.type) {
    case 'circle':
    case 'ellipse':
      return (Math.PI * L * W) / 4;
    case 'arch': {
      const h = clamp(shape.rise, 0, Math.min(L / 2, W));
      if (h <= 0) return L * W;
      const { R } = archCircle(L, h);
      const theta = 2 * Math.asin(clamp(L / 2 / R, -1, 1));
      return L * (W - h) + (R * R * (theta - Math.sin(theta))) / 2;
    }
    case 'rect':
    case 'miter':
      return L * W;
    default:
      return polygonArea(shapePolygon(shape, L, W));
  }
}

export function partArea(p: PartDemand): number {
  return shapeArea(shapeOf(p), p.length, p.width || 0);
}

/** Bounding box size after turning by `angle` (clockwise, multiples of 90°). */
export function turnedSize(L: number, W: number, angle: Angle): [number, number] {
  return angle === 90 || angle === 270 ? [W, L] : [L, W];
}

/** Turn local points (box L × W) by `angle` clockwise; the result lies in the turned box at the origin. */
export function turn(pts: Pt[], L: number, W: number, angle: Angle): Pt[] {
  switch (angle) {
    case 90: return pts.map((p) => [W - p[1], p[0]] as Pt);
    case 180: return pts.map((p) => [L - p[0], W - p[1]] as Pt);
    case 270: return pts.map((p) => [p[1], L - p[0]] as Pt);
    default: return pts.map((p) => [p[0], p[1]] as Pt);
  }
}

export function normAngle(a: number | undefined | null, rotated: boolean): Angle {
  const v = a == null ? (rotated ? 90 : 0) : (((Math.round(a / 90) * 90) % 360) + 360) % 360;
  return v as Angle;
}

/** Outline of a placed part in sheet coordinates. */
export function placedPolygon(part: PartDemand, x: number, y: number, angle: Angle): Pt[] {
  const L = part.length, W = part.width || 0;
  return turn(shapePolygon(shapeOf(part), L, W), L, W, angle).map((p) => [p[0] + x, p[1] + y] as Pt);
}

// ---------------------------------------------------------------- geometry tests

export function pointInPolygon(pt: Pt, poly: Pt[]): boolean {
  let inside = false;
  for (let i = 0, j = poly.length - 1; i < poly.length; j = i++) {
    const a = poly[i], b = poly[j];
    if ((a[1] > pt[1]) !== (b[1] > pt[1]) && pt[0] < ((b[0] - a[0]) * (pt[1] - a[1])) / (b[1] - a[1]) + a[0]) inside = !inside;
  }
  return inside;
}

function segDist2(p: Pt, q: Pt, a: Pt, b: Pt): number {
  // squared distance between segments pq and ab
  if (segmentsIntersect(p, q, a, b)) return 0;
  return Math.min(ptSegDist2(p, a, b), ptSegDist2(q, a, b), ptSegDist2(a, p, q), ptSegDist2(b, p, q));
}

function ptSegDist2(p: Pt, a: Pt, b: Pt): number {
  const dx = b[0] - a[0], dy = b[1] - a[1];
  const l2 = dx * dx + dy * dy;
  let t = l2 > 0 ? ((p[0] - a[0]) * dx + (p[1] - a[1]) * dy) / l2 : 0;
  t = Math.max(0, Math.min(1, t));
  const ex = a[0] + t * dx - p[0], ey = a[1] + t * dy - p[1];
  return ex * ex + ey * ey;
}

function orient(a: Pt, b: Pt, c: Pt) {
  return (b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0]);
}

function segmentsIntersect(p: Pt, q: Pt, a: Pt, b: Pt): boolean {
  const d1 = orient(a, b, p), d2 = orient(a, b, q), d3 = orient(p, q, a), d4 = orient(p, q, b);
  return ((d1 > 0 && d2 < 0) || (d1 < 0 && d2 > 0)) && ((d3 > 0 && d4 < 0) || (d3 < 0 && d4 > 0));
}

export interface Shape2 {
  pts: Pt[];
  x0: number; y0: number; x1: number; y1: number;
}

export function mkShape(pts: Pt[]): Shape2 {
  const b = bounds(pts);
  return { pts, x0: b.x, y0: b.y, x1: b.x + b.w, y1: b.y + b.h };
}

/** True when the two outlines overlap or are closer than `gap` (Euclidean clearance). */
export function tooClose(A: Shape2, B: Shape2, gap: number, eps = 1e-6): boolean {
  if (A.x1 + gap <= B.x0 + eps || B.x1 + gap <= A.x0 + eps || A.y1 + gap <= B.y0 + eps || B.y1 + gap <= A.y0 + eps) return false;
  const g2 = Math.max(0, gap - eps) ** 2;
  const a = A.pts, b = B.pts;
  for (let i = 0; i < a.length; i++) {
    const p = a[i], q = a[(i + 1) % a.length];
    const sx0 = Math.min(p[0], q[0]) - gap, sx1 = Math.max(p[0], q[0]) + gap;
    const sy0 = Math.min(p[1], q[1]) - gap, sy1 = Math.max(p[1], q[1]) + gap;
    if (sx1 < B.x0 || sx0 > B.x1 || sy1 < B.y0 || sy0 > B.y1) continue;
    for (let j = 0; j < b.length; j++) {
      const r = b[j], s = b[(j + 1) % b.length];
      if (Math.max(r[0], s[0]) < sx0 || Math.min(r[0], s[0]) > sx1 || Math.max(r[1], s[1]) < sy0 || Math.min(r[1], s[1]) > sy1) continue;
      if (segDist2(p, q, r, s) < g2 || (gap <= eps && segmentsIntersect(p, q, r, s))) return true;
    }
  }
  // No edges cross or come too close: the outlines are disjoint unless one lies inside the other.
  return strictlyInside(a, b, eps) || strictlyInside(b, a, eps);
}

/** True when some vertex of `a` lies inside `b` and not on its border (touching is allowed). */
function strictlyInside(a: Pt[], b: Pt[], eps: number): boolean {
  for (const v of a) {
    if (!pointInPolygon(v, b)) continue;
    let d = Infinity;
    for (let j = 0; j < b.length && d > eps * eps; j++) d = Math.min(d, ptSegDist2(v, b[j], b[(j + 1) % b.length]));
    if (d > eps * eps) return true;
  }
  return false;
}

/** Simple-polygon check (no self-intersections, non-zero area). */
export function isSimplePolygon(pts: Pt[]): boolean {
  const n = pts.length;
  if (n < 3 || polygonArea(pts) <= 1e-6) return false;
  for (let i = 0; i < n; i++)
    for (let j = i + 1; j < n; j++) {
      if (Math.abs(i - j) <= 1 || (i === 0 && j === n - 1)) continue;
      if (segmentsIntersect(pts[i], pts[(i + 1) % n], pts[j], pts[(j + 1) % n])) return false;
    }
  return true;
}

/** Problems with a shape for a part of size L × W (empty = valid). */
export function shapeProblems(shape: ShapeSpec, kind: '1d' | '2d', L: number, W: number): string[] {
  const out: string[] = [];
  if (kind === '1d') {
    if (shape.type === 'rect') return out;
    if (shape.type !== 'miter') return ['bars can only have square or mitre ends'];
    for (const a of [shape.left, shape.right])
      if (!(a >= 15 && a <= 165)) out.push('mitre angles must be between 15° and 165°');
    return out;
  }
  switch (shape.type) {
    case 'rect': case 'circle': case 'ellipse': break;
    case 'miter': out.push('mitre ends are for bars (1D) only'); break;
    case 'triangle': if (!(shape.apex >= 0 && shape.apex <= 1)) out.push('apex position must be between 0 and 1'); break;
    case 'trapezoid':
      if (!(shape.offset >= 0 && shape.top >= 0 && shape.offset + shape.top <= L + 1e-6)) out.push('the top edge must lie within the length');
      break;
    case 'parallelogram': if (!(shape.offset >= 0 && shape.offset < L)) out.push('the slant offset must be less than the length'); break;
    case 'polygon': if (!(shape.sides >= 3 && shape.sides <= 64)) out.push('a regular polygon needs 3 to 64 sides'); break;
    case 'arch': if (!(shape.rise > 0 && shape.rise <= Math.min(L / 2, W) + 1e-6)) out.push('arch rise must be > 0 and at most half the length and at most the width'); break;
    case 'lshape':
      if (!(shape.cutLength > 0 && shape.cutLength < L && shape.cutWidth > 0 && shape.cutWidth < W)) out.push('the notch must be smaller than the part');
      break;
    case 'custom': {
      const pts = shape.points || [];
      if (pts.length < 3) { out.push('a custom outline needs at least 3 points'); break; }
      if (!isSimplePolygon(pts)) out.push('the custom outline crosses itself or has no area');
      const b = bounds(pts);
      if (Math.abs(b.w - L) > 0.1 || Math.abs(b.h - W) > 0.1) out.push(`the outline measures ${round1(b.w)} × ${round1(b.h)} mm but the part is ${L} × ${W} mm`);
      break;
    }
  }
  return out;
}

function round1(v: number) {
  return Math.round(v * 10) / 10;
}

/** Short human description, e.g. "Circle Ø600", "Trapezoid (top 800)". */
export function describeShape(shape: ShapeSpec | null | undefined, L?: number, W?: number | null): string {
  const s = shape || { type: 'rect' };
  switch (s.type) {
    case 'rect': return 'Rectangle';
    case 'circle': return L != null ? `Circle Ø${round1(L)}` : 'Circle';
    case 'triangle': return s.apex === 0 || s.apex === 1 ? 'Right triangle' : s.apex === 0.5 ? 'Isosceles triangle' : 'Triangle';
    case 'trapezoid': return `Trapezoid (top ${round1(s.top)})`;
    case 'parallelogram': return `Parallelogram (offset ${round1(s.offset)})`;
    case 'polygon': return `${s.sides}-sided polygon`;
    case 'arch': return L != null && Math.abs(s.rise - L / 2) < 0.05 ? 'Arched, semicircular top' : `Arched (rise ${round1(s.rise)})`;
    case 'lshape': return `L-shape (notch ${round1(s.cutLength)}×${round1(s.cutWidth)})`;
    case 'custom': return `Custom outline (${s.points.length} points)`;
    case 'miter': return s.left === 90 && s.right === 90 ? 'Square ends' : `Mitre ${round1(s.left)}° / ${round1(s.right)}°`;
    case 'ellipse': return 'Ellipse';
  }
  return 'Rectangle';
}

/**
 * Number of cuts needed to shape a part from its rectangular blank (straight-cut methods): one per outline edge
 * that does not lie on the blank's border; a curved outline counts as one contour cut.
 */
export function shapingCuts(shape: ShapeSpec, L: number, W: number): number {
  if (isRectShape(shape)) return 0;
  if (shape.type === 'circle' || shape.type === 'ellipse' || shape.type === 'arch') return 1;
  const pts = shapePolygon(shape, L, W);
  let n = 0;
  for (let i = 0; i < pts.length; i++) {
    const p = pts[i], q = pts[(i + 1) % pts.length];
    const onBorder =
      (Math.abs(p[0] - q[0]) < 1e-6 && (Math.abs(p[0]) < 1e-6 || Math.abs(p[0] - L) < 1e-6)) ||
      (Math.abs(p[1] - q[1]) < 1e-6 && (Math.abs(p[1]) < 1e-6 || Math.abs(p[1] - W) < 1e-6));
    if (!onBorder) n++;
  }
  return n;
}

// ---------------------------------------------------------------- pairing (straight-cut methods)

export interface PairPlan {
  /** Blank size holding both pieces. */
  length: number;
  width: number;
  /** Member placements inside the blank (angle 0 box at a, angle 180 box at b). */
  a: { x: number; angle: Angle };
  b: { x: number; angle: Angle };
  /** Length of the shared slanted cut. */
  diagonal: number;
}

/**
 * Two identical pieces with a slanted side can be cut head-to-tail from one rectangular blank, the second turned
 * 180°: right triangles make a rectangle, other triangles and trapezoids a shorter strip. The kerf `gap` is kept
 * across the shared slanted cut. Returns null when pairing does not save material.
 */
export function pairPlan(shape: ShapeSpec, L: number, W: number, gap: number): PairPlan | null {
  let o: number, t: number; // top edge from o to o + t (bottom edge is 0..L)
  if (shape.type === 'triangle') { o = clamp(shape.apex, 0, 1) * L; t = 0; }
  else if (shape.type === 'trapezoid') { o = shape.offset; t = shape.top; }
  else return null;
  // Option R: turned copy to the right, sharing the right side (o+t, 0)-(L, W).
  const sideR = Math.hypot(L - o - t, W);
  const widthR = o + t + L + (gap * sideR) / W;
  // Option L: turned copy to the left, sharing the left side (0, W)-(o, 0).
  const sideL = Math.hypot(o, W);
  const widthL = 2 * L - o + (gap * sideL) / W;
  const best = Math.min(widthR, widthL);
  if (best >= 2 * L + gap - 1e-6) return null;
  if (widthR <= widthL) return { length: widthR, width: W, a: { x: 0, angle: 0 }, b: { x: widthR - L, angle: 180 }, diagonal: sideR };
  return { length: widthL, width: W, a: { x: widthL - L, angle: 0 }, b: { x: 0, angle: 180 }, diagonal: sideL };
}

// ---------------------------------------------------------------- 1D mitre geometry

export interface MiterGeo {
  /** Signed offsets: bottom edge starts dL after the top edge and ends dR before it (mm). */
  dL: number;
  dR: number;
  /** Positions relative to the extent start. */
  topStart: number; topEnd: number; botStart: number; botEnd: number;
  /** Total extent along the bar. */
  extent: number;
  /** Area-equivalent length (average of the two edges). */
  netLength: number;
  /** Cut angles (deg, 0..90 measured from the bar axis) at the left and right ends. */
  leftAngle: number; rightAngle: number;
}

/**
 * Geometry of a bar part with mitred ends. `length` is the long-point length (the longer edge).
 * `h` = profile height (the dimension across which the mitre runs). `flip` turns the part over (180° in the cut
 * plane), which swaps and mirrors the ends so neighbouring mitres can share one cut.
 */
export function miterGeometry(part: PartDemand, h: number, flip: boolean): MiterGeo {
  const s = shapeOf(part);
  const left = s.type === 'miter' ? s.left : 90, right = s.type === 'miter' ? s.right : 90;
  const cot = (deg: number) => (Math.abs(deg - 90) < 1e-9 ? 0 : 1 / Math.tan((deg * Math.PI) / 180));
  let dL = h * cot(left), dR = h * cot(right);
  if (flip) { const a = dL; dL = -dR; dR = -a; }
  const L = part.length;
  // top length Lt, bottom length Lb = Lt - dL - dR; the longer one equals L
  const Lt = dL + dR >= 0 ? L : L + dL + dR;
  const ts = 0, te = Lt, bs = dL, be = Lt - dR;
  const lo = Math.min(ts, bs), hi = Math.max(te, be);
  const ang = (d: number) => (Math.abs(d) < 1e-9 ? 90 : (Math.atan(h / Math.abs(d)) * 180) / Math.PI);
  return {
    dL, dR,
    topStart: ts - lo, topEnd: te - lo, botStart: bs - lo, botEnd: be - lo,
    extent: hi - lo,
    netLength: (Lt + (Lt - dL - dR)) / 2,
    leftAngle: ang(dL), rightAngle: ang(dR),
  };
}

/** Kerf measured along the bar for a cut at `angle` degrees to the bar axis. */
export function kerfAlong(kerf: number, angleDeg: number): number {
  return kerf / Math.sin((Math.max(1, Math.min(90, angleDeg)) * Math.PI) / 180);
}

// ---------------------------------------------------------------- text form (CSV / Excel import)

const TYPE_ALIASES: Record<string, ShapeType> = {
  '': 'rect', rect: 'rect', rectangle: 'rect', square: 'rect', box: 'rect',
  triangle: 'triangle', 'right triangle': 'triangle', 'right-triangle': 'triangle', 'isosceles': 'triangle',
  trapezoid: 'trapezoid', trapezium: 'trapezoid', parallelogram: 'parallelogram',
  circle: 'circle', disc: 'circle', disk: 'circle', round: 'circle', ellipse: 'ellipse', oval: 'ellipse',
  polygon: 'polygon', hexagon: 'polygon', octagon: 'polygon', pentagon: 'polygon',
  arch: 'arch', arched: 'arch', 'l-shape': 'lshape', lshape: 'lshape', l: 'lshape',
  custom: 'custom', outline: 'custom', miter: 'miter', mitre: 'miter',
};

/**
 * Shape from an import cell pair, e.g. ("trapezoid", "top=600; offset=300"), ("right triangle", ""),
 * ("hexagon", ""), ("mitre", "45/45"), ("custom", "0,0 500,0 250,400"). Returns null for a rectangle.
 * Throws an Error with a readable message when the text cannot be used.
 */
export function parseShapeText(typeText: string, paramText: string, L: number, W: number): ShapeSpec | null {
  const t = typeText.trim().toLowerCase();
  const type = TYPE_ALIASES[t];
  if (!type) throw new Error(`unknown shape "${typeText}"`);
  const p = (paramText || '').trim();
  const kv = new Map<string, number>();
  const re = /([a-z_]+)\s*[=:]\s*(-?\d+(?:\.\d+)?)/gi;
  for (let m = re.exec(p); m; m = re.exec(p)) kv.set(m[1].toLowerCase(), Number(m[2]));
  const nums = (p.match(/-?\d+(?:\.\d+)?/g) || []).map(Number);
  const need = (k: string, i: number, dflt?: number) => {
    const v = kv.has(k) ? kv.get(k)! : kv.size === 0 && nums[i] != null ? nums[i] : dflt;
    if (v == null || !isFinite(v)) throw new Error(`shape "${typeText}" needs ${k}`);
    return v;
  };
  switch (type) {
    case 'rect': return null;
    case 'triangle': {
      if (t.includes('right')) return { type, apex: kv.get('apex') === 1 || /right\s*=?\s*(r|1)/.test(p) ? 1 : 0 };
      if (t === 'isosceles') return { type, apex: 0.5 };
      const ax = kv.has('apex_x') ? kv.get('apex_x')! / L : need('apex', 0, 0.5);
      return { type, apex: ax };
    }
    case 'trapezoid': return { type, top: need('top', 0), offset: need('offset', 1, (L - need('top', 0)) / 2) };
    case 'parallelogram': return { type, offset: need('offset', 0) };
    case 'circle': return { type };
    case 'ellipse': return { type };
    case 'polygon': {
      const named: Record<string, number> = { hexagon: 6, octagon: 8, pentagon: 5 };
      return { type, sides: named[t] || need('sides', 0) };
    }
    case 'arch': return { type, rise: need('rise', 0, Math.min(L / 2, W)) };
    case 'lshape': return { type, cutLength: need('cut_length', 0), cutWidth: need('cut_width', 1) };
    case 'miter': return { type, left: need('left', 0), right: need('right', 1, need('left', 0)) };
    case 'custom': {
      if (nums.length < 6 || nums.length % 2) throw new Error('a custom outline needs x,y pairs for at least 3 points');
      const pts: Array<[number, number]> = [];
      for (let i = 0; i < nums.length; i += 2) pts.push([nums[i], nums[i + 1]]);
      return { type, points: pts };
    }
  }
  return null;
}
