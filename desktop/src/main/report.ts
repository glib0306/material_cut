/**
 * Reports (FR-13, FR-16): one report model rendered as editable XLSX (exceljs), editable DOCX (docx)
 * and HTML (for OS printing and PDF). Every report carries units, project ID, revision, assumptions and diagrams.
 */
import ExcelJS from 'exceljs';
import {
  AlignmentType, BorderStyle, Document, HeadingLevel, ImageRun, Packer, PageOrientation, Paragraph, ShadingType, Table, TableCell,
  TableRow, TextRun, WidthType,
} from 'docx';
import { Plan, Problem } from '../core/types';
import { ProjectRec, SolutionRec } from '../shared/model';
import { describeShape, isRectShape } from '../core/shapes';
import { placedNet } from '../core/layout';

export interface Diagram {
  planIndex: number;
  patternIndex: number;
  /** PNG as base64 (no data: prefix). */
  png: string;
  width: number;
  height: number;
}

type Cell = string | number;
interface TableData { title: string; headers: string[]; rows: Cell[][]; numeric?: boolean[] }

export interface ReportModel {
  title: string;
  subtitle: string;
  header: [string, string][];
  assumptions: [string, string][];
  summary: TableData;
  tables: TableData[];
  notes: string[];
  diagrams: { caption: string; d: Diagram }[];
  shortages: boolean;
}

const f1 = (v: number) => (Math.abs(v - Math.round(v)) < 1e-9 ? String(Math.round(v)) : v.toFixed(1));
const pct = (v: number) => (Number.isFinite(v) ? v.toFixed(1) + ' %' : '—');
const m2 = (mm2: number) => (mm2 / 1e6).toFixed(2);
const m = (mm: number) => (mm / 1000).toFixed(2);

