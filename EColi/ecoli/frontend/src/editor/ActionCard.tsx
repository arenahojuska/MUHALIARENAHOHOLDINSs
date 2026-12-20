import { Box, Collapse, Group, Menu, NumberInput, Select, Switch, Text, Textarea, TextInput, Tooltip, UnstyledButton } from '@mantine/core';
import { IconAlertTriangle, IconArrowBarToDown, IconBan, IconChevronDown, IconChevronUp, IconCopy, IconDots, IconEye, IconGripVertical, IconPlayerPlay, IconTrash } from '@tabler/icons-react';
import { useMemo } from 'react';
import { useSortable } from '@dnd-kit/sortable';
import { CSS } from '@dnd-kit/utilities';
import type { RawAction } from '../api/raw';
import { CategoryPill } from '../components/CategoryIcon';
import { CatalogField, Field, LocatorField, type EditorContext } from './fields';
import { applies, categoryOf, changeType, groupOf, GROUP_ORDER, isFixedWait, selectorOf, totalWait, typeOf, type FieldErrors } from './model';
import { sentence } from './sentence';

export type ActionOp = 'up' | 'down' | 'duplicate' | 'disable' | 'delete' | 'below' | 'runFrom';

/** These fields have their own place at the bottom of the card. */
const ELSEWHERE = ['saveAs', 'soft', 'not', 'customMessage'];

