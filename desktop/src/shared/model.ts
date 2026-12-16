/** Application-level records shared by main process, preload and renderer. */
import type { ShapeSpec } from '../core/shapes';
import type { Kind, OptimizeResult, Plan, PlanMetrics, SolverSettings, Objective, Problem } from '../core/types';

export type ProjectStatus = 'draft' | 'approved' | 'in_production' | 'completed' | 'archived';
export type Approval = 'candidate' | 'approved' | 'produced' | 'superseded';
export type RemnantStatus = 'available' | 'used' | 'scrapped';

export interface MaterialRec {
  id: string;
  name: string;
  kind: Kind;
  thickness: number | null;
  hasGrain: boolean;
  note: string | null;
  /** 1D: profile height for mitre cuts, mm. */
  profileHeight: number | null;
}

export interface StockRec {
  id: string;
  materialId: string;
  kind: Kind;
  label: string | null;
  length: number;
  width: number | null;
  quantity: number;
  unitPrice: number | null;
  currency: string | null;
  note: string | null;
}

export interface RemnantRec {
  id: string;
  materialId: string;
  kind: Kind;
  length: number;
  width: number | null;
  quantity: number;
  status: RemnantStatus;
  sourceStockId: string | null;
  sourceSolutionId: string | null;
  note: string | null;
  createdAt: string;
}

export interface ProjectRec {
  id: string;
  code: string;
  name: string;
  customer: string | null;
  status: ProjectStatus;
  revision: number;
  settings: SolverSettings;
  note: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface ProjectSummary extends ProjectRec {
  partCount: number;
  pieceCount: number;
  solutionCount: number;
  approvedSolutionId: string | null;
}

export interface PartRec {
  id: string;
  projectId: string;
  code: string;
  name: string;
  materialId: string;
  kind: Kind;
  length: number;
  width: number | null;
  quantity: number;
  rotation: 'allowed' | 'fixed';
  followGrain: boolean;
  note: string | null;
  sort: number;
  /** Outline (2D) or mitre ends (1D); null = rectangle / square ends. */
  shape: ShapeSpec | null;
}

export interface SolutionRec {
  id: string;
  projectId: string;
  inputRevision: number;
  objective: Objective | 'manual';
  label: string;
  status: 'complete' | 'incomplete';
  approval: Approval;
  metrics: PlanMetrics;
  plans: Plan[];
  inputSnapshot: Problem;
  settings: SolverSettings;
  solverVersion: string;
  notes: string[];
  manualEdit: boolean;
  createdAt: string;
  approvedAt: string | null;
  producedAt: string | null;
  /** Computed: false when the project changed after this solution was generated. */
  current?: boolean;
}

export interface ProductionInput {
  /** Extra stock pieces damaged during production, per stock id (deducted in addition to the plan). */
  damagedStock?: Record<string, number>;
  /** Parts rejected after cutting, per part id (recorded for variance tracking). */
  rejectedParts?: Record<string, number>;
  note?: string;
}

export interface ProductionEventRec {
  id: string;
  solutionId: string | null;
  projectId: string | null;
  action: string;
  quantity: number | null;
  detail: any;
  createdAt: string;
}

export interface AppSettings {
  language: 'en';
  theme: 'blue';
  lengthUnit: 'mm' | 'cm' | 'm' | 'in';
  areaUnit: 'm2' | 'mm2' | 'ft2';
  decimals: number;
  showPartLabels: boolean;
  defaultSolver: SolverSettings;
  companyName: string;
}

export interface LicenseStatus {
  machineId: string;
  state: 'none' | 'valid' | 'expired' | 'bad-signature' | 'wrong-machine' | 'malformed';
  type: string | null;
  licensedTo: string | null;
  validUntil: string | null;
  message: string;
}

export interface DashboardStats {
  projects: number;
  activeProjects: number;
  materials: number;
  stockPieces: number;
  remnantsAvailable: number;
  lastSolutions: { projectId: string; projectName: string; label: string; utilization: number; createdAt: string }[];
}

export type { OptimizeResult };
