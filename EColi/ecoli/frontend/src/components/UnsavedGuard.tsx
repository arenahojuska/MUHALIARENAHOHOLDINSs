import { Group, Modal, Text } from '@mantine/core';
import { useLayoutEffect, useState } from 'react';
import { useBlocker } from 'react-router-dom';
import { useSession } from '../api/session';
import { GoButton, SoftButton } from './Soft';

/** Asks before changes are lost: another page, closing the tab, or signing out. Without `onSave` the choice is stay or leave. */
export function UnsavedGuard({ dirty, name, onSave }: { dirty: boolean; name: string; onSave?: () => Promise<boolean> }) {
  const { unsaved } = useSession();
  const [busy, setBusy] = useState(false);
  // before anything else runs, so a page change right after saving isn't stopped
  useLayoutEffect(() => {
    unsaved.current = dirty;
    if (!dirty) return;
    const ask = (e: BeforeUnloadEvent) => e.preventDefault();
    window.addEventListener('beforeunload', ask);
    return () => { window.removeEventListener('beforeunload', ask); unsaved.current = false; };
  }, [dirty, unsaved]);
  const blocker = useBlocker(({ currentLocation: a, nextLocation: b }) => unsaved.current && (a.pathname !== b.pathname || a.search !== b.search));
  const leave = () => { unsaved.current = false; blocker.proceed?.(); };
  const saveAndLeave = async () => {
    if (!onSave) return;
    setBusy(true);
    const ok = await onSave();
    setBusy(false);
    if (ok) leave(); else blocker.reset?.();
  };
  return (
    <Modal opened={blocker.state === 'blocked'} onClose={() => blocker.reset?.()} title="You have changes that aren't saved">
      <Text c="var(--sc-ink-2)">If you leave now, your changes to “{name}” are lost.</Text>
      <Group justify="flex-end" gap={12} mt="lg">
        <SoftButton style={{ color: 'var(--sc-fail)' }} onClick={leave}>Leave without saving</SoftButton>
        {onSave ? <GoButton disabled={busy} onClick={saveAndLeave}>Save and leave</GoButton> : <GoButton onClick={() => blocker.reset?.()}>Stay here</GoButton>}
      </Group>
    </Modal>
  );
}
