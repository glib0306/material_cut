/**
 * SmartCut optimization core - shared data types.
 *
 * Canonical unit: millimetres, fixed precision of 0.1 mm (see units.ts).
 * 2D convention: a sheet/part has `length` along the X axis and `width` along the Y axis.
 * A rotated part swaps them. Counts are integers.
 */

import type { ShapeSpec } from './shapes';

export type Kind = '1d' | '2d';
/** saw/glass/shear cut straight lines; 'cnc' (router, laser, waterjet) cuts any outline. */
export type CuttingMethod = 'saw' | 'glass' | 'shear' | 'cnc';
export type Objective = 'min-waste' | 'min-operations' | 'balanced';

export interface Material {
  id: string;
  name: string;
  kind: Kind;
  /** Thickness in mm (2D) or profile code (1D); materials with different thickness never mix. */
  thickness?: number | null;
  /** True if the material has a grain/texture direction that parts may need to follow. */
  hasGrain?: boolean;
  /** 1D only: profile height (mm) across which mitre cuts run; needed for parts with mitre ends. */
  profileHeight?: number | null;
}

export interface StockItem {
  id: string;
  materialId: string;
  kind: Kind;
  /** Length (1D bar length or 2D sheet length along X), mm. */
  length: number;
  /** 2D only: sheet width along Y, mm. */
  width?: number | null;
  /** Integer quantity available. */
  quantity: number;
  /** Optional unit price per piece. null/undefined = unknown (never treated as zero). */
  unitPrice?: number | null;
  currency?: string | null;
  /** True for an off-cut from an earlier job held in remnant inventory. */
  isRemnant?: boolean;
  label?: string;
}

export interface PartDemand {
  id: string;
  name: string;
  materialId: string;
  kind: Kind;
  length: number;
  /** 2D only. */
  width?: number | null;
  quantity: number;
  /** 'fixed' forbids 90 degree rotation for this part. */
  rotation?: 'allowed' | 'fixed';
  /** Part must follow the material grain (implies no rotation when the material has grain). */
  followGrain?: boolean;
  /** Outline (2D) or end cuts (1D). Missing = rectangle / square ends. `length` × `width` is the bounding box. */
  shape?: ShapeSpec | null;
}

export interface SolverSettings {
  /** Saw blade width, mm. Used when cuttingMethod is 'saw'. */
  kerf: number;
  /** Glass scoring/breaking allowance, mm. Used when cuttingMethod is 'glass'. */
  scoringAllowance: number;
  /** Edge trim removed from every side (2D) or each end (1D), mm. */
  trim: number;
  /** Smallest offcut kept as a reusable remnant: 1D minimum length, 2D minimum short side, mm. */
  minRemnant: number;
  allowRotation: boolean;
  cuttingMethod: CuttingMethod;
  /** Restrict 2D layouts to edge-to-edge (guillotine) cuts. Forced on for glass. */
  guillotine: boolean;
  /** Search time limit for the whole optimization, ms. */
  timeLimitMs: number;
  /** Weight of one pattern change (machine setup) relative to one cut in the operations metric. */
  setupWeight: number;
  /** Balanced objective weights (material vs. operations), normalised internally. */
  balancedMaterialWeight: number;
  balancedOperationsWeight: number;
  /** Optional cost of one cut (same currency as stock prices). null = unknown. */
  costPerCut?: number | null;
  /** Try remnant inventory before new stock. */
  preferRemnants: boolean;
  /** Seed for the randomised search, so a run can be reproduced. */
  seed?: number;
}

export const DEFAULT_SETTINGS: SolverSettings = {
  kerf: 3,
  scoringAllowance: 0,
  trim: 0,
  minRemnant: 100,
  allowRotation: true,
  cuttingMethod: 'saw',
  guillotine: false,
  timeLimitMs: 5000,
  setupWeight: 5,
  balancedMaterialWeight: 0.6,
  balancedOperationsWeight: 0.4,
  costPerCut: null,
  preferRemnants: true,
  seed: 12345,
};

export interface Problem {
  kind: Kind;
  materials: Material[];
  stock: StockItem[];
  parts: PartDemand[];
  settings: SolverSettings;
}