export function buildReportModel(project: ProjectRec, sol: SolutionRec, diagrams: Diagram[], company: string): ReportModel {
  const snap: Problem = sol.inputSnapshot;
  const s = sol.settings;
  const partById = new Map(snap.parts.map((p) => [p.id, p] as [string, typeof snap.parts[0]]));
  const matById = new Map(snap.materials.map((x) => [x.id, x] as [string, typeof snap.materials[0]]));
  const stockById = new Map(snap.stock.map((x) => [x.id, x] as [string, typeof snap.stock[0]]));
  const stockName = (id: string) => {
    const st = stockById.get(id);
    if (!st) return id;
    return st.label || `${matById.get(st.materialId)?.name || ''} ${st.kind === '2d' ? `${f1(st.width || 0)}×${f1(st.length)}` : f1(st.length)}`;
  };
  const partName = (id: string) => partById.get(id)?.name || id;
  const size = (kind: string, len: number, wid: number | null | undefined) => (kind === '2d' ? `${f1(wid || 0)} × ${f1(len)}` : f1(len));
  const approval = { candidate: 'Not approved (candidate)', approved: 'APPROVED', produced: 'Produced', superseded: 'Superseded' }[sol.approval];

  const header: [string, string][] = [
    ['Project', `${project.code} – ${project.name}`],
    ['Customer', project.customer || '—'],
    ['Input revision', `${sol.inputRevision}${sol.current === false ? ' (project has changed since — re-optimize before use)' : ''}`],
    ['Plan', `${sol.label} [${sol.id.slice(0, 8)}]`],
    ['Status', `${sol.status === 'complete' ? 'Complete' : 'INCOMPLETE – shortages'}; ${approval}`],
    ['Generated', new Date(sol.createdAt).toLocaleString()],
    ['Printed', new Date().toLocaleString()],
    ['Units', 'Lengths in millimetres (mm); 1D totals in metres (m); areas in square metres (m²); sizes W × L'],
  ];
  if (company) header.unshift(['Company', company]);

  const method = s.cuttingMethod === 'glass' ? `Glass (score & break), allowance ${f1(s.scoringAllowance)} mm`
    : s.cuttingMethod === 'cnc' ? `CNC contour cutting (true-shape nesting), spacing ${f1(s.kerf)} mm`
    : `${s.cuttingMethod === 'saw' ? 'Saw' : 'Shear'}, kerf ${f1(s.kerf)} mm`;
  const shaped = snap.parts.some((p) => !isRectShape(p.shape));
  const assumptions: [string, string][] = [
    ['Cutting method', method],
    ['Edge trim', `${f1(s.trim)} mm per side`],
    ['Guillotine (edge-to-edge) cuts', s.cuttingMethod === 'cnc' ? 'Not applicable (contour cutting)' : s.guillotine || s.cuttingMethod === 'glass' ? 'Required' : 'Not required'],
    ['90° rotation', s.allowRotation ? 'Allowed (unless fixed per part or grain)' : 'Not allowed'],
    ['Minimum reusable remnant', `${f1(s.minRemnant)} mm (1D length / 2D short side)`],
    ['1D cut convention', 'One kerf after each part unless the part ends exactly at the usable end'],
    ['Utilization', 'Finished part length or area ÷ consumed stock length or area'],
    ...(shaped ? [
      ['Shaped parts', s.cuttingMethod === 'cnc'
        ? 'True outlines are nested; parts keep one tool width apart. Finished area = true part area.'
        : 'Each shaped part is cut from its rectangular blank (bounding box); two identical triangles or trapezoids share one blank, the second turned 180°. Finished area = true part area; the rest of each blank is scrap.'],
      ['Mitred bars', 'Length = long point; finished length = average of the two edges. Kerf along the bar = kerf ÷ sin(cut angle).'],
    ] as [string, string][] : []),
    ['Cost basis', sol.metrics.costNote || '—'],
    ['Solver', `${sol.solverVersion}; time limit ${(s.timeLimitMs / 1000).toFixed(0)} s`],
  ];

  const summaryRows: Cell[][] = sol.plans.map((p) => {
    const mat = matById.get(p.materialId);
    const M = p.metrics;
    const big = p.kind === '2d' ? m2 : m;
    const unit = p.kind === '2d' ? 'm²' : 'm';
    return [
      mat ? mat.name : p.materialId, p.kind.toUpperCase(), M.stockPiecesUsed, `${big(M.consumed)} ${unit}`, `${big(M.finished)} ${unit}`,
      pct(M.utilization), `${big(M.reusableRemnant)} ${unit}`, `${big(M.scrap + M.processLoss)} ${unit} (${pct(M.wastePercent)})`,
      `${M.cutCountEstimated ? '≈' : ''}${M.cutCount}`, M.distinctPatterns,
      M.totalCost == null ? 'unknown' : `${M.totalCost.toFixed(2)} ${M.currency || ''}`.trim(),
      p.provenMinimumStock ? 'Minimum stock proven' : p.stockLowerBound != null ? `Lower bound ${p.stockLowerBound}` : '—',
    ];
  });
  const summary: TableData = {
    title: 'Summary',
    headers: ['Material', 'Type', 'Stock pieces', 'Consumed', 'Finished', 'Utilization', 'Reusable remnant', 'Waste', 'Cuts', 'Patterns', 'Cost', 'Optimality'],
    rows: summaryRows,
    numeric: [false, false, true, true, true, true, true, true, true, true, true, false],
  };

  // Required vs produced
  const produced = new Map<string, number>();
  for (const p of sol.plans) for (const pt of p.patterns) for (const pl of pt.placements) produced.set(pl.partId, (produced.get(pl.partId) || 0) + pt.repeat);
  const partsTable: TableData = {
    title: 'Parts: required vs produced',
    headers: ['Part', 'Material', 'Size (mm)', 'Shape', 'Required', 'Produced', 'Missing'],
    rows: snap.parts.map((p) => {
      const n = produced.get(p.id) || 0;
      return [p.name, matById.get(p.materialId)?.name || '', size(p.kind, p.length, p.width), describeShape(p.shape, p.length, p.width), p.quantity, n, Math.max(0, p.quantity - n)];
    }),
    numeric: [false, false, false, false, true, true, true],
  };

  const patRows: Cell[][] = [];
  let pIndex = 0;
  sol.plans.forEach((plan) => {
    plan.patterns.forEach((pt) => {
      pIndex++;
      const counts = new Map<string, number>();
      for (const pl of pt.placements) counts.set(pl.partId, (counts.get(pl.partId) || 0) + 1);
      const content = Array.from(counts.entries()).map(([id, n]) => `${partName(id)} ×${n}`).join(', ');
      const mat = matById.get(plan.materialId);
      const used = pt.placements.reduce((a, pl) => a + placedNet(plan.kind, pl, partById.get(pl.partId), mat && mat.profileHeight), 0);
      const tot = plan.kind === '2d' ? pt.stockLength * pt.stockWidth : pt.stockLength;
      patRows.push([`P${pIndex}`, stockName(pt.stockId), size(plan.kind, pt.stockLength, pt.stockWidth), pt.repeat, content,
        `${pt.cutCountEstimated ? '≈' : ''}${pt.cutCount}`, pct((used / tot) * 100)]);
    });
  });
  const patternsTable: TableData = {
    title: 'Cutting patterns and repetitions',
    headers: ['Pattern', 'Stock', 'Stock size (mm)', 'Repeat ×', 'Parts on one piece', 'Cuts / piece', 'Utilization'],
    rows: patRows,
    numeric: [false, false, false, true, false, true, true],
  };

  const stockUse = new Map<string, number>();
  for (const p of sol.plans) for (const pt of p.patterns) stockUse.set(pt.stockId, (stockUse.get(pt.stockId) || 0) + pt.repeat);
  const stockTable: TableData = {
    title: 'Stock consumption',
    headers: ['Stock', 'Size (mm)', 'Available at planning', 'Used', 'Left after job', 'Unit price'],
    rows: Array.from(stockUse.entries()).map(([id, n]) => {
      const st = stockById.get(id);
      return [stockName(id), st ? size(st.kind, st.length, st.width) : '', st ? st.quantity : '', n, st ? st.quantity - n : '',
        st && st.unitPrice != null ? `${st.unitPrice} ${st.currency || ''}`.trim() : 'unknown'];
    }),
    numeric: [false, false, true, true, true, true],
  };

  const remAgg = new Map<string, { mat: string; size: string; n: number; reusable: boolean }>();
  for (const p of sol.plans)
    for (const pt of p.patterns)
      for (const r of pt.remnants) {
        const k = `${p.materialId}|${r.len}|${r.wid}|${r.reusable}`;
        const e = remAgg.get(k) || { mat: matById.get(p.materialId)?.name || '', size: size(p.kind, r.len, r.wid), n: 0, reusable: r.reusable };
        e.n += pt.repeat;
        remAgg.set(k, e);
      }
  const remRows = Array.from(remAgg.values()).sort((a, b) => Number(b.reusable) - Number(a.reusable) || b.n - a.n);
  const remTable: TableData = {
    title: 'Remnants (off-cuts)',
    headers: ['Material', 'Size (mm)', 'Quantity', 'Class'],
    rows: remRows.map((r) => [r.mat, r.size, r.n, r.reusable ? 'Reusable – keep in inventory' : 'Scrap (below minimum)']),
    numeric: [false, false, true, false],
  };

  const shortRows: Cell[][] = [];
  for (const p of sol.plans) for (const sh of p.shortages) shortRows.push([sh.name, sh.required, sh.produced, sh.missing]);
  const tables = [partsTable, patternsTable, stockTable, remTable];
  if (shortRows.length) tables.unshift({ title: 'SHORTAGES', headers: ['Part', 'Required', 'Produced', 'Missing'], rows: shortRows, numeric: [false, true, true, true] });

  const diag = diagrams.map((d) => {
    const plan: Plan | undefined = sol.plans[d.planIndex];
    const pt = plan?.patterns[d.patternIndex];
    let idx = 0;
    for (let i = 0; i < d.planIndex; i++) idx += sol.plans[i].patterns.length;
    idx += d.patternIndex + 1;
    return {
      caption: pt ? `Pattern P${idx}: ${stockName(pt.stockId)} – cut ×${pt.repeat}` : `Pattern P${idx}`,
      d,
    };
  });

  return {
    title: `Cutting Plan – ${sol.label}`,
    subtitle: `${project.code} ${project.name}`,
    header, assumptions, summary, tables,
    notes: sol.notes,
    diagrams: diag,
    shortages: shortRows.length > 0,
  };
}

