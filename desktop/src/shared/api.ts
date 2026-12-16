/** The only bridge between the sandboxed renderer and the main process (NFR-04). */
import type { OptimizeResult, Plan, PlanMetrics, Problem, SolverSettings, Kind } from '../core/types';
import type {
  AppSettings, DashboardStats, LicenseStatus, MaterialRec, PartRec, ProductionEventRec, ProductionInput, ProjectRec,
  ProjectSummary, RemnantRec, RemnantStatus, SolutionRec, StockRec,
} from './model';
import type { Diagram } from '../main/report';

export interface ImportedPartRow {
  code: string;
  name: string;
  material: string | null;
  length: number;
  width: number | null;
  quantity: number;
  rotation: 'allowed' | 'fixed';
  shape?: import('../core/shapes').ShapeSpec | null;
}

export interface AppInfo {
  version: string;
  dbPath: string;
  recoveredFrom: string | null;
  solverVersion: string;
}

export interface SmartCutApi {
  appInfo(): Promise<AppInfo>;
  getAppSettings(): Promise<AppSettings>;
  saveAppSettings(s: AppSettings): Promise<AppSettings>;
  dashboard(): Promise<DashboardStats>;

  listMaterials(): Promise<MaterialRec[]>;
  saveMaterial(m: Partial<MaterialRec> & { name: string; kind: Kind }): Promise<MaterialRec>;
  deleteMaterial(id: string): Promise<void>;
  listStock(materialId?: string): Promise<StockRec[]>;
  saveStock(s: Partial<StockRec> & { materialId: string; length: number; quantity: number }): Promise<StockRec>;
  deleteStock(id: string): Promise<void>;
  listRemnants(filter?: { materialId?: string; status?: RemnantStatus }): Promise<RemnantRec[]>;
  saveRemnant(r: Partial<RemnantRec> & { materialId: string; length: number; quantity: number }): Promise<RemnantRec>;
  setRemnantStatus(id: string, status: RemnantStatus): Promise<void>;
  deleteRemnant(id: string): Promise<void>;

  listProjects(q?: { search?: string; status?: string; includeArchived?: boolean }): Promise<ProjectSummary[]>;
  getProject(id: string): Promise<ProjectRec>;
  createProject(p: { name: string; customer?: string | null; note?: string | null }): Promise<ProjectRec>;
  updateProject(id: string, p: { name?: string; customer?: string | null; note?: string | null }): Promise<ProjectRec>;
  saveProjectSettings(id: string, s: SolverSettings): Promise<ProjectRec>;
  duplicateProject(id: string): Promise<ProjectRec>;
  setProjectStatus(id: string, status: 'archived' | 'draft'): Promise<ProjectRec>;
  deleteProject(id: string): Promise<void>;

  listParts(projectId: string): Promise<PartRec[]>;
  savePart(projectId: string, p: Partial<PartRec>): Promise<PartRec>;
  addParts(projectId: string, rows: Partial<PartRec>[]): Promise<number>;
  deleteParts(projectId: string, ids: string[]): Promise<void>;
  pickPartsFile(): Promise<{ file: string; rows: ImportedPartRow[]; warnings: string[] } | null>;

  buildProblem(projectId: string): Promise<Problem>;
  saveAlternatives(projectId: string, problem: Problem, result: OptimizeResult): Promise<SolutionRec[]>;
  listSolutions(projectId: string, includeSuperseded?: boolean): Promise<SolutionRec[]>;
  getSolution(id: string): Promise<SolutionRec>;
  approveSolution(id: string): Promise<SolutionRec>;
  unapproveSolution(id: string): Promise<SolutionRec>;
  confirmProduction(id: string, input: ProductionInput): Promise<{ solution: SolutionRec; eventId: string; newRemnants: number }>;
  saveManualSolution(projectId: string, baseSolutionId: string, plans: Plan[], metrics: PlanMetrics): Promise<SolutionRec>;
  listEvents(projectId?: string): Promise<ProductionEventRec[]>;

  reportHtml(solutionId: string, diagrams: Diagram[]): Promise<string>;
  exportReport(solutionId: string, format: 'xlsx' | 'docx' | 'pdf', diagrams: Diagram[]): Promise<string | null>;
  printReport(solutionId: string, diagrams: Diagram[]): Promise<boolean>;

  backup(): Promise<string | null>;
  restore(): Promise<boolean>;
  exportProject(id: string): Promise<string | null>;
  importProject(mergeStock: boolean): Promise<ProjectRec | null>;

  licenseStatus(): Promise<LicenseStatus>;
  activateLicense(token: string): Promise<LicenseStatus>;
  deactivateLicense(): Promise<LicenseStatus>;
  copyText(text: string): Promise<void>;
}

export const API_METHODS: (keyof SmartCutApi)[] = [
  'appInfo', 'getAppSettings', 'saveAppSettings', 'dashboard',
  'listMaterials', 'saveMaterial', 'deleteMaterial', 'listStock', 'saveStock', 'deleteStock',
  'listRemnants', 'saveRemnant', 'setRemnantStatus', 'deleteRemnant',
  'listProjects', 'getProject', 'createProject', 'updateProject', 'saveProjectSettings', 'duplicateProject', 'setProjectStatus', 'deleteProject',
  'listParts', 'savePart', 'addParts', 'deleteParts', 'pickPartsFile',
  'buildProblem', 'saveAlternatives', 'listSolutions', 'getSolution', 'approveSolution', 'unapproveSolution', 'confirmProduction',
  'saveManualSolution', 'listEvents',
  'reportHtml', 'exportReport', 'printReport',
  'backup', 'restore', 'exportProject', 'importProject',
  'licenseStatus', 'activateLicense', 'deactivateLicense', 'copyText',
];

export interface IpcResult<T> {
  ok: boolean;
  value?: T;
  error?: string;
  userError?: boolean;
}