/** One piece cut from a stock item. 1D: x = offset along the bar, len = part length. */
export interface Placement {
  partId: string;
  x: number;
  y: number;
  /** Size along X as placed. */
  len: number;
  /** Size along Y as placed (2D). */
  wid: number;
  rotated: boolean;
  /** Turn clockwise in degrees (0/90/180/270). Missing = 90 if rotated, else 0. */
  angle?: number;
  /** 1D: the part is turned over (mitre ends swapped). */
  flip?: boolean;
  /** 2D straight-cut methods: id of the rectangular blank the shaped part is cut from (shared by a pair). */
  blank?: string;
}

export interface Remnant {
  x: number;
  y: number;
  len: number;
  wid: number;
  /** true = at least minRemnant on its short side / length; kept in inventory. */
  reusable: boolean;
}

/** One straight cut. 1D: at position x. 2D: segment from (x1,y1) to (x2,y2). */
export interface Cut {
  seq: number;
  x1: number;
  y1: number;
  x2: number;
  y2: number;
}

/** A cutting pattern applied to `repeat` identical stock pieces. */
export interface Pattern {
  stockId: string;
  stockLength: number;
  stockWidth: number;
  repeat: number;
  placements: Placement[];
  remnants: Remnant[];
  /** Cut sequence. Empty when the method cannot give a physical sequence (non-guillotine 2D). */
  cuts: Cut[];
  /** Number of cuts for ONE piece of stock with this pattern. */
  cutCount: number;
  /** true when cutCount is an estimate (non-guillotine 2D). */
  cutCountEstimated: boolean;
  /** Shaped parts: scrap = consumed − finished − remnants − process loss (offcuts are not rectangles). */
  scrapByDifference?: boolean;
}

export interface Shortage {
  partId: string;
  name: string;
  required: number;
  produced: number;
  missing: number;
}

export interface PlanMetrics {
  stockPiecesUsed: number;
  /** Total consumed stock length (1D, mm) or area (2D, mm^2). */
  consumed: number;
  /** Total finished part length/area. */
  finished: number;
  /** Reusable remnants (length/area). */
  reusableRemnant: number;
  /** Offcuts below the remnant threshold. */
  scrap: number;
  /** Kerf, scoring allowance and edge trim. consumed = finished + reusableRemnant + scrap + processLoss. */
  processLoss: number;
  /** finished / consumed x 100. */
  utilization: number;
  /** (scrap + processLoss) / consumed x 100. Reusable remnants are not waste. */
  wastePercent: number;
  cutCount: number;
  cutCountEstimated: boolean;
  distinctPatterns: number;
  /** cutCount + setupWeight x distinctPatterns. */
  operations: number;
  partsRequired: number;
  partsProduced: number;
  /** null when any used stock piece has an unknown price. */
  materialCost: number | null;
  cutCost: number | null;
  totalCost: number | null;
  currency: string | null;
  costNote: string;
}

export type PlanStatus = 'complete' | 'incomplete';

export interface Plan {
  kind: Kind;
  materialId: string;
  algorithm: string;
  patterns: Pattern[];
  shortages: Shortage[];
  status: PlanStatus;
  metrics: PlanMetrics;
  /** Lower bound on stock pieces when one stock size is used; null otherwise. */
  stockLowerBound: number | null;
  /** True only when the stock lower bound is reached (a valid proof of minimum stock count). */
  provenMinimumStock: boolean;
  /** Stable signature used to tell distinct plans apart. */
  signature: string;
}

/** A problem may contain several materials; each is solved separately and combined. */
export interface Solution {
  objective: Objective;
  label: string;
  description: string;
  plans: Plan[];
  status: PlanStatus;
  metrics: PlanMetrics;
  signature: string;
}

export interface InputIssue {
  severity: 'error' | 'warning';
  code: string;
  message: string;
  itemId?: string;
}

export interface OptimizeResult {
  alternatives: Solution[];
  issues: InputIssue[];
  /** Explanations, e.g. why fewer than three alternatives were produced. */
  notes: string[];
  candidatesEvaluated: number;
  elapsedMs: number;
  cancelled: boolean;
  timedOut: boolean;
  solverVersion: string;
}

export interface ProgressInfo {
  phase: string;
  fraction: number;
  candidates: number;
  bestUtilization: number | null;
}

export const SOLVER_VERSION = 'smartcut-core 1.0.0';