// ---------------- XLSX ----------------
export async function toXlsx(model: ReportModel): Promise<Buffer> {
  const wb = new ExcelJS.Workbook();
  wb.creator = 'SmartCut';
  wb.created = new Date();
  const blue = 'FF1565C0';
  const head = (ws: ExcelJS.Worksheet, row: ExcelJS.Row) => {
    row.eachCell((c) => {
      c.font = { bold: true, color: { argb: 'FFFFFFFF' } };
      c.fill = { type: 'pattern', pattern: 'solid', fgColor: { argb: blue } };
      c.alignment = { vertical: 'middle', wrapText: true };
    });
  };
  const sum = wb.addWorksheet('Summary');
  sum.addRow([model.title]).font = { bold: true, size: 16 };
  sum.addRow([]);
  for (const [k, v] of model.header) { const r = sum.addRow([k, v]); r.getCell(1).font = { bold: true }; }
  sum.addRow([]);
  sum.addRow(['Assumptions']).font = { bold: true, size: 13 };
  for (const [k, v] of model.assumptions) { const r = sum.addRow([k, v]); r.getCell(1).font = { bold: true }; }
  sum.addRow([]);
  sum.addRow([model.summary.title]).font = { bold: true, size: 13 };
  head(sum, sum.addRow(model.summary.headers));
  for (const r of model.summary.rows) sum.addRow(r);
  if (model.notes.length) {
    sum.addRow([]);
    sum.addRow(['Notes']).font = { bold: true, size: 13 };
    for (const n of model.notes) sum.addRow([n]);
  }
  sum.columns.forEach((c, i) => (c.width = i === 0 ? 30 : i === 1 ? 60 : 16));

  for (const t of model.tables) {
    const ws = wb.addWorksheet(t.title.replace(/[\\/?*[\]:]/g, '').slice(0, 31));
    ws.addRow([t.title]).font = { bold: true, size: 13 };
    ws.addRow(['All lengths in mm']).font = { italic: true, color: { argb: 'FF666666' } };
    head(ws, ws.addRow(t.headers));
    for (const r of t.rows) ws.addRow(r);
    ws.views = [{ state: 'frozen', ySplit: 3 }];
    t.headers.forEach((h, i) => {
      const maxLen = Math.max(h.length, ...t.rows.map((r) => String(r[i] ?? '').length));
      ws.getColumn(i + 1).width = Math.min(70, Math.max(10, maxLen + 2));
    });
  }

  if (model.diagrams.length) {
    const ws = wb.addWorksheet('Diagrams');
    let row = 1;
    for (const { caption, d } of model.diagrams) {
      ws.getCell(row, 1).value = caption;
      ws.getCell(row, 1).font = { bold: true };
      const id = wb.addImage({ base64: d.png, extension: 'png' });
      const w = 760;
      const h = Math.round((d.height / d.width) * w);
      ws.addImage(id, { tl: { col: 0, row }, ext: { width: w, height: h } });
      row += Math.ceil(h / 20) + 3;
    }
    ws.getColumn(1).width = 18;
  }
  const buf = await wb.xlsx.writeBuffer();
  return Buffer.from(buf as ArrayBuffer);
}

