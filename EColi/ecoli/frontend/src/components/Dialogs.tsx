import { Group, Modal, PasswordInput, Text, TextInput } from '@mantine/core';
import { notifications } from '@mantine/notifications';
import { useEffect, useState, type FormEvent, type ReactNode } from 'react';
import { messageOf } from '../api/client';
import { auth } from '../api/testManagement';
import { useSession } from '../api/session';
import type { RawMe } from '../api/raw';
import { GoButton, SoftButton } from './Soft';

export const showError = (title: string, e: unknown) => notifications.show({ title, message: messageOf(e), color: 'scfail', autoClose: 8000 });

/** An error under a form, read out by screen readers. */
export function FormError({ children }: { children?: ReactNode }) {
  return children ? <p className="sc-error" role="alert">{children}</p> : null;
}

/** Asks for one name. Stays open with the message when the server says no. */
export function NameDialog({ opened, onClose, title, label, hint, okLabel, max, onOk }: {
  opened: boolean; onClose: () => void; title: string; label: string; hint?: string; okLabel: string; max: number; onOk: (name: string) => Promise<void>;
}) {
  const [name, setName] = useState('');
  const [error, setError] = useState<string>();
  const [busy, setBusy] = useState(false);
  useEffect(() => { if (opened) { setName(''); setError(undefined); } }, [opened]);
  const submit = async (e: FormEvent) => {
    e.preventDefault();
    const clean = name.trim();
    if (!clean) { setError('Type a name first.'); return; }
    if (clean.length > max) { setError(`The name is too long (${max} characters at most).`); return; }
    setBusy(true);
    try { await onOk(clean); } catch (err) { setError(messageOf(err)); } finally { setBusy(false); }
  };
  return (
    <Modal opened={opened} onClose={onClose} title={title}>
      <form onSubmit={submit} noValidate style={{ display: 'flex', flexDirection: 'column', gap: 18 }}>
        <TextInput label={label} description={hint} value={name} error={error} data-autofocus onChange={(e) => { setName(e.currentTarget.value); setError(undefined); }} />
        <Group justify="flex-end" gap={12}><SoftButton onClick={onClose}>Cancel</SoftButton><GoButton type="submit" disabled={busy}>{okLabel}</GoButton></Group>
      </form>
    </Modal>
  );
}

export function ConfirmDialog({ opened, onClose, title, text, okLabel, onOk }: { opened: boolean; onClose: () => void; title: string; text: string; okLabel: string; onOk: () => Promise<void> }) {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string>();
  useEffect(() => { if (opened) setError(undefined); }, [opened]);
  const go = async () => {
    setBusy(true);
    try { await onOk(); } catch (e) { setError(messageOf(e)); } finally { setBusy(false); }
  };
  return (
    <Modal opened={opened} onClose={onClose} title={title}>
      <Text c="var(--sc-ink-2)" mb="md" style={{ overflowWrap: 'anywhere' }}>{text}</Text>
      <FormError>{error}</FormError>
      <Group justify="flex-end" gap={12} mt="md"><SoftButton onClick={onClose} data-autofocus>Cancel</SoftButton><SoftButton onClick={go} disabled={busy} style={{ color: 'var(--sc-fail)' }}>{okLabel}</SoftButton></Group>
    </Modal>
  );
}

/** Change password. The same rules are checked by the server. */
export function PasswordForm({ onDone, okLabel, currentLabel }: { onDone: (me: RawMe) => void; okLabel: string; currentLabel: string }) {
  const [current, setCurrent] = useState('');
  const [next, setNext] = useState('');
  const [again, setAgain] = useState('');
  const [error, setError] = useState<string>();
  const [busy, setBusy] = useState(false);
  const submit = async (e: FormEvent) => {
    e.preventDefault();
    const problem = !current ? `Type your ${currentLabel.toLowerCase()}.` : next.length < 8 ? 'Use at least 8 characters for your new password.'
      : !(/[A-Za-z]/.test(next) && /\d/.test(next)) ? 'Use at least one letter and one number in your new password.'
      : next !== again ? "The two new passwords aren't the same." : undefined;
    setError(problem);
    if (problem) return;
    setBusy(true);
    try {
      const me = await auth.changePassword(current, next);
      setCurrent(''); setNext(''); setAgain('');
      onDone(me);
    } catch (err) { setError(messageOf(err)); } finally { setBusy(false); }
  };
  return (
    <form onSubmit={submit} noValidate style={{ display: 'flex', flexDirection: 'column', gap: 16 }}>
      <PasswordInput label={currentLabel} autoComplete="current-password" value={current} onChange={(e) => setCurrent(e.currentTarget.value)} />
      <PasswordInput label="New password" description="At least 8 characters, with a letter and a number" autoComplete="new-password" value={next} onChange={(e) => setNext(e.currentTarget.value)} />
      <PasswordInput label="New password again" autoComplete="new-password" value={again} onChange={(e) => setAgain(e.currentTarget.value)} />
      <FormError>{error}</FormError>
      <GoButton type="submit" disabled={busy}>{okLabel}</GoButton>
    </form>
  );
}

export function AccountDialog({ opened, onClose }: { opened: boolean; onClose: () => void }) {
  const { me, setMe } = useSession();
  const [name, setName] = useState(me.name);
  const [job, setJob] = useState(me.jobTitle ?? '');
  const [error, setError] = useState<string>();
  const [busy, setBusy] = useState(false);
  useEffect(() => { if (opened) { setName(me.name); setJob(me.jobTitle ?? ''); setError(undefined); } }, [opened, me]);
  const save = async (e: FormEvent) => {
    e.preventDefault();
    if (!name.trim()) { setError('Type your name.'); return; }
    setBusy(true);
    try {
      setMe(await auth.updateProfile({ name: name.trim(), jobTitle: job.trim() }));
      notifications.show({ title: 'Saved', message: 'Your account is up to date.', color: 'tfblue' });
      onClose();
    } catch (err) { setError(messageOf(err)); } finally { setBusy(false); }
  };
  return (
    <Modal opened={opened} onClose={onClose} title="My account">
      <Text size="sm" c="var(--sc-muted)" mb="md">{me.email}</Text>
      <form onSubmit={save} noValidate style={{ display: 'flex', flexDirection: 'column', gap: 16 }}>
        <TextInput label="Name" value={name} onChange={(e) => setName(e.currentTarget.value)} data-autofocus />
        <TextInput label="Job title" value={job} onChange={(e) => setJob(e.currentTarget.value)} />
        <FormError>{error}</FormError>
        <GoButton type="submit" disabled={busy}>Save</GoButton>
      </form>
      <h3 className="sc-h" style={{ fontSize: 17, margin: '28px 0 14px' }}>Change password</h3>
      <PasswordForm currentLabel="Current password" okLabel="Change password" onDone={(u) => { setMe(u); onClose(); notifications.show({ title: 'Password changed', message: 'You were signed out of any other browser.', color: 'tfblue' }); }} />
    </Modal>
  );
}
