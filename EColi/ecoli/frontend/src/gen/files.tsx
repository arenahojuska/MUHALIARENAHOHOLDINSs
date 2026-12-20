import { Group, Text } from '@mantine/core';
import { Dropzone } from '@mantine/dropzone';
import { IconFileText, IconPhoto, IconUpload, IconX } from '@tabler/icons-react';
import { showError } from '../components/Dialogs';

const EXT = ['pdf', 'docx', 'xlsx', 'xlsm', 'xls', 'png', 'jpg', 'jpeg', 'gif', 'bmp', 'txt', 'md', 'json', 'yaml', 'yml', 'xml', 'csv', 'html', 'htm'];
const MAX = 25 * 1024 ** 2, MOST = 12;
export const total = (files: File[]) => files.reduce((n, f) => n + f.size, 0);
export const tooBig = (files: File[]) => total(files) > MAX;
const size = (n: number) => (n < 1024 ** 2 ? `${Math.max(1, Math.round(n / 1024))} KB` : `${(n / 1024 ** 2).toFixed(1)} MB`);

/** The documents Egoli reads: drop or browse, then a list to take files out of. */
export function Documents({ files, setFiles, title, disabled }: { files: File[]; setFiles: (f: File[]) => void; title: string; disabled?: boolean }) {
  const add = (more: File[]) => {
    const out = [...files];
    for (const f of more) {
      if (!EXT.includes(f.name.split('.').pop()?.toLowerCase() ?? '')) { showError(`${f.name} can't be read`, new Error('Use PDF, Word, Excel, a picture, or a text or API file.')); continue; }
      if (out.some((x) => x.name === f.name && x.size === f.size)) continue;
      if (out.length >= MOST) { showError('Too many files', new Error(`Up to ${MOST} files at a time.`)); break; }
      out.push(f);
    }
    setFiles(out);
  };
  return (
    <div>
      <Dropzone onDrop={add} disabled={disabled} radius="lg" className="sc-soft-in" aria-label={title} style={{ border: '2px dashed var(--sc-line-strong)', background: 'var(--sc-soft-in)', cursor: disabled ? 'not-allowed' : 'pointer' }}>
        <Group justify="center" gap={8} wrap="nowrap"><IconUpload size={18} color="var(--sc-blue-ink)" /><Text fw={600} size="sm">{title}</Text></Group>
        <Text ta="center" size="xs" c="var(--sc-muted)" mt={4}>PDF, Word, Excel, pictures, text or API files (JSON, YAML). Up to {MOST} files, 25 MB in total.</Text>
      </Dropzone>
      {files.length > 0 && <ul aria-label="Chosen files" style={{ listStyle: 'none', margin: '14px 0 0', padding: 0, display: 'flex', flexWrap: 'wrap', gap: 12 }}>{files.map((f, i) => (
        <li key={f.name + f.size} className="sc-soft-sm" style={{ display: 'inline-flex', alignItems: 'center', gap: 10, padding: '6px 8px 6px 14px', maxWidth: '100%' }}>
          {/\.(png|jpe?g|gif|bmp)$/i.test(f.name) ? <IconPhoto size={17} /> : <IconFileText size={17} />}<span style={{ overflowWrap: 'anywhere', fontSize: 14, fontWeight: 600 }}>{f.name}</span><Text size="xs" c="var(--sc-muted)" style={{ whiteSpace: 'nowrap' }}>{size(f.size)}</Text>
          <button type="button" className="sc-icon-btn" aria-label={`Remove ${f.name}`} disabled={disabled} onClick={() => setFiles(files.filter((_, j) => j !== i))}><IconX size={16} /></button>
        </li>))}</ul>}
      {tooBig(files) && <Text size="sm" c="var(--sc-fail)" mt={10} role="alert">The files add up to {size(total(files))}. 25 MB is the most; remove some.</Text>}
    </div>
  );
}
