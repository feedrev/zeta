import React, { useEffect, useState } from 'react';
import useScenarioPanel from './scenarios/useScenarioPanel.js';
import useCatalogTrees from './scenarios/useCatalogTrees.js';
import useCatalogActions from './useCatalogActions.js';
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

  const refresh = data => {
    setResult({ status: 'loading', data });
    setAttempt(current => current + 1);
  };
  const replace = data => setResult({ status: 'ready', data });
  return { ...result, retry: () => refresh(), refresh, replace };
}

export default function App() {
  const projects = useInitialLoad(listProjects);
  const runtime = useInitialLoad(readRuntime);
  const [project, setProject] = useState('');

  const leftScenario = useScenarioPanel(project, runtime);
  const rightScenario = useScenarioPanel(project, runtime);
  const trees = useCatalogTrees(project);

  function changeAddress(destination) {
    leftScenario.moveProject(project, destination);
    rightScenario.moveProject(project, destination);
    setProject(destination);
  }

  const panels = [leftScenario, rightScenario];
  const saving = leftScenario.saving || rightScenario.saving;
  const unsaved = saving || leftScenario.dirty || rightScenario.dirty;
  const actions = useCatalogActions({ project, projects, runtime, setProject, changeAddress, trees, panels, saving });

  useEffect(() => {
    if (!unsaved) return;
    function warn(event) {
      event.preventDefault();
      event.returnValue = true;
    }
    window.addEventListener('beforeunload', warn);
    return () => window.removeEventListener('beforeunload', warn);
  }, [unsaved]);

  function panelWithActions(panel, other) {
    return {
      ...panel,
      openDocument: (address, kind) => panel.openDocument(address, kind, other.tabs),
      changeItem: (kind, field, address) => actions.changeItem(panel, kind, field, address),
      activate: actions.activate,
      clipboard: actions.clipboard,
      clearClipboard: actions.clearClipboard,
      busy: actions.busy,
    };
  }

  useEffect(() => {
    if (project && projects.data && !projects.data.projects.some(item => item.project === project)) {
      setProject('');
    }
  }, [project, projects.data]);

  return (
    <div className="app">
      <TopBar projects={projects} project={project} onProjectChange={setProject} runtime={runtime} actions={actions} />
      {actions.message && (
        <div className="project-message" role="alert">
          <span>{actions.message}</span>
          <button type="button" className="compact-button" onClick={actions.dismiss}>Закрыть</button>
        </div>
      )}
      <Workspace onClearJournal={actions.clearRequests} onJournalProjectChange={name => {
        setProject(name);
        projects.retry();
      }} projectPending={actions.pending} project={project} activeScenario={runtime.data?.activeScenario}
        trees={trees} leftScenario={panelWithActions(leftScenario, rightScenario)}
        rightScenario={panelWithActions(rightScenario, leftScenario)} />
    </div>
  );
}
