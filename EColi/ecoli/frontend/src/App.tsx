import { lazy, Suspense } from 'react';
import { Navigate, Route, Routes } from 'react-router-dom';
import { Skeleton, Text } from '@mantine/core';
import { IconPlugConnectedX } from '@tabler/icons-react';
import { SoftIcon, GoButton } from './components/Soft';
import { AppLayout } from './components/AppLayout';
import { LogoMark } from './components/Logo';
import { useGate } from './api/session';
import { FirstPasswordPage, LoginPage } from './pages/LoginPage';

// Each page's code is fetched when it's first opened, so the first page shows quickly.
const ScriptsPage = lazy(() => import('./pages/ScriptsPage').then((m) => ({ default: m.ScriptsPage })));
const ScriptEditorPage = lazy(() => import('./pages/ScriptEditorPage').then((m) => ({ default: m.ScriptEditorPage })));
const CreateScriptPage = lazy(() => import('./pages/CreateScriptPage').then((m) => ({ default: m.CreateScriptPage })));
const ImportPage = lazy(() => import('./pages/ImportPage').then((m) => ({ default: m.ImportPage })));
const ObjectBankPage = lazy(() => import('./pages/ObjectBankPage').then((m) => ({ default: m.ObjectBankPage })));
const OverviewPage = lazy(() => import('./pages/OverviewPage').then((m) => ({ default: m.OverviewPage })));
const DataPage = lazy(() => import('./pages/ProjectPages').then((m) => ({ default: m.DataPage })));
const FilesPage = lazy(() => import('./pages/ProjectPages').then((m) => ({ default: m.FilesPage })));
const SettingsPage = lazy(() => import('./pages/ProjectPages').then((m) => ({ default: m.SettingsPage })));
const RunPage = lazy(() => import('./pages/RunPage').then((m) => ({ default: m.RunPage })));
const GenerationPage = lazy(() => import('./pages/GenerationPage').then((m) => ({ default: m.GenerationPage })));
const GenerationsPage = lazy(() => import('./pages/GenerationsPage').then((m) => ({ default: m.GenerationsPage })));
const SuitePage = lazy(() => import('./pages/SuitePage').then((m) => ({ default: m.SuitePage })));
const TestManagementPage = lazy(() => import('./pages/TestManagementPage').then((m) => ({ default: m.TestManagementPage })));

export default function App() {
  const gate = useGate();
  if (gate.state === 'loading') return <main className="sc-login" aria-busy="true"><span className="sc-pulse" role="status" aria-label="Opening StepCraft"><LogoMark size={64} /></span></main>;
  if (gate.state === 'error') {
    return (
      <main className="sc-login"><div className="sc-soft" style={{ padding: 40, textAlign: 'center', maxWidth: 480 }}>
        <SoftIcon size={60} tone="fail"><IconPlugConnectedX size={26} /></SoftIcon>
        <h1 className="sc-h" style={{ fontSize: 24, margin: '16px 0 8px' }}>StepCraft didn't open</h1>
        <Text c="var(--sc-ink-2)" mb="lg" role="alert">{gate.message}</Text>
        <GoButton onClick={gate.retry} style={{ margin: '0 auto' }}>Try again</GoButton>
      </div></main>
    );
  }
  if (gate.state === 'out' || !gate.me) return <LoginPage />;
  if (gate.me.mustChangePassword) return <FirstPasswordPage />;
  return (
    <AppLayout>
      <Suspense fallback={<Skeleton height={320} radius={22} aria-label="Opening the page" />}>
      <Routes>
        <Route path="/" element={<Navigate to="/scripts" replace />} />
        <Route path="/scripts" element={<ScriptsPage />} />
        <Route path="/scripts/:id" element={<ScriptEditorPage />} />
        <Route path="/scripts/:id/runs/:runId" element={<RunPage />} />
        <Route path="/overview" element={<OverviewPage />} />
        <Route path="/object-bank" element={<ObjectBankPage />} />
        <Route path="/data" element={<DataPage />} />
        <Route path="/files" element={<FilesPage />} />
        <Route path="/settings" element={<SettingsPage />} />
        <Route path="/import/:id" element={<ImportPage />} />
        <Route path="/new" element={<CreateScriptPage />} />
        <Route path="/test-management" element={<TestManagementPage />} />
        <Route path="/test-management/suites/:id" element={<SuitePage />} />
        <Route path="/generation" element={<GenerationsPage />} />
        <Route path="/generation/:id" element={<GenerationPage />} />
        <Route path="*" element={<Navigate to="/scripts" replace />} />
      </Routes>
      </Suspense>
    </AppLayout>
  );
}