// ---------------- DOCX ----------------
function docTable(t: TableData, opts: { fontSize?: number } = {}): Table {
  const size = opts.fontSize || 18;
  const border = { style: BorderStyle.SINGLE, size: 4, color: 'B0BEC5' };
  const borders = { top: border, bottom: border, left: border, right: border };
  const cell = (text: string, header: boolean, right: boolean) =>
    new TableCell({
      borders,
      shading: header ? { type: ShadingType.CLEAR, fill: '1565C0', color: 'auto' } : undefined,
      margins: { top: 40, bottom: 40, left: 80, right: 80 },
      children: [new Paragraph({
        alignment: right ? AlignmentType.RIGHT : AlignmentType.LEFT,
        children: [new TextRun({ text, bold: header, size, color: header ? 'FFFFFF' : undefined })],
      })],
    });
  return new Table({
    width: { size: 100, type: WidthType.PERCENTAGE },
    rows: [
      new TableRow({ tableHeader: true, children: t.headers.map((h) => cell(h, true, false)) }),
      ...t.rows.map((r) => new TableRow({ children: r.map((v, i) => cell(String(v), false, !!(t.numeric && t.numeric[i]))) })),
    ],
  });
}

export async function toDocx(model: ReportModel): Promise<Buffer> {
  const kv = (pairs: [string, string][]) =>
    docTable({ title: '', headers: ['Item', 'Value'], rows: pairs.map(([k, v]) => [k, v]) });
  const children: (Paragraph | Table)[] = [
    new Paragraph({ heading: HeadingLevel.TITLE, children: [new TextRun(model.title)] }),
    new Paragraph({ children: [new TextRun({ text: model.subtitle, size: 24, color: '455A64' })] }),
    new Paragraph(''),
    kv(model.header),
    new Paragraph({ heading: HeadingLevel.HEADING_1, children: [new TextRun('Assumptions')] }),
    kv(model.assumptions),
    new Paragraph({ heading: HeadingLevel.HEADING_1, children: [new TextRun(model.summary.title)] }),
    docTable(model.summary, { fontSize: 15 }),
  ];
  if (model.notes.length) {
    children.push(new Paragraph({ heading: HeadingLevel.HEADING_2, children: [new TextRun('Notes')] }));
    for (const n of model.notes) children.push(new Paragraph({ bullet: { level: 0 }, children: [new TextRun(n)] }));
  }
  for (const t of model.tables) {
    children.push(new Paragraph({ heading: HeadingLevel.HEADING_1, children: [new TextRun(t.title)] }));
    children.push(docTable(t));
  }
  if (model.diagrams.length) {
    children.push(new Paragraph({ heading: HeadingLevel.HEADING_1, pageBreakBefore: true, children: [new TextRun('Cutting diagrams')] }));
    for (const { caption, d } of model.diagrams) {
      const w = 900; // px at 96 dpi ≈ 23.8 cm (landscape page)
      const h = Math.round((d.height / d.width) * w);
      children.push(new Paragraph({ keepNext: true, children: [new TextRun({ text: caption, bold: true })] }));
      children.push(new Paragraph({ children: [new ImageRun({ data: Buffer.from(d.png, 'base64'), transformation: { width: w, height: Math.min(h, 560) } })] }));
    }
  }
  const doc = new Document({
    creator: 'SmartCut',
    title: model.title,
    styles: { default: { document: { run: { font: 'Calibri', size: 20 } } } },
    sections: [{
      properties: { page: { size: { orientation: PageOrientation.LANDSCAPE }, margin: { top: 720, bottom: 720, left: 720, right: 720 } } },
      children,
    }],
  });
  return Packer.toBuffer(doc);
}

