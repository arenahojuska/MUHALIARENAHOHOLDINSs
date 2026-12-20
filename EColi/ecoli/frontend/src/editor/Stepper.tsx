import { Group, Menu, Text, UnstyledButton } from '@mantine/core';
import { IconApi, IconBrowser, IconFileImport, IconPlus, IconSettingsCog, IconStack2 } from '@tabler/icons-react';
import { closestCenter, DndContext, PointerSensor, useSensor, useSensors, type DragEndEvent } from '@dnd-kit/core';
import { arrayMove, horizontalListSortingStrategy, SortableContext, useSortable } from '@dnd-kit/sortable';
import { CSS } from '@dnd-kit/utilities';
import type { ReactNode } from 'react';
import type { RawStep } from '../api/raw';
import { Pill, SoftIcon } from '../components/Soft';

export const KindPill = () => <Pill tone="pass">WEB UI</Pill>;

function StepDot({ s, n, active, bad, last, onPick }: { s: RawStep; n: number; active: boolean; bad: boolean; last: boolean; onPick: () => void }) {
  const { listeners, setNodeRef, transform, transition, isDragging } = useSortable({ id: s.id });
  const tone = bad ? 'fail' : s.setup ? 'warn' : 'pass';
  return (
    <div ref={setNodeRef} role="listitem" {...listeners} style={{ display: 'flex', alignItems: 'flex-start', flex: '1 0 150px', transform: CSS.Translate.toString(transform), transition, opacity: isDragging ? 0.6 : 1 }}>
      <UnstyledButton onClick={onPick} aria-current={active ? 'step' : undefined} aria-label={`${s.setup ? 'Setup step' : 'Step'} ${n}: ${s.name}${s.enabled ? '' : ' (disabled)'}${bad ? ' – has something to fix' : ''}`}
        style={{ flex: 1, minWidth: 0, display: 'flex', flexDirection: 'column', alignItems: 'center', gap: 10, padding: '0 6px' }}>
        <span className={active ? 'sc-go-btn' : 'sc-soft-sm'} style={{ width: 52, height: 52, borderRadius: 26, display: 'inline-flex', alignItems: 'center', justifyContent: 'center', fontFamily: 'var(--sc-font-head)', fontWeight: 700, fontSize: 18,
          color: active ? 'var(--sc-on-accent)' : `var(--sc-${tone})`, outline: active ? 'none' : `2px solid var(--sc-${tone}-dot)`, outlineOffset: -2 }}>{n}</span>
        <Group gap={6} justify="center"><KindPill />{s.setup && <Pill tone="warn" outline={false}>SETUP</Pill>}</Group>
        <Text fw={600} size="sm" ta="center" c={active ? 'var(--sc-blue-ink)' : 'var(--sc-ink)'} style={{ textDecoration: s.enabled ? 'none' : 'line-through', lineHeight: 1.35, overflowWrap: 'anywhere' }}>{s.name || 'No name'}</Text>
        <Text size="xs" c="var(--sc-muted)">{s.actions.length} action{s.actions.length === 1 ? '' : 's'}</Text>
      </UnstyledButton>
      {!last && <span aria-hidden style={{ flex: '0 0 28px', height: 2, marginTop: 26, background: 'var(--sc-line-strong)' }} />}
    </div>
  );
}

/** The steps, left to right. Drag a step to move it (the step's menu has the same for the keyboard). */
export function Stepper({ steps, current, bad, onPick, onAdd, onOrder }: { steps: RawStep[]; current: string; bad: string[]; onPick: (id: string) => void; onAdd: (setup: boolean) => void; onOrder: (ids: string[]) => void }) {
  const sensors = useSensors(useSensor(PointerSensor, { activationConstraint: { distance: 8 } }));
  const onDragEnd = (e: DragEndEvent) => {
    if (!e.over || e.active.id === e.over.id) return;
    const ids = steps.map((s) => s.id);
    onOrder(arrayMove(ids, ids.indexOf(String(e.active.id)), ids.indexOf(String(e.over.id))));
  };
  const soon = (icon: ReactNode, title: string, text: string) => (
    <Menu.Item disabled leftSection={<SoftIcon size={34} tone="muted">{icon}</SoftIcon>}><Text fw={600} size="sm">{title} <Text span size="xs" c="var(--sc-muted)">· coming soon</Text></Text><Text size="xs" c="var(--sc-muted)">{text}</Text></Menu.Item>
  );
  return (
    <div className="sc-soft" role="list" aria-label="Steps" style={{ padding: '26px 22px', display: 'flex', alignItems: 'flex-start', gap: 4, overflowX: 'auto' }}>
      <DndContext sensors={sensors} collisionDetection={closestCenter} onDragEnd={onDragEnd}>
        <SortableContext items={steps.map((s) => s.id)} strategy={horizontalListSortingStrategy}>
          {steps.map((s, i) => <StepDot key={s.id} s={s} n={i + 1} active={s.id === current} bad={bad.includes(s.id)} last={i === steps.length - 1} onPick={() => onPick(s.id)} />)}
        </SortableContext>
      </DndContext>
      <Menu position="bottom-end" width={280}>
        <Menu.Target>
          <UnstyledButton style={{ flex: '0 0 110px', display: 'flex', flexDirection: 'column', alignItems: 'center', gap: 10 }} aria-label="Add step">
            <span className="sc-soft-sm" style={{ width: 52, height: 52, borderRadius: 26, display: 'inline-flex', alignItems: 'center', justifyContent: 'center', color: 'var(--sc-blue)', outline: '2px dashed var(--sc-line-strong)', outlineOffset: -2 }}><IconPlus size={22} /></span>
            <Text size="sm" fw={600} c="var(--sc-muted)">Add step</Text>
          </UnstyledButton>
        </Menu.Target>
        <Menu.Dropdown>
          <Menu.Item onClick={() => onAdd(false)} leftSection={<SoftIcon size={34} tone="pass"><IconBrowser size={17} /></SoftIcon>}><Text fw={600} size="sm">Web UI step</Text><Text size="xs" c="var(--sc-muted)">Actions in a browser</Text></Menu.Item>
          <Menu.Item onClick={() => onAdd(true)} leftSection={<SoftIcon size={34} tone="warn"><IconSettingsCog size={17} /></SoftIcon>}><Text fw={600} size="sm">Setup step</Text><Text size="xs" c="var(--sc-muted)">Runs first, like signing in</Text></Menu.Item>
          <Menu.Divider />
          {soon(<IconApi size={17} />, 'API step', 'Send requests and check responses')}
          {soon(<IconFileImport size={17} />, 'Import step', 'Copy a step from another script')}
          {soon(<IconStack2 size={17} />, 'Use a shared step', 'Reusable steps like Login')}
        </Menu.Dropdown>
      </Menu>
    </div>
  );
}
