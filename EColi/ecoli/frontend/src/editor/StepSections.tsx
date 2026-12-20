// The parts of a step around its actions: Overview, Browser and Variables.
import { Checkbox, Group, NumberInput, Select, Switch, Text, Textarea, TextInput } from '@mantine/core';
import { IconCopy } from '@tabler/icons-react';
import { notifications } from '@mantine/notifications';
import type { RawBrowser, RawStep } from '../api/raw';
import type { FieldErrors, Variable } from './model';

const ROWS = { display: 'grid', gap: '16px 20px', alignItems: 'center' } as const;

function SwitchRow({ label, text, checked, onChange }: { label: string; text: string; checked: boolean; onChange: (v: boolean) => void }) {
  return <>
    <span className="sc-label">{label}</span>
    <Group justify="space-between" wrap="nowrap"><Text size="sm" c="var(--sc-muted)">{text}</Text><Switch aria-label={label} checked={checked} onChange={(e) => onChange(e.currentTarget.checked)} /></Group>
  </>;
}

export function StepOverview({ step, errors, onChange }: { step: RawStep; errors: FieldErrors; onChange: (s: RawStep) => void }) {
  return (
    <div style={ROWS} className="sc-form-2col">
      <span className="sc-label">Name</span>
      <TextInput aria-label="Step name" value={step.name} maxLength={120} error={errors.name ?? (step.name.trim() ? undefined : 'Give the step a name')} onChange={(e) => onChange({ ...step, name: e.currentTarget.value })} />
      <span className="sc-label">Description</span>
      <Textarea aria-label="Step description" value={step.description ?? ''} error={errors.description} placeholder="What this step checks" autosize minRows={1} onChange={(e) => onChange({ ...step, description: e.currentTarget.value })} />
      <SwitchRow label="Stop the run if this step fails" text="Off: the next step still runs. Turn it on for steps the rest needs, like signing in." checked={step.stopOnFailure} onChange={(v) => onChange({ ...step, stopOnFailure: v })} />
      <SwitchRow label="Setup step" text="Setup steps run first, also when you run one step on its own." checked={step.setup} onChange={(v) => onChange({ ...step, setup: v })} />
      <SwitchRow label="Disable this step" text="A disabled step is skipped when the script runs." checked={!step.enabled} onChange={(v) => onChange({ ...step, enabled: !v })} />
    </div>
  );
}

const BROWSERS = [{ value: 'chromium', label: 'Chromium' }, { value: 'chrome', label: 'Google Chrome' }, { value: 'msedge', label: 'Microsoft Edge' }];
export const browserName = (b: RawBrowser) => BROWSERS.find((x) => x.value === b.type)?.label ?? b.type;
const SIZES = [
  { value: '1280x800', label: 'Laptop – 1280 × 800' }, { value: '1920x1080', label: 'Desktop – 1920 × 1080' }, { value: '1366x768', label: 'Small laptop – 1366 × 768' },
  { value: '820x1180', label: 'Tablet – 820 × 1180' }, { value: '390x844', label: 'Phone – 390 × 844' },
];
const OPTIONS: [string, string][] = [
  ['disablePasswordManager', 'Turn off the password manager'], ['disableNotifications', 'Turn off notifications'], ['disableDialogs', 'Turn off browser dialogs'],
  ['disableInfobars', 'Turn off infobars'], ['disableGeolocation', 'Turn off location'], ['blockAds', 'Block ads'],
];

export function StepBrowser({ step, errors, onChange }: { step: RawStep; errors: FieldErrors; onChange: (s: RawStep) => void }) {
  const b = step.browser;
  const set = (p: Partial<RawBrowser>) => onChange({ ...step, browser: { ...b, ...p } });
  const size = `${b.width}x${b.height}`;
  return (
    <div style={ROWS} className="sc-form-2col">
      <span className="sc-label">Browser</span>
      <Select aria-label="Browser" value={b.type} data={BROWSERS} allowDeselect={false} maw={320} error={errors['browser.type']} onChange={(type) => type && set({ type })} />
      <span className="sc-label">Window size</span>
      <Group gap={10} align="flex-start">
        <Select aria-label="Window size" value={SIZES.some((s) => s.value === size) ? size : 'own'} data={[...SIZES, { value: 'own', label: 'My own size' }]} allowDeselect={false} w={260}
          onChange={(v) => { if (v && v !== 'own') { const [width, height] = v.split('x').map(Number); set({ width, height }); } }} />
        <NumberInput aria-label="Window width" w={120} min={200} max={7680} value={b.width} error={errors['browser.width']} onChange={(v) => set({ width: Number(v) || 0 })} />
        <span aria-hidden style={{ paddingTop: 10, color: 'var(--sc-muted)' }}>×</span>
        <NumberInput aria-label="Window height" w={120} min={200} max={4320} value={b.height} error={errors['browser.height']} onChange={(v) => set({ height: Number(v) || 0 })} />
      </Group>
      <SwitchRow label="Show the browser" text="Off: the step runs in the background and no window opens." checked={!b.headless} onChange={(v) => set({ headless: !v })} />
      <span className="sc-label">Options</span>
      <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(min(230px, 100%), 1fr))', gap: 12 }}>
        {OPTIONS.map(([key, label]) => <Checkbox key={key} label={label} checked={!!b.options?.[key]} onChange={(e) => set({ options: { ...b.options, [key]: e.currentTarget.checked } })} />)}
      </div>
    </div>
  );
}

function VariableChip({ v }: { v: Variable }) {
  const copy = () => navigator.clipboard.writeText(v.text).then(
    () => notifications.show({ title: 'Copied', message: v.text, color: 'tfblue' }),
    () => notifications.show({ title: "Couldn't copy", message: 'The browser refused. Select the text and copy it yourself.', color: 'scfail' }));
  return (
    <Group gap={8} wrap="nowrap">
      <code className="sc-soft-in sc-mono" style={{ padding: '6px 10px', fontSize: 13, borderRadius: 10, overflowWrap: 'anywhere', minWidth: 0 }}>{v.text}</code>
      <button type="button" className="sc-icon-btn" aria-label={`Copy ${v.text}`} onClick={copy} style={{ flexShrink: 0 }}><IconCopy size={16} /></button>
      <Text size="xs" c="var(--sc-muted)">{v.from}</Text>
    </Group>
  );
}

/** Everything an action at the end of this step could use. */
export function StepVariables({ variables }: { variables: Variable[] }) {
  const data = variables.filter((v) => !v.text.startsWith('{{var.')), saved = variables.filter((v) => v.text.startsWith('{{var.'));
  const list = (title: string, items: Variable[], none: string) => (
    <div style={{ minWidth: 0 }}>
      <span className="sc-label" style={{ color: 'var(--sc-blue-ink)' }}>{title}</span>
      {items.length === 0 ? <Text size="sm" c="var(--sc-muted)" mt={12}>{none}</Text> : <div style={{ display: 'grid', gap: 8, marginTop: 12 }}>{items.map((v) => <VariableChip key={v.text + v.from} v={v} />)}</div>}
    </div>
  );
  return (
    <div className="sc-soft" style={{ padding: 22, display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(min(280px, 100%), 1fr))', gap: 22 }}>
      {list('Data columns', data, 'This script has no data columns yet. Add them on the DATA tab.')}
      {list('Saved by actions up to this step', saved, 'None yet – use “Save result as” on a Get action.')}
    </div>
  );
}
