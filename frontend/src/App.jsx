import React, { useEffect, useState } from 'react';
import TopBar from './TopBar.jsx';
import Workspace from './Workspace.jsx';
import { listProjects } from './api/catalog.js';
import { readRuntime } from './api/runtime.js';

function useInitialLoad(load) {
  const [result, setResult] = useState({ status: 'loading' });
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    const controller = new AbortController();
    const { signal } = controller;
    load(signal).then(
      data => {
        if (!signal.aborted) setResult({ status: 'ready', data });
      },
      error => {
        if (!signal.aborted) setResult({ status: 'error', message: error.message });
      },
    );
    return () => controller.abort();
  }, [load, attempt]);

  const retry = () => {
    setResult({ status: 'loading' });
    setAttempt(current => current + 1);
  };
  return { ...result, retry };
}

export default function App() {
  const projects = useInitialLoad(listProjects);
  const runtime = useInitialLoad(readRuntime);
  const [project, setProject] = useState('');

  return (
    <div className="app">
      <TopBar projects={projects} project={project} onProjectChange={setProject} runtime={runtime} />
      <Workspace project={project} activeScenario={runtime.data?.activeScenario} />
    </div>
  );
}
