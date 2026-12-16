/** FR-04: input validation before solving. */
import { InputIssue, Material, PartDemand, Problem, SolverSettings, StockItem } from './types';
import { describeShape, isRectShape, miterGeometry, partArea, shapeProblems } from './shapes';

export function isPosNumber(v: unknown): v is number {
  return typeof v === 'number' && isFinite(v) && v > 0;
}

export function isNonNegInt(v: unknown): v is number {
  return typeof v === 'number' && isFinite(v) && Math.floor(v) === v && v >= 0;
}

export function canRotate(part: PartDemand, material: Material | undefined, s: SolverSettings): boolean {
  if (!s.allowRotation) return false;
  if (part.rotation === 'fixed') return false;
  if (material && material.hasGrain && part.followGrain) return false;
  return true;
}

/** The gap left by one cut, depending on the cutting method. */
export function cutGap(s: SolverSettings): number {
  return s.cuttingMethod === 'glass' ? s.scoringAllowance : s.kerf;
}

/** True when any part of the list has a non-rectangular outline or mitred ends. */
export function hasShapes(parts: PartDemand[]): boolean {
  return parts.some((p) => !isRectShape(p.shape));
}

/** Length a 1D part takes along the bar (mitred parts: from the first to the last point). */
export function barExtent(part: PartDemand, material: Material | undefined): number {
  if (isRectShape(part.shape) || !material || !(material.profileHeight! > 0)) return part.length;
  return Math.min(miterGeometry(part, material.profileHeight!, false).extent, miterGeometry(part, material.profileHeight!, true).extent);
}

export function usableLength(stock: StockItem, s: SolverSettings): number {
  return stock.length - 2 * s.trim;
}

export function usableWidth(stock: StockItem, s: SolverSettings): number {
  return (stock.width || 0) - 2 * s.trim;
}

export function partFitsStock(part: PartDemand, stock: StockItem, rot: boolean, s: SolverSettings): boolean {
  if (part.kind === '1d') return part.length <= usableLength(stock, s) + 1e-9;
  const L = usableLength(stock, s);
  const W = usableWidth(stock, s);
  const w = part.width || 0;
  if (part.length <= L + 1e-9 && w <= W + 1e-9) return true;
  return rot && w <= L + 1e-9 && part.length <= W + 1e-9;
}