export function ActionCard({ a, n, count, open, ctx, errors, onOpen, onChange, onOp, alone }: {
  a: RawAction; n: number; count: number; open: boolean; ctx: EditorContext; errors: FieldErrors; onOpen: () => void; onChange: (a: RawAction) => void; onOp: (op: ActionOp) => void;
  /** On the import review a card stands on its own: no dragging, and no run. */
  alone?: boolean;
}) {
  const { attributes, listeners, setNodeRef, setActivatorNodeRef, transform, transition, isDragging } = useSortable({ id: a.id, disabled: alone });
  const t = typeOf(a, ctx.catalog);
  const words = sentence(a, ctx.catalog, ctx.step, ctx.bank);
  const selector = selectorOf(a.locator);
  const bad = Object.keys(errors).length;
  const types = useMemo(() => GROUP_ORDER.map((group) => ({ group, items: ctx.catalog.types.filter((x) => groupOf(x) === group).map((x) => ({ value: x.id, label: x.name })) })), [ctx.catalog]);
  const setField = (key: string, v: unknown) => {
    const fields = { ...a.fields };
    if (v === undefined) delete fields[key]; else fields[key] = v;
    onChange({ ...a, fields });
  };
  const ops: [ActionOp, string, typeof IconCopy, boolean][] = [
    ['up', 'Move up', IconChevronUp, n === 1], ['down', 'Move down', IconChevronDown, n === count],
    ['duplicate', 'Duplicate', IconCopy, false], ['disable', a.enabled ? 'Disable' : 'Enable', a.enabled ? IconBan : IconEye, false], ['delete', 'Delete', IconTrash, false],
  ];
  const more: [ActionOp, string, typeof IconCopy][] = [['below', 'Add an action below', IconArrowBarToDown], ['runFrom', 'Run from here', IconPlayerPlay]];
  const item = ([op, label, Icon, off]: [ActionOp, string, typeof IconCopy, boolean?]) => (
    <Menu.Item key={op} disabled={off} leftSection={<Icon size={16} />} onClick={() => onOp(op)} style={op === 'delete' ? { color: 'var(--sc-fail)' } : undefined}>{label}</Menu.Item>
  );
  const own = (t?.fields ?? []).filter((f) => !ELSEWHERE.includes(f.key) && applies(f, a.fields));
  const fixed = isFixedWait(a);

  return (
    <div ref={setNodeRef} id={`action-${a.id}`} role="listitem" aria-label={`Action ${n}`} className={`sc-soft sc-action${a.enabled ? '' : ' is-disabled'}${open ? ' sc-selected' : ''}${bad ? ' has-error' : ''}`}
      style={{ padding: '16px clamp(14px, 2.5vw, 22px)', transform: CSS.Translate.toString(transform), transition, opacity: isDragging ? 0.6 : 1, borderRadius: 20, position: 'relative', zIndex: isDragging ? 2 : undefined }}>
      <div className="sc-action-head" style={{ display: 'flex', alignItems: 'center', gap: 12 }}>
        {!alone && <span ref={setActivatorNodeRef} {...attributes} {...listeners} aria-label={`Drag action ${n}. Press space, then the arrow keys, then space again`} style={{ cursor: 'grab', color: 'var(--sc-muted)', display: 'inline-flex', touchAction: 'none' }}><IconGripVertical size={18} /></span>}
        <span className="sc-go-btn sc-chip-count" style={{ width: 34, height: 34, borderRadius: 17, fontSize: 14, flexShrink: 0 }}>{n}</span>
        <div style={{ flex: '1 1 auto', minWidth: 0 }}>
          {open
            ? <Select aria-label={`Action ${n} type`} value={a.type} data={types} searchable allowDeselect={false} placeholder="Choose what to do" nothingFoundMessage="No action is called that" size="md" maxDropdownHeight={360} error={errors.type}
                onChange={(id) => { const next = ctx.catalog.types.find((x) => x.id === id); if (next && next.id !== a.type) onChange(changeType(a, next)); }} />
            : <UnstyledButton onClick={onOpen} aria-expanded={false} aria-label={`Action ${n}: ${t?.name ?? 'not chosen'}. ${words}. Open it`} style={{ width: '100%', textAlign: 'left' }}>
                <Text fw={700} className="sc-action-title" truncate>{t?.name ?? 'Choose an action'}{!a.enabled && <Text span size="xs" c="var(--sc-muted)" fw={600}> · disabled</Text>}</Text>
                <Text size="sm" c="var(--sc-ink-2)" fs="italic" truncate>{words}{selector && <Text span className="sc-mono" size="xs" c="var(--sc-muted)" fs="normal"> · {selector}</Text>}</Text>
              </UnstyledButton>}
        </div>
        {bad > 0 && <Tooltip label={`${bad} thing${bad === 1 ? '' : 's'} to fix`}><IconAlertTriangle size={19} color="var(--sc-fail)" style={{ flexShrink: 0 }} aria-label={`${bad} thing${bad === 1 ? '' : 's'} to fix`} /></Tooltip>}
        <span className="sc-hide-xs" style={{ flexShrink: 0 }}><CategoryPill category={categoryOf(t)} /></span>
        <Group gap={2} wrap="nowrap" visibleFrom="sm">
          {ops.map(([op, label, Icon, off]) => (
            <Tooltip key={op} label={label}><button type="button" className={`sc-icon-btn${op === 'delete' ? ' sc-danger' : ''}`} aria-label={`${label} action ${n}`} disabled={off} style={{ opacity: off ? 0.35 : 1 }} onClick={() => onOp(op)}><Icon size={17} /></button></Tooltip>
          ))}
        </Group>
        <Menu position="bottom-end" width={210}>
          <Menu.Target><button type="button" className="sc-icon-btn" aria-label={`More for action ${n}`}><IconDots size={18} /></button></Menu.Target>
          <Menu.Dropdown>{!alone && more.map((m) => item([...m, false]))}<Box hiddenFrom="sm">{!alone && <Menu.Divider />}{ops.map(item)}</Box></Menu.Dropdown>
        </Menu>
        <UnstyledButton onClick={onOpen} aria-expanded={open} aria-label={open ? `Close action ${n}` : `Open action ${n}`} className="sc-soft-sm" style={{ width: 34, height: 34, borderRadius: 17, display: 'inline-flex', alignItems: 'center', justifyContent: 'center', color: 'var(--sc-blue-ink)', flexShrink: 0 }}>
          {open ? <IconChevronUp size={17} /> : <IconChevronDown size={17} />}
        </UnstyledButton>
      </div>

      {/* Only the open card has its fields on the page: a long step stays quick. */}
      <Collapse expanded={open}>{open && <>
        <Textarea mt={12} className="sc-action-body" aria-label={`Action ${n} description`} placeholder={words} value={a.description ?? ''} autosize minRows={1} size="sm"
          styles={{ input: { fontStyle: 'italic', color: 'var(--sc-ink-2)' } }} onChange={(e) => onChange({ ...a, description: e.currentTarget.value })} />
        {t && <Text className="sc-action-body" size="xs" c="var(--sc-muted)" mt={8}>{t.help}{t.warning ? ` ${t.warning}` : ''}</Text>}
        {t && <div className="sc-action-body" style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(min(260px, 100%), 1fr))', gap: 22, marginTop: 18 }}>
          {t.locator !== 'none' && !(a.type === 'switch_frame' && a.fields.by && a.fields.by !== 'locator') && (
            <div style={{ gridColumn: '1 / -1' }}>
              <LocatorField a={a} ctx={ctx} value={a.locator} onChange={(locator) => onChange({ ...a, locator })} prefix="locator." label={t.locator === 'optional' ? 'How & where to find (optional)' : 'How & where to find'} required={t.locator === 'required'} errors={errors} />
            </div>
          )}
          {own.filter((f) => f.kind !== 'switch').map((f) => <CatalogField key={f.key} a={a} f={f} ctx={ctx} errors={errors} onChange={(v) => setField(f.key, v)} />)}
          {t.assertion && <Field label="Custom failure message" hint="Optional. Shown in the results when this check fails.">
            <TextInput aria-label="Custom failure message" value={String(a.fields.customMessage ?? '')} error={errors.customMessage} onChange={(e) => setField('customMessage', e.currentTarget.value || undefined)} />
          </Field>}
          <div style={{ display: 'flex', gap: 18, flexWrap: 'wrap', alignItems: 'flex-start', gridColumn: '1 / -1' }}>
            <div style={{ flex: '1 1 220px', maxWidth: 280 }}>
              {fixed
                ? <Field label="Wait for" required hint="An exact pause. Prefer Wait for Element – it carries on as soon as it can.">
                    <NumberInput aria-label="Wait for, in ms" min={100} max={300000} step={500} thousandSeparator="," value={a.waitMs} error={errors.waitMs} rightSection={<Text size="xs" c="var(--sc-muted)" pr={10}>ms</Text>} rightSectionWidth={40}
                      onChange={(v) => onChange({ ...a, waitMs: Number(v) || 0 })} />
                  </Field>
                : <Field label="Extra wait" hint={<>Added to the 1-minute default. Leave 0 for 1 minute. · <b style={{ color: 'var(--sc-blue-ink)' }}>Total: {totalWait(a.extraWaitMs)}</b></>}>
                    <NumberInput aria-label="Extra wait, in ms" min={0} max={300000} step={1000} thousandSeparator="," clampBehavior="strict" allowDecimal={false} value={a.extraWaitMs} error={errors.extraWaitMs} rightSection={<Text size="xs" c="var(--sc-muted)" pr={10}>ms</Text>} rightSectionWidth={40}
                      onChange={(v) => onChange({ ...a, extraWaitMs: Math.max(0, Math.min(300000, Number(v) || 0)) })} />
                  </Field>}
            </div>
            {t.get && (
              <div style={{ flex: '1 1 220px', maxWidth: 280 }}>
                <Field label="Save result as" hint={<>Use it later as {`{{var.${a.fields.saveAs || 'name'}}}`}</>}>
                  <TextInput aria-label="Save result as variable" placeholder="variable name" value={String(a.fields.saveAs ?? '')} classNames={{ input: 'sc-field sc-mono' }} error={errors.saveAs} onChange={(e) => setField('saveAs', e.currentTarget.value || undefined)} />
                </Field>
              </div>
            )}
            <div style={{ display: 'flex', flexDirection: 'column', gap: 12, paddingTop: 30 }}>
              <Switch label="Continue on failure" checked={a.continueOnFailure} onChange={(e) => onChange({ ...a, continueOnFailure: e.currentTarget.checked })} />
              {own.filter((f) => f.kind === 'switch').map((f) => <Switch key={f.key} label={f.label} description={f.hint} checked={a.fields[f.key] === true} onChange={(e) => setField(f.key, e.currentTarget.checked)} />)}
              {t.assertion && <>
                <Switch label="NOT (pass when this is false)" checked={a.fields.not === true} onChange={(e) => setField('not', e.currentTarget.checked)} />
                <Switch label="Soft check (carry on if it fails)" checked={a.fields.soft === true} onChange={(e) => setField('soft', e.currentTarget.checked)} />
              </>}
            </div>
          </div>
        </div>}
      </>}</Collapse>
    </div>
  );
}