// ---------------- HTML (print / PDF) ----------------
const esc = (s: unknown) => String(s).replace(/[&<>"]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]!));

export function toHtml(model: ReportModel): string {
  const table = (t: TableData) =>
    `<table><thead><tr>${t.headers.map((h) => `<th>${esc(h)}</th>`).join('')}</tr></thead><tbody>${t.rows
      .map((r) => `<tr>${r.map((v, i) => `<td class="${t.numeric && t.numeric[i] ? 'num' : ''}">${esc(v)}</td>`).join('')}</tr>`)
      .join('')}</tbody></table>`;
  const kv = (pairs: [string, string][]) => `<table class="kv">${pairs.map(([k, v]) => `<tr><th>${esc(k)}</th><td>${esc(v)}</td></tr>`).join('')}</table>`;
  return `<!DOCTYPE html><html><head><meta charset="utf-8"><title>${esc(model.title)}</title>
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; img-src data:; style-src 'unsafe-inline'">
<style>
  @page { size: A4 landscape; margin: 12mm; }
  body { font-family: 'Segoe UI', Arial, sans-serif; font-size: 10pt; color: #1a2433; }
  h1 { font-size: 18pt; margin: 0 0 2px; color: #0d47a1; }
  h2 { font-size: 12.5pt; margin: 16px 0 6px; color: #0d47a1; border-bottom: 1px solid #cfd8e3; padding-bottom: 2px; }
  .sub { color: #546e7a; margin-bottom: 10px; }
  table { border-collapse: collapse; width: 100%; margin-bottom: 6px; page-break-inside: auto; }
  tr { page-break-inside: avoid; }
  th, td { border: 1px solid #cfd8e3; padding: 3px 6px; text-align: left; vertical-align: top; }
  thead th { background: #1565c0; color: #fff; }
  table.kv th { width: 210px; background: #eef3fa; }
  td.num { text-align: right; font-variant-numeric: tabular-nums; }
  .warn { background: #fdecea; border: 1px solid #f5c2c0; color: #8a1c14; padding: 6px 10px; font-weight: 600; }
  figure { margin: 10px 0 16px; page-break-inside: avoid; }
  figcaption { font-weight: 600; margin-bottom: 4px; }
  figure img { max-width: 100%; max-height: 160mm; border: 1px solid #cfd8e3; }
  .grid { display: grid; grid-template-columns: 1fr 1fr; gap: 12px; }
</style></head><body>
<h1>${esc(model.title)}</h1><div class="sub">${esc(model.subtitle)}</div>
${model.shortages ? '<div class="warn">INCOMPLETE PLAN – some parts cannot be produced from the available stock. See SHORTAGES.</div>' : ''}
<div class="grid"><div><h2>Job</h2>${kv(model.header)}</div><div><h2>Assumptions</h2>${kv(model.assumptions)}</div></div>
<h2>${esc(model.summary.title)}</h2>${table(model.summary)}
${model.notes.length ? `<h2>Notes</h2><ul>${model.notes.map((n) => `<li>${esc(n)}</li>`).join('')}</ul>` : ''}
${model.tables.map((t) => `<h2>${esc(t.title)}</h2>${table(t)}`).join('\n')}
${model.diagrams.length ? `<h2 style="page-break-before:always">Cutting diagrams</h2>${model.diagrams
    .map(({ caption, d }) => `<figure><figcaption>${esc(caption)}</figcaption><img src="data:image/png;base64,${d.png}"></figure>`)
    .join('')}` : ''}
</body></html>`;
}
