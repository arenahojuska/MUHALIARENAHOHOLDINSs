import { PasswordInput, Text, TextInput } from '@mantine/core';
import { IconCheck } from '@tabler/icons-react';
import { useState, type FormEvent, type ReactNode } from 'react';
import { messageOf } from '../api/client';
import { useGate } from '../api/session';
import { auth } from '../api/testManagement';
import { FormError, PasswordForm } from '../components/Dialogs';
import { Logo } from '../components/Logo';
import { GoButton } from '../components/Soft';

const POINTS = ['Automated tests without code – write them yourself or upload a report', 'Test cases run step by step, with Excel and Word results', 'Egoli writes test cases from your BRS, screens or API file'];

function Frame({ title, children }: { title: string; children: ReactNode }) {
  return (
    <main className="sc-login">
      <div className="sc-soft sc-login-card">
        <div className="sc-login-brand">
          <Logo onDark subtitle="AJM Holdings" />
          <p className="sc-h" style={{ margin: 0, fontSize: 'clamp(20px, 3vw, 28px)', fontWeight: 700, lineHeight: 1.3, color: 'var(--sc-on-accent)' }}>One step at a time to a passed test.</p>
          <ul>{POINTS.map((p) => <li key={p}><IconCheck size={18} color="var(--sc-logo-craft-dark)" style={{ flexShrink: 0 }} aria-hidden />{p}</li>)}</ul>
        </div>
        <div className="sc-login-form"><h1 className="sc-h" style={{ margin: 0, fontSize: 26 }}>{title}</h1>{children}</div>
      </div>
    </main>
  );
}

export function LoginPage() {
  const { message, signedIn } = useGate();
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [error, setError] = useState<string>();
  const [busy, setBusy] = useState(false);
  const submit = async (e: FormEvent) => {
    e.preventDefault();
    if (!email.trim() || !password) { setError('Enter your email and password.'); return; }
    setBusy(true);
    setError(undefined);
    try { signedIn(await auth.login(email.trim(), password)); } catch (err) { setError(messageOf(err)); setBusy(false); }
  };
  return (
    <Frame title="Sign in">
      {message && !error && <Text size="sm" c="var(--sc-ink-2)" role="status">{message}</Text>}
      <form onSubmit={submit} noValidate style={{ display: 'flex', flexDirection: 'column', gap: 18 }}>
        <TextInput label="Email" type="email" autoComplete="username" placeholder="name.surname@testflow.local" value={email} onChange={(e) => setEmail(e.currentTarget.value)} autoFocus />
        <PasswordInput label="Password" autoComplete="current-password" value={password} onChange={(e) => setPassword(e.currentTarget.value)} />
        <FormError>{error}</FormError>
        <GoButton size="lg" type="submit" disabled={busy}>{busy ? 'Signing in…' : 'Sign in'}</GoButton>
      </form>
      <Text size="sm" c="var(--sc-muted)">First time? Use the temporary password you were given. You'll choose your own straight after.</Text>
    </Frame>
  );
}

/** First sign-in: the temporary password must be replaced before anything else. */
export function FirstPasswordPage() {
  const { signedIn } = useGate();
  return (
    <Frame title="Choose your own password">
      <Text size="sm" c="var(--sc-ink-2)">You signed in with a temporary password. Choose your own to carry on.</Text>
      <PasswordForm currentLabel="Temporary password" okLabel="Save and carry on" onDone={signedIn} />
    </Frame>
  );
}
