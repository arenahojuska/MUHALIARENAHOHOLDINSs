// Data tables as CSV: the first line is the column names. Comma or semicolon (Excel in South Africa uses ;).
import type { RawDataTable } from '../api/raw';

const some = (n: number, one: string) => `${n} ${one}${n === 1 ? '' : 's'}`;

/** What's wrong with a column name, or null. */
export function columnProblem(name: string, all: string[], index: number, where: string): string | null {
  if (!name.trim()) return `${where}: column ${index + 1} has no name.`;
  if (!/^[A-Za-z0-9_]+$/.test(name)) return `${where}: the column name “${name}” can only use letters, numbers and underscores (no spaces). For example: ${name.trim().replace(/[^A-Za-z0-9_]+/g, '_')}.`;
  if (name.length > 60) return `${where}: the column name ${name} is too long (60 characters at most).`;
  if (all.findIndex((c) => c.toLowerCase() === name.toLowerCase()) !== index) return `${where}: there are two columns called ${name}.`;
  return null;
}

export function tableProblems(t: RawDataTable, where: string): string[] {
  const out = t.columns.map((c, i) => columnProblem(c, t.columns, i, where)).filter((m): m is string => !!m);
  if (t.columns.length > 50) out.push(`${where} can have at most 50 columns.`);
  if (t.rows.length > 1000) out.push(`${where} can have at most 1,000 rows.`);
  return out;
}

function countOutsideQuotes(line: string, ch: string) {
  let n = 0, quoted = false;
  for (const c of line) { if (c === '"') quoted = !quoted; else if (c === ch && !quoted) n++; }
  return n;
}

/** Reads a CSV file. Throws an Error that says which line is wrong. */
export function parseCsv(source: string): RawDataTable {
  const text = source.replace(/^\uFEFF/, '');
  if (!text.trim()) throw new Error('The file is empty.');
  const first = text.split(/\r?\n/, 1)[0];
  const comma = countOutsideQuotes(first, ';') > countOutsideQuotes(first, ',') ? ';' : ',';
  const lines: { line: number; cells: string[] }[] = [];
  let row: string[] = [], cell = '', quoted = false, closed = false, line = 1, rowStart = 1, quoteLine = 0;
  const endCell = () => { row.push(cell); cell = ''; closed = false; };
  for (let i = 0; i < text.length; i++) {
    const c = text[i];
    if (quoted) {
      if (c !== '"') { if (c === '\n') line++; cell += c; }
      else if (text[i + 1] === '"') { cell += '"'; i++; }
      else { quoted = false; closed = true; }
    } else if (c === '"') {
      if (cell.trim() || closed) throw new Error(`Line ${line}: there is a " in the middle of a value. Put the whole value in quotes and write the quote twice, like "say ""hi""".`);
      cell = ''; quoted = true; quoteLine = line;
    } else if (c === comma) endCell();
    else if (c === '\n') { endCell(); lines.push({ line: rowStart, cells: row }); row = []; line++; rowStart = line; }
    else if (c === '\r') continue;
    else if (closed) { if (c.trim()) throw new Error(`Line ${line}: there is text after a closing quote. Check the " marks.`); }
    else cell += c;
  }
  if (quoted) throw new Error(`Line ${quoteLine}: a quote " is opened but never closed.`);
  if (cell !== '' || row.length) { endCell(); lines.push({ line: rowStart, cells: row }); }
  const [head, ...rows] = lines.filter((l) => !(l.cells.length === 1 && !l.cells[0].trim()));
  const columns = head.cells.map((c) => c.trim());
  const bad = tableProblems({ columns, rows: rows.map((r) => r.cells) }, 'The file')[0];
  if (bad) throw new Error(bad);
  const odd = rows.find((r) => r.cells.length !== columns.length);
  if (odd) throw new Error(`Line ${odd.line} has ${some(odd.cells.length, 'value')}, but the first line has ${some(columns.length, 'column')}.`);
  return { columns, rows: rows.map((r) => r.cells) };
}

export function toCsv(t: RawDataTable): string {
  const quote = (v: string) => (/[",;\r\n]/.test(v) || /^\s|\s$/.test(v) ? `"${v.replace(/"/g, '""')}"` : v);
  return [t.columns, ...t.rows].map((r) => r.map((v) => quote(String(v ?? ''))).join(',')).join('\r\n') + '\r\n';
}

/** Saves text as a file on the user's computer. The first character makes Excel read it as UTF-8. */
export function download(name: string, text: string) {
  const url = URL.createObjectURL(new Blob(['\uFEFF' + text], { type: 'text/csv;charset=utf-8' }));
  const a = Object.assign(document.createElement('a'), { href: url, download: name });
  document.body.append(a);
  a.click();
  a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}
