import { Group, Text, Tooltip } from '@mantine/core';
import { notifications } from '@mantine/notifications';
import { IconChevronDown, IconChevronUp, IconColumnInsertRight, IconDownload, IconRowInsertBottom, IconTrash, IconUpload, IconX } from '@tabler/icons-react';
import { useRef, useState } from 'react';
import type { RawDataTable, RawScript } from '../api/raw';
import { ConfirmDialog } from '../components/Dialogs';
import { GoButton, PillTabs, SoftButton } from '../components/Soft';
import { download, parseCsv, tableProblems, toCsv } from './csv';

export type ScriptData = RawScript['data'];
type Which = 'request' | 'expected';
const NAME: Record<Which, string> = { request: 'Request Data', expected: 'Expected Data' };

/** Everything that must be right before the tables can be saved. */
export const dataProblems = (d: ScriptData) => [...tableProblems(d.request, NAME.request), ...tableProblems(d.expected, NAME.expected)];

const move = <T,>(list: T[], from: number, to: number) => { const out = [...list]; out.splice(to, 0, ...out.splice(from, 1)); return out; };

/** The DATA tab: Request Data and Expected Data. Row N of both is one run through the script. */
export function DataTables({ data, scriptName, dirty, saving, errors, onChange, onSave, onDiscard, onErrors }: {
  data: ScriptData; scriptName: string; dirty: boolean; saving: boolean; errors: string[]; onChange: (d: ScriptData) => void; onSave: () => void; onDiscard: () => void; onErrors: (e: string[]) => void;
}) {
  const [which, setWhich] = useState<Which>('request');
  const [ask, setAsk] = useState<{ title: string; text: string; ok: string; go: () => void } | null>(null);
  const file = useRef<HTMLInputElement>(null);
  const t = data[which];
  const set = (next: RawDataTable) => onChange({ ...data, [which]: next });
  const runs = Math.max(data.request.rows.length, data.expected.rows.length);

  const addColumn = () => {
    let n = t.columns.length + 1;
    while (t.columns.includes(`column${n}`)) n++;
    set({ columns: [...t.columns, `column${n}`], rows: t.rows.map((r) => [...r, '']) });
  };
  const dropColumn = (ci: number) => {
    const go = () => set({ columns: t.columns.filter((_, i) => i !== ci), rows: t.rows.map((r) => r.filter((_, i) => i !== ci)) });
    if (t.rows.some((r) => r[ci])) setAsk({ title: 'Delete this column?', text: `“${t.columns[ci] || `Column ${ci + 1}`}” and its values in every row go when you save.`, ok: 'Delete column', go });
    else go();
  };
  const importCsv = async (f?: File) => {
    if (!f) return;
    if (f.size > 2 * 1024 * 1024) { onErrors([`${f.name} is bigger than 2 MB, so it can't be imported.`]); return; }
    try {
      const next = parseCsv(await f.text());
      const go = () => {
        onErrors([]);
        set(next);
        notifications.show({ title: `Imported ${next.rows.length} row${next.rows.length === 1 ? '' : 's'}`, message: 'Press Save data to keep them.', color: 'tfblue' });
      };
      if (t.columns.length) setAsk({ title: `Replace ${NAME[which]}?`, text: `${NAME[which]} becomes the ${next.columns.length} columns and ${next.rows.length} rows in ${f.name}. Nothing is saved until you press Save data.`, ok: 'Replace', go });
      else go();
    } catch (e) { onErrors([`${f.name} can't be imported. ${(e as Error).message}`]); }
  };

  return (
    <section className="sc-soft" aria-label="Data sources" style={{ padding: 'clamp(16px, 3vw, 24px)', display: 'flex', flexDirection: 'column', gap: 18 }}>
      <Group justify="space-between" gap="md">
        <PillTabs label="Data table" tabs={['REQUEST DATA', 'EXPECTED DATA']} value={which === 'request' ? 'REQUEST DATA' : 'EXPECTED DATA'} onChange={(v) => setWhich(v === 'REQUEST DATA' ? 'request' : 'expected')} />
        <Group gap={10}>
          <SoftButton size="sm" icon={<IconColumnInsertRight size={16} />} onClick={addColumn}>Add column</SoftButton>
          <SoftButton size="sm" icon={<IconRowInsertBottom size={16} />} disabled={!t.columns.length} onClick={() => set({ ...t, rows: [...t.rows, t.columns.map(() => '')] })}>Add row</SoftButton>
          <SoftButton size="sm" icon={<IconUpload size={16} />} onClick={() => file.current?.click()}>Import CSV</SoftButton>
          <SoftButton size="sm" icon={<IconDownload size={16} />} disabled={!t.columns.length} onClick={() => download(`${scriptName.replace(/[^\w\- ]+/g, '').trim() || 'script'} - ${which}-data.csv`, toCsv(t))}>Export CSV</SoftButton>
          <input ref={file} type="file" accept=".csv,text/csv" hidden aria-label="CSV file to import" onChange={(e) => { const f = e.currentTarget.files?.[0]; e.currentTarget.value = ''; importCsv(f); }} />
        </Group>
      </Group>
      <Text size="sm" c="var(--sc-muted)">{runs ? `${runs} row${runs === 1 ? '' : 's'} – each run goes through the script once per row, using row 1 of both tables, then row 2, and so on.` : 'No rows – the script runs once.'} Use a column in any field as {`{{${which}_data.name}}`}.</Text>

      {t.columns.length === 0 ? <div className="sc-dashed" style={{ padding: 28, textAlign: 'center' }}><Text fw={700} className="sc-h">{NAME[which]} is empty</Text><Text size="sm" c="var(--sc-muted)" mt={4}>Add a column, or import a CSV file whose first line is the column names.</Text></div> : (
        <div style={{ overflowX: 'auto', position: 'relative' }}>
          <table className="sc-table">
            <thead><tr><th scope="col">Row</th>
              {t.columns.map((c, ci) => (
                <th key={ci} scope="col"><span style={{ display: 'flex', alignItems: 'center', gap: 4 }}>
                  <input className="sc-cell sc-mono" value={c} maxLength={60} aria-label={`Name of column ${ci + 1}`} onChange={(e) => set({ ...t, columns: t.columns.map((x, i) => (i === ci ? e.target.value : x)) })} />
                  <button type="button" className="sc-icon-btn sc-danger" aria-label={`Delete column ${c || ci + 1}`} onClick={() => dropColumn(ci)}><IconX size={15} /></button></span></th>
              ))}
              <th><span className="sc-sr-only">Row tools</span></th></tr></thead>
            <tbody>
              {t.rows.map((r, ri) => (
                <tr key={ri}>
                  <th scope="row">{ri + 1}</th>
                  {t.columns.map((c, ci) => <td key={ci}><input className="sc-cell" value={r[ci] ?? ''} aria-label={`Row ${ri + 1}, ${c || `column ${ci + 1}`}`} onChange={(e) => set({ ...t, rows: t.rows.map((x, i) => (i === ri ? x.map((y, j) => (j === ci ? e.target.value : y)) : x)) })} /></td>)}
                  <td style={{ whiteSpace: 'nowrap' }}>
                    <Tooltip label="Move up"><button type="button" className="sc-icon-btn" aria-label={`Move row ${ri + 1} up`} disabled={ri === 0} onClick={() => set({ ...t, rows: move(t.rows, ri, ri - 1) })}><IconChevronUp size={16} /></button></Tooltip>
                    <Tooltip label="Move down"><button type="button" className="sc-icon-btn" aria-label={`Move row ${ri + 1} down`} disabled={ri === t.rows.length - 1} onClick={() => set({ ...t, rows: move(t.rows, ri, ri + 1) })}><IconChevronDown size={16} /></button></Tooltip>
                    <Tooltip label="Delete row"><button type="button" className="sc-icon-btn sc-danger" aria-label={`Delete row ${ri + 1}`} onClick={() => set({ ...t, rows: t.rows.filter((_, i) => i !== ri) })}><IconTrash size={16} /></button></Tooltip>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
      {data.request.rows.length > 0 && data.expected.rows.length > 0 && data.request.rows.length !== data.expected.rows.length && (
        <Text size="sm" c="var(--sc-warn)">Request Data has {data.request.rows.length} rows and Expected Data has {data.expected.rows.length}. The missing cells count as empty.</Text>
      )}
      {errors.length > 0 && <div className="sc-error" role="alert">{errors.map((m) => <div key={m}>{m}</div>)}</div>}
      <Group justify="flex-end" gap={12}>
        <Text size="sm" c="var(--sc-muted)" style={{ flex: 1 }}>{dirty ? 'You have unsaved changes' : 'All changes saved'}</Text>
        <SoftButton onClick={onDiscard} disabled={!dirty || saving}>Discard</SoftButton>
        <GoButton onClick={onSave} disabled={!dirty || saving}>Save data</GoButton>
      </Group>
      <ConfirmDialog opened={!!ask} onClose={() => setAsk(null)} title={ask?.title ?? ''} text={ask?.text ?? ''} okLabel={ask?.ok ?? ''} onOk={async () => { ask?.go(); setAsk(null); }} />
    </section>
  );
}