export function validateProblem(p: Problem): InputIssue[] {
  const issues: InputIssue[] = [];
  const s = p.settings;
  const err = (code: string, message: string, itemId?: string) => issues.push({ severity: 'error', code, message, itemId });
  const warn = (code: string, message: string, itemId?: string) => issues.push({ severity: 'warning', code, message, itemId });

  // Settings
  if (!(s.kerf >= 0)) err('settings.kerf', 'Kerf (blade width) must be zero or positive.');
  if (!(s.scoringAllowance >= 0)) err('settings.scoring', 'Glass scoring allowance must be zero or positive.');
  if (!(s.trim >= 0)) err('settings.trim', 'Edge trim must be zero or positive.');
  if (!(s.minRemnant >= 0)) err('settings.minRemnant', 'Minimum reusable remnant must be zero or positive.');
  if (!(s.timeLimitMs > 0)) err('settings.time', 'Time limit must be positive.');
  if (s.costPerCut != null && !(s.costPerCut >= 0)) err('settings.costPerCut', 'Cost per cut must be zero or positive.');

  const mats = new Map<string, Material>();
  p.materials.forEach((m) => mats.set(m.id, m));

  // Stock
  for (const st of p.stock) {
    const name = st.label || st.id;
    const m = mats.get(st.materialId);
    if (!m) err('stock.material', `Stock "${name}" refers to an unknown material.`, st.id);
    else if (m.kind !== st.kind) err('stock.kind', `Stock "${name}" is ${st.kind.toUpperCase()} but material "${m.name}" is ${m.kind.toUpperCase()}.`, st.id);
    if (!isPosNumber(st.length)) err('stock.length', `Stock "${name}": length must be a positive number.`, st.id);
    if (st.kind === '2d' && !isPosNumber(st.width)) err('stock.width', `Stock "${name}": width must be a positive number.`, st.id);
    if (!isNonNegInt(st.quantity)) err('stock.qty', `Stock "${name}": quantity must be a whole number of zero or more.`, st.id);
    if (st.unitPrice != null && !(typeof st.unitPrice === 'number' && st.unitPrice >= 0))
      err('stock.price', `Stock "${name}": unit price must be zero or positive, or left empty when unknown.`, st.id);
    if (isPosNumber(st.length) && usableLength(st, s) <= 0)
      err('stock.trim', `Stock "${name}": edge trim leaves no usable length.`, st.id);
    if (st.kind === '2d' && isPosNumber(st.width) && usableWidth(st, s) <= 0)
      err('stock.trim', `Stock "${name}": edge trim leaves no usable width.`, st.id);
  }

  // Parts
  const ids = new Set<string>();
  for (const pt of p.parts) {
    const name = pt.name || pt.id;
    if (ids.has(pt.id)) err('part.dupId', `Part ID "${pt.id}" is used more than once.`, pt.id);
    ids.add(pt.id);
    const m = mats.get(pt.materialId);
    if (!m) err('part.material', `Part "${name}" refers to an unknown material.`, pt.id);
    else if (m.kind !== pt.kind) err('part.kind', `Part "${name}" is ${pt.kind.toUpperCase()} but material "${m.name}" is ${m.kind.toUpperCase()}.`, pt.id);
    if (!isPosNumber(pt.length)) err('part.length', `Part "${name}": length must be a positive number.`, pt.id);
    if (pt.kind === '2d' && !isPosNumber(pt.width)) err('part.width', `Part "${name}": width must be a positive number.`, pt.id);
    if (!(typeof pt.quantity === 'number' && Math.floor(pt.quantity) === pt.quantity && pt.quantity > 0))
      err('part.qty', `Part "${name}": quantity must be a whole number of 1 or more (got ${pt.quantity}).`, pt.id);
    if (pt.shape && isPosNumber(pt.length) && (pt.kind === '1d' || isPosNumber(pt.width))) {
      for (const msg of shapeProblems(pt.shape, pt.kind, pt.length, pt.width || 0))
        err('part.shape', `Part "${name}" (${describeShape(pt.shape, pt.length, pt.width)}): ${msg}.`, pt.id);
      if (pt.kind === '1d' && !isRectShape(pt.shape) && m && !(m.profileHeight! > 0))
        err('part.profileHeight', `Part "${name}" has mitre ends: set the profile height of material "${m.name}".`, pt.id);
      if (pt.kind === '1d' && !isRectShape(pt.shape) && m && m.profileHeight! > 0) {
        const g = miterGeometry(pt, m.profileHeight!, false);
        if (Math.min(g.topEnd - g.topStart, g.botEnd - g.botStart) <= 0)
          err('part.shape', `Part "${name}": the mitres meet before the end; the part is too short for these angles and profile height.`, pt.id);
      }
    }
  }
  if (s.cuttingMethod === 'cnc' && s.guillotine)
    warn('settings.cncGuillotine', 'Edge-to-edge (guillotine) cutting does not apply to CNC contour cutting and is ignored.');
  if (p.parts.length === 0) err('parts.empty', 'Add at least one part to cut.');
  if (issues.some((i) => i.severity === 'error')) return issues;

  // Compatibility, oversized parts, availability
  for (const pt of p.parts) {
    const m = mats.get(pt.materialId)!;
    const candidates = p.stock.filter((st) => st.materialId === pt.materialId && st.kind === pt.kind);
    if (candidates.length === 0) {
      err('part.noStock', `Part "${pt.name}": no stock is registered for material "${m.name}".`, pt.id);
      continue;
    }
    const withQty = candidates.filter((c) => c.quantity > 0);
    if (withQty.length === 0) {
      err('part.noStockQty', `Part "${pt.name}": all stock of material "${m.name}" has quantity 0.`, pt.id);
      continue;
    }
    const rot = canRotate(pt, m, s);
    const probe = pt.kind === '1d' ? { ...pt, length: barExtent(pt, m) } : pt;
    const fits = withQty.some((st) => partFitsStock(probe, st, rot, s));
    if (!fits) {
      const fitsIfRotated = !rot && pt.kind === '2d' && withQty.some((st) => partFitsStock(pt, st, true, s));
      if (fitsIfRotated)
        err('part.rotation', `Part "${pt.name}" fits only when rotated 90°, but rotation is not allowed for it.`, pt.id);
      else
        err('part.oversize', `Part "${pt.name}" (${dims(pt)}) is larger than every available ${m.name} stock after edge trim.`, pt.id);
    }
  }

  const matIds = Array.from(new Set(p.parts.map((x) => x.materialId)));
  for (const mid of matIds) {
    const m = mats.get(mid)!;
    const parts = p.parts.filter((x) => x.materialId === mid);
    const stock = p.stock.filter((x) => x.materialId === mid);
    const need = parts.reduce((a, x) => a + x.quantity * (x.kind === '2d' ? partArea(x) : barExtent(x, m)), 0);
    const have = stock.reduce(
      (a, x) => a + x.quantity * usableLength(x, s) * (x.kind === '2d' ? usableWidth(x, s) : 1),
      0
    );
    if (need > have + 1e-6)
      warn('stock.shortage', `Material "${m.name}": the parts need more ${m.kind === '1d' ? 'length' : 'area'} than all available stock. The plan will report shortages.`);
  }
  return issues;
}

function dims(p: PartDemand): string {
  return p.kind === '2d' ? `${p.width} × ${p.length} mm` : `${p.length} mm`;
}
