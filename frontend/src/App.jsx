import React, { useState } from 'react';
import TopBar from './TopBar.jsx';
import Workspace from './Workspace.jsx';
import useDemoWorkspace from './demo/useDemoWorkspace.js';
import useDemoJournal from './journal/useDemoJournal.js';
import useDemoContracts from './contracts/useDemoContracts.js';

export default function App() {
  const demo = useDemoWorkspace();
  const journal = useDemoJournal();
  const contracts = useDemoContracts();
  const [projectId, setProjectId] = useState(demo.projects[0].id);
  const project = demo.projects.find((item) => item.id === projectId);
  const changeProject = (id) => {
    if (id !== projectId) demo.clearClipboard();
    setProjectId(id);
  };

  return (
    <div className="app">
      <TopBar projects={demo.projects} projectId={projectId} onProjectChange={changeProject}
        activeScenario={demo.activeScenario} activeChanged={demo.activeChanged} />
      <Workspace project={project} demo={demo} journal={journal} contracts={contracts} />
    </div>
  );
}
