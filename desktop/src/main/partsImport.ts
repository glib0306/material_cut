/** CSV / XLSX part list import (FR-03). Imported content is treated as plain data only: formulas are never evaluated. */
import * as fs from 'fs';
import ExcelJS from 'exceljs';
import { ImportedPartRow } from '../shared/api';
import { parseShapeText, ShapeSpec } from '../core/shapes';

const ALIASES: Record<string, string[]> = {
  code: ['code', 'id', 'part id', 'part', 'part no', 'no'],
  name: ['name', 'part name', 'description', 'desc'],
  material: ['material', 'material name'],
  length: ['length', 'l', 'length (mm)', 'len'],
  width: ['width', 'w', 'width (mm)', 'wid'],
  quantity: ['quantity', 'qty', 'count', 'pcs'],
  rotation: ['rotation', 'rotate', 'can rotate'],
  shape: ['shape', 'form', 'outline', 'ends', 'end cuts'],
  shapeParams: ['shape params', 'shape parameters', 'shape_params', 'params', 'parameters'],
};

function parseCsv(text: string): string[][] {
  const delim = (text.split('\n')[0].match(/;/g) || []).length > (text.split('\n')[0].match(/,/g) || []).length ? ';' : ',';
  const rows: string[][] = [];
  let row: string[] = [], cur = '', q = false;
  for (let i = 0; i < text.length; i++) {
    const c = text[i];
    if (q) {
      if (c === '"' && text[i + 1] === '"') { cur += '"'; i++; }
      else if (c === '"') q = false;
      else cur += c;
    } else if (c === '"') q = true;
    else if (c === delim) { row.push(cur); cur = ''; }
    else if (c === '\n' || c === '\r') {
      if (c === '\r' && text[i + 1] === '\n') i++;
      row.push(cur); cur = '';
      if (row.some((x) => x.trim() !== '')) rows.push(row);
      row = [];
    } else cur += c;
  }
  row.push(cur);
  if (row.some((x) => x.trim() !== '')) rows.push(row);
  return rows;
}

function cellText(v: ExcelJS.CellValue): string {
  if (v == null) return '';
  if (typeof v === 'object') {
    if ('result' in (v as any)) return (v as any).result == null ? '' : String((v as any).result); // formula: use cached result only
    if ('richText' in (v as any)) return (v as any).richText.map((r: any) => r.text).join('');
    if ('text' in (v as any)) return String((v as any).text);
    if (v instanceof Date) return v.toISOString();
    return '';
  }
  return String(v);
}

const toNum = (s: string) => {
  const t = s.trim().replace(/\s/g, '').replace(/,(\d{1,2})$/, '.$1').replace(/,/g, '');
  return t === '' ? NaN : Number(t);
};

export async function readPartsFile(file: string): Promise<{ rows: ImportedPartRow[]; warnings: string[] }> {
  const stat = fs.statSync(file);
  if (stat.size > 20 * 1024 * 1024) throw new Error('The file is larger than 20 MB.');
  let grid: string[][];
  if (/\.xlsx$/i.test(file)) {
    const wb = new ExcelJS.Workbook();
    await wb.xlsx.readFile(file);
    const ws = wb.worksheets[0];
    if (!ws) throw new Error('The workbook has no sheets.');
    grid = [];
    ws.eachRow((r) => {
      const vals: string[] = [];
      for (let c = 1; c <= Math.min(ws.columnCount, 30); c++) vals.push(cellText(r.getCell(c).value).trim());
      if (vals.some((x) => x)) grid.push(vals);
    });
  } else {
    grid = parseCsv(fs.readFileSync(file, 'utf8').replace(/^﻿/, ''));
  }
  if (!grid.length) throw new Error('The file contains no rows.');
  if (grid.length > 5001) throw new Error('At most 5,000 part rows can be imported at once.');

  const header = grid[0].map((h) => h.trim().toLowerCase());
  const idx: Record<string, number> = {};
  for (const [k, al] of Object.entries(ALIASES)) {
    const i = header.findIndex((h) => al.includes(h));
    if (i >= 0) idx[k] = i;
  }
  let body = grid;
  if ('length' in idx && 'quantity' in idx) body = grid.slice(1);
  else {
    // No recognised header: assume code, name, length, width, quantity
    Object.assign(idx, { code: 0, name: 1, length: 2, width: 3, quantity: 4 });
    if (isNaN(toNum(grid[0][2] || ''))) body = grid.slice(1);
  }
  const warnings: string[] = [];
  const rows: ImportedPartRow[] = [];
  body.forEach((r, i) => {
    const get = (k: string) => (idx[k] != null ? (r[idx[k]] || '').trim() : '');
    const code = get('code') || `P${i + 1}`;
    const length = toNum(get('length'));
    const widthS = get('width');
    const width = widthS === '' ? null : toNum(widthS);
    const quantity = toNum(get('quantity'));
    const rot = get('rotation').toLowerCase();
    if (isNaN(length) || isNaN(quantity) || (width !== null && isNaN(width))) {
      warnings.push(`Row ${i + 1} (${code}): non-numeric size or quantity – check it before saving.`);
    }
    let shape: ShapeSpec | null = null;
    if (get('shape') || get('shapeParams')) {
      try {
        shape = parseShapeText(get('shape'), get('shapeParams'), length, width || 0);
      } catch (e) {
        warnings.push(`Row ${i + 1} (${code}): ${(e as Error).message}; imported as a rectangle.`);
      }
    }
    rows.push({
      code, name: get('name') || code, material: get('material') || null, length, width, quantity,
      rotation: ['no', 'fixed', 'false', '0', 'n'].includes(rot) ? 'fixed' : 'allowed', shape,
    });
  });
  return { rows, warnings };
}
